<template>
  <a-modal
    :open="open"
    :title="modalTitle"
    :width="920"
    :mask-closable="false"
    :footer="null"
    destroy-on-close
    @cancel="close"
  >
    <div v-if="loading" class="cem-loading">
      <a-spin />
      <span>正在读取内容…</span>
    </div>

    <div v-else-if="loadError" class="cem-loading cem-error">
      <span>{{ loadError }}</span>
      <a-button size="small" @click="reload">重试</a-button>
    </div>

    <div v-else class="cem">
      <div class="cem-meta">
        <a-tag color="blue">{{ typeLabel }}</a-tag>
        <a-tag v-if="rev" color="purple">v{{ rev }}</a-tag>
        <span v-if="editorLabel" class="cem-editor">
          上次由 {{ editorLabel }} 编辑<span v-if="editedAtLabel"> · {{ editedAtLabel }}</span>
        </span>
        <span class="cem-spacer"></span>
        <a-radio-group v-if="canUseForm" v-model:value="mode" size="small" button-style="solid">
          <a-radio-button value="form">表单</a-radio-button>
          <a-radio-button value="json">JSON</a-radio-button>
        </a-radio-group>
      </div>

      <div class="cem-body">
        <PodcastTranscriptEditor
          v-if="type === 'podcast'"
          :content="content"
          @update:content="content = $event"
        />
        <CardDataEditor
          v-else-if="canUseForm && mode === 'form'"
          :content="content"
          @update:content="content = $event"
        />
        <a-textarea
          v-else
          v-model:value="content"
          class="cem-text"
          :class="{ mono: isJson }"
          :auto-size="{ minRows: 16, maxRows: 26 }"
          placeholder="在这里编辑正文内容"
        />
      </div>

      <div class="cem-foot">
        <span class="cem-hint" :class="{ 'is-error': hintError }">{{ hint }}</span>
        <a-button @click="close">取消</a-button>
        <a-button type="primary" :loading="saving" @click="save(false)">保存并生效</a-button>
      </div>
    </div>
  </a-modal>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { message, Modal } from 'ant-design-vue'
import * as contentApi from '/@/views/super/airag/aitextbook/user-portal/adapters/contentApi'
import { invalidateContentCache } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
import CardDataEditor from '/@/views/super/airag/aitextbook/user-portal/components/CardDataEditor.vue'
import PodcastTranscriptEditor from './PodcastTranscriptEditor.vue'
import { normalizePodcastTranscript } from '/@/views/super/airag/aitextbook/user-portal/shared/podcastTranscript.mjs'

const props = defineProps({
  open: { type: Boolean, default: false },
  bookId: { type: String, default: '' },
  type: { type: String, required: true },
  id: { type: String, default: '' },
  /** 弹框标题，父组件带上课时/单元名，便于确认自己改的是哪一份 */
  title: { type: String, default: '' }
})
const emit = defineEmits(['update:open', 'saved'])

const TYPE_LABELS = {
  kp: '知识点',
  ideology: '课程思政',
  card: '知识卡片',
  unitGraph: '单元图谱',
  podcast: '播客台词'
}
const JSON_TYPES = new Set(['card', 'graph', 'unitGraph'])

const loading = ref(false)
const loadError = ref('')
const saving = ref(false)
const content = ref('')
const rev = ref(null)
const editedBy = ref(null)
/** 'form' | 'json' */
const mode = ref('json')

const typeLabel = computed(() => TYPE_LABELS[props.type] || props.type)
const isJson = computed(() => JSON_TYPES.has(props.type))
/** 只有知识卡片有结构化表单，其它类型只能看原文 */
const canUseForm = computed(() => props.type === 'card')
const modalTitle = computed(() =>
  props.title ? `编辑${typeLabel.value} · ${props.title}` : `编辑${typeLabel.value}`
)

const editorLabel = computed(() => editorText(editedBy.value))
const editedAtLabel = computed(() => formatTime(editedBy.value?.at))

