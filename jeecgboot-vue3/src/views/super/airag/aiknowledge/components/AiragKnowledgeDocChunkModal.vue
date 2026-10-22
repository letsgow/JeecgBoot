<template>
  <BasicModal title="文档分片" :width="1000" :footer="null" destroyOnClose @register="registerModal" @visible-change="handleVisibleChange">
    <div class="chunk-viewer">
      <div class="document-summary">
        <strong class="document-name">{{ docName }}</strong>
        <a-space wrap>
          <a-tag :color="statusInfo.color">{{ statusInfo.label }}</a-tag>
          <span v-if="loaded">已入库 {{ chunkCount }} 个分片</span>
        </a-space>
      </div>
      <a-alert v-if="statusInfo.tip" :message="statusInfo.tip" :type="statusInfo.type" show-icon class="status-tip" />
      <div class="chunk-toolbar">
        <a-input-search
          v-model:value="searchText"
          placeholder="搜索分片内容"
          aria-label="搜索分片内容"
          :maxlength="200"
          allow-clear
          enter-button="搜索"
          @search="handleSearch"
        />
        <a-button :loading="loading" @click="loadChunks">刷新</a-button>
      </div>
      <a-alert v-if="errorMessage" type="error" show-icon :message="errorMessage" class="query-error">
        <template #action><a-button size="small" @click="loadChunks">重试</a-button></template>
      </a-alert>
      <template v-else>
        <a-table
          row-key="id"
          :columns="columns"
          :data-source="records"
          :loading="loading"
          :pagination="pagination"
          :scroll="{ x: 820, y: 340 }"
          size="small"
          @change="handlePageChange"
        >
          <template #bodyCell="{ column, record }">
            <template v-if="column.key === 'chunk'">{{ formatChunk(record.chunk) }}</template>
            <template v-else-if="column.key === 'content'">
              <div class="chunk-preview">{{ record.content }}</div>
            </template>
            <template v-else-if="column.key === 'action'">
              <a-button type="link" size="small" @click="selectedChunk = record">查看全文</a-button>
            </template>
          </template>
          <template #emptyText><a-empty :description="emptyMessage" /></template>
        </a-table>
        <section v-if="selectedChunk" class="chunk-detail" aria-label="分片全文">
          <div class="detail-header">
            <a-space wrap>
              <strong>{{ formatChunk(selectedChunk.chunk) }} · 分片全文</strong>
              <span>{{ selectedChunk.characterCount }} 字符</span>
              <span>{{ selectedChunk.storeTable }}</span>
            </a-space>
            <a-button size="small" @click="selectedChunk = null">收起全文</a-button>
          </div>
          <pre class="chunk-content">{{ selectedChunk.content }}</pre>
        </section>
      </template>
      <p class="storage-note">展示实际入库文本，编号从 0 开始；来源表用于区分向量维度或历史存储，不表示语义检索命中。</p>
    </div>
  </BasicModal>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref } from 'vue';
  import type { TablePaginationConfig } from 'ant-design-vue';
  import { BasicModal, useModalInner } from '/@/components/Modal';
  import { knowledgeDocChunks } from '../AiKnowledgeBase.api';
  import type { KnowledgeDocChunk } from '../AiKnowledgeBase.api';

  defineEmits(['register']);

  const knowledgeId = ref('');
  const docId = ref('');
  const docName = ref('');
  const docStatus = ref('');
  const searchText = ref('');
  const keyword = ref('');
  const pageNo = ref(1);
  const pageSize = ref(10);
  const total = ref(0);
  const chunkCount = ref(0);
  const records = ref<KnowledgeDocChunk[]>([]);
  const selectedChunk = ref<KnowledgeDocChunk | null>(null);
  const loading = ref(false);
  const loaded = ref(false);
  const errorMessage = ref('');
  let requestSequence = 0;

  const columns = [
    { title: '分片编号', key: 'chunk', dataIndex: 'chunk', width: 120 },
    { title: '内容摘要', key: 'content', dataIndex: 'content' },
    { title: '字符数', key: 'characterCount', dataIndex: 'characterCount', width: 90 },
    { title: '来源表', key: 'storeTable', dataIndex: 'storeTable', width: 180 },
    { title: '操作', key: 'action', width: 100 },
  ];
  const pagination = computed(() => ({
    current: pageNo.value,
    pageSize: pageSize.value,
    total: total.value,
    showSizeChanger: true,
    showQuickJumper: true,
    pageSizeOptions: ['10', '20', '50'],
    showTotal: (count: number) => `共 ${count} 个${keyword.value ? '匹配' : ''}分片`,
  }));
  const statusInfo = computed(() => {
    switch (docStatus.value) {
      case 'complete':
        return { label: '已完成', color: 'success', type: 'info' as const, tip: '' };
      case 'building':
        return { label: '构建中', color: 'processing', type: 'info' as const, tip: '文档正在构建，分片数量和内容可能变化，请稍后刷新。' };
      case 'failed':
        return { label: '构建失败', color: 'error', type: 'warning' as const, tip: '文档构建失败，下面仅展示当前存储中已有的分片，可能不完整。' };
      case 'draft':
        return { label: '草稿', color: 'default', type: 'info' as const, tip: '文档尚未完成向量化，可能暂无入库分片。' };
      default:
        return { label: '状态未知', color: 'default', type: 'info' as const, tip: '' };
    }
  });
  const emptyMessage = computed(() => {
    if (loading.value) return '正在读取分片…';
    if (keyword.value && chunkCount.value > 0) return '没有匹配的分片，请更换关键词';
    if (docStatus.value === 'building') return '文档构建中，暂未读取到分片';
    if (docStatus.value === 'failed') return '构建失败，当前没有入库分片';
    return '暂无入库分片';
  });

  const [registerModal] = useModalInner(async (data) => {
    requestSequence++;
    knowledgeId.value = data.knowledgeId;
    docId.value = data.record.id;
    docName.value = data.record.title;
    docStatus.value = data.record.status;
    searchText.value = '';
    keyword.value = '';
    pageNo.value = 1;
    pageSize.value = 10;
    records.value = [];
    total.value = 0;
    chunkCount.value = 0;
    loaded.value = false;
    selectedChunk.value = null;
    await loadChunks();
  });

  async function loadChunks() {
    const sequence = ++requestSequence;
    loading.value = true;
    loaded.value = false;
    errorMessage.value = '';
    selectedChunk.value = null;
    records.value = [];
    try {
      const page = await knowledgeDocChunks({
        knowledgeId: knowledgeId.value,
        docId: docId.value,
        pageNo: pageNo.value,
        pageSize: pageSize.value,
        keyword: keyword.value,
      });
      if (sequence !== requestSequence) return;
      docName.value = page.docName;
      docStatus.value = page.docStatus;
      chunkCount.value = page.chunkCount;
      total.value = page.total;
      // 重建后总数可能变小，回到有效页再读取，避免停留在空的末页。
      const lastPage = Math.max(1, Math.ceil(page.total / pageSize.value));
      if (pageNo.value > lastPage) {
        pageNo.value = lastPage;
        await loadChunks();
        return;
      }
      records.value = page.records;
      loaded.value = true;
    } catch (error) {
      if (sequence !== requestSequence) return;
      errorMessage.value = error instanceof Error ? error.message : '分片查询失败，请稍后重试';
    } finally {
      if (sequence === requestSequence) loading.value = false;
    }
  }

  function handleSearch() {
    keyword.value = searchText.value.trim();
    pageNo.value = 1;
    loadChunks();
  }

  function handlePageChange(page: TablePaginationConfig) {
    const nextSize = page.pageSize || 10;
    pageNo.value = nextSize === pageSize.value ? page.current || 1 : 1;
    pageSize.value = nextSize;
    loadChunks();
  }

  function handleVisibleChange(visible: boolean) {
    if (!visible) {
      requestSequence++;
      loading.value = false;
      selectedChunk.value = null;
    }
  }

  function formatChunk(chunk: number | null) {
    return chunk == null ? '编号未记录' : `Chunk-${chunk}`;
  }

  onBeforeUnmount(() => requestSequence++);
</script>

<style scoped lang="less">
  .chunk-viewer {
    padding: 8px;
  }
  .document-summary,
  .detail-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    flex-wrap: wrap;
  }
  .document-name {
    min-width: 0;
    overflow-wrap: anywhere;
    font-size: 16px;
  }
  .status-tip,
  .query-error {
    margin-top: 12px;
  }
  .chunk-toolbar {
    display: flex;
    gap: 12px;
    margin: 16px 0;

    :deep(.ant-input-search) {
      max-width: 480px;
      min-width: 0;
    }
  }
  .chunk-preview {
    display: -webkit-box;
    overflow: hidden;
    -webkit-line-clamp: 3;
    -webkit-box-orient: vertical;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
  }
  .chunk-detail {
    margin-top: 16px;
    padding: 16px;
    border: 1px solid var(--border-color, #d9d9d9);
    border-radius: 4px;
  }
  .chunk-content {
    max-height: 300px;
    margin: 12px 0 0;
    overflow: auto;
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    font: inherit;
    line-height: 1.7;
  }
  .storage-note {
    margin: 12px 0 0;
    color: #676f83;
    font-size: 12px;
  }
</style>
