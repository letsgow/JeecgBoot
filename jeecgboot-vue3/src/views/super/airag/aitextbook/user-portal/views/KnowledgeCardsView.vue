<template>
  <div class="knowledge-cards-container" @keydown.esc="closeCatalog">
    <NavigationHeader
      title="AI知识提炼"
      subtitle="课程导航，系统化学习无人机应用技术"
    >
      <template #actions>
        <div v-if="authStore.isReviewRole && selectedTask" class="header-edit-actions">
          <a-button size="small" @click="editorOpen = true">编辑本课卡片</a-button>
          <a-button size="small" @click="historyOpen = true">编辑历史</a-button>
        </div>
      </template>
    </NavigationHeader>
    
    <div class="main-layout">
      <!-- 移动端目录入口：桌面端隐藏 -->
      <div class="mobile-catalog-bar">
        <button
          type="button"
          class="catalog-trigger"
          :aria-expanded="isCatalogOpen"
          aria-controls="knowledge-catalog"
          @click="openCatalog"
        >
          <span class="catalog-menu-icon" aria-hidden="true">
            <span></span>
            <span></span>
            <span></span>
          </span>
          <span>课程目录</span>
        </button>
        <p class="current-task-name">
          {{ selectedTask?.name || '请选择学习任务' }}
        </p>
      </div>

      <button
        type="button"
        class="catalog-backdrop"
        :class="{ visible: isCatalogOpen }"
        aria-label="关闭课程目录"
        tabindex="-1"
        @click="closeCatalog"
      ></button>

      <!-- 左侧项目列表 / 移动端侧滑目录 -->
      <div
        id="knowledge-catalog"
        ref="catalogRef"
        class="left-panel"
        :class="{ open: isCatalogOpen }"
      >
        <!-- 课程概览 -->
        <div class="course-overview">
          <div class="course-overview-content">
            <h2 class="course-title">{{ catalog.name }}</h2>
            <p class="course-description">共 {{ catalog.unitList?.length || 0 }} 个项目，{{ totalLessons }} 个学习任务</p>
          </div>
          <button
            type="button"
            class="catalog-close"
            aria-label="关闭课程目录"
            @click="closeCatalog"
          >×</button>
        </div>

        <a-alert v-if="catalogError" type="error" :message="catalogError" show-icon>
          <template #action><a-button size="small" @click="checkCardDataAvailability">重试</a-button></template>
        </a-alert>

        <!-- 审核汇总条：只在可审核角色 + 审核服务可用时出现 -->
        <div v-if="hasReviewSummary" class="review-summary-slot">
          <ReviewSummaryBar
            :title="reviewSummaryTitle"
            :tone="reviewTone"
            :notice-count="cardNoticeCount"
            @jump="jumpToFirstReviewTarget"
          />
        </div>
        
        <!-- 按项目分组的任务卡片 -->
        <div class="projects-container">
          <div 
            v-for="(unit, unitIndex) in catalog.unitList" 
            :key="unit.id"
            class="project-section"
          >
            <!-- 项目标题 -->
            <div class="project-header">
              <div class="project-info">
                <div class="project-icon">{{ getUnitIcon(unitIndex) }}</div>
                <div class="project-details">
                  <h3 class="project-title">{{ unit.name }}</h3>
                  <p class="project-description">{{ unit.lessonList?.length || 0 }} 个学习任务</p>
                </div>
              </div>
              <div class="project-header-right">
                <span v-if="getUnitReviewCount(unit)" class="unit-review-count">
                  {{ getUnitReviewCount(unit) }}
                </span>
                <div class="project-tag">{{ getUnitCategory(unit.name) }}</div>
              </div>
            </div>
            
            <!-- 任务卡片网格 -->
            <div class="tasks-grid">
              <div 
                v-for="(lesson, lessonIndex) in unit.lessonList" 
                :key="lesson.id"
                class="task-card"
                :data-lesson-id="String(lesson.id)"
                @click="hasCardData(lesson.id) ? showTaskDetail(lesson, unit) : handleDisabledCardClick(lesson)"
                :class="{ 
                  'active': selectedTask?.id === lesson.id,
                  'disabled': !hasCardData(lesson.id),
                  'review-highlight': highlightedLessonId === String(lesson.id)
                }"
              >
                <div class="task-header">
                  <div class="task-number">{{ lessonIndex + 1 }}</div>
                  <div class="task-status" v-if="!hasCardData(lesson.id)">
                    <span class="disabled-indicator">🔒</span>
                  </div>
                </div>
                <div class="task-content">
                  <h4 class="task-title">{{ lesson.name }}</h4>
                  <p class="task-path">{{ lesson.path }}</p>
                </div>
                <!-- 审核角标：四态语义见 useReviewMarkers -->
                <LessonReviewBadge
                  v-if="hasCardData(lesson.id)"
                  class="task-review-badge"
                  :marker="getReviewMarker(lesson.id)"
                  :has-notice="hasUnreadNoticeFor(lesson.id)"
                  :version-checkable="isLessonVersionChecked(lesson.id)"
                />
              </div>
            </div>
          </div>
        </div>
      </div>
      
      <!-- 右侧详情面板 -->
      <div class="right-panel">
        <!-- 默认提示 -->
        <div v-if="!selectedTaskDetail" class="empty-state">
          <div class="empty-icon">📚</div>
          <h3>选择一个学习任务</h3>
          <p>点击左侧任务卡片查看详细信息</p>
        </div>

        <a-spin v-else-if="taskLoading" size="large" tip="加载知识卡片中..." />

        <a-alert v-else-if="taskError" type="error" :message="taskError" show-icon>
          <template #action><a-button size="small" @click="reloadTaskDetail">重试</a-button></template>
        </a-alert>

        <!-- 任务详情 -->
        <TaskDetailCard 
          v-else
          :task-detail="selectedTaskDetail"
          :task-data="taskDetailData"
          :task-number="getTaskNumber(selectedTaskDetail.lesson, selectedTaskDetail.unit)"
          @start-learning="startLearning"
          @ask-ai="askAI"
        />

        <!--
          老师点评：右下角悬浮入口 + 弹层（课时点评 + 本书总体点评）。
          以前这块内联在正文最下面，老师要点评得先滚到底；现在改成弹层，正文区不再留占位。
        -->
        <ReviewFeedbackModal
          v-if="selectedTaskDetail && taskDetailData && reviewBookId && !taskError"
          content-type="card"
          :book-id="reviewBookId"
          :lesson-content-id="String(selectedTaskDetail.lesson.id)"
          :lesson-content-title="selectedTaskDetail.lesson.name"
          :unit-id="String(selectedTaskDetail.unit.id)"
          :lesson-id="String(selectedTaskDetail.lesson.id)"
          :content-version="cardContentVersion"
          :global-content-id="globalCardContentId"
          :global-content-title="globalCardTitle"
          :marker="getReviewMarker(String(selectedTaskDetail.lesson.id))"
          :version-checkable="isLessonVersionChecked(selectedTaskDetail.lesson.id)"
          @submitted="refreshReviewMarkers"
        />
      </div>
    </div>

    <ContentEditModal
      v-model:open="editorOpen"
      :book-id="reviewBookId"
      type="card"
      :id="selectedTask ? String(selectedTask.id) : ''"
      :title="selectedTask?.name || ''"
      @saved="reloadTaskDetail"
    />
    <ContentHistoryModal
      v-model:open="historyOpen"
      :book-id="reviewBookId"
      type="card"
      :id="selectedTask ? String(selectedTask.id) : ''"
      :title="selectedTask?.name || ''"
      @restored="reloadTaskDetail"
    />
  </div>