const hintError = ref(false)
const hint = computed(() => {
  if (props.type === 'podcast') return hintError.value ? '请检查每段的角色名和台词正文' : '角色台词 · 保存后立即更新文字，音频和字幕不变'
  if (hintError.value) {
    return isJson.value && mode.value === 'json' ? 'JSON 格式不正确，修好后再保存' : '内容不能为空'
  }
  if (isJson.value && mode.value === 'json') {
    return `JSON · ${content.value.length} 字符 · 保存后老师刷新页面即可看到`
  }
  if (mode.value === 'form') return '表单内容已同步 · 保存后老师刷新页面即可看到'
  return `Markdown · ${content.value.length} 字符 · 保存后老师刷新页面即可看到`
})

function editorText(editor) {
  if (!editor) return ''
  return editor.tag || editor.text || editor.user || ''
}

function formatTime(iso) {
  if (!iso) return ''
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return ''
  const p = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${p(date.getMonth() + 1)}-${p(date.getDate())} ${p(date.getHours())}:${p(date.getMinutes())}`
}

function close() {
  emit('update:open', false)
}

function validate() {
  hintError.value = false
  if (!content.value.trim()) {
    hintError.value = true
    return false
  }
  if (props.type === 'podcast') {
    try { normalizePodcastTranscript(JSON.parse(content.value)) }
    catch (error) { hintError.value = true; message.error(error.message); return false }
  }
  if (isJson.value && mode.value === 'json') {
    try {
      JSON.parse(content.value)
    } catch (error) {
      hintError.value = true
      return false
    }
  }
  return true
}

async function reload() {
  if (!props.bookId || !props.id) {
    loadError.value = '缺少教材或内容 id'
    return
  }
  loading.value = true
  loadError.value = ''
  hintError.value = false
  try {
    const data = await contentApi.fetchContentFile(props.bookId, props.type, props.id)
    if (props.type === 'podcast' && data?.editable === false) throw new Error('播客台词尚未启用数据库存储，请联系管理员迁移')
    content.value = data?.content || ''
    rev.value = data?.rev ?? null
    editedBy.value = data?.editedBy || null
    mode.value = canUseForm.value ? 'form' : 'json'
  } catch (error) {
    loadError.value = `读取失败：${error.message}`
  } finally {
    loading.value = false
  }
}

async function save(force) {
  if (saving.value || !validate()) return
  saving.value = true
  try {
    await contentApi.saveContentFile({
      bookId: props.bookId,
      type: props.type,
      id: props.id,
      content: content.value,
      rev: rev.value,
      force: Boolean(force)
    })
    invalidateContentCache(props.bookId)
    message.success('已保存，老师刷新页面即可看到')
    emit('saved')
    close()
  } catch (error) {
    if (error.code === 'CONTENT_EDIT_CONFLICT') {
      showConflict(error.payload?.current)
      return
    }
    message.error(`保存失败：${error.message}`)
  } finally {
    saving.value = false
  }
}

function showConflict(current) {
  const who = editorText(current?.editedBy) || current?.updatedBy || '其他人'
  const when = formatTime(current?.updatedAt || current?.editedBy?.at)
  Modal.confirm({
    title: '这份内容刚被别人修改过',
    content: `${who}${when ? ` 在 ${when}` : ''}改过这份内容。重新加载会丢弃你现在的修改；也可以选择用你的版本覆盖。`,
    okText: '用我的版本覆盖',
    okType: 'danger',
    cancelText: '重新加载',
    onOk: () => save(true),
    onCancel: () => reload()
  })
}

watch(
  () => props.open,
  (value) => {
    if (value) reload()
  },
  { immediate: true }
)
</script>

<style scoped>
.cem-loading {
  padding: 48px 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: #666;
}
.cem-error {
  flex-direction: column;
  color: #cf1322;
}
.cem-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.cem-editor {
  font-size: 12px;
  color: #888;
}
.cem-spacer {
  flex: 1;
}
.cem-body {
  max-height: 58vh;
  overflow: auto;
  border: 1px solid #e8e8e8;
  border-radius: 8px;
  padding: 10px;
  background: #fafafa;
}
.cem-text {
  font-size: 13px;
  line-height: 1.7;
  background: #fff;
}
.cem-text.mono {
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', Menlo, monospace;
}
.cem-foot {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}
.cem-hint {
  flex: 1;
  font-size: 12px;
  color: #888;
}
.cem-hint.is-error {
  color: #cf1322;
}
</style>
