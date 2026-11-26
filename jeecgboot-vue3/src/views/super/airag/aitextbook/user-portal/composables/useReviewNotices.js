/**
 * 复审通知（review_notices）的前端状态
 *
 * 业务背景：
 *   老师提了修改意见、管理员改完内容之后，老师并不知道「可以去复审了」。
 *   通知就是管理员说的一句话：「我按你的意见改了，请复审」。
 *   它不带任何状态字段、不能被撤回、也没有「已解决」标记 —— 只追加一行，
 *   剩下的判断交给老师这边：把「有没有通知」和「内容版本有没有变」交叉核对
 *   （见 resolveNoticeCrossCheck）。
 *
 * 三条关键约束：
 *   1. 通知拉不到（接口没上线 / 表没建 / 网络抖动）时必须安静降级：
 *      不抛错、不弹提示、不显示红点，内容页照常可用。
 *   2. 已读状态只存在本机 localStorage（后端没有已读表），
 *      读写全部 try/catch —— 隐私模式 / 存储被禁用也只是「每次都算未读」，不能报错。
 *   3. 一次只关心一本书：状态放在模块级单例里，同一页面多个组件
 *      （汇总条 / 课时角标 / 悬浮入口 / 弹层）共用一份数据，只发一次请求。
 */

import { computed, reactive, unref, watch } from 'vue'
import {
  fetchReviewNotices,
  formatNoticeTime,
  getReviewUnavailableReason,
  isReviewAvailable,
  reviewBackend
} from '/@/views/super/airag/aitextbook/user-portal/adapters/reviewService'
import { STALE_HINT } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewMarkers'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import { toText } from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'

/** 已读游标在 localStorage 里的键前缀；后面拼 username，避免同机多账号串读 */
export const NOTICE_SEEN_KEY_PREFIX = 'aibook:review-notice-seen:v1'

/**
 * 交叉核对结论（本规格的核心体验）
 *
 *   有通知 + 内容已变 → revised     「管理员已按意见修改并请复审」
 *   有通知 + 内容没变 → unverified  「管理员已通知复审，但内容版本没变…」
 *   无通知 + 内容已变 → staleOnly   沿用既有的紫色「内容已更新」
 *   无通知 + 内容没变 → null        什么都不显示
 */
export const NOTICE_CROSS_CHECK = Object.freeze({
  revised: {
    key: 'revised',
    tone: 'success',
    label: '管理员已按意见修改并请复审',
    hint: '内容版本已变化，可以和现有内容对照再审一次'
  },
  unverified: {
    key: 'unverified',
    tone: 'warning',
    // 不要把原因写死成「可能还在上传」：管理员漏改、改错文件、改了但没重新生成版本号，
    // 都会落到这一档。文案只陈述事实（版本没变），把排查方向留给老师自己判断。
    label: '管理员已通知复审，但内容版本未变 —— 建议确认是否已改到正文后再复审',
    hint: '可以问一下管理员改的是哪一处；内容版本没变，说明系统没看到正文变化'
  },
  staleOnly: {
    key: 'stale',
    tone: 'stale',
    label: '内容已更新',
    hint: STALE_HINT
  }
})

/**
 * 交叉核对：只有「确有通知」时才给出前两行结论；
 * 没有通知时返回第三种（内容已变）或 null（什么都没变，沿用既有的角标逻辑）。
 *
 * @param {{hasNotice?: boolean, isStale?: boolean}} params
 * @returns {{key: string, tone: string, label: string, hint?: string} | null}
 */
export function resolveNoticeCrossCheck({ hasNotice = false, isStale = false } = {}) {
  if (hasNotice) return isStale ? NOTICE_CROSS_CHECK.revised : NOTICE_CROSS_CHECK.unverified
  return isStale ? NOTICE_CROSS_CHECK.staleOnly : null
}

/** 通知列表：标签文案（复审通知 / 未读条数） */
export function formatNoticeSummary(count) {
  const total = Number(count) || 0
  return total > 0 ? `${total} 项待复审` : ''
}

function seenStorageKey(username) {
  return `${NOTICE_SEEN_KEY_PREFIX}:${toText(username) || 'anonymous'}`
}

/** 读本机已读游标：{ [bookId]: 最后已读通知的 createdAt } */
function readSeenMap(username) {
  if (typeof window === 'undefined' || !window.localStorage) return {}
  try {
    const raw = window.localStorage.getItem(seenStorageKey(username))
    if (!raw) return {}
    const parsed = JSON.parse(raw)
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {}
    const map = {}
    for (const [bookId, at] of Object.entries(parsed)) {
      const key = toText(bookId)
      const value = toText(at)
      if (key && value) map[key] = value
    }
    return map
  } catch (error) {
    // 隐私模式 / 存储被禁用 / JSON 被写坏：都当成「没读过」，绝不抛错
    return {}
  }
}

