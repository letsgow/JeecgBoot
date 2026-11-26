<template>
  <div class="ideological-container">
    <!-- 导航头部 -->
    <NavigationHeader title="AI课程思政">
      <template #actions>
        <div v-if="authStore.isReviewRole && selectedLessonId" class="header-edit-actions">
          <a-button size="small" @click="editorOpen = true">编辑本课思政</a-button>
          <a-button size="small" @click="historyOpen = true">编辑历史</a-button>
        </div>
      </template>
    </NavigationHeader>
    
    <!-- 主要内容区域 -->
    <div class="main-content">
      <!-- 左侧目录 -->
      <div class="sidebar">
        <div class="catalog-container">
          <h3 class="catalog-title">课程目录</h3>

          <a-alert v-if="catalogError" type="error" :message="catalogError" show-icon>
            <template #action><a-button size="small" @click="refreshAvailableLessons">重试</a-button></template>
          </a-alert>

          <!-- 审核汇总条：只在可审核角色 + 审核服务可用时出现 -->
          <div v-if="hasReviewSummary" class="review-summary-slot">
            <ReviewSummaryBar
              :title="reviewSummaryTitle"
              :tone="reviewTone"
              :notice-count="ideoNoticeCount"
              @jump="jumpToFirstReviewTarget"
            />
          </div>

          <div class="unit-list">
              <div 
              v-for="unit in filteredUnits" 
              :key="unit.id"
              class="unit-item"
            >
              <div class="unit-title">
                <span class="unit-name">{{ unit.name }}</span>
                <span v-if="getUnitReviewCount(unit)" class="unit-review-count">
                  {{ getUnitReviewCount(unit) }}
                </span>
              </div>
              <div 
                v-for="lesson in unit.lessonList"
                :key="lesson.id"
                class="lesson-item"
                :data-lesson-id="String(lesson.id)"
                :class="{ 
                  'active': selectedLessonId === lesson.id,
                  'review-highlight': highlightedLessonId === String(lesson.id)
                }"
                @click="selectLesson(lesson.id, lesson.name, unit.id)"
              >
                <span class="lesson-name">{{ lesson.name }}</span>
                <LessonReviewBadge
                  :marker="getReviewMarker(lesson.id)"
                  :has-notice="hasUnreadNoticeFor(lesson.id)"
                  :version-checkable="isLessonVersionChecked(lesson.id)"
                />
              </div>
            </div>
          </div>
        </div>
      </div>
      
      <!-- 右侧内容展示 -->
      <div class="content-area">
        <div v-if="!selectedLessonId" class="welcome-content">
          <div class="welcome-icon">
            <HeartOutlined style="font-size: 64px; color: #EC4899;" />
          </div>
          <h2>课程思政教育</h2>
          <p>请从左侧目录中选择一个任务，查看相应的思政教育内容</p>
          <div class="features">
            <div class="feature-item">
              <BookOutlined />
              <span>融合思政教育</span>
            </div>
            <div class="feature-item">
              <HeartOutlined />
              <span>培养全面素质</span>
            </div>
            <div class="feature-item">
              <TeamOutlined />
              <span>价值观引领</span>
            </div>
          </div>
        </div>
        
        <div v-else class="lesson-content">
          <div class="lesson-header">
            <h2>{{ selectedLessonName }}</h2>
            <div class="lesson-subtitle">课程思政内容</div>
          </div>
          
          <div v-if="loading" class="loading-content">
            <a-spin size="large" />
            <p>加载思政内容中...</p>
          </div>
          
          <div v-else-if="error" class="error-content">
            <ExclamationCircleOutlined style="color: #ff4d4f; font-size: 24px;" />
            <p>{{ error }}</p>
            <a-button @click="loadIdeologicalContent">重新加载</a-button>
          </div>
          
          <div v-else class="content-display" v-html="ideologicalContent"></div>

          <!-- 老师点评：右下角悬浮入口 + 弹层（当前课时 + 本书总体点评） -->
          <ReviewFeedbackModal
            v-if="reviewBookId && ideologicalContent && !loading && !error"
            content-type="ideology"
            :book-id="reviewBookId"
            :lesson-content-id="String(selectedLessonId)"
            :lesson-content-title="selectedLessonName"
            :unit-id="String(selectedUnitId)"
            :lesson-id="String(selectedLessonId)"
            :content-version="ideoContentVersion"
            :global-content-id="globalIdeoContentId"
            :global-content-title="globalIdeoTitle"
            :marker="getReviewMarker(String(selectedLessonId))"
            :version-checkable="isLessonVersionChecked(selectedLessonId)"
            @submitted="refreshReviewMarkers"
          />
        </div>
      </div>
    </div>

    <ContentEditModal
      v-model:open="editorOpen"
      :book-id="reviewBookId"
      type="ideology"
      :id="selectedLessonId ? String(selectedLessonId) : ''"
      :title="selectedLessonName"
      @saved="loadIdeologicalContent"
    />
    <ContentHistoryModal
      v-model:open="historyOpen"
      :book-id="reviewBookId"
      type="ideology"
      :id="selectedLessonId ? String(selectedLessonId) : ''"
      :title="selectedLessonName"
      @restored="loadIdeologicalContent"
    />
  </div>