</template>

<script setup>
import { ref, computed, onMounted, nextTick } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import NavigationHeader from '/@/views/super/airag/aitextbook/user-portal/components/NavigationHeader.vue'
import TaskDetailCard from '/@/views/super/airag/aitextbook/user-portal/components/TaskDetailCard.vue'
import ReviewFeedbackModal from '/@/views/super/airag/aitextbook/user-portal/components/review/ReviewFeedbackModal.vue'
import LessonReviewBadge from '/@/views/super/airag/aitextbook/user-portal/components/review/LessonReviewBadge.vue'
import ReviewSummaryBar from '/@/views/super/airag/aitextbook/user-portal/components/review/ReviewSummaryBar.vue'
import { useReviewMarkers, formatUnitReviewCount, isVersionCheckable } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewMarkers'
import { useReviewNotices } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewNotices'
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import ContentEditModal from '/@/views/super/airag/aitextbook/user-portal/components/content/ContentEditModal.vue'
import ContentHistoryModal from '/@/views/super/airag/aitextbook/user-portal/components/content/ContentHistoryModal.vue'
import { getCatalogPath, getCardDataPath, loadJsonConfig, getAvailableContentIds } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'
import { buildGlobalContentId, computeContentVersion, GLOBAL_CONTENT_TITLES, toText } from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'

const router = useRouter()
const bookStore = useBookStore()
const authStore = useAuthStore()
const editorOpen = ref(false)
const historyOpen = ref(false)

