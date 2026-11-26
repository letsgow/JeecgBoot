<template>
  <div class="graph-editor-page">
    <header v-show="!focusMode" class="editor-toolbar">
      <a-button class="back-button" size="small" title="返回上一页" @click="goBack">← 返回</a-button>
      <h1 class="editor-title">图谱编辑</h1>
      <div class="toolbar-group book-group">
        <label class="toolbar-label">书籍</label>
        <a-select
          v-model:value="activeBookId"
          class="book-select"
          aria-label="选择书籍"
          size="small"
          show-search
          option-filter-prop="label"
          :options="bookOptions"
          placeholder="选择书籍"
          @change="handleBookChange"
        />
      </div>

      <div class="toolbar-group version-group">
        <label class="toolbar-label">版本</label>
        <a-select
          v-model:value="activeVersion"
          data-testid="version-select"
          class="version-select"
          aria-label="选择版本"
          size="small"
          :options="versionOptions"
          placeholder="选择要打开的版本"
          @change="handleVersionChange"
        />
      </div>

      <div class="toolbar-group toolbar-buttons">
        <span class="workspace-hint" :title="workspaceText">{{ dbMode ? '多人协同' : '个人副本' }}</span>
        <span v-if="lockedByOther" class="lock-hint" :title="`${graphLock.name || '另一位老师'} 正在编辑`">只读</span>
        <a-dropdown :trigger="['click']" placement="bottomRight">
          <a-button size="small" :loading="loading || importing || restoring" aria-label="更多图谱操作">更多 ▾</a-button>
          <template #overlay>
            <a-menu @click="handleMoreAction">
              <a-menu-item key="reload">刷新书籍 / 版本列表</a-menu-item>
              <a-menu-divider />
              <a-menu-item key="import" :disabled="!activeBookId || lockedByOther || dbMode || importing">导入 graph.json</a-menu-item>
              <a-menu-item key="download" :disabled="!activeVersion || !hasAnyGraph">下载当前版本</a-menu-item>
              <a-menu-item v-if="authStore.isAdmin" key="publish" :disabled="!hasAnyGraph || (!dbMode && activeVersion === 'current')">发布为 graph.json</a-menu-item>
              <a-menu-divider />
              <a-menu-item v-if="authStore.isAdmin && dbMode" key="restore" danger :disabled="restoring">恢复初始图谱</a-menu-item>
              <a-menu-item key="delete" danger :disabled="!activeVersion || activeVersion === 'current'">删除该版本</a-menu-item>
            </a-menu>
          </template>
        </a-dropdown>
      </div>

      <input ref="fileInput" type="file" accept=".json,application/json" class="hidden-file" @change="handleFileChange" />
    </header>

    <a-alert
      v-if="errorMessage"
      class="editor-alert"
      type="error"
      show-icon
      :message="errorMessage"
      description="请确认已登录、网络正常，且服务器已部署图谱服务（/graph-editor-api）。若刚更新过版本，请联系管理员检查服务日志。"
    />

    <div class="editor-body">
      <div v-if="!activeBookId" class="editor-empty">请先在上方选择书籍。</div>
      <div v-else-if="!ready" class="editor-empty">正在加载版本列表…</div>
      <div v-else-if="!hasAnyGraph" class="editor-empty">
        该书还没有 graph.json。<br />
        点击上方「导入 graph.json」，文件会经过校验与课程编码重算后存成第一个版本，随后即可编辑。
      </div>
      <iframe
        v-else
        ref="editorFrame"
        :key="frameKey"
        class="editor-frame"
        title="图谱数据编辑器"
        :src="frameSrc"
        @load="frameLoaded = true"
      ></iframe>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book'

const API = '/graph-editor-api'
const EDITOR_PAGE = '/graph-editor/editor.html'
const PAGE_ORIGIN = window.location.origin

