<template>
  <a-modal
    :open="open"
    :title="`历史版本 — ${docId}`"
    width="940px"
    :footer="null"
    @cancel="$emit('update:open', false)"
  >
    <a-spin :spinning="loading">
      <a-empty v-if="!versions.length" description="暂无历史版本（保存覆盖后会自动归档旧版）" />
      <div v-else class="tvm-layout">
        <div class="tvm-list">
          <div
            v-for="v in versions"
            :key="v.rev"
            class="tvm-item"
            :class="{ 'is-active': selectedRev === v.rev }"
            @click="selectVersion(v.rev)"
          >
            <div class="tvm-item-top">
              <span class="tvm-rev">v{{ v.rev }}</span>
              <a-popconfirm title="确认回滚到该版本？（当前版本会自动归档）" @confirm="handleRollback(v.rev)">
                <a-button size="small" type="link" @click.stop>回滚</a-button>
              </a-popconfirm>
            </div>
            <div class="tvm-item-meta">
              {{ v.actorName || v.actorId || '未知' }} · {{ formatTime(v.createdAt) }}
            </div>
          </div>
        </div>

        <div class="tvm-viewer">
          <div class="tvm-viewer-bar">
            <a-segmented
              v-model:value="viewMode"
              size="small"
              :options="[
                { label: '与当前版本对比 (Diff)', value: 'diff' },
                { label: '该版本全文', value: 'raw' },
              ]"
            />
            <span v-if="viewMode === 'diff' && diffStats" class="tvm-diff-stats">
              <span class="tvm-stat-add">+{{ diffStats.added }}</span>
              <span class="tvm-stat-del">-{{ diffStats.removed }}</span>
            </span>
          </div>

          <div v-if="previewLoading" class="tvm-placeholder">加载版本内容...</div>
          <template v-else-if="previewContent !== null">
            <div v-if="viewMode === 'diff'" class="tvm-diff-box">
              <div v-if="!diffLines.length" class="tvm-placeholder">该版本与当前版本内容完全一致</div>
              <div
                v-for="(line, idx) in diffLines"
                :key="idx"
                class="tvm-diff-line"
                :class="`is-${line.type}`"
              >
                <span class="tvm-diff-sign">{{ line.type === 'add' ? '+' : line.type === 'del' ? '-' : ' ' }}</span>
                <span class="tvm-diff-text">{{ line.text }}</span>
              </div>
            </div>
            <pre v-else class="tvm-raw-box">{{ previewContent }}</pre>
          </template>
          <div v-else class="tvm-placeholder">点击左侧版本预览正文</div>
        </div>
      </div>
    </a-spin>
  </a-modal>
</template>