/** 编辑/回滚后重新读这一课的卡片，页面上的内容立刻更新 */
const reloadTaskDetail = async () => {
  const detail = selectedTaskDetail.value
  if (detail?.lesson && detail?.unit) {
    await showTaskDetail(detail.lesson, detail.unit)
  }
}
const catalog = ref({ unitList: [] })
const catalogError = ref('')
const taskError = ref('')
const taskLoading = ref(false)
const catalogRef = ref(null)
const selectedTask = ref(null)
const showDetailModal = ref(false)
const selectedTaskDetail = ref(null)
const taskDetailData = ref(null)
const availableCardData = ref(new Set()) // 存储可用的卡片数据
// 每个课时的内容版本号：Map<lessonId, version>，与审核库里的记录比对得出角标状态
const cardVersions = ref(new Map())
const isCatalogOpen = ref(false)
// 汇总条点击后短暂高亮定位到的课时，1.5s 自动消失
const highlightedLessonId = ref('')

/* ---- 审核相关 ---- */
// 审核记录里的 bookId 一律用字符串，避免与数据库 text 列类型不一致
const reviewBookId = computed(() => toText(bookStore.currentBookId || localStorage.getItem('currentBookId')))
const globalCardContentId = computed(() => buildGlobalContentId(reviewBookId.value, 'card'))
const globalCardTitle = GLOBAL_CONTENT_TITLES.card
// 内容版本号：卡片 JSON 一改，旧的「已通过」自动降级为待审核
const cardContentVersion = computed(() =>
  taskDetailData.value ? computeContentVersion('card', taskDetailData.value) : ''
)

/* ---- 审核标记（课时角标 / 项目计数 / 顶部汇总条）---- */
// 版本号按需写入：见 showTaskDetail 里的 setCardVersion。
// 目录渲染不再预读全书正文，缺版本号的课时角标会明说「无法判断」。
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
  contentType: 'card',
  contentVersions: cardVersions
})

/**
 * 该课时的结论是否真的经过版本核对：
 * 书级记录 / 版本号机制上线前的老记录 / 页面算不出版本 → false，
 * 角标 tooltip 会补一句「无内容版本 · 无法判断内容是否更新」，不静默冒充「已通过」。
 */
const isLessonVersionChecked = (lessonId) => {
  const id = toText(lessonId)
  if (!id) return false
  return isVersionCheckable(reviewRecords.value.get(id) || null, reviewVersions.value.get(id))
}

/* ---- 复审通知（管理员「已按意见处理」后留给老师的说明）----
 * 一次拿全书，和 /summary 并行、互不阻塞；接口不在或表没建时静默为零，
 * 页面照常渲染，最多是没有紫点。
 */
const {
  hasUnreadFor: hasUnreadNoticeFor,
  unreadCountForType: unreadNoticeCountForType,
  load: loadReviewNotices
} = useReviewNotices({ bookId: reviewBookId, contentType: 'card' })

/** 本书知识卡片里未读的复审通知条数（汇总条上的紫色药丸） */
const cardNoticeCount = computed(() => unreadNoticeCountForType('card'))

/** 项目标题上的计数（待复核 / 待审核），没有待办时返回空串 */
const getUnitReviewCount = (unit) => {
  const ids = (unit?.lessonList || [])
    .filter((lesson) => hasCardData(lesson.id))
    .map((lesson) => toText(lesson.id))
  if (!ids.length) return ''
  return formatUnitReviewCount(countReviewsForIds(ids))
}

