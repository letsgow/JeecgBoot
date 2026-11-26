import { defineStore } from 'pinia'
import { ref, computed, watch } from 'vue'
import { useBookStore } from '/@/views/super/airag/aitextbook/user-portal/stores/book'
import { getCatalogPath, loadJsonConfig, graphFileExists } from '/@/views/super/airag/aitextbook/user-portal/adapters/bookDataLoader'

export const useKnowledgeGraphStore = defineStore('knowledgeGraph', () => {
  // 状态
  const selectedLessonId = ref(null)
  const selectedLesson = ref(null)
  const graphData = ref(null)
  const isLoading = ref(false)
  const error = ref(null)
  const availableGraphLessonIds = ref([])
  const bookStore = useBookStore()

  // 计算属性
  const hasGraphData = computed(() => {
    return graphData.value && graphData.value.nodes && graphData.value.nodes.length > 0
  })

  // 动态：根据当前书籍的catalog与graph目录计算可用课程ID
  const availableLessons = computed(() => {
    return availableGraphLessonIds.value
  })

  // 初始化与监听书籍切换
  async function refreshAvailableLessons() {
    try {
      const bookId = bookStore.currentBookId
      if (!bookId) {
        availableGraphLessonIds.value = []
        return
      }
      const catalogPath = getCatalogPath()
      if (!catalogPath) {
        availableGraphLessonIds.value = []
        return
      }
      const catalog = await loadJsonConfig(catalogPath)
      const unitList = catalog?.unitList || []
      const lessonIds = []
      for (const unit of unitList) {
        const lessons = unit?.lessonList || []
        for (const lesson of lessons) {
          const idStr = String(lesson.id)
          if (graphFileExists(idStr)) {
            lessonIds.push(idStr)
          }
        }
      }
      availableGraphLessonIds.value = lessonIds
    } catch (e) {
      console.warn('刷新可用课程失败: ', e)
      availableGraphLessonIds.value = []
    }
  }

  watch(() => bookStore.currentBookId, () => {
    refreshAvailableLessons()
  }, { immediate: true })

  // 动作
  const setSelectedLesson = (lesson) => {
    if (lesson && lesson.id) {
      selectedLessonId.value = lesson.id
      selectedLesson.value = lesson
    } else {
      // 如果传入null或无效数据，则清空选择
      selectedLessonId.value = null
      selectedLesson.value = null
    }
  }

  const setGraphData = (data) => {
    graphData.value = data
  }

  const setLoading = (loading) => {
    isLoading.value = loading
  }

  const setError = (err) => {
    error.value = err
  }

  const clearError = () => {
    error.value = null
  }

  const isLessonAvailable = (lessonId) => {
    return availableLessons.value.includes(lessonId)
  }

  // 重置store
  const resetStore = () => {
    selectedLessonId.value = null
    selectedLesson.value = null
    graphData.value = null
    isLoading.value = false
    error.value = null
    availableGraphLessonIds.value = []
  }

  return {
    // 状态
    selectedLessonId,
    selectedLesson,
    graphData,
    isLoading,
    error,
    
    // 计算属性
    hasGraphData,
    availableLessons,
    
    // 动作
    setSelectedLesson,
    setGraphData,
    setLoading,
    setError,
    clearError,
    isLessonAvailable,
    resetStore
  }
})