<script lang="ts" setup>
  import { computed, ref, watch } from 'vue';
  import { message } from 'ant-design-vue';
  import {
    fetchTextbookFile,
    fetchTextbookFileVersion,
    fetchTextbookFileVersions,
    rollbackTextbookFile,
    type ContentVersionItem,
    type TextbookContentType,
  } from '../../TextbookPortal.api';

  const props = defineProps<{
    open: boolean;
    bookId: string;
    type: TextbookContentType;
    docId: string;
  }>();

  const emit = defineEmits<{
    (e: 'update:open', v: boolean): void;
    (e: 'rolled-back'): void;
  }>();

  const loading = ref(false);
  const previewLoading = ref(false);
  const viewMode = ref<'diff' | 'raw'>('diff');
  const versions = ref<ContentVersionItem[]>([]);
  const selectedRev = ref<number | null>(null);
  const previewContent = ref<string | null>(null);
  const currentContent = ref<string>('');

  interface DiffLine {
    type: 'same' | 'add' | 'del';
    text: string;
  }

  /** 轻量按行 LCS Diff（历史旧版 -> 当前生效版） */
  function computeLineDiff(oldText: string, newText: string): DiffLine[] {
    const a = oldText.split('\n');
    const b = newText.split('\n');
    if (a.length * b.length > 250000) {
      // 超长文本回退简化对比，避免浏览器卡顿
      const out: DiffLine[] = [];
      const max = Math.max(a.length, b.length);
      for (let i = 0; i < max; i++) {
        if (a[i] === b[i]) out.push({ type: 'same', text: a[i] ?? '' });
        else {
          if (i < a.length) out.push({ type: 'del', text: a[i] });
          if (i < b.length) out.push({ type: 'add', text: b[i] });
        }
      }
      return out;
    }
    const m = a.length;
    const n = b.length;
    const dp: number[][] = Array.from({ length: m + 1 }, () => new Array(n + 1).fill(0));
    for (let i = m - 1; i >= 0; i--) {
      for (let j = n - 1; j >= 0; j--) {
        dp[i][j] = a[i] === b[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1]);
      }
    }
    const result: DiffLine[] = [];
    let i = 0;
    let j = 0;
    while (i < m && j < n) {
      if (a[i] === b[j]) {
        result.push({ type: 'same', text: a[i] });
        i++;
        j++;
      } else if (dp[i + 1][j] >= dp[i][j + 1]) {
        result.push({ type: 'del', text: a[i++] });
      } else {
        result.push({ type: 'add', text: b[j++] });
      }
    }
    while (i < m) result.push({ type: 'del', text: a[i++] });
    while (j < n) result.push({ type: 'add', text: b[j++] });
    return result;
  }

  const diffLines = computed<DiffLine[]>(() => {
    if (previewContent.value === null) return [];
    if (previewContent.value === currentContent.value) return [];
    return computeLineDiff(previewContent.value, currentContent.value);
  });

  const diffStats = computed(() => {
    if (previewContent.value === null) return null;
    let added = 0;
    let removed = 0;
    for (const l of diffLines.value) {
      if (l.type === 'add') added++;
      else if (l.type === 'del') removed++;
    }
    return { added, removed };
  });

  async function loadVersions() {
    if (!props.open || !props.bookId || !props.docId) return;
    loading.value = true;
    selectedRev.value = null;
    previewContent.value = null;
    try {
      const [vers, cur] = await Promise.all([
        fetchTextbookFileVersions(props.bookId, props.type, props.docId),
        fetchTextbookFile(props.bookId, props.type, props.docId).catch(() => null),
      ]);
      versions.value = vers || [];
      currentContent.value = cur?.content ?? '';
      if (versions.value.length) {
        await selectVersion(versions.value[0].rev);
      }
    } catch (e: any) {
      message.error(e?.message || '加载历史版本失败');
    } finally {
      loading.value = false;
    }
  }

  async function selectVersion(rev: number) {
    selectedRev.value = rev;
    previewLoading.value = true;
    try {
      const res = await fetchTextbookFileVersion(props.bookId, props.type, props.docId, rev);
      previewContent.value = res?.content ?? '';
    } catch (e: any) {
      message.error(e?.message || '读取版本失败');
    } finally {
      previewLoading.value = false;
    }
  }

  async function handleRollback(rev: number) {
    try {
      await rollbackTextbookFile({ bookId: props.bookId, type: props.type, id: props.docId, rev });
      message.success(`已回滚到 v${rev}`);
      emit('rolled-back');
      emit('update:open', false);
    } catch (e: any) {
      message.error(e?.message || '回滚失败');
    }
  }

  function formatTime(iso?: string) {
    return iso ? new Date(iso).toLocaleString('zh-CN') : '';
  }

  watch(
    () => [props.open, props.bookId, props.type, props.docId],
    () => {
      if (props.open) loadVersions();
    }
  );
</script>

<style scoped>
  .tvm-layout {
    display: grid;
    grid-template-columns: 240px minmax(0, 1fr);
    gap: 16px;
  }

  .tvm-list {
    border-right: 1px solid #e2e8f0;
    padding-right: 12px;
    max-height: 500px;
    overflow-y: auto;
    display: flex;
    flex-direction: column;
    gap: 8px;
  }

  .tvm-item {
    padding: 8px 10px;
    border-radius: 8px;
    border: 1px solid #e2e8f0;
    background: #fff;
    cursor: pointer;
    transition: all 0.15s;
  }

  .tvm-item:hover {
    border-color: #93c5fd;
  }

  .tvm-item.is-active {
    background: #eff6ff;
    border-color: #2563eb;
  }

  .tvm-item-top {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }

  .tvm-rev {
    font-weight: 600;
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    color: #0f172a;
  }

  .tvm-item-meta {
    font-size: 11px;
    color: #64748b;
    margin-top: 2px;
  }

  .tvm-viewer {
    min-width: 0;
    display: flex;
    flex-direction: column;
    gap: 10px;
  }

  .tvm-viewer-bar {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }

  .tvm-diff-stats {
    display: inline-flex;
    gap: 8px;
    font-size: 12px;
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    font-weight: 600;
  }

  .tvm-stat-add {
    color: #059669;
  }

  .tvm-stat-del {
    color: #dc2626;
  }

  .tvm-diff-box,
  .tvm-raw-box {
    max-height: 460px;
    overflow: auto;
    border: 1px solid #e2e8f0;
    border-radius: 8px;
    background: #f8fafc;
    font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
    font-size: 12px;
    line-height: 1.55;
  }

  .tvm-raw-box {
    padding: 12px;
    margin: 0;
    white-space: pre-wrap;
    word-break: break-word;
  }

  .tvm-diff-line {
    display: flex;
    padding: 0 10px;
    white-space: pre-wrap;
    word-break: break-word;
  }

  .tvm-diff-line.is-add {
    background: #ecfdf5;
    color: #065f46;
  }

  .tvm-diff-line.is-del {
    background: #fef2f2;
    color: #991b1b;
  }

  .tvm-diff-sign {
    width: 16px;
    flex-shrink: 0;
    user-select: none;
    font-weight: 700;
  }

  .tvm-diff-text {
    flex: 1;
    min-width: 0;
  }

  .tvm-placeholder {
    padding: 48px 0;
    text-align: center;
    color: #94a3b8;
    font-size: 13px;
  }
</style>