/**
 * 面板里刚提交过审核：立刻刷新角标 / 项目计数 / 汇总条。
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
  const container = catalogRef.value
  const card = container?.querySelector(`[data-lesson-id="${targetId}"]`) || null
  if (!card) return
  if (typeof card.scrollIntoView === 'function') {
    card.scrollIntoView({ behavior: 'smooth', block: 'center' })
  }
  highlightedLessonId.value = targetId
  setTimeout(() => {
    if (highlightedLessonId.value === targetId) highlightedLessonId.value = ''
  }, 1500)
}

// 移动端目录抽屉状态，只影响展示，不参与课程业务逻辑
const openCatalog = () => {
  isCatalogOpen.value = true
}

const closeCatalog = () => {
  isCatalogOpen.value = false
}

// 加载目录数据
const loadCatalog = async () => {
  try {
    const catalogPath = getCatalogPath()
    if (catalogPath) {
      catalog.value = await loadJsonConfig(catalogPath)
    }
  } catch (error) {
    console.error('加载目录失败:', error)
    message.error('加载目录失败')
  }
}

const checkCardDataAvailability = async () => {
  catalogError.value = ''
  availableCardData.value = new Set()
  try {
    const ids = await getAvailableContentIds(reviewBookId.value, 'card')
    if (ids !== null) {
      availableCardData.value = new Set(ids)
      return
    }
    await probeCardDataFiles()
  } catch (error) {
    catalogError.value = '知识卡片目录加载失败，请重试'
    console.warn('知识卡片目录加载失败:', error)
  }
}

/** 兜底：清单拿不到时，才逐课探测（行为与改造前一致） */
const probeCardDataFiles = async () => {
  const availableIds = new Set()

  // 遍历所有课程，检查对应的JSON文件是否存在
  for (const unit of catalog.value.unitList || []) {
    for (const lesson of unit.lessonList || []) {
      try {
        const cardPath = getCardDataPath(lesson.id)
        if (cardPath) {
          await loadJsonConfig(cardPath)
          availableIds.add(String(lesson.id))
        }
      } catch (error) {
        console.warn(`未找到卡片数据: ${lesson.id}.json`)
      }
    }
  }

  availableCardData.value = availableIds
  console.log('可用的卡片数据（逐课探测）:', Array.from(availableIds))
}

// 检查课程是否有对应的卡片数据
const hasCardData = (lessonId) => {
  return availableCardData.value.has(String(lessonId))
}

// 计算总任务数
const totalLessons = computed(() => {
  return catalog.value.unitList?.reduce((total, unit) => {
    return total + (unit.lessonList?.length || 0)
  }, 0) || 0
})

// 获取单元图标
const getUnitIcon = (index) => {
  const icons = ['🚁', '🔧', '📹', '🌾', '🗺️', '📊', '🚨']
  return icons[index] || '📚'
}

// 获取单元分类
const getUnitCategory = (name) => {
  if (name.includes('基础知识')) return '基础理论'
  if (name.includes('装调检修')) return '技术实践'
  if (name.includes('航拍')) return '应用技能'
  if (name.includes('植保')) return '行业应用'
  if (name.includes('测绘')) return '专业应用'
  if (name.includes('救援')) return '特殊应用'
  return '综合学习'
}

const selectTask = (lesson, unit) => {
  selectedTask.value = lesson
  console.log(`选中任务: ${lesson.name} (来自 ${unit.name})`)
}

const showTaskDetail = async (lesson, unit) => {
  // 检查是否有对应的卡片数据
  if (!hasCardData(lesson.id)) {
    message.warning('该卡片数据暂未开放，敬请期待！')
    return
  }
  
  selectedTask.value = lesson
  selectedTaskDetail.value = { lesson, unit }
  // 先清空上一课数据，避免审核面板短暂使用旧内容计算版本号
  taskDetailData.value = null
  taskError.value = ''
  taskLoading.value = true
  closeCatalog()

  // 老师刚在右侧面板里提交过审核：切课时顺手刷一次角标与汇总条，
  // 否则刚审完的课时要刷新整页才会变色。非审核角色在 load 内部直接返回，不会发请求。
  loadReviewMarkers({ force: true }).catch(() => null)
  
  // 动态加载对应的JSON数据文件
  try {
    const cardPath = getCardDataPath(lesson.id)
    if (cardPath) {
      const cardJson = await loadJsonConfig(cardPath)
      taskDetailData.value = cardJson
      // 打开哪一课就算哪一课的版本号：目录角标只需要「当前课时 + 有审核记录的那几课」，
      // 不必为了这个把全书正文读一遍。有记录但没打开过的课时，角标会显示
      // 「无内容版本 · 无法判断内容是否更新」，而不是假装「已通过」。
      setCardVersion(lesson.id, computeContentVersion('card', cardJson))
      console.log('加载的任务数据:', taskDetailData.value)
    }
  } catch (error) {
    console.warn(`未找到任务数据文件: ${lesson.id}.json`)
    taskDetailData.value = null
    taskError.value = '知识卡片加载失败，请重试'
    message.error('加载卡片数据失败')
  } finally {
    taskLoading.value = false
  }
}

/** 写入某一课的内容版本号（Map 是响应式 ref，必须整体替换才能触发角标重算） */
const setCardVersion = (lessonId, version) => {
  const id = toText(lessonId)
  if (!id) return
  const next = new Map(cardVersions.value)
  if (version) next.set(id, version)
  else next.delete(id)
  cardVersions.value = next
}