function writeSeenMap(username, map) {
  if (typeof window === 'undefined' || !window.localStorage) return
  try {
    window.localStorage.setItem(seenStorageKey(username), JSON.stringify(map || {}))
  } catch (error) {
    // 存不下就算了，最多下次还显示未读
  }
}

function toTimestamp(value) {
  const text = toText(value)
  if (!text) return NaN
  const time = Date.parse(text)
  return Number.isFinite(time) ? time : NaN
}

/** 单条通知是否未读：createdAt 晚于本机游标（没有游标 = 未读） */
function isUnreadNotice(notice, seenAt) {
  const created = toTimestamp(notice?.createdAt)
  if (!Number.isFinite(created)) return false
  const seen = toTimestamp(seenAt)
  if (!Number.isFinite(seen)) return true
  return created > seen
}

/**
 * 模块级单例：一本书一条通知列表 + 一份已读游标。
 * 多个组件各自调用 useReviewNotices({ bookId }) 时共用这份状态，不会重复请求。
 */
const noticeStore = reactive({
  items: [],
  loadedFor: '',
  loaded: false,
  loading: false,
  missing: false,
  error: '',
  seenKey: '',
  seenMap: {}
})

let inflight = null
let inflightBookId = ''

/**
 * @param {{bookId?: string|import('vue').Ref<string>, contentType?: string|import('vue').Ref<string>}} options
 */
