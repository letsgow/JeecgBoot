import { defineStore } from 'pinia'
import { ref, computed } from 'vue'

/**
 * 读取 localStorage 里缓存的书籍元数据。
 * 只有「存的 bookId 与要用的 bookId 一致」才返回，避免把上一本书的元数据串过来。
 * 隐私模式下 localStorage 会抛异常，一律吞掉当作没有缓存。
 */
function readStoredMetadata(bookId) {
  try {
    const storedId = localStorage.getItem('currentBookId')
    if (!storedId || String(storedId) !== String(bookId)) return null
    const raw = localStorage.getItem('currentBookMetadata')
    if (!raw) return null
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' ? parsed : null
  } catch (error) {
    return null
  }
}

/**
 * 书籍全局状态管理
 * 用于管理当前选中的书籍信息
 */
export const useBookStore = defineStore('book', () => {
  // 当前选中的书籍ID
  const currentBookId = ref(null)
  
  // 当前书籍的元数据
  const currentBookMetadata = ref(null)
  
  // 设置当前书籍
  const setCurrentBook = (bookId, metadata = null) => {
    const previousId = currentBookId.value
    currentBookId.value = bookId

    /*
     * 元数据的三条规则（踩过的坑，别简化）：
     *
     * 1) 显式传了 metadata → 直接用，并写进 localStorage。
     * 2) 没传 metadata，但 localStorage 里存的正是这本书 → 复用它。
     *    为什么必须这样做：路由守卫先用地址栏里的 bookId 调 setCurrentBook(bookId) 同步 store，
     *    之后「store 里没有 bookId 才 restoreFromStorage()」那个兜底分支就再也不会进——
     *    结果新标签页打开后 store.currentBookMetadata 恒为 null（localStorage 里明明有）。
     * 3) 换了一本书且没给新元数据 → 必须清空，否则会把上一本书的标题/作者带到新书上。
     */
    if (metadata) {
      currentBookMetadata.value = metadata
    } else if (!previousId || previousId === bookId) {
      const restored = readStoredMetadata(bookId)
      if (restored) currentBookMetadata.value = restored
      else if (previousId && previousId !== bookId) currentBookMetadata.value = null
    } else {
      currentBookMetadata.value = null
    }

    // 保存到 localStorage，方便刷新后恢复
    if (bookId) {
      localStorage.setItem('currentBookId', bookId)
      if (metadata) {
        localStorage.setItem('currentBookMetadata', JSON.stringify(metadata))
      }
    }
  }
  
  // 获取当前书籍数据路径
  const getBookDataPath = computed(() => {
    if (!currentBookId.value) return null
    return `//textbook-covers/${currentBookId.value}`
  })
  
  // 清空当前书籍
  const clearCurrentBook = () => {
    currentBookId.value = null
    currentBookMetadata.value = null
    localStorage.removeItem('currentBookId')
    localStorage.removeItem('currentBookMetadata')
  }
  
  // 从 localStorage 恢复书籍信息
  const restoreFromStorage = () => {
    const savedBookId = localStorage.getItem('currentBookId')
    const savedMetadata = localStorage.getItem('currentBookMetadata')
    
    if (savedBookId) {
      currentBookId.value = savedBookId
      if (savedMetadata) {
        try {
          currentBookMetadata.value = JSON.parse(savedMetadata)
        } catch (e) {
          console.error('解析书籍元数据失败:', e)
        }
      }
    }
  }
  
  // 重置状态（返回书籍列表时使用）
  const $reset = () => {
    clearCurrentBook()
  }
  
  return {
    currentBookId,
    currentBookMetadata,
    getBookDataPath,
    setCurrentBook,
    clearCurrentBook,
    restoreFromStorage,
    $reset
  }
})