</template>

<script setup>
import { ref, onMounted, computed, watch, nextTick, triggerRef } from 'vue'
import { message } from 'ant-design-vue'
import { 
  HeartOutlined, 
  BookOutlined, 
  TeamOutlined,
  ExclamationCircleOutlined 
} from '@ant-design/icons-vue'
import NavigationHeader from '/@/views/super/airag/aitextbook/user-portal/components/NavigationHeader.vue'
import ReviewFeedbackModal from '/@/views/super/airag/aitextbook/user-portal/components/review/ReviewFeedbackModal.vue'
import LessonReviewBadge from '/@/views/super/airag/aitextbook/user-portal/components/review/LessonReviewBadge.vue'
import ReviewSummaryBar from '/@/views/super/airag/aitextbook/user-portal/components/review/ReviewSummaryBar.vue'
import { useReviewMarkers, formatUnitReviewCount, isVersionCheckable } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewMarkers'
import { useReviewNotices } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewNotices'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import ContentEditModal from '/@/views/super/airag/aitextbook/user-portal/components/content/ContentEditModal.vue'
import ContentHistoryModal from '/@/views/super/airag/aitextbook/user-portal/components/content/ContentHistoryModal.vue'
import { marked } from '/@/views/super/airag/aitextbook/user-portal/adapters/marked'
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book'
import { getCatalogPath, getIdeoContentPath, loadJsonConfig, loadMarkdownContent, getCurrentBookId, listIdeoContentLessonIds, getAvailableContentIds } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
import {
  buildGlobalContentId,
  computeContentVersion,
  GLOBAL_CONTENT_TITLES,
  toText
} from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'

// 书籍store
const bookStore = useBookStore()
const authStore = useAuthStore()
const editorOpen = ref(false)
const historyOpen = ref(false)

// 响应式数据
const catalog = ref({ unitList: [] })
const catalogError = ref('')
const selectedLessonId = ref(null)
const selectedLessonName = ref('')
// 思政内容没有 unitId 概念，靠点击目录时带上来，审核记录需要它定位
const selectedUnitId = ref('')
const ideologicalContent = ref('')
// 原始 Markdown，用于计算内容版本号（对比渲染后的 HTML 更稳定）
const rawContent = ref('')
const loading = ref(false)
const error = ref('')
// 仅显示存在思政资源的课程 Map：key 为 lessonId，value 为实际可用的内容路径
const availableLessonMap = ref(new Map())
// 每个课时思政 Markdown 的内容版本号：Map<lessonId, version>
const ideoVersions = ref(new Map())
// 汇总条「定位」后短暂高亮的课时
const highlightedLessonId = ref('')

/* ---- 审核相关 ---- */
const reviewBookId = computed(() => toText(bookStore.currentBookId || getCurrentBookId()))
const globalIdeoContentId = computed(() => buildGlobalContentId(reviewBookId.value, 'ideology'))
const globalIdeoTitle = GLOBAL_CONTENT_TITLES.ideology
// 内容版本号：Markdown 一改，旧的「已通过」自动降级为待审核
const ideoContentVersion = computed(() =>
  rawContent.value ? computeContentVersion('ideology', rawContent.value) : ''
)

