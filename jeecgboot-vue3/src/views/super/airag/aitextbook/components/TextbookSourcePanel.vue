<!--教材知识库：课时块 JSON 与教材知识图谱分类上传 + 构建-->
<template>
  <div class="textbook-source">
    <a-alert type="info" show-icon class="source-hint">
      <template #message>
        支持上传课时块 JSON（.json，包含 meta + blocks），也兼容直接上传教材 Markdown 文件或文件夹（.md），上传时由后端自动转换为课时块 JSON。 JSON 的
        meta 中 textbookId、unitId、lessonId 必须使用字符串，文件名仅用于展示。 上传课时后选择教材，再上传该教材对应的「知识图谱
        graph.json」，两者都上传后才可构建该教材索引。
      </template>
    </a-alert>

    <div class="textbook-selector">
      <span>当前教材：</span>
      <a-select
        v-model:value="selectedTextbookId"
        class="textbook-select"
        show-search
        option-filter-prop="label"
        placeholder="请先上传课时 JSON 或 Markdown，再选择教材"
        :options="textbookOptions"
        :loading="loading"
        :disabled="busy"
      />
      <span v-if="selectedTextbookId">{{ lessonJsonCount }} 份课时块 JSON</span>
    </div>
    <a-alert
      v-if="unassignedSourceCount"
      type="warning"
      show-icon
      class="source-hint"
      :message="`${unassignedSourceCount} 份旧暂存文件未关联教材，请按新格式重新上传；它们不会用于当前教材构建。`"
    />

    <a-row :gutter="16" class="source-row">
      <!-- 教材课时块 JSON -->
      <a-col :xs="24" :md="12">
        <a-card size="small" title="教材课时（JSON / Markdown）" :loading="loading">
          <template #extra>
            <a-button v-if="textbookSources.length" type="link" size="small" :disabled="busy" @click="clearCategory('textbook')">清空</a-button>
          </template>
          <div class="upload-actions">
            <a-upload accept=".json,.md" multiple :disabled="busy" :show-upload-list="false" :before-upload="onPickTextbook">
              <a-button :disabled="busy" preIcon="ant-design:file-add-outlined">选择文件</a-button>
            </a-upload>
            <a-upload accept=".json,.md" directory :disabled="busy" :show-upload-list="false" :before-upload="onPickTextbook">
              <a-button :disabled="busy" preIcon="ant-design:folder-open-outlined">选择文件夹</a-button>
            </a-upload>
            <a-button
              type="primary"
              :disabled="busy || !knowledgeId || pendingFiles.length === 0"
              :loading="uploadingTextbook"
              @click="uploadTextbooks"
            >
              上传（{{ pendingFiles.length }}）
            </a-button>
            <a-button v-if="pendingFiles.length" type="link" size="small" :disabled="busy" @click="clearPending">取消待上传</a-button>
          </div>
          <div class="lesson-meta">选择文件夹时仅接收 .json 和 .md，其他扩展名文件会自动忽略。</div>

          <a-list size="small" bordered class="source-list" :data-source="textbookSources">
            <template #renderItem="{ item }">
              <a-list-item>
                <div class="lesson-info">
                  <div class="file-name" :title="item.filename">{{ item.filename }}</div>
                  <div class="lesson-meta">单元：{{ item.unitId || '-' }} · 课时：{{ item.lessonId || '-' }}</div>
                  <div class="lesson-meta">{{ item.size }} 字节 · {{ item.createTime }}</div>
                </div>
                <template #actions>
                  <a-button type="link" size="small" :disabled="busy" @click="openPreview(item)">预览 JSON</a-button>
                  <a-button type="link" size="small" danger :disabled="busy" @click="removeSource(item.id)">删除</a-button>
                </template>
              </a-list-item>
            </template>
          </a-list>
          <div v-if="!loading && textbookSources.length === 0" class="empty">
            {{ selectedTextbookId ? '当前教材尚未上传课时' : '上传课时 JSON 或 Markdown 后选择教材，查看对应课时列表' }}
          </div>
        </a-card>
      </a-col>

      <!-- 知识图谱 -->
      <a-col :xs="24" :md="12">
        <a-card size="small" title="知识图谱（graph.json）" :loading="loading">
          <template #extra>
            <a-button v-if="graphSource" type="link" size="small" :disabled="busy" @click="clearCategory('graph')">清空</a-button>
          </template>
          <div class="upload-actions">
            <a-upload accept=".json" :disabled="busy || !selectedTextbookId" :show-upload-list="false" :before-upload="onPickGraph">
              <a-button type="primary" :disabled="busy || !selectedTextbookId" :loading="uploadingGraph" preIcon="ant-design:apartment-outlined">
                选择 graph.json
              </a-button>
            </a-upload>
          </div>
          <div v-if="graphSource" class="graph-info"> 已上传：{{ graphSource.filename }}（{{ graphSource.size }} 字节） </div>
          <div v-else class="empty">{{ selectedTextbookId ? '当前教材尚未上传知识图谱' : '请先选择教材，再上传对应 graph.json' }}</div>
        </a-card>
      </a-col>
    </a-row>

    <div class="build-bar">
      <a-button type="primary" :loading="building" :disabled="!canBuild" @click="build">构建教材索引</a-button>
      <span class="build-tip">{{ buildTip }}</span>
    </div>

    <a-modal :open="previewOpen" title="课时块 JSON 预览" :width="960" :footer="null" @cancel="closePreview">
      <div v-if="previewDetail" class="preview-meta">
        <div>文件：{{ previewDetail.filename }}</div>
        <div>textbookId：{{ previewDetail.textbookId || '-' }}</div>
        <div>unitId：{{ previewDetail.unitId || '-' }}</div>
        <div>lessonId：{{ previewDetail.lessonId || '-' }}</div>
        <div>块总数：{{ previewBlockCount ?? '-' }}</div>
      </div>
      <a-spin v-if="previewLoading" tip="正在加载 JSON 预览…" class="preview-loading" />
      <a-alert v-else-if="previewError" type="error" show-icon :message="previewError" />
      <a-tabs v-else-if="previewJson" v-model:active-key="previewTab">
        <a-tab-pane key="blocks" tab="切分块预览">
          <a-alert v-if="previewBlockWarning" type="warning" show-icon :message="previewBlockWarning" />
          <div v-else-if="previewBlocks.length === 0" class="empty">该课时暂无切分块</div>
          <div v-else class="block-preview-list">
            <article
              v-for="(block, index) in previewBlocks"
              :key="`${block.id}-${index}`"
              class="block-preview-item"
              :class="/^h[1-6]$/.test(block.type) ? `block-heading-${block.type}` : ''"
            >
              <div class="block-meta">
                <strong>#{{ block.ordinal }}</strong>
                <a-tag :color="/^h[1-6]$/.test(block.type) ? 'blue' : 'default'">{{ block.type }}</a-tag>
                <span class="block-id">id：{{ block.id }}</span>
                <span v-if="block.ref" class="block-ref">ref：{{ block.ref }}</span>
              </div>
              <div class="block-text">{{ block.text }}</div>
            </article>
          </div>
        </a-tab-pane>
        <a-tab-pane key="raw" tab="原始 JSON">
          <div class="json-actions">
            <a-button size="small" @click="copyJson">复制 JSON</a-button>
          </div>
          <pre class="raw-json">{{ previewJson }}</pre>
        </a-tab-pane>
      </a-tabs>
    </a-modal>
  </div>