// 处理禁用卡片的点击事件
const handleDisabledCardClick = (lesson) => {
  message.info(`「${lesson.name}」卡片数据暂未开放，敬请期待！`)
}

// 获取无人机卡片的样式类名
const getDroneCardClass = (index) => {
  const classes = ['drone-fixed-wing', 'drone-helicopter', 'drone-multirotor']
  return classes[index] || 'drone-default'
}

const getTaskNumber = (lesson, unit) => {
  // 根据项目和任务生成编号
  const unitIndex = catalog.value.unitList.findIndex(u => u.id === unit.id) + 1
  const lessonIndex = unit.lessonList.findIndex(l => l.id === lesson.id) + 1
  return `${unitIndex}.${lessonIndex}`
}

const startLearning = (lesson, unit) => {
  // 检查是否有对应的卡片数据
  if (!hasCardData(lesson.id)) {
    message.warning('暂未链接教材，敬请期待')
    return
  }
  
  message.success(`开始学习：${lesson.name}`)
  console.log(`开始学习: ${lesson.name} (${unit.name})`)
  // 这里可以跳转到具体的学习页面
  // router.push(`/lesson/${lesson.id}`)
}

const askAI = (lesson, unit) => {
  // 检查是否有对应的卡片数据
  if (!hasCardData(lesson.id)) {
    message.warning('该卡片数据暂未开放，敬请期待！')
    return
  }
  const bookId = bookStore.currentBookId || localStorage.getItem('currentBookId')
  if (!bookId) {
    message.error('请先选择书籍')
    return
  }
  // 跳转到聊天页面并预填充问题
  const question = `请详细介绍"${lesson.name}"的相关知识点和学习要点，这是"${unit.name}"中的一个任务`
  router.push({ path: `/chat/${bookId}`, query: { question } })
}

onMounted(async () => {
  // 组件挂载时的初始化逻辑
  await loadCatalog()
  console.log('课程目录加载完成:', catalog.value)
  
  // 检查卡片数据可用性
  await checkCardDataAvailability()

  // 拉一次本书的审核汇总（拿不到就静默跳过，不影响任何内容浏览）
  loadReviewMarkers().catch(() => null)
})
</script>

<style scoped>
/*
 * 目录侧栏与知识详情页保持同一套阅读型视觉语言：白底、细分隔线、克制的蓝色选中态。
 * 这里只调整表现层，不改变模板绑定、事件或业务逻辑。
 */
.knowledge-cards-container {
  --ink: #030b1a;
  --text: #495366;
  --subtle: #818999;
  --muted: #a2abbd;
  --line: #ebeef5;
  --surface: #f5f7fa;
  --primary: #258aff;
  --primary-soft: #e9f3ff;
  height: 100vh;
  height: 100dvh;
  display: flex;
  flex-direction: column;
  color: var(--ink);
  background: var(--surface);
  font-family: 'PingFang SC', 'Microsoft YaHei', -apple-system, BlinkMacSystemFont,
    'Segoe UI', sans-serif;
  -webkit-font-smoothing: antialiased;
}

/* 移动端目录工具栏与抽屉控件默认隐藏 */
.mobile-catalog-bar,
.catalog-backdrop,
.catalog-close {
  display: none;
}

.course-overview-content {
  min-width: 0;
}