/* ---- 审核标记（课时角标 / 单元计数 / 目录顶部汇总条）---- */
const {
  hasSummary: hasReviewSummary,
  summaryTitle: reviewSummaryTitle,
  tone: reviewTone,
  getMarker: getReviewMarker,
  countForIds: countReviewsForIds,
  firstAttentionId: firstReviewAttentionId,
  records: reviewRecords,
  versions: reviewVersions,
  load: loadReviewMarkers
} = useReviewMarkers({
  bookId: reviewBookId,
  contentType: 'ideology',
  contentVersions: ideoVersions
})

/**
 * 该课时的结论是否真的经过版本核对（书级 / 老记录 / 算不出版本 → false），
 * 角标 tooltip 据此补「无内容版本 · 无法判断内容是否更新」。
 */
const isLessonVersionChecked = (lessonId) => {
  const id = toText(lessonId)
  if (!id) return false
  return isVersionCheckable(reviewRecords.value.get(id) || null, reviewVersions.value.get(id))
}

/* ---- 复审通知（管理员「已按意见处理」后留给老师的说明）----
 * 一次拿全书，和 /summary 并行、互不阻塞；接口不在或表没建时静默为零。
 */
const {
  hasUnreadFor: hasUnreadNoticeFor,
  unreadCountForType: unreadNoticeCountForType,
  load: loadReviewNotices
} = useReviewNotices({ bookId: reviewBookId, contentType: 'ideology' })

/** 本书思政内容里未读的复审通知条数（汇总条上的紫色药丸） */
const ideoNoticeCount = computed(() => unreadNoticeCountForType('ideology'))

/** 单元标题上的计数（待复核 / 待审核），没有待办时返回空串 */
const getUnitReviewCount = (unit) => {
  const ids = (Array.isArray(unit?.lessonList) ? unit.lessonList : [])
    .map((lesson) => toText(lesson.id))
    .filter(Boolean)
  if (!ids.length) return ''
  return formatUnitReviewCount(countReviewsForIds(ids))
}

/**
 * 面板里刚提交过审核：立刻刷新角标 / 单元计数 / 汇总条。
 * 不刷的话老师审完当场看不到任何变化（要整页刷新才变色），很容易以为没存上。
 */
const refreshReviewMarkers = () => {
  loadReviewMarkers({ force: true }).catch(() => null)
  // 通知列表也顺手刷一下（管理员可能刚在弹层里发了「已按意见处理」）
  loadReviewNotices({ force: true }).catch(() => null)
}

/** 汇总条点击：滚到第一个待复核（无则第一个待审核）课时并短暂高亮 */
const jumpToFirstReviewTarget = async () => {
  const targetId = toText(firstReviewAttentionId.value)
  if (!targetId) return
  await nextTick()
  const item = document.querySelector(`.lesson-item[data-lesson-id="${targetId}"]`)
  if (!item) return
  if (typeof item.scrollIntoView === 'function') {
    item.scrollIntoView({ behavior: 'smooth', block: 'center' })
  }
  highlightedLessonId.value = targetId
  setTimeout(() => {
    if (highlightedLessonId.value === targetId) highlightedLessonId.value = ''
  }, 1500)
}

// 配置 marked
marked.setOptions({
  breaks: true,
  gfm: true
})

// 加载课程目录
const loadCatalog = async () => {
  try {
    const catalogPath = getCatalogPath()
    if (catalogPath) {
      catalog.value = await loadJsonConfig(catalogPath)
    }
  } catch (err) {
    console.error('加载课程目录失败:', err)
    message.error('加载课程目录失败')
  }
}

const refreshAvailableLessons = async () => {
  catalogError.value = ''
  try {
    availableLessonMap.value = new Map()
    ideoVersions.value = new Map()
    const manifestIds = await getAvailableContentIds(reviewBookId.value, 'ideology')
    const idSet = new Set((manifestIds ?? listIdeoContentLessonIds()).map(String))
    const units = Array.isArray(catalog.value?.unitList) ? catalog.value.unitList : []
    for (const unit of units) {
      const lessons = Array.isArray(unit?.lessonList) ? unit.lessonList : []
      for (const lesson of lessons) {
        const idStr = typeof lesson.id === 'string' ? lesson.id : String(lesson.id)
        if (!idSet.has(idStr)) continue
        const p = getIdeoContentPath(idStr)
        if (p) availableLessonMap.value.set(idStr, p)
      }
    }
    triggerRef(availableLessonMap)
  } catch (e) {
    catalogError.value = '思政目录加载失败，请重试'
    console.warn('刷新思政可用课程失败:', e)
  }
}