</template>

<script setup lang="ts">
  import { computed, onBeforeUnmount, ref, watch } from 'vue';
  import { Modal } from 'ant-design-vue';
  import { useMessage } from '/@/hooks/web/useMessage';
  import {
    textbookSourceList,
    textbookSourceDetail,
    textbookSourceUpload,
    textbookGraphUpload,
    textbookSourceDelete,
    textbookSourceClear,
    textbookSourceBuild,
  } from '../AiTextbook.api';
  import type { TextbookSourceCategory, TextbookSourceDetail, TextbookSourceItem } from '../AiTextbook.api';

  interface PreviewBlock {
    ordinal: number;
    type: string;
    id: string;
    ref?: string;
    text: string;
  }

  const props = defineProps<{ knowledgeId: string }>();

  const { createMessage } = useMessage();

  // 页面加载与刷新状态
  const loading = ref(false);
  // 上传与构建加载状态
  const uploadingTextbook = ref(false);
  const uploadingGraph = ref(false);
  const building = ref(false);
  const mutating = ref(false);
  // 待上传的教材文件（选择后先攒着，点“上传”再批量提交）
  const pendingFiles = ref<File[]>([]);
  // 已暂存的教材文件与知识图谱
  const sources = ref<TextbookSourceItem[]>([]);
  const selectedTextbookId = ref<string>();
  const textbookOptions = computed(() => {
    const ids = [...new Set(sources.value.map((item) => item.textbookId).filter((id): id is string => !!id))];
    return ids.map((id) => ({ label: `教材 ${id}`, value: id }));
  });
  const textbookSources = computed(() =>
    sources.value.filter((item) => item.category === 'textbook' && !!selectedTextbookId.value && item.textbookId === selectedTextbookId.value)
  );
  const lessonJsonCount = computed(
    () =>
      textbookSources.value.filter(
        (item) => item.contentFormat === 'blocks' || (!item.contentFormat && item.filename.toLowerCase().endsWith('.json'))
      ).length
  );
  const graphSource = computed(
    () =>
      sources.value.find((item) => item.category === 'graph' && !!selectedTextbookId.value && item.textbookId === selectedTextbookId.value) || null
  );
  const unassignedSourceCount = computed(() => sources.value.filter((item) => !item.textbookId).length);
  const busy = computed(() => loading.value || uploadingTextbook.value || uploadingGraph.value || building.value || mutating.value);
  const canBuild = computed(
    () => !!props.knowledgeId && !!selectedTextbookId.value && lessonJsonCount.value > 0 && !!graphSource.value && !busy.value
  );
  // 构建结果提示
  const buildTip = ref('');
  let sourceRequest = 0;
  const previewOpen = ref(false);
  const previewLoading = ref(false);
  const previewTab = ref('blocks');
  const previewDetail = ref<TextbookSourceDetail | null>(null);
  const previewBlocks = ref<PreviewBlock[]>([]);
  const previewBlockCount = ref<number | null>(null);
  const previewJson = ref('');
  const previewError = ref('');
  const previewBlockWarning = ref('');
  let previewRequest = 0;

  function closePreview() {
    previewRequest++;
    previewOpen.value = false;
    previewLoading.value = false;
    previewDetail.value = null;
    previewBlocks.value = [];
    previewBlockCount.value = null;
    previewJson.value = '';
    previewError.value = '';
    previewBlockWarning.value = '';
  }

  async function openPreview(item: TextbookSourceItem) {
    const knowledgeId = props.knowledgeId;
    if (busy.value || !knowledgeId) return;
    closePreview();
    const request = ++previewRequest;
    previewOpen.value = true;
    previewLoading.value = true;
    previewTab.value = 'blocks';
    previewDetail.value = { ...item, content: '' };
    try {
      const response = await textbookSourceDetail({ knowledgeId, id: item.id });
      if (request !== previewRequest || knowledgeId !== props.knowledgeId) return;
      if (!response?.success || !response.result) throw new Error(response?.message || '加载 JSON 预览失败，请稍后重试');
      const detail = response.result;
      previewDetail.value = detail;
      if (detail.contentFormat === 'markdown') {
        previewError.value = '该文件是尚未转换的遗留 Markdown，请重新上传 .md 文件，由后端自动转换为课时块 JSON 后预览。';
        return;
      }
      let parsed;
      try {
        parsed = JSON.parse(detail.content);
      } catch {
        previewError.value = '文件内容不是有效 JSON，可能是尚未转换的遗留 Markdown。请重新上传 .md 或课时块 .json 文件。';
        return;
      }
      previewJson.value = JSON.stringify(parsed, null, 2);
      if (!Array.isArray(parsed?.blocks)) {
        previewBlockWarning.value = '该 JSON 未包含 blocks 数组，可切换到「原始 JSON」查看完整内容。';
        return;
      }
      previewBlockCount.value = parsed.blocks.length;
      const validBlocks = parsed.blocks.every(
        (block: PreviewBlock | null) =>
          block &&
          typeof block.ordinal === 'number' &&
          Number.isFinite(block.ordinal) &&
          typeof block.type === 'string' &&
          typeof block.id === 'string' &&
          typeof block.text === 'string'
      );
      if (!validBlocks) {
        previewBlockWarning.value = 'blocks 中存在格式不完整的块，可切换到「原始 JSON」核对内容。';
        return;
      }
      previewBlocks.value = [...parsed.blocks].sort((first, second) => first.ordinal - second.ordinal);
    } catch (error) {
      if (request !== previewRequest || knowledgeId !== props.knowledgeId) return;
      previewError.value = error instanceof Error ? error.message : '加载 JSON 预览失败，请稍后重试';
    } finally {
      if (request === previewRequest) previewLoading.value = false;
    }
  }

  async function copyJson() {
    if (!previewJson.value) return;
    try {
      await navigator.clipboard.writeText(previewJson.value);
      createMessage.success('JSON 已复制');
    } catch {
      createMessage.warning('复制失败，请手动选择原始 JSON 复制');
    }
  }

  /** 加载当前知识库已暂存的教材与图谱清单。 */
  async function loadSources() {
    const knowledgeId = props.knowledgeId;
    const request = ++sourceRequest;
    if (!knowledgeId) {
      sources.value = [];
      selectedTextbookId.value = undefined;
      loading.value = false;
      return;
    }
    loading.value = true;
    try {
      const res = await textbookSourceList({ knowledgeId });
      if (request !== sourceRequest || knowledgeId !== props.knowledgeId) return;
      if (!res?.success) throw new Error(res?.message || '加载教材来源失败');
      sources.value = Array.isArray(res.result) ? res.result : [];
      if (!textbookOptions.value.some((item) => item.value === selectedTextbookId.value)) {
        selectedTextbookId.value = textbookOptions.value.length === 1 ? textbookOptions.value[0].value : undefined;
      }
    } catch (error) {
      if (request !== sourceRequest || knowledgeId !== props.knowledgeId) return;
      sources.value = [];
      selectedTextbookId.value = undefined;
      createMessage.error(error instanceof Error ? error.message : '加载教材来源失败');
    } finally {
      if (request === sourceRequest) loading.value = false;
    }
  }

  /** 选择教材文件：只收集，不立即上传（返回 false 阻止 a-upload 自动请求）。 */
  function onPickTextbook(file: File) {
    if (busy.value) return false;
    if (!/\.(json|md)$/i.test(file.name)) {
      createMessage.warning('已忽略不支持的文件，仅支持 .json 和 .md：' + file.name);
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
    if (busy.value || !props.knowledgeId || pendingFiles.value.length === 0) return;
    const knowledgeId = props.knowledgeId;
    const files = [...pendingFiles.value];
    uploadingTextbook.value = true;
    const failed: File[] = [];
    let succeeded = 0;
    for (const file of files) {
      try {
        const res: any = await textbookSourceUpload(file, knowledgeId);
        if (res?.success === false) failed.push(file);
        else succeeded++;
      } catch (e) {
        failed.push(file);
      }
    }
    uploadingTextbook.value = false;
    if (knowledgeId !== props.knowledgeId) return;
    pendingFiles.value = failed;
    await loadSources();
    if (failed.length > 0) {
      createMessage.warning(`成功 ${succeeded} 个，失败 ${failed.length} 个（已保留待重试）：${failed.map((file) => file.name).join('、')}`);
    } else {
      createMessage.success(`已上传 ${succeeded} 份课时文件，Markdown 已自动转换为课时块 JSON`);
    }
  }

  /** 选择知识图谱并立即上传到当前教材。 */
  async function onPickGraph(file: File) {
    if (busy.value) return false;
    const knowledgeId = props.knowledgeId;
    const textbookId = selectedTextbookId.value;
    if (!knowledgeId || !textbookId) {
      createMessage.warning('请先选择教材，再上传对应知识图谱');
      return false;
    }
    if (!file.name.toLowerCase().endsWith('.json')) {
      createMessage.warning('知识图谱必须是 .json 文件');
      return false;
    }
    uploadingGraph.value = true;
    try {
      const res: any = await textbookGraphUpload(file, knowledgeId, textbookId);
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
  async function removeSource(id: string) {
    if (busy.value || !props.knowledgeId) return;
    mutating.value = true;
    try {
      const res: any = await textbookSourceDelete({ knowledgeId: props.knowledgeId, ids: id });
      if (res?.success) {
        createMessage.success('删除成功');
        await loadSources();
      } else {
        createMessage.error(res?.message || '删除失败');
      }
    } catch (error) {
      createMessage.error('删除失败');
    } finally {
      mutating.value = false;
    }
  }

  /** 清空当前教材某一分类的暂存文件。 */
  function clearCategory(category: TextbookSourceCategory) {
    const knowledgeId = props.knowledgeId;
    const textbookId = selectedTextbookId.value;
    if (busy.value || !knowledgeId || !textbookId) return;
    Modal.confirm({
      title: '提示',
      content: `确认清空教材 ${textbookId} 的${category === 'textbook' ? '课时 JSON' : '知识图谱'}吗？其他教材不受影响。`,
      okText: '确认',
      cancelText: '取消',
      onOk: async () => {
        if (busy.value) return;
        mutating.value = true;
        try {
          const res: any = await textbookSourceClear({ knowledgeId, category, textbookId });
          if (res?.success) {
            createMessage.success('已清空');
            await loadSources();
          } else {
            createMessage.error(res?.message || '清空失败');
          }
        } catch (error) {
          createMessage.error('清空失败');
        } finally {
          mutating.value = false;
        }
      },
    });
  }

  /** 合并当前「教材 + 图谱」构建教材索引（含远端向量化，可能耗时）。 */
  async function build() {
    if (!canBuild.value) return;
    const knowledgeId = props.knowledgeId;
    const textbookId = selectedTextbookId.value;
    building.value = true;
    buildTip.value = '正在构建，包含向量化，请稍候…';
    try {
      const res: any = await textbookSourceBuild({ knowledgeId, textbookId });
      if (knowledgeId !== props.knowledgeId || textbookId !== selectedTextbookId.value) return;
      if (res?.success) {
        const result = res.result || {};
        buildTip.value = result.status === 'SKIPPED_UNCHANGED' ? '内容未变化，已跳过重建' : `构建完成（${result.status || 'COMPLETE'}）`;
        createMessage.success('教材索引构建完成');
      } else {
        buildTip.value = '';
        createMessage.error(res?.message || '构建失败');
      }
    } catch (e) {
      if (knowledgeId === props.knowledgeId && textbookId === selectedTextbookId.value) {
        buildTip.value = '';
        createMessage.error('构建失败，请查看后台日志');
      }
    } finally {
      building.value = false;
    }
  }

  onBeforeUnmount(closePreview);
  watch(selectedTextbookId, () => {
    buildTip.value = '';
    closePreview();
  });
  watch(
    () => props.knowledgeId,
    () => {
      sources.value = [];
      selectedTextbookId.value = undefined;
      pendingFiles.value = [];
      buildTip.value = '';
      closePreview();
      loadSources();
    },
    { immediate: true }
  );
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

  .preview-meta {
    display: grid;
    gap: 4px;
    margin-bottom: 16px;
    overflow-wrap: anywhere;
  }

  .preview-loading {
    display: block;
    padding: 32px;
    text-align: center;
  }

  .block-preview-list,
  .raw-json {
    max-height: 55vh;
    overflow: auto;
  }

  .block-preview-item {
    padding: 12px;
    margin-bottom: 12px;
    border: 1px solid #e5e7eb;
    border-radius: 4px;
  }

  .block-meta {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
    margin-bottom: 8px;
    font-size: 12px;
    overflow-wrap: anywhere;
  }

  .block-id,
  .block-ref,
  .raw-json {
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  }

  .block-text {
    white-space: pre-wrap;
    overflow-wrap: anywhere;
    line-height: 1.7;
  }

  .block-heading-h1,
  .block-heading-h2,
  .block-heading-h3,
  .block-heading-h4,
  .block-heading-h5,
  .block-heading-h6 {
    background: #f0f5ff;

    .block-text {
      font-weight: 600;
    }
  }

  .block-heading-h1 .block-text {
    font-size: 24px;
  }

  .block-heading-h2 .block-text {
    font-size: 22px;
  }

  .block-heading-h3 .block-text {
    font-size: 20px;
  }

  .block-heading-h4 .block-text {
    font-size: 18px;
  }

  .block-heading-h5 .block-text {
    font-size: 16px;
  }

  .block-heading-h6 .block-text {
    font-size: 14px;
  }

  .json-actions {
    margin-bottom: 8px;
    text-align: right;
  }

  .raw-json {
    padding: 12px;
    background: #f5f5f5;
    white-space: pre;
    font-size: 12px;
    line-height: 1.6;
  }

  .textbook-selector {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
    margin-bottom: 16px;
  }

  .textbook-select {
    width: 360px;
    max-width: 100%;
  }

  .lesson-info {
    min-width: 0;
  }

  .lesson-meta {
    font-size: 12px;
    color: #8f959e;
    overflow-wrap: anywhere;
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
