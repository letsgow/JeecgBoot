<template>
  <a-modal
    :open="open"
    title="编辑历史"
    :width="780"
    :footer="null"
    destroy-on-close
    @cancel="close"
  >
    <div class="chm-head">
      <span class="chm-title">{{ subtitle }}</span>
      <span class="chm-current">
        当前
        <a-tag v-if="currentRev" color="purple">v{{ currentRev }}</a-tag>
        <template v-else>内置版本</template>
        <template v-if="currentEditor"> · 最后由 {{ currentEditor }} 编辑</template>
        <template v-if="currentAt"> · {{ currentAt }}</template>
      </span>
    </div>

    <a-spin v-if="loading" />
    <a-table
      v-else
      :columns="columns"
      :data-source="rows"
      :pagination="false"
      size="small"
      row-key="key"
      :locale="{ emptyText: '还没有历史版本。这份内容从上一次生成后没有被改过。' }"
    >
      <template #bodyCell="{ column, record }">
        <template v-if="column.key === 'version'">
          <a-tag :color="record.rev ? 'purple' : 'default'">{{ record.label }}</a-tag>
        </template>
        <template v-else-if="column.key === 'editor'">
          {{ record.editor || '—' }}
        </template>
        <template v-else-if="column.key === 'action'">
          <a-button size="small" @click="preview(record)">查看</a-button>
          <a-popconfirm
            title="回滚到这个版本？会以它为基础生成一个新版本。"
            ok-text="回滚"
            cancel-text="取消"
            @confirm="rollback(record)"
          >
            <a-button size="small" type="link" :loading="rollingKey === record.key">回滚</a-button>
          </a-popconfirm>
        </template>
      </template>
    </a-table>

    <a-modal
      :open="previewOpen"
      :title="previewTitle"
      :width="820"
      :footer="null"
      @cancel="previewOpen = false"
    >
      <pre class="chm-preview">{{ previewText }}</pre>
    </a-modal>
  </a-modal>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { message } from 'ant-design-vue'
import * as contentApi from '/@/views/super/airag/aitextbook/user-portal/adapters/contentApi'
import { invalidateContentCache } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
import { formatPodcastTranscript } from '/@/views/super/airag/aitextbook/user-portal/shared/podcastTranscript.mjs'

const props = defineProps({
  open: { type: Boolean, default: false },
  bookId: { type: String, default: '' },
  type: { type: String, required: true },
  id: { type: String, default: '' },
  /** 弹框副标题，父组件带上课时/单元名 */
  title: { type: String, default: '' }
})
const emit = defineEmits(['update:open', 'restored'])

const TYPE_LABELS = {
  kp: '知识点',
  ideology: '课程思政',
  card: '知识卡片',
  unitGraph: '单元图谱',
  podcast: '播客台词'
}

const loading = ref(false)
const versions = ref([])
const currentRev = ref(null)
const currentEditor = ref('')
const currentAt = ref('')
const rollingKey = ref('')
const previewOpen = ref(false)
const previewTitle = ref('')
const previewText = ref('')

const subtitle = computed(() =>
  props.title
    ? `${TYPE_LABELS[props.type] || props.type} · ${props.title}`
    : TYPE_LABELS[props.type] || props.type
)

const columns = [
  { title: '版本', key: 'version', width: 110, dataIndex: 'label' },
  { title: '时间', key: 'time', width: 160, dataIndex: 'time' },
  { title: '编辑人', key: 'editor', width: 150 },
  { title: '大小', key: 'size', width: 90, dataIndex: 'size' }
]

/** 回滚本身也是一次新编辑，所以按钮在每一行都可用 */
columns.push({ title: '操作', key: 'action', width: 130 })

const rows = computed(() =>
  versions.value.map((version) => ({
    key: String(version.file || version.rev),
    file: version.file,
    rev: version.rev,
    label: version.rev ? `v${version.rev}` : version.stamp || version.file,
    time: formatTime(version.updatedAt),
    editor: editorText(version.editedBy),
    size: formatSize(version.size),
    editorInfo: version.editedBy || null
  }))
)

function editorText(editor) {
  if (!editor) return ''
  return editor.tag || editor.text || editor.user || ''
}

function formatTime(iso) {
  if (!iso) return '—'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  const p = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${p(date.getMonth() + 1)}-${p(date.getDate())} ${p(date.getHours())}:${p(date.getMinutes())}`
}

function formatSize(size) {
  const n = Number(size || 0)
  if (!n) return '—'
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / 1024 / 1024).toFixed(2)} MB`
}

function close() {
  emit('update:open', false)
}

async function load() {
  if (!props.bookId || !props.id) return
  loading.value = true
  versions.value = []
  try {
    // 当前版本信息（谁最后改的）只能从正文接口拿
    const [fileData, versionData] = await Promise.all([
      contentApi.fetchContentFile(props.bookId, props.type, props.id).catch(() => null),
      contentApi.fetchContentVersions(props.bookId, props.type, props.id)
    ])
    currentRev.value = fileData?.rev ?? null
    currentEditor.value = editorText(fileData?.editedBy)
    currentAt.value = formatTime(fileData?.editedBy?.at)
    versions.value = Array.isArray(versionData?.versions) ? versionData.versions : []
  } catch (error) {
    message.error(`加载编辑历史失败：${error.message}`)
  } finally {
    loading.value = false
  }
}

async function preview(record) {
  try {
    const data = await contentApi.fetchContentVersion(
      props.bookId,
      props.type,
      props.id,
      record.file
    )
    previewTitle.value = `查看 ${record.label}`
    previewText.value = props.type === 'podcast'
      ? formatPodcastTranscript(JSON.parse(data?.content || '{}'))
      : data?.content || ''
    previewOpen.value = true
  } catch (error) {
    message.error(`读取版本失败：${error.message}`)
  }
}

async function rollback(record) {
  rollingKey.value = record.key
  try {
    await contentApi.rollbackContent({
      bookId: props.bookId,
      type: props.type,
      id: props.id,
      file: record.file
    })
    invalidateContentCache(props.bookId)
    message.success(`已回滚到 ${record.label}，老师刷新页面即可看到`)
    emit('restored')
    await load()
  } catch (error) {
    message.error(`回滚失败：${error.message}`)
  } finally {
    rollingKey.value = ''
  }
}

watch(
  () => props.open,
  (value) => {
    if (value) load()
  },
  { immediate: true }
)
</script>

<style scoped>
.chm-head {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-bottom: 12px;
}
.chm-title {
  font-weight: 600;
  color: #333;
}
.chm-current {
  font-size: 12px;
  color: #888;
}
.chm-preview {
  max-height: 60vh;
  overflow: auto;
  margin: 0;
  padding: 12px;
  background: #fafafa;
  border: 1px solid #eee;
  border-radius: 6px;
  font-size: 12px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