/** 写入某一课的内容版本号（Map 直接 set 不触发响应式，必须 triggerRef） */
const setIdeoVersion = (lessonId, version) => {
  const id = toText(lessonId)
  if (!id) return
  if (version) ideoVersions.value.set(id, version)
  else ideoVersions.value.delete(id)
  triggerRef(ideoVersions)
}

// 判断课程是否有思政资源
const isLessonAvailable = (lessonId) => {
  const idStr = typeof lessonId === 'string' ? lessonId : String(lessonId)
  return availableLessonMap.value.has(idStr)
}

// 过滤后的单位列表（仅显示有资源的 lesson，且空 unit 隐藏）
const filteredUnits = computed(() => {
  const units = Array.isArray(catalog.value?.unitList) ? catalog.value.unitList : []
  const mapped = units.map(unit => ({
    ...unit,
    lessonList: (Array.isArray(unit?.lessonList) ? unit.lessonList : []).filter(lesson => isLessonAvailable(lesson.id))
  }))
  return mapped.filter(u => (Array.isArray(u.lessonList) ? u.lessonList.length : 0) > 0)
})

// 选择课程任务
const selectLesson = (lessonId, lessonName, unitId = '') => {
  selectedLessonId.value = lessonId
  selectedLessonName.value = lessonName
  selectedUnitId.value = toText(unitId)
  // 切换课时先清空，避免版本号串到上一课
  rawContent.value = ''
  ideologicalContent.value = ''
  loadIdeologicalContent()
  // 刚在面板里审过就切课时：顺手刷新角标/单元计数/汇总条（非审核角色不会发请求）
  loadReviewMarkers({ force: true }).catch(() => null)
}

// 加载思政内容
const loadIdeologicalContent = async () => {
  if (!selectedLessonId.value) return
  
  loading.value = true
  error.value = ''
  
  try {
    const idStr = typeof selectedLessonId.value === 'string' ? selectedLessonId.value : String(selectedLessonId.value)
    // 优先使用预检测到的实际路径
    const preDetectedPath = availableLessonMap.value.get(idStr) || null
    let contentPath = preDetectedPath || getIdeoContentPath(idStr)
    if (contentPath) {
      const markdownContent = await loadMarkdownContent(contentPath)
      rawContent.value = markdownContent
      ideologicalContent.value = marked(markdownContent)
      // 打开哪一课算哪一课的版本号，角标据此判断「审完之后内容有没有变」
      setIdeoVersion(idStr, computeContentVersion('ideology', markdownContent))
    }
  } catch (err) {
    console.error('加载思政内容失败:', err)
    error.value = '加载思政内容失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

// 组件挂载时加载目录
onMounted(async () => {
  await loadCatalog()
  await refreshAvailableLessons()
  // 拿不到审核汇总就静默跳过，不影响思政内容浏览
  loadReviewMarkers().catch(() => null)
})

// 监听书籍切换，重新加载目录与可用课程
watch(
  () => bookStore.currentBookId,
  async (newId, oldId) => {
    if (newId && newId !== oldId) {
      // 重置选中状态与内容
      selectedLessonId.value = null
      selectedLessonName.value = ''
      selectedUnitId.value = ''
      rawContent.value = ''
      ideologicalContent.value = ''
      loading.value = false
      error.value = ''
      // 重新加载目录与可用课程
      await loadCatalog()
      await refreshAvailableLessons()
    }
  }
)

// 监听目录变化（例如外部刷新或数据更新），刷新可用课程列表
watch(
  () => catalog.value?.unitList,
  async (newUnits, oldUnits) => {
    if (newUnits !== oldUnits) {
      await refreshAvailableLessons()
    }
  }
)
</script>

<style scoped>
.ideological-container {
  display: flex;
  flex-direction: column;
  height: 100vh;
  background: #f5f5f5;
}

.main-content {
  display: flex;
  flex: 1;
  overflow: hidden;
}

.sidebar {
  width: 300px;
  background: white;
  border-right: 1px solid #e8e8e8;
  overflow-y: auto;
}

.catalog-container {
  padding: 20px;
}

.catalog-title {
  font-size: 16px;
  font-weight: 600;
  color: #333;
  margin-bottom: 16px;
  border-bottom: 2px solid #EC4899;
  padding-bottom: 8px;
}
.review-summary-slot {
  margin-bottom: 12px;
}

.unit-item {
  margin-bottom: 16px;
}

.unit-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 14px;
  font-weight: 600;
  color: #666;
  margin-bottom: 8px;
  padding: 8px 12px;
  background: #f8f9fa;
  border-radius: 6px;
}
.unit-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 单元标题上的「待复核 / 待审核」计数，没有待办时不渲染 */
.unit-review-count {
  flex: 0 0 auto;
  color: #7c3aed;
  font-size: 11px;
  font-weight: 500;
  white-space: nowrap;
}

.lesson-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 16px;
  margin: 4px 0;
  font-size: 13px;
  color: #666;
  cursor: pointer;
  border-radius: 6px;
  transition: all 0.2s ease;
  border-left: 3px solid transparent;
}
.lesson-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 汇总条「定位」后的短暂高亮 */
.lesson-item.review-highlight {
  background: #f3e8ff;
  border-left-color: #7c3aed;
}

