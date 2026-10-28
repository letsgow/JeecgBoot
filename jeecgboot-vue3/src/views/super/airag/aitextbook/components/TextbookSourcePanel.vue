<!--教材知识库：教材 Markdown 与知识图谱分类上传 + 构建-->
<template>
  <div class="textbook-source">
    <a-alert type="info" show-icon class="source-hint">
      <template #message>
        教材知识库需分别上传「教材 Markdown」与「知识图谱 graph.json」，两者都上传后再点「构建教材索引」。
        教材文件名为「19位教材ID_19位单元ID_19位课时ID.md」，需与文件内 frontmatter 的三个 ID 一致。
      </template>
    </a-alert>

    <a-row :gutter="16" class="source-row">
      <!-- 教材 Markdown -->
      <a-col :xs="24" :md="12">
        <a-card size="small" title="教材（Markdown）" :loading="loading">
          <template #extra>
            <a v-if="textbookSources.length" @click="clearCategory('textbook')">清空</a>
          </template>
          <div class="upload-actions">
            <a-upload accept=".md" multiple :show-upload-list="false" :before-upload="onPickTextbook">
              <a-button preIcon="ant-design:file-add-outlined">选择文件</a-button>
            </a-upload>
            <a-upload directory :show-upload-list="false" :before-upload="onPickTextbook">
              <a-button preIcon="ant-design:folder-open-outlined">选择文件夹</a-button>
            </a-upload>
            <a-button
              type="primary"
              :disabled="pendingFiles.length === 0"
              :loading="uploadingTextbook"
              @click="uploadTextbooks"
            >
              上传（{{ pendingFiles.length }}）
            </a-button>
            <a v-if="pendingFiles.length" @click="clearPending">取消待上传</a>
          </div>

          <a-list size="small" bordered class="source-list" :data-source="textbookSources">
            <template #renderItem="{ item }">
              <a-list-item>
                <span class="file-name" :title="item.filename">{{ item.filename }}</span>
                <template #actions>
                  <a @click="removeSource(item.id)">删除</a>
                </template>
              </a-list-item>
            </template>
          </a-list>
          <div v-if="!loading && textbookSources.length === 0" class="empty">尚未上传教材文件</div>
        </a-card>
      </a-col>

      <!-- 知识图谱 -->
      <a-col :xs="24" :md="12">
        <a-card size="small" title="知识图谱（graph.json）" :loading="loading">
          <template #extra>
            <a v-if="graphSource" @click="clearCategory('graph')">清空</a>
          </template>
          <div class="upload-actions">
            <a-upload accept=".json" :show-upload-list="false" :before-upload="onPickGraph">
              <a-button type="primary" :loading="uploadingGraph" preIcon="ant-design:apartment-outlined">
                选择 graph.json
              </a-button>
            </a-upload>
          </div>
          <div v-if="graphSource" class="graph-info">
            已上传：<b>{{ graphSource.filename }}</b>（{{ graphSource.size }} 字节）
          </div>
          <div v-else class="empty">尚未上传知识图谱</div>
        </a-card>
      </a-col>
    </a-row>

    <div class="build-bar">
      <a-button
        type="primary"
        :loading="building"
        :disabled="textbookSources.length === 0 || !graphSource"
        @click="build"
      >
        构建教材索引
      </a-button>
      <span class="build-tip">{{ buildTip }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { ref, watch } from 'vue';
  import { Modal } from 'ant-design-vue';
  import { useMessage } from '/@/hooks/web/useMessage';
  import {
    textbookSourceList,
    textbookSourceUpload,
    textbookGraphUpload,
    textbookSourceDelete,
    textbookSourceClear,
    textbookSourceBuild,
  } from '../AiTextbook.api';

  const props = defineProps<{ knowledgeId: string }>();

  const { createMessage } = useMessage();

  // 页面加载与刷新状态
  const loading = ref(false);
  // 上传与构建加载状态
  const uploadingTextbook = ref(false);
  const uploadingGraph = ref(false);
  const building = ref(false);
  // 待上传的教材文件（选择后先攒着，点“上传”再批量提交）
  const pendingFiles = ref<File[]>([]);
  // 已暂存的教材文件与知识图谱
  const textbookSources = ref<any[]>([]);
  const graphSource = ref<any>(null);
  // 构建结果提示
  const buildTip = ref('');

  /** 加载当前知识库已暂存的教材与图谱清单。 */
  async function loadSources() {
    if (!props.knowledgeId) return;
    loading.value = true;
    try {
      const res: any = await textbookSourceList({ knowledgeId: props.knowledgeId });
      const list: any[] = res?.result || [];
      textbookSources.value = list.filter((item) => item.category === 'textbook');
      graphSource.value = list.find((item) => item.category === 'graph') || null;
    } finally {
      loading.value = false;
    }
  }

  /** 选择教材文件：只收集，不立即上传（返回 false 阻止 a-upload 自动请求）。 */
  function onPickTextbook(file: File) {
    if (!file.name.toLowerCase().endsWith('.md')) {
      createMessage.warning('仅支持 .md 教材文件：' + file.name);
      return false;
    }
    pendingFiles.value = [...pendingFiles.value, file];
    return false;
  }

  /** 清空待上传队列。 */
  function clearPending() {
    pendingFiles.value = [];
  }

  /** 逐个上传待处理的教材文件（浏览器一次只可靠提交一个文件）。 */
  async function uploadTextbooks() {
    if (pendingFiles.value.length === 0) return;
    uploadingTextbook.value = true;
    const failed: string[] = [];
    let succeeded = 0;
    for (const file of pendingFiles.value) {
      try {
        const res: any = await textbookSourceUpload(file, props.knowledgeId);
        if (res?.success === false) failed.push(file.name);
        else succeeded++;
      } catch (e) {
        failed.push(file.name);
      }
    }
    uploadingTextbook.value = false;
    pendingFiles.value = [];
    await loadSources();
    if (failed.length > 0) {
      createMessage.warning(`成功 ${succeeded} 个，失败 ${failed.length} 个：${failed.join('、')}`);
    } else {
      createMessage.success(`已上传 ${succeeded} 个教材文件`);
    }
  }

  /** 选择知识图谱并立即上传（同一知识库只保留一份）。 */
  async function onPickGraph(file: File) {
    if (!file.name.toLowerCase().endsWith('.json')) {
      createMessage.warning('知识图谱必须是 .json 文件');
      return false;
    }
    uploadingGraph.value = true;
    try {
      const res: any = await textbookGraphUpload(file, props.knowledgeId);
      if (res?.success === false) createMessage.error(res.message || '知识图谱上传失败');
      else createMessage.success('知识图谱已上传');
      await loadSources();
    } catch (e) {
      createMessage.error('知识图谱上传失败');
    } finally {
      uploadingGraph.value = false;
    }
    return false;
  }

  /** 删除一条暂存记录。 */
  function removeSource(id: string) {
    textbookSourceDelete({ knowledgeId: props.knowledgeId, ids: id }).then((res: any) => {
      if (res?.success) {
        createMessage.success('删除成功');
        loadSources();
      } else {
        createMessage.error(res?.message || '删除失败');
      }
    });
  }

  /** 清空某一分类的暂存文件。 */
  function clearCategory(category: string) {
    Modal.confirm({
      title: '提示',
      content: '确认清空该类别的已上传文件吗？',
      okText: '确认',
      cancelText: '取消',
      onOk: () => {
        return textbookSourceClear({ knowledgeId: props.knowledgeId, category }).then((res: any) => {
          if (res?.success) {
            createMessage.success('已清空');
            loadSources();
          } else {
            createMessage.error(res?.message || '清空失败');
          }
        });
      },
    });
  }

  /** 合并当前「教材 + 图谱」构建教材索引（含远端向量化，可能耗时）。 */
  async function build() {
    building.value = true;
    buildTip.value = '正在构建，包含向量化，请稍候…';
    try {
      const res: any = await textbookSourceBuild({ knowledgeId: props.knowledgeId });
      if (res?.success) {
        const result = res.result || {};
        buildTip.value =
          result.status === 'SKIPPED_UNCHANGED' ? '内容未变化，已跳过重建' : `构建完成（${result.status || 'COMPLETE'}）`;
        createMessage.success('教材索引构建完成');
      } else {
        buildTip.value = '';
        createMessage.error(res?.message || '构建失败');
      }
    } catch (e) {
      buildTip.value = '';
      createMessage.error('构建失败，请查看后台日志');
    } finally {
      building.value = false;
    }
  }

  watch(() => props.knowledgeId, loadSources, { immediate: true });
</script>

<style scoped lang="less">
  .textbook-source {
    padding: 16px;
    text-align: left;
  }

  .source-hint {
    margin-bottom: 16px;
  }

  .source-row {
    margin-bottom: 8px;
  }

  .upload-actions {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
    margin-bottom: 12px;
  }

  .source-list {
    margin-top: 4px;
    max-height: 320px;
    overflow-y: auto;

    .file-name {
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
      max-width: 90%;
    }
  }

  .graph-info {
    margin-bottom: 12px;
    font-size: 13px;
    color: #1d2025;
  }

  .empty {
    padding: 12px 0;
    color: #8f959e;
    font-size: 13px;
  }

  .build-bar {
    display: flex;
    align-items: center;
    gap: 12px;
    margin-top: 8px;

    .build-tip {
      font-size: 13px;
      color: #8f959e;
    }
  }
</style>