const route = useRoute()
const router = useRouter()
const focusMode = ref(false)
const authStore = useAuthStore()
const bookStore = useBookStore()
const books = ref([])
const current = ref(null)
const versions = ref([])
const activeBookId = ref(null)
const activeVersion = ref('current')
const frameKey = ref(0)
const loading = ref(false)
const importing = ref(false)
const restoring = ref(false)
const dirty = ref(false)
const ready = ref(false)
const frameLoaded = ref(false)
const errorMessage = ref('')
// 编辑锁：共号账号下同一时刻只有一位老师能修改图谱，其他人只读
const graphLock = ref(null)
const lockedByOther = computed(() => Boolean(graphLock.value) && graphLock.value.mine !== true)
const fileInput = ref(null)
const editorFrame = ref(null)

const bookOptions = computed(() =>
  books.value.map((book) => ({
    value: book.bookId,
    label: `${book.title}（${book.bookId}）`
  }))
)

function formatCounts(item) {
  if (!item) return ''
  const entities = item.entityCount === null || item.entityCount === undefined ? '?' : item.entityCount
  const relations = item.relationCount === null || item.relationCount === undefined ? '?' : item.relationCount
  return `实体 ${entities} / 关系 ${relations}`
}

function formatTime(text) {
  return String(text || '').replace('T', ' ').replace(/\..*$/, '')
}

const versionOptions = computed(() => {
  const options = []
  if (current.value) {
    if (current.value.storage === 'database') {
      options.push({
        value: 'current',
        label: `数据库协同编辑（多人共同维护） · ${formatCounts(current.value)} · ${formatTime(current.value.createdAt || current.value.updatedAt)}`
      })
    } else {
      const ownerText = current.value.owner === 'personal' ? ` · 我的个人副本（${current.value.ownerName}）` : ' · 官方生效版本'
      options.push({
        value: 'current',
        label: `当前生效 graph.json${ownerText} · ${formatCounts(current.value)} · ${formatTime(current.value.createdAt || current.value.updatedAt)}`
      })
    }
  }
  for (const item of versions.value) {
    const sourceText = { edit: '编辑', import: '导入', 'publish-backup': '发布备份', unknown: '未知' }[item.source] || item.source
    const ownerText = item.owner === 'personal' ? '我的版本' : '官方版本'
    const note = item.note ? ` · ${item.note}` : ''
    options.push({
      value: item.version,
      label: `${ownerText} · ${item.stamp} · ${sourceText} · ${formatCounts(item)}${note}`
    })
  }
  return options
})

/** 该书是否已存在可编辑的图谱数据（current 或任一历史版本） */
const hasAnyGraph = computed(() => Boolean(current.value) || versions.value.length > 0)

/** 数据库行级存储（多人协同）：发布直接发布数据库当前状态，不支持整份文件导入 */
const dbMode = computed(() => current.value?.storage === 'database')
const workspaceText = computed(() => dbMode.value
  ? '保存到数据库，多人共同维护'
  : `保存到：我的个人目录（${authStore.currentUser?.username || ''}）`)

const frameSrc = computed(() => {
  if (!activeBookId.value) return 'about:blank'
  const params = new URLSearchParams({
    api: `${API}/graph`,
    bookId: activeBookId.value,
    version: activeVersion.value || 'current'
  })
  return `${EDITOR_PAGE}?${params.toString()}`
})

/* ------------------------------ 数据加载 ------------------------------ */

async function requestJson(url, options) {
  const response = await fetch(url, { cache: 'no-store', ...(options || {}) })
  const contentType = response.headers.get('content-type') || ''

  // 关键：图谱接口必须返回 JSON。生产环境如果没部署 /graph-editor-api，
  // 请求会命中 SPA 回退并拿到 200 + index.html；直接 data.books 会报
  // "can't access property \"books\", o is null" 这类毫无信息量的错误。
  if (!contentType.includes('application/json')) {
    const text = await response.text().catch(() => '')
    const hint = response.ok
      ? '图谱服务返回了 HTML 而不是 JSON：请确认服务器已部署 /graph-editor-api 并已登录'
      : `HTTP ${response.status}${text ? `：${text.slice(0, 120)}` : ''}`
    throw new Error(hint)
  }

  let data = null
  try {
    data = await response.json()
  } catch (error) {
    throw new Error('图谱服务返回了无法解析的 JSON')
  }
  if (!response.ok || (data && data.ok === false)) {
    const reason = (data && data.error) || `HTTP ${response.status}`
    throw new Error(reason)
  }
  if (!data || typeof data !== 'object') {
    throw new Error('图谱服务返回了空响应')
  }
  return data
}