.lesson-item:hover {
  background: #f0f0f0;
  color: #333;
}

.lesson-item.active {
  background: #fdf2f8;
  color: #EC4899;
  border-left-color: #EC4899;
  font-weight: 500;
}

.content-area {
  flex: 1;
  background: white;
  overflow-y: auto;
}

.welcome-content {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 100%;
  padding: 40px;
  text-align: center;
}

.welcome-icon {
  margin-bottom: 24px;
}

.welcome-content h2 {
  font-size: 24px;
  color: #333;
  margin-bottom: 12px;
}

.welcome-content p {
  color: #666;
  margin-bottom: 32px;
  font-size: 16px;
}

.features {
  display: flex;
  gap: 32px;
}

.feature-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  color: #666;
  font-size: 24px;
}

.feature-item span {
  font-size: 14px;
}

.lesson-content {
  padding: 30px 40px;
}

.lesson-header {
  margin-bottom: 30px;
  padding-bottom: 20px;
  border-bottom: 1px solid #e8e8e8;
}

.lesson-header h2 {
  font-size: 24px;
  color: #333;
  margin-bottom: 8px;
}

.lesson-subtitle {
  color: #EC4899;
  font-size: 14px;
  font-weight: 500;
}

.loading-content,
.error-content {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 300px;
  gap: 16px;
}

.loading-content p,
.error-content p {
  color: #666;
  margin: 0;
}

.content-display {
  line-height: 1.8;
  color: #333;
}

.content-display :deep(h1) {
  color: #EC4899;
  font-size: 28px;
  margin-bottom: 16px;
  border-bottom: 2px solid #EC4899;
  padding-bottom: 8px;
}

.content-display :deep(h2) {
  color: #333;
  font-size: 20px;
  margin: 24px 0 12px 0;
  font-weight: 600;
}

.content-display :deep(h3) {
  color: #555;
  font-size: 16px;
  margin: 20px 0 10px 0;
  font-weight: 600;
}

.content-display :deep(p) {
  margin-bottom: 12px;
  text-align: justify;
}

.content-display :deep(ul),
.content-display :deep(ol) {
  margin: 12px 0;
  padding-left: 24px;
}

.content-display :deep(li) {
  margin-bottom: 6px;
}

.content-display :deep(strong) {
  color: #EC4899;
  font-weight: 600;
}

/* 响应式设计 */
@media (max-width: 768px) {
  .main-content {
    flex-direction: column;
  }
  
  .sidebar {
    width: 100%;
    height: 200px;
    border-right: none;
    border-bottom: 1px solid #e8e8e8;
  }
  
  .lesson-content {
    padding: 20px;
  }
  
  .features {
    flex-direction: column;
    gap: 16px;
  }
}

.header-edit-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>
