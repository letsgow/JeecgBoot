<template>
  <div class="graph-embed-page">
    <NavigationHeader
      title="AI知识图谱"
      subtitle="可视化学习，理清知识点关系"
      :use-history-back="false"
      :back-to="`/textbook-portal/home/${bookId}`"
    >
      <template #actions>
        <div class="graph-embed-actions">
          <button
            type="button"
            class="graph-embed-action"
            :class="{ active: mode === '2d' }"
            @click="switchMode('2d')"
          >
            2D 图谱
          </button>
          <button
            type="button"
            class="graph-embed-action"
            :class="{ active: mode === '3d' }"
            @click="switchMode('3d')"
          >
            3D 图谱
          </button>
          <button
            type="button"
            class="graph-embed-action graph-embed-reload"
            title="重新加载"
            aria-label="重新加载图谱"
            @click="reload"
          >
            ↻
          </button>
          <button
            type="button"
            class="graph-embed-action"
            :class="{ active: mode === 'edit' }"
            title="打开原版图谱数据编辑器"
            @click="switchMode(mode === 'edit' ? '2d' : 'edit')"
          >
            {{ mode === 'edit' ? '返回图谱' : '编辑图谱' }}
          </button>
        </div>
      </template>
    </NavigationHeader>

    <div class="graph-embed-body">
      <div v-if="isLoading" class="graph-embed-loading">
        <span class="graph-embed-spinner"></span>
        {{ mode === 'edit' ? '正在加载图谱编辑器...' : '正在加载图谱...' }}
      </div>
      <iframe
        v-if="iframeHtml"
        :key="frameKey"
        class="graph-embed-frame"
        :srcdoc="iframeHtml"
        :title="mode === 'edit' ? '图谱数据编辑器' : mode === '3d' ? '3D 知识图谱' : '2D 知识图谱'"
        allowfullscreen
        @load="isLoading = false"
      ></iframe>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useUserStore } from '/@/store/modules/user'
import NavigationHeader from '/@/views/super/airag/aitextbook/user-portal/components/NavigationHeader.vue'

const route = useRoute()
const userStore = useUserStore()
const bookId = computed(() => String(route.params.bookId || localStorage.getItem('currentBookId') || ''))
const mode = ref('2d')
const isLoading = ref(true)
const frameKey = ref(1)
const iframeHtml = ref('')

const templateCache = { '2d': '', '3d': '', edit: '' }
const templateUrls = {
  '2d': '/textbook-graph/graph2d.tpl',
  '3d': '/textbook-graph/graph3d.tpl',
  edit: '/textbook-graph/editor.tpl',
}

async function buildHtml() {
  if (!bookId.value) return
  isLoading.value = true
  try {
    const key = mode.value
    if (!templateCache[key]) {
      const res = await fetch(templateUrls[key], { cache: 'no-store' })
      templateCache[key] = await res.text()
    }
    const raw = templateCache[key]
    const token = String(userStore.getToken || '')
    const inject = `<script>window.__TEXTBOOK_BOOK_ID__=${JSON.stringify(bookId.value)};window.__TEXTBOOK_TOKEN__=${JSON.stringify(token)};</` + 'script>'
    iframeHtml.value = raw.includes('<head>') ? raw.replace('<head>', `<head>${inject}`) : `${inject}${raw}`
    frameKey.value += 1
  } catch (e) {
    console.error('加载图谱页面失败:', e)
    isLoading.value = false
  }
}

function switchMode(nextMode) {
  if (mode.value === nextMode) return
  mode.value = nextMode
  buildHtml()
}

function reload() {
  buildHtml()
}

watch(bookId, () => buildHtml())
onMounted(() => buildHtml())
</script>

<style scoped>
.graph-embed-page {
  display: flex;
  flex-direction: column;
  height: 100vh;
  width: 100%;
  background: #0b1120;
  overflow: hidden;
}

.graph-embed-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.graph-embed-action {
  padding: 5px 12px;
  font-size: 13px;
  border-radius: 6px;
  border: 1px solid rgba(0, 0, 0, 0.12);
  background: rgba(255, 255, 255, 0.88);
  color: #374151;
  cursor: pointer;
  transition: all 0.2s ease;
}

.graph-embed-action:hover {
  background: #ffffff;
  border-color: #3b82f6;
  color: #2563eb;
}

.graph-embed-action.active {
  background: #2563eb;
  border-color: #2563eb;
  color: #ffffff;
}

.graph-embed-body {
  position: relative;
  flex: 1;
  width: 100%;
  min-height: 0;
}

.graph-embed-frame {
  width: 100%;
  height: 100%;
  border: none;
  display: block;
}

.graph-embed-loading {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  background: rgba(11, 17, 32, 0.88);
  color: #e2e8f0;
  font-size: 14px;
  z-index: 5;
}

.graph-embed-spinner {
  width: 18px;
  height: 18px;
  border: 2px solid rgba(148, 163, 184, 0.35);
  border-top-color: #60a5fa;
  border-radius: 50%;
  animation: graph-spin 0.8s linear infinite;
}

@keyframes graph-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