async function loadBooks() {
  const data = await requestJson(`${API}/books`)
  books.value = data.books || []
  errorMessage.value = ''
}

/** 拉取编辑锁状态；失败只当没锁（真正写的时候服务端还会再拦一次） */
async function loadLock(bookId) {
  if (!bookId) {
    graphLock.value = null
    return
  }
  try {
    const data = await requestJson(API + '/lock?bookId=' + encodeURIComponent(bookId))
    graphLock.value = data.lock || null
  } catch (error) {
    graphLock.value = null
  }
}

async function loadVersions(bookId, { switchTo = null } = {}) {
  if (!bookId) {
    current.value = null
    versions.value = []
    return
  }
  const data = await requestJson(`${API}/versions?bookId=${encodeURIComponent(bookId)}`)
  current.value = data.current || null
  versions.value = data.versions || []
  loadLock(bookId).catch(() => {})

  const available = new Set()
  if (current.value) available.add('current')
  for (const item of versions.value) available.add(item.version)

  if (switchTo && available.has(switchTo)) {
    activeVersion.value = switchTo
  } else if (!available.has(activeVersion.value)) {
    activeVersion.value = current.value ? 'current' : (versions.value[0]?.version || 'current')
  }
}

async function reloadAll() {
  loading.value = true
  try {
    await loadBooks()
    await loadVersions(activeBookId.value)
    await loadLock(activeBookId.value)
  } catch (error) {
    errorMessage.value = `无法连接图谱编辑器服务：${error.message}`
  } finally {
    loading.value = false
  }
}

/* ------------------------------ 交互动作 ------------------------------ */

function goBack() {
  if (dirty.value && !window.confirm('有未保存的修改，确定离开编辑器？')) return
  if (window.history.length > 1) router.back()
  else router.push('/')
}

function handleMoreAction({ key }) {
  const actions = {
    reload: reloadAll,
    import: triggerImport,
    download: downloadVersion,
    publish: publishVersion,
    restore: restoreInitial,
    delete: removeVersion
  }
  actions[key]?.()
}

function handleBookChange(bookId) {
  // 版本列表与默认版本由 activeBookId 的 watch 统一处理
  activeVersion.value = 'current'
}

function handleVersionChange(version) {
  dirty.value = false
  // 优先用 postMessage 让编辑器原地切版本（保留已有改动提示），
  // 编辑器尚未就绪时退化为重建 iframe。
  const frame = editorFrame.value
  if (frameLoaded.value && frame && frame.contentWindow) {
    // 只发给同源 iframe，不使用通配 origin
    frame.contentWindow.postMessage({ type: 'graph-editor:open-version', version }, PAGE_ORIGIN)
    return
  }
  frameKey.value += 1
}

function triggerImport() {
  if (!activeBookId.value) {
    message.warning('请先选择书籍')
    return
  }
  if (dbMode.value) {
    message.warning('这本书已启用多人协同编辑（数据库模式），暂不支持导入整份 graph.json；请在编辑器里修改或先删除数据库中的图谱数据')
    return
  }
  fileInput.value && fileInput.value.click()
}

async function handleFileChange(event) {
  const file = event.target.files && event.target.files[0]
  event.target.value = ''
  if (!file) return

  let graph = null
  try {
    graph = JSON.parse(await file.text())
  } catch (error) {
    message.error(`文件不是合法的 JSON：${error.message}`)
    return
  }

  importing.value = true
  try {
    const data = await requestJson(`${API}/import`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        bookId: activeBookId.value,
        graph,
        note: `导入 ${file.name}`
      })
    })
    message.success(`导入成功，已生成版本 ${data.version}`)
    await loadVersions(activeBookId.value, { switchTo: data.version })
    frameKey.value += 1
  } catch (error) {
    message.error(`导入失败：${error.message}`)
  } finally {
    importing.value = false
  }
}

