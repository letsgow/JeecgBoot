<template>
  <div class="p-4">
    <a-card :bordered="false" title="内容审核记录">
      <div class="flex flex-wrap gap-3 mb-4">
        <a-select
          v-model:value="filters.bookId"
          allow-clear
          placeholder="按教材筛选"
          style="width: 240px"
          :options="bookOptions"
          @change="loadRecords(1)"
        />
        <a-select
          v-model:value="filters.contentType"
          allow-clear
          placeholder="内容类型"
          style="width: 150px"
          @change="loadRecords(1)"
        >
          <a-select-option value="ideology">课程思政</a-select-option>
          <a-select-option value="kp">知识点 (KP)</a-select-option>
          <a-select-option value="podcast">教材播客</a-select-option>
          <a-select-option value="card">知识卡片</a-select-option>
        </a-select>
        <a-select
          v-model:value="filters.status"
          allow-clear
          placeholder="审核结论"
          style="width: 140px"
          @change="loadRecords(1)"
        >
          <a-select-option value="approved">已通过</a-select-option>
          <a-select-option value="revision_required">需修改</a-select-option>
        </a-select>
        <a-button @click="loadRecords(1)">查询</a-button>
      </div>

      <a-table
        :columns="recordColumns"
        :data-source="records"
        :loading="loadingRecords"
        row-key="id"
        size="middle"
        :pagination="{
          current: pagination.page,
          pageSize: pagination.pageSize,
          total: pagination.total,
          onChange: (p: number) => loadRecords(p),
        }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'contentType'">
            <a-tag>{{ typeLabel(record.contentType) }}</a-tag>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="record.status === 'approved' ? 'green' : 'orange'">
              {{ record.status === 'approved' ? '已通过' : '需修改' }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'createdAt'">
            {{ formatTime(record.createdAt) }}
          </template>
          <template v-else-if="column.key === 'action'">
            <a-button
              v-if="record.status === 'revision_required'"
              size="small"
              type="link"
              @click="openNoticeModal(record)"
            >
              通知复审
            </a-button>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 发布复审通知 -->
    <a-modal
      v-model:open="noticeModal.open"
      title="发布复审通知"
      :confirm-loading="noticeModal.saving"
      @ok="handleSendNotice"
    >
      <a-textarea
        v-model:value="noticeModal.message"
        :rows="4"
        :maxlength="500"
        show-count
        placeholder="填写已修改的说明，通知老师复审"
      />
    </a-modal>
  </div>
</template>

<script lang="ts" setup>
  import { computed, onMounted, reactive, ref } from 'vue';
  import { message } from 'ant-design-vue';
  import {
    CONTENT_TYPE_LABELS,
    fetchReviewRecords,
    fetchTextbookBooks,
    publishReviewNotice,
    type ReviewContentType,
    type ReviewRecord,
    type ReviewStatus,
    type TextbookBookItem,
  } from '../TextbookPortal.api';

  const books = ref<TextbookBookItem[]>([]);
  const records = ref<ReviewRecord[]>([]);
  const loadingRecords = ref(false);
  const pagination = reactive({ page: 1, pageSize: 20, total: 0 });
  const filters = reactive<{ bookId?: string; contentType?: ReviewContentType; status?: ReviewStatus }>({});

  const bookOptions = computed(() =>
    books.value.map((b) => ({ value: b.bookId, label: `${b.title || b.bookId} (${b.bookId})` }))
  );

  const recordColumns = [
    { title: '教材 ID', dataIndex: 'bookId', key: 'bookId', width: 170 },
    { title: '类型', dataIndex: 'contentType', key: 'contentType', width: 100 },
    { title: '标题/课时', dataIndex: 'contentTitle', key: 'contentTitle' },
    { title: '结论', dataIndex: 'status', key: 'status', width: 90 },
    { title: '点评', dataIndex: 'comment', key: 'comment', ellipsis: true },
    { title: '修改建议', dataIndex: 'suggestion', key: 'suggestion', ellipsis: true },
    { title: '审核人', dataIndex: 'reviewerName', key: 'reviewerName', width: 100 },
    { title: '时间', dataIndex: 'createdAt', key: 'createdAt', width: 170 },
    { title: '操作', key: 'action', width: 100 },
  ];

  const noticeModal = reactive({
    open: false,
    saving: false,
    record: null as ReviewRecord | null,
    message: '',
  });

  async function loadRecords(page = 1) {
    loadingRecords.value = true;
    pagination.page = page;
    try {
      const res = await fetchReviewRecords({
        bookId: filters.bookId,
        contentType: filters.contentType,
        status: filters.status,
        page,
        pageSize: pagination.pageSize,
      });
      records.value = res?.items || [];
      pagination.total = res?.total || 0;
    } catch (e: any) {
      message.error(e?.message || '加载审核记录失败');
    } finally {
      loadingRecords.value = false;
    }
  }

  function openNoticeModal(record: ReviewRecord) {
    noticeModal.record = record;
    noticeModal.message = '';
    noticeModal.open = true;
  }

  async function handleSendNotice() {
    if (!noticeModal.record || !noticeModal.message.trim()) {
      message.warning('请填写复审说明');
      return;
    }
    noticeModal.saving = true;
    try {
      await publishReviewNotice({
        bookId: noticeModal.record.bookId,
        contentType: noticeModal.record.contentType,
        contentId: noticeModal.record.contentId,
        unitId: noticeModal.record.unitId,
        lessonId: noticeModal.record.lessonId,
        message: noticeModal.message.trim(),
      });
      message.success('复审通知已发送');
      noticeModal.open = false;
    } catch (e: any) {
      message.error(e?.message || '发送失败');
    } finally {
      noticeModal.saving = false;
    }
  }

  function typeLabel(t: string) {
    return (CONTENT_TYPE_LABELS as any)[t] || t;
  }

  function formatTime(iso?: string) {
    return iso ? new Date(iso).toLocaleString('zh-CN') : '';
  }

  onMounted(async () => {
    books.value = (await fetchTextbookBooks()) || [];
    await loadRecords(1);
  });
</script>