.main-layout {
  position: relative;
  flex: 1;
  display: flex;
  min-height: 0;
  height: calc(100vh - 80px);
  gap: 12px;
  padding: 12px;
  background:
    radial-gradient(circle at 12% 0%, rgba(224, 239, 255, 0.72), transparent 30%),
    linear-gradient(135deg, #f6f9fd 0%, #eef4fb 100%);
}

/* 课程概览：作为目录的标题栏，而不是一张独立营销卡片 */
.course-overview {
  flex: 0 0 auto;
  padding: 16px 12px 14px;
  background: linear-gradient(105deg, #ffffff 0%, #f7fbff 100%);
  border-bottom: 1px solid var(--line);
}

.course-title {
  margin: 0 0 5px;
  overflow: hidden;
  color: var(--ink);
  font-size: 18px;
  font-weight: 600;
  line-height: 26px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.course-description {
  margin: 0;
  color: var(--subtle);
  font-size: 12px;
  line-height: 20px;
}

.projects-container {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 4px 0 16px;
}

/* 项目本身不再使用大圆角和阴影，层级由留白与分隔线建立 */
.project-section {
  --project-color: #258aff;
  --project-soft: #e9f3ff;
  padding: 0;
  overflow: hidden;
  background: #fff;
  border: 1px solid #edf1f7;
  border-radius: 8px;
  box-shadow: 0 1px 3px rgba(47, 77, 114, 0.03);
}

.project-section:nth-child(3n + 2) {
  --project-color: #7b61ff;
  --project-soft: #f0edff;
}

.project-section:nth-child(3n + 3) {
  --project-color: #12a889;
  --project-soft: #e8f8f4;
}

.project-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 56px;
  gap: 10px;
  padding: 10px 12px;
  background: linear-gradient(90deg, var(--project-soft), rgba(255, 255, 255, 0.75) 72%);
  border-bottom: 1px solid var(--line);
}

.project-info {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 10px;
}

.project-icon {
  display: flex;
  flex: 0 0 34px;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  color: var(--project-color);
  background: var(--project-soft);
  border: 1px solid color-mix(in srgb, var(--project-color) 12%, transparent);
  border-radius: 8px;
  box-shadow: none;
  font-size: 18px;
  line-height: 1;
}

.project-details {
  min-width: 0;
  flex: 1;
}

.project-title {
  margin: 0 0 2px;
  overflow: hidden;
  color: var(--ink);
  font-size: 14px;
  font-weight: 600;
  line-height: 21px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.project-description {
  margin: 0;
  color: var(--subtle);
  font-size: 12px;
  line-height: 18px;
}

.project-tag {
  flex: 0 0 auto;
  padding: 3px 7px;
  color: var(--project-color);
  background: var(--project-soft);
  border-radius: 4px;
  font-size: 11px;
  font-weight: 500;
  line-height: 18px;
}
.project-header-right {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 6px;
}
/* 项目标题上的「待复核 / 待审核」计数，没有待办时不渲染 */
.unit-review-count {
  color: #7c3aed;
  font-size: 11px;
  font-weight: 500;
  line-height: 18px;
  white-space: nowrap;
}
.review-summary-slot {
  flex: 0 0 auto;
  padding: 8px 12px 0;
  background: linear-gradient(105deg, #ffffff 0%, #f7fbff 100%);
}

/* 任务改为纵向目录项，避免与右侧文档内容竞争视觉重量 */
.tasks-grid {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 5px 6px 7px;
}

.task-card {
  position: relative;
  display: flex;
  align-items: center;
  min-width: 0;
  gap: 10px;
  padding: 9px 8px;
  background: transparent;
  border: 0;
  border-radius: 6px;
  cursor: pointer;
  transition: background-color 0.18s ease, color 0.18s ease;
}

.task-card:hover {
  background: var(--surface);
  box-shadow: none;
  transform: none;
}

.task-card.active {
  background: var(--primary-soft);
  box-shadow: none;
}

.task-card.active .task-number {
  color: #fff;
  background: var(--primary);
}

.task-card.active .task-title {
  color: var(--primary);
  font-weight: 600;
}

/* 禁用状态保留原有可用性反馈，仅减弱视觉 */
.task-card.disabled {
  background: transparent;
  border: 0;
  cursor: not-allowed;
  opacity: 0.55;
}

.task-card.disabled:hover {
  background: transparent;
  box-shadow: none;
  transform: none;
}

.task-card.disabled .task-number {
  color: var(--subtle);
  background: #eef0f4;
}

.task-card.disabled .task-title {
  color: var(--subtle);
}

.task-card.disabled .task-path {
  color: var(--muted);
}

.disabled-indicator {
  font-size: 13px;
  line-height: 1;
  opacity: 0.75;
}

.task-header {
  display: flex;
  flex: 0 0 24px;
  align-items: center;
  justify-content: center;
  margin: 0;
}

.task-number {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  color: var(--primary);
  background: #f0f6ff;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
}

.task-status {
  display: flex;
  align-items: center;
  justify-content: center;
  margin-left: 3px;
}

.task-actions {
  display: flex;
  gap: 4px;
  opacity: 0;
  transition: opacity 0.18s ease;
}

.task-card:hover .task-actions {
  opacity: 1;
}

.task-content {
  min-width: 0;
  flex: 1;
}

.task-title {
  margin: 0 0 2px;
  overflow: hidden;
  color: var(--text);
  font-size: 13px;
  font-weight: 400;
  line-height: 20px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 审核角标靠右，不挤占标题空间 */
.task-review-badge {
  flex: 0 0 auto;
  margin-left: auto;
}
/* 汇总条「定位」后的短暂高亮，1.5s 后由脚本移除 */
.task-card.review-highlight {
  background: #f3e8ff;
  box-shadow: inset 0 0 0 1px rgba(124, 58, 237, 0.45);
}

.task-path {
  margin: 0;
  overflow: hidden;
  color: var(--muted);
  font-size: 11px;
  line-height: 16px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 左侧面板：与右侧详情共用白色阅读底，不增加左边框 */
.left-panel {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 0;
  padding: 0 12px 20px;
  overflow-y: auto;
  background: rgba(255, 255, 255, 0.96);
  border: 0;
  border-radius: 10px;
  box-shadow: 0 4px 18px rgba(47, 77, 114, 0.07);
}

/* 右侧面板 */
.right-panel {
  width: 816px;
  min-width: 0;
  background: #fff;
  border: 0;
  border-radius: 10px;
  overflow-y: auto;
  position: relative;
  box-shadow: 0 4px 18px rgba(47, 77, 114, 0.07);
}

/* 空状态样式 */
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 100%;
  padding: 40px;
  color: var(--subtle);
  text-align: center;
}

.empty-icon {
  margin-bottom: 20px;
  font-size: 64px;
  opacity: 0.5;
}

.empty-state h3 {
  margin: 0 0 8px;
  color: var(--text);
  font-size: 18px;
}

.empty-state p {
  margin: 0;
  color: var(--subtle);
  font-size: 14px;
}

/* 中等屏幕保留上下双窗格，避免目录与详情横向拥挤。 */
@media (min-width: 769px) and (max-width: 1024px) {
  .main-layout {
    min-height: 0;
    height: auto;
    flex: 1;
    flex-direction: column;
    gap: 10px;
    padding: 10px;
    overflow: hidden;
  }

  .left-panel {
    width: 100%;
    min-height: 220px;
    max-height: 320px;
    flex: 0 0 34%;
    padding: 0 10px 14px;
    overflow-x: hidden;
    overflow-y: auto;
    overscroll-behavior: contain;
    border-radius: 8px;
    box-shadow: 0 3px 14px rgba(47, 77, 114, 0.06);
    -webkit-overflow-scrolling: touch;
  }

  .course-overview {
    position: sticky;
    z-index: 3;
    top: 0;
    padding: 13px 10px 11px;
  }

  .right-panel {
    width: 100%;
    min-width: 0;
    min-height: 0;
    flex: 1 1 0;
    overflow-x: hidden;
    overflow-y: auto;
    overscroll-behavior: contain;
    border: 0;
    border-radius: 8px;
    -webkit-overflow-scrolling: touch;
  }

  .projects-container {
    gap: 6px;
    padding-bottom: 8px;
  }

  .project-tag {
    display: none;
  }
}

/* 手机端：详情占满主区域，课程目录从左侧滑入。 */
@media (max-width: 768px) {
  .main-layout {
    min-height: 0;
    height: auto;
    flex: 1;
    flex-direction: column;
    gap: 8px;
    padding: 8px;
    overflow: hidden;
  }

  .mobile-catalog-bar {
    display: flex;
    min-width: 0;
    flex: 0 0 44px;
    align-items: center;
    gap: 10px;
    padding: 5px 8px 5px 6px;
    background: linear-gradient(105deg, #ffffff 0%, #f2f7ff 100%);
    border: 1px solid #e5eef9;
    border-radius: 9px;
    box-shadow: 0 3px 12px rgba(47, 77, 114, 0.05);
  }

  .catalog-trigger {
    display: inline-flex;
    min-height: 34px;
    flex: 0 0 auto;
    align-items: center;
    gap: 7px;
    padding: 5px 10px;
    color: var(--primary);
    background: var(--primary-soft);
    border: 0;
    border-radius: 6px;
    cursor: pointer;
    font: inherit;
    font-size: 13px;
    font-weight: 600;
    line-height: 20px;
    -webkit-tap-highlight-color: transparent;
  }

  .catalog-trigger:active {
    background: #dcecff;
  }

  .catalog-trigger:focus-visible,
  .catalog-close:focus-visible {
    outline: 2px solid var(--primary);
    outline-offset: 2px;
  }

  .catalog-menu-icon {
    display: flex;
    width: 15px;
    flex-direction: column;
    gap: 3px;
  }

  .catalog-menu-icon span {
    width: 15px;
    height: 1.5px;
    background: currentColor;
    border-radius: 2px;
  }

  .current-task-name {
    min-width: 0;
    margin: 0;
    overflow: hidden;
    color: var(--text);
    font-size: 12px;
    line-height: 20px;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .catalog-backdrop {
    position: absolute;
    z-index: 20;
    inset: 0;
    display: block;
    padding: 0;
    visibility: hidden;
    background: rgba(3, 11, 26, 0.34);
    border: 0;
    opacity: 0;
    pointer-events: none;
    transition: opacity 0.22s ease, visibility 0s linear 0.22s;
  }

  .catalog-backdrop.visible {
    visibility: visible;
    opacity: 1;
    pointer-events: auto;
    transition-delay: 0s;
  }

  .left-panel {
    position: absolute;
    z-index: 30;
    inset: 0 auto 0 0;
    width: min(88vw, 360px);
    min-height: 0;
    max-height: none;
    flex: none;
    padding: 0 8px 16px;
    overflow-x: hidden;
    overflow-y: auto;
    overscroll-behavior: contain;
    background: #fff;
    border: 0;
    border-radius: 0 10px 10px 0;
    box-shadow: 12px 0 32px rgba(32, 51, 78, 0.18);
    visibility: hidden;
    transform: translateX(-102%);
    transition: transform 0.24s ease, visibility 0s linear 0.24s;
    pointer-events: none;
    -webkit-overflow-scrolling: touch;
  }

  .left-panel.open {
    visibility: visible;
    transform: translateX(0);
    transition-delay: 0s;
    pointer-events: auto;
  }

  .course-overview {
    position: sticky;
    z-index: 3;
    top: 0;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    padding: 14px 8px 12px;
  }

  .catalog-close {
    display: inline-flex;
    width: 32px;
    height: 32px;
    flex: 0 0 32px;
    align-items: center;
    justify-content: center;
    padding: 0;
    color: var(--subtle);
    background: var(--surface);
    border: 0;
    border-radius: 6px;
    cursor: pointer;
    font: inherit;
    font-size: 22px;
    font-weight: 300;
    line-height: 1;
    -webkit-tap-highlight-color: transparent;
  }

  .course-title {
    margin-bottom: 2px;
    font-size: 16px;
    line-height: 23px;
  }

  .course-description {
    line-height: 18px;
  }

  .projects-container {
    gap: 6px;
    padding-bottom: 8px;
  }

  .project-tag {
    display: none;
  }

  .project-header {
    min-height: 48px;
    padding: 7px 8px;
  }

  .project-info {
    gap: 8px;
  }

  .project-icon {
    flex-basis: 30px;
    width: 30px;
    height: 30px;
    border-radius: 6px;
    font-size: 16px;
  }

  .project-title {
    font-size: 13px;
    line-height: 19px;
  }

  .project-description {
    font-size: 11px;
    line-height: 16px;
  }

  .tasks-grid {
    gap: 1px;
    padding: 3px 2px 5px;
  }

  .task-card {
    min-height: 44px;
    gap: 8px;
    padding: 7px 6px;
  }

  .task-header {
    flex-basis: 22px;
  }

  .task-number {
    width: 22px;
    height: 22px;
    flex-basis: 22px;
    border-radius: 5px;
    font-size: 10px;
  }

  .task-title {
    margin-bottom: 0;
    font-size: 12px;
    line-height: 18px;
  }

  .task-path {
    font-size: 10px;
    line-height: 14px;
  }

  .right-panel {
    width: 100%;
    min-width: 0;
    min-height: 0;
    flex: 1 1 0;
    overflow-x: hidden;
    overflow-y: auto;
    overscroll-behavior: contain;
    border: 0;
    border-radius: 6px;
    -webkit-overflow-scrolling: touch;
  }

  .empty-state {
    min-height: 100%;
    padding: 24px 16px;
  }

  .empty-icon {
    margin-bottom: 12px;
    font-size: 44px;
  }
}

@media (max-width: 480px) {
  .main-layout {
    gap: 6px;
    padding: 6px;
  }

  .mobile-catalog-bar {
    flex-basis: 42px;
    padding: 4px;
  }

  .catalog-trigger {
    min-height: 34px;
    padding-inline: 9px;
  }

  .left-panel {
    width: min(90vw, 340px);
  }
}

/* 滚动条样式 */
.left-panel::-webkit-scrollbar,
.right-panel::-webkit-scrollbar {
  width: 6px;
}

.left-panel::-webkit-scrollbar-track,
.right-panel::-webkit-scrollbar-track {
  background: transparent;
}

.left-panel::-webkit-scrollbar-thumb,
.right-panel::-webkit-scrollbar-thumb {
  background: #d8dee8;
  border-radius: 3px;
}

.left-panel::-webkit-scrollbar-thumb:hover,
.right-panel::-webkit-scrollbar-thumb:hover {
  background: #b8c3d2;
}

@media (prefers-reduced-motion: reduce) {
  .task-card,
  .task-actions {
    transition: none;
  }
}

.header-edit-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>