async function downloadVersion() {
  try {
    const data = await requestJson(
      `${API}/graph?bookId=${encodeURIComponent(activeBookId.value)}&version=${encodeURIComponent(activeVersion.value)}`
    )
    const blob = new Blob([JSON.stringify(data.graph, null, 2) + '\n'], { type: 'application/json' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = activeVersion.value === 'current' ? 'graph.json' : activeVersion.value
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    URL.revokeObjectURL(url)
  } catch (error) {
    message.error(`下载失败：${error.message}`)
  }
}

async function publishVersion() {
  const version = dbMode.value ? 'current' : activeVersion.value
  const text = dbMode.value
    ? '确定把数据库中的当前编辑状态发布为共享 graph.json？\n发布后所有用户的知识图谱查看页都会读取这份数据。'
    : `确定把版本 ${version} 发布为共享 graph.json？\n发布后所有用户的知识图谱查看页都会读取这份数据。`
  if (!window.confirm(text)) return
  try {
    const data = await requestJson(`${API}/publish`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ bookId: activeBookId.value, version })
    })
    message.success(data.backupVersion ? `已发布，原 graph.json 已备份为 ${data.backupVersion}` : '已发布')
    await loadVersions(activeBookId.value, { switchTo: 'current' })
  } catch (error) {
    message.error(`发布失败：${error.message}`)
  }
}

async function restoreInitial() {
  if (!activeBookId.value) return
  const first = window.confirm(
    '确定把这本书恢复为「初始图谱」？\n\n' +
      '当前数据库中的所有实体和关系都会被替换成迁移导入时的初始数据，其他老师正在编辑的内容也会被覆盖。\n' +
      '恢复前系统会自动保存一份当前状态（pre-restore 快照），万一恢复错了还能再找回。'
  )
  if (!first) return
  const second = window.confirm('请再次确认：这一步会覆盖所有人当前看到和编辑的图谱。继续？')
  if (!second) return
  restoring.value = true
  try {
    const data = await requestJson(`${API}/restore`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ bookId: activeBookId.value, label: 'initial' })
    })
    message.success(data.message || '已恢复至初始图谱')
    await loadVersions(activeBookId.value, { switchTo: 'current' })
    frameKey.value += 1
    dirty.value = false
  } catch (error) {
    message.error(`恢复失败：${error.message}`)
  } finally {
    restoring.value = false
  }
}

async function removeVersion() {
  const version = activeVersion.value
  const isShared = version.startsWith('shared:')
  if (!window.confirm(`确定删除版本 ${version}？该操作不可撤销。`)) return
  try {
    await requestJson(
      `${API}/version?bookId=${encodeURIComponent(activeBookId.value)}&version=${encodeURIComponent(version)}`,
      { method: 'DELETE' }
    )
    message.success(isShared ? '已删除共享版本' : '已删除个人版本')
    await loadVersions(activeBookId.value, { switchTo: 'current' })
    frameKey.value += 1
  } catch (error) {
    message.error(`删除失败：${error.message}`)
  }
}

/* ------------------------- 与编辑器 iframe 通讯 ------------------------- */