export function useReviewNotices({ bookId, contentType } = {}) {
  const authStore = useAuthStore()

  const currentBookId = computed(() => toText(unref(bookId)))
  const currentType = computed(() => toText(unref(contentType)))

  /** 登录账号变了就换一份已读游标（同一台机器可能先后登录老师和管理员） */
  const syncSeen = () => {
    const username = toText(authStore.currentUser?.username)
    if (noticeStore.seenKey === username) return
    noticeStore.seenKey = username
    noticeStore.seenMap = readSeenMap(username)
  }

  /** 当前这本书的已读游标 */
  const seenAt = computed(() => {
    const key = currentBookId.value
    if (!key) return ''
    return toText(noticeStore.seenMap[key])
  })

  /**
   * 本书通知（newest first）；切换书籍后旧数据一律不外露。
   * 这里对 items 再做一次数组兜底：模板里到处是 `list.length` / `v-for`，
   * 只要有一次拿到 undefined 就会整棵子树渲染失败（连弹层入口都点不出来），不值得赌。
   */
  const notices = computed(() => {
    if (noticeStore.loadedFor !== currentBookId.value) return []
    return Array.isArray(noticeStore.items) ? noticeStore.items : []
  })

  const loading = computed(() => noticeStore.loading && inflightBookId === currentBookId.value)
  const loaded = computed(
    () => noticeStore.loaded && noticeStore.loadedFor === currentBookId.value
  )
  // 表没建 / 接口没上线：界面照常渲染，只是永远没有通知和红点
  const missing = computed(() => noticeStore.missing)
  const error = computed(() => noticeStore.error)
  const latestAt = computed(() => (notices.value.length ? notices.value[0].createdAt : ''))

  const unreadNotices = computed(() => {
    const cursor = seenAt.value
    const list = notices.value
    return (Array.isArray(list) ? list : []).filter((notice) => isUnreadNotice(notice, cursor))
  })

  /** 全书未读通知数（不分内容类型）：老师看的是「这本书有没有东西要我复审」 */
  const unreadCount = computed(() => unreadNotices.value.length)
  const hasUnread = computed(() => unreadCount.value > 0)

  /** 按内容类型收窄的未读条数（页面内需要更精确提示时用） */
  const unreadCountForType = (type) => {
    const target = toText(type)
    const cursor = seenAt.value
    const list = Array.isArray(notices.value) ? notices.value : []
    return list.filter(
      (notice) =>
        (!target || notice.contentType === target) && isUnreadNotice(notice, cursor)
    ).length
  }

  /** 某个课时（contentId）相关的通知，newest first */
  const noticesFor = (contentId, options = {}) => {
    const target = toText(contentId)
    if (!target) return []
    const type = toText(options.contentType) || currentType.value
    const list = Array.isArray(notices.value) ? notices.value : []
    return list.filter((notice) => {
      if (notice.contentId !== target) return false
      return type ? notice.contentType === type : true
    })
  }

  const latestNoticeFor = (contentId, options = {}) => noticesFor(contentId, options)[0] || null

  /** 该课时（contentId）的未读通知条数（课时角标 / 悬浮入口的「N 项待复审」用它） */
  const unreadCountFor = (contentId, options = {}) => {
    const cursor = seenAt.value
    return noticesFor(contentId, options).filter((notice) => isUnreadNotice(notice, cursor)).length
  }

  /** 该课时是否有未读通知 */
  const hasUnreadFor = (contentId, options = {}) => unreadCountFor(contentId, options) > 0

  /**
   * 该课时最近一条通知的交叉核对结论（有没有通知 × 内容版本变没变）。
   *
   * 书级目标（`book:type:global`）一律返回 null：它的 contentVersion 按设计就是空串，
   * 不参与「内容已更新」判断，所以既不该算进 stale，也不能因为「没有版本号」
   * 就误报黄色「内容版本没变」—— 书级只展示通知本身。
   */
  const crossCheckFor = (contentId, options = {}) => {
    const target = toText(contentId)
    if (!target || target.endsWith(':global')) return null
    return resolveNoticeCrossCheck({
      hasNotice: noticesFor(target, options).length > 0,
      isStale: Boolean(options.isStale)
    })
  }

  /**
   * 标记已读：把本书已读游标推进到「这些通知里最新的一条」。
   * 传 contentId = 只推进与该课时相关的通知（别的课时若更新仍保持未读）；
   * 不传 = 本书全部标为已读。
   * 游标只前进不后退，避免重复打开旧弹层把已读状态弄回去。
   */
  const markSeen = ({ contentId, contentType: type } = {}) => {
    syncSeen()
    const key = currentBookId.value
    if (!key) return
    const scoped = toText(contentId) ? noticesFor(contentId, { contentType: type }) : notices.value
    if (!scoped.length) return

    const latest = scoped.reduce(
      (acc, notice) => {
        const time = toTimestamp(notice.createdAt)
        return Number.isFinite(time) && time > acc.time ? { time, at: notice.createdAt } : acc
      },
      { time: Number.NEGATIVE_INFINITY, at: '' }
    )
    if (!latest.at) return

    const current = toTimestamp(noticeStore.seenMap[key])
    if (Number.isFinite(current) && current >= latest.time) return

    noticeStore.seenMap = { ...noticeStore.seenMap, [key]: latest.at }
    writeSeenMap(noticeStore.seenKey, noticeStore.seenMap)
  }

  const reset = () => {
    noticeStore.items = []
    noticeStore.loaded = false
    noticeStore.loadedFor = ''
    noticeStore.missing = false
    noticeStore.error = ''
  }

  /**
   * 拉本书通知。force=true 强制刷新（管理员刚发完通知）；
   * 默认同一本书只拉一次。
   */
  const load = ({ force = false } = {}) => {
    const key = currentBookId.value
    if (!key) return Promise.resolve(null)
    if (!authStore.isReviewRole || !isReviewAvailable()) {
      reset()
      return Promise.resolve(null)
    }
    if (!force && noticeStore.loaded && noticeStore.loadedFor === key) return Promise.resolve(null)
    if (inflight) return inflight

    noticeStore.loading = true
    noticeStore.error = ''
    inflightBookId = key
    inflight = (async () => {
      try {
        const data = await fetchReviewNotices({ bookId: key })
        // 期间切了书：丢掉旧结果，等新书自己的请求
        if (currentBookId.value !== key) return null
        noticeStore.items = Array.isArray(data?.items) ? data.items : []
        noticeStore.missing = data.missing
        noticeStore.error = data.error
        noticeStore.loadedFor = key
        // 接口没上线（404 / 网络失败）时不置 loaded，下次进页面再试一次
        noticeStore.loaded = !data.error
      } catch (e) {
        // 通知是锦上添花：任何异常都只体现在 error 上，界面不受影响
        noticeStore.items = []
        noticeStore.missing = false
        noticeStore.loaded = false
        noticeStore.error = toText(e?.message)
      } finally {
        noticeStore.loading = false
        inflight = null
        inflightBookId = ''
      }
      return noticeStore.items
    })()
    return inflight
  }

  /** 账号变化：换游标 + 重新拉（不同角色可见范围不同） */
  watch(
    () => toText(authStore.currentUser?.username),
    () => {
      syncSeen()
      noticeStore.loadedFor = ''
      noticeStore.loaded = false
      load()
    },
    { immediate: true }
  )

  /** 换书：清掉旧书数据再拉 */
  watch(currentBookId, () => {
    reset()
    load()
  })

  // 首屏健康检查是异步的：探测通过后补一次加载，
  // 否则「进页面时后端还在探测中」会导致永远没有通知/红点。
  watch(
    () => [reviewBackend.checked, reviewBackend.ok, authStore.isReviewRole],
    () => {
      if (isReviewAvailable() && authStore.isReviewRole) load()
    },
    { immediate: true }
  )

  return {
    notices,
    loading,
    loaded,
    missing,
    error,
    latestAt,
    // 未读
    unreadNotices,
    unreadCount,
    hasUnread,
    unreadCountFor,
    unreadCountForType,
    // 查询
    noticesFor,
    latestNoticeFor,
    hasUnreadFor,
    crossCheckFor,
    // 已读 / 加载
    markSeen,
    load,
    reset,
    // 工具
    formatNoticeTime,
    unavailableReason: getReviewUnavailableReason
  }
}