function handleMessage(event) {
  // 只接受来自本页同源 iframe 的消息：别的窗口/页面无法伪造保存结果
  if (event.origin !== PAGE_ORIGIN) return
  const frame = editorFrame.value
  if (!frame || event.source !== frame.contentWindow) return

  const data = event.data
  if (!data || typeof data !== 'object' || typeof data.type !== 'string') return
  if (!data.type.startsWith('graph-editor:')) return

  if (data.type === 'graph-editor:focus-mode') {
    focusMode.value = Boolean(data.enabled)
    return
  }
  if (data.type === 'graph-editor:loaded') {
    // 新 iframe 默认退出专注模式，避免外层工具栏无法找回。
    focusMode.value = false
    return
  }
  if (data.type === 'graph-editor:dirty') {
    dirty.value = Boolean(data.dirty)
    return
  }
  if (data.type === 'graph-editor:saved') {
    dirty.value = false
    if (data.storage === 'database') {
      // 数据库模式：编辑事实来源是数据库，不切到个人快照文件，停留在 current
      activeVersion.value = 'current'
      loadVersions(activeBookId.value, { switchTo: 'current' }).catch(() => {})
      const count = data.applied == null ? '' : `（${data.applied} 项修改）`
      message.success(`已保存到数据库${count}，多人协同生效`)
      return
    }
    // 保存生成了新版本：刷新版本列表并切换到新版本（不重建 iframe，编辑器已持有最新数据）
    activeVersion.value = data.version || activeVersion.value
    loadVersions(activeBookId.value, { switchTo: data.version }).catch(() => {})
    message.success(`已保存到个人目录（版本 ${data.version}）`)
  }
}

onMounted(async () => {
  window.addEventListener('message', handleMessage)

  const routeBookId = route.params?.bookId ? String(route.params.bookId) : ''
  try {
    await loadBooks()
  } catch (error) {
    errorMessage.value = `无法连接图谱编辑器服务：${error.message}`
    return
  }

  const preferred = routeBookId || String(bookStore.currentBookId || '')
  const known = books.value.some((book) => book.bookId === preferred)
  activeBookId.value = known ? preferred : (books.value[0]?.bookId || null)
})

onBeforeUnmount(() => {
  window.removeEventListener('message', handleMessage)
})

// 切换书籍：重新拉取版本列表，默认打开 current
watch(activeBookId, async (value) => {
  ready.value = false
  dirty.value = false
  activeVersion.value = 'current'
  if (!value) return
  try {
    await loadVersions(value)
  } catch (error) {
    message.error(`加载版本列表失败：${error.message}`)
  } finally {
    ready.value = true
  }
})

watch(frameKey, () => {
  frameLoaded.value = false
})
</script>

<style scoped>
.graph-editor-page {
  display: flex;
  flex-direction: column;
  height: 100vh;
  height: 100dvh;
  min-width: 0;
  overflow: hidden;
  background: #fff;
}

.editor-toolbar {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  padding: 8px 12px;
  background: #fff;
  border-bottom: 1px solid #e2e4e8;
}

.editor-title {
  margin: 0 4px 0 0;
  font-size: 15px;
  font-weight: 600;
  white-space: nowrap;
}

.toolbar-group {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.book-group { flex: 0 1 270px; }
.version-group { flex: 1 1 230px; max-width: 480px; }
.book-select, .version-select { flex: 1; min-width: 0; }
.toolbar-buttons { margin-left: auto; flex: none; }
.toolbar-label { color: #777; font-size: 12px; flex: none; }

.lock-hint, .workspace-hint {
  font-size: 12px;
  border-radius: 4px;
  padding: 2px 6px;
  white-space: nowrap;
}
.lock-hint { color: #8a4b00; background: #fff4e5; }
.workspace-hint { color: #1677ff; background: #eef5ff; }
.hidden-file { display: none; }
.editor-alert { flex: none; margin: 6px 12px; }

.editor-body {
  position: relative;
  flex: 1;
  min-height: 0;
  min-width: 0;
  overflow: hidden;
}

.editor-frame {
  display: block;
  width: 100%;
  height: 100%;
  border: 0;
  background: #fff;
}

.editor-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 100%;
  color: #888;
  font-size: 14px;
  padding: 24px;
  text-align: center;
  line-height: 1.7;
}

@media (max-width: 760px) {
  .editor-toolbar { gap: 6px 8px; }
  .editor-title { font-size: 14px; }
  .book-group { flex: 1 1 150px; }
  .version-group { order: 5; flex: 1 1 100%; max-width: none; }
  .toolbar-label, .workspace-hint { display: none; }
}
@media (max-width: 480px) {
  .editor-title { display: none; }
}
</style>
