/**
 * 审核标记（角标 / 计数 / 汇总条）语义的唯一出处
 *
 * 背景：内容正文存在 /textbook-covers/**，审核库里只存「结论 + 内容版本号」。
 * 老师最关心的不是「审过没」，而是「审完之后内容又改了没有」——
 * 打包上传新一代内容后，旧记录还在库里，页面如果直接显示「已通过」就是在撒谎。
 *
 * 因此这里把四态语义收敛成一处：
 *   无记录                                  → pending  待审核  灰
 *   approved 且版本一致（或任一方无版本号） → approved 已通过  绿
 *   revision_required 且版本一致            → revision 需修改  橙
 *   两边版本号都存在但不相等                → stale    内容已更新 紫（最醒目）
 *
 * stale 优先级最高：不论原结论是通过还是需修改，内容一变就升级为「需重新审核」。
 */

import { computed, ref, unref, watch } from 'vue'
import { REVIEW_STATUS, toText } from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'
import { getReviewSummary, isReviewAvailable, reviewBackend } from '/@/views/super/airag/aitextbook/user-portal/adapters/reviewService'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'

/** 四种标记的展示元数据（文案与颜色在此统一定义，组件不要各写一套） */
export const REVIEW_MARKER_META = Object.freeze({
  pending: Object.freeze({ key: 'pending', label: '待审核', color: 'default' }),
  approved: Object.freeze({ key: 'approved', label: '已通过', color: 'green' }),
  revision: Object.freeze({ key: 'revision', label: '需修改', color: 'orange' }),
  stale: Object.freeze({ key: 'stale', label: '内容已更新', color: 'purple' })
})

/** stale 的补充说明：角标 hover / 汇总条里用得到 */
export const STALE_HINT = '内容已更新 · 需重新审核'

/**
 * 由「最新一条审核记录」+「当前内容版本号」推导标记。
 * 任一方缺少版本号时按「版本一致」处理（老记录没有版本号，不能因此把结论降级）。
 *
 * @param {object|null} record 最新审核记录，null 表示从未审核
 * @param {string} currentVersion 当前内容版本号
 * @returns {{key: string, label: string, color: string}}
 */
export function resolveReviewMarker(record, currentVersion) {
  const status = toText(record?.status)
  if (!status) return REVIEW_MARKER_META.pending

  const recordVersion = toText(record?.contentVersion)
  const version = toText(currentVersion)
  if (recordVersion && version && recordVersion !== version) {
    return REVIEW_MARKER_META.stale
  }

  if (status === REVIEW_STATUS.APPROVED) return REVIEW_MARKER_META.approved
  if (status === REVIEW_STATUS.REVISION_REQUIRED) return REVIEW_MARKER_META.revision
  // 未知状态（例如历史遗留值）按待审核处理，宁可多提醒一次
  return REVIEW_MARKER_META.pending
}

/** 是否为「内容已更新」标记 */
export function isStaleMarker(marker) {
  return marker?.key === REVIEW_MARKER_META.stale.key
}

/**
 * 版本号缺失时的提示语。
 *
 * 为什么需要：`resolveReviewMarker` 在「任一侧版本号为空」时按版本一致处理（不能让老记录凭空降级），
 * 这对 2026-10 之前没有版本号的历史记录是对的。但同一规则也会让**本该有版本号却算不出来**的情况
 * （正文文件缺失、书级目标、接口降级）静默显示「已通过」——老师以为内容没变，其实系统根本不知道。
 * 所以这里给界面一把尺子：判断不了就明说判断不了，不要假装一切正常。
 */
export const NO_VERSION_HINT = '无内容版本 · 无法判断内容是否更新'

/**
 * 这条记录的结论是否真的「经过版本核对」。
 *
 * false 的三种来源：
 *   1. 书级（review_level='global'）记录 —— 按设计就没有单一正文可哈希，不参与版本联动；
 *   2. 历史记录没有 contentVersion（版本号机制上线前写的）；
 *   3. 当前页面算不出内容版本（正文缺失 / 接口降级 / 非内容页）。
 * 界面据此在角标 tooltip 里补 NO_VERSION_HINT，把「静默」换成「明说」。
 */
export function isVersionCheckable(record, currentVersion) {
  if (!toText(record?.status)) return false
  return Boolean(toText(record?.contentVersion) && toText(currentVersion))
}

/**
 * 是否还需要老师动一次：待审核 / 内容已更新 / 需修改。
 * 与 countReviewMarkers 的 counts.actionable 口径保持一致（三者相加）。
 */
export function isActionableMarker(marker) {
  return marker?.key === 'pending' || marker?.key === 'stale' || marker?.key === 'revision'
}

/** 计数结构（各处统计口径一致） */
export function emptyReviewCounts() {
  return { pending: 0, approved: 0, revision: 0, stale: 0, total: 0, actionable: 0 }
}

/**
 * 统计一批内容的标记分布。
 * @param {Array<string|number>} ids 内容 ID 列表（决定总数，含从未审核的）
 * @param {Map<string, object>} records contentId → 最新审核记录
 * @param {Map<string, string>} versions contentId → 当前内容版本号
 */
export function countReviewMarkers(ids = [], records = new Map(), versions = new Map()) {
  const counts = emptyReviewCounts()
  const list = Array.isArray(ids) ? ids : Array.from(ids || [])
  const recordMap = toRecordMap(records)
  const versionMap = toVersionMap(versions)
  for (const rawId of list) {
    const contentId = toText(rawId)
    if (!contentId) continue
    const record = recordMap.get(contentId) || null
    const version = versionMap.get(contentId)
    // 既没内容文件、也从未审过：不是「待审核」，只是这门课压根没有这类内容
    if (!record && !toText(version)) continue
    const marker = resolveReviewMarker(record, version)
    counts[marker.key] = (counts[marker.key] || 0) + 1
    counts.total += 1
  }
  // 三种状态都是老师要动手的事：内容变了要重审、没审过要审、被退回要改
  counts.actionable = counts.pending + counts.stale + counts.revision
  return counts
}

/**
 * 汇总条文案。
 * 全部通过 → 淡色「本书审核状态均最新」，不抢视线。
 * 统计 stale（内容已更新）/ pending（待审核）/ revision（需修改）——三者都是老师的待办，
 * 只显示前两个会让「被退回待改的课时」在汇总里凭空消失。
 */
export function formatReviewCounts(counts = {}) {
  const stale = Number(counts.stale) || 0
  const pending = Number(counts.pending) || 0
  const revision = Number(counts.revision) || 0
  const parts = []
  if (stale > 0) parts.push(`${stale} 项待复核`)
  if (pending > 0) parts.push(`${pending} 项待审核`)
  if (revision > 0) parts.push(`${revision} 项需修改`)
  return parts.join(' · ')
}

/**
 * 汇总条配色：取最需要关注的那一档。
 * 内容已更新（紫）> 需修改（橙）> 待审核（蓝）> 全部干净（灰）。
 */
export function resolveReviewTone(counts = {}) {
  if ((Number(counts.stale) || 0) > 0) return 'stale'
  if ((Number(counts.revision) || 0) > 0) return 'revision'
  if ((Number(counts.pending) || 0) > 0) return 'pending'
  return 'clean'
}

/** 目录顶部汇总条文案（带「本书」前缀；干净时给一句安抚） */
export function formatReviewSummaryTitle(counts = {}) {
  const body = formatReviewCounts(counts)
  return body ? `本书 ${body}` : '本书审核状态均最新'
}

/** 项目（单元）标题上的计数文案；干净时返回空串，不占位置 */
export function formatUnitReviewCount(counts = {}) {
  return formatReviewCounts(counts)
}

/** 把各种形态的「id → 版本号」容器统一成 Map */
/** 审核记录归一化：Map / 记录数组 / { contentId: record } 都接受 */
function toRecordMap(source) {
  const raw = source ? unref(source) : null
  if (!raw) return new Map()
  if (raw instanceof Map) return raw
  if (Array.isArray(raw)) {
    const map = new Map()
    for (const item of raw) {
      if (Array.isArray(item)) {
        map.set(toText(item[0]), item[1])
        continue
      }
      const id = toText(item?.contentId ?? item?.content_id ?? item?.id)
      if (id) map.set(id, item)
    }
    return map
  }
  return new Map(Object.entries(raw))
}
function toVersionMap(source) {
  const raw = source ? unref(source) : null
  if (!raw) return new Map()
  if (raw instanceof Map) return raw
  if (Array.isArray(raw)) return new Map(raw.map((entry) => [toText(entry?.[0]), toText(entry?.[1])]))
  return new Map(Object.entries(raw))
}

/**
 * 某个本书某类资源的审核标记集合。
 *
 * - 只在「可审核角色 + 审核后端可用」时发请求，其它情况整块标记静默不显示
 * - 请求失败静默（标记是锦上添花，绝不能因为审核服务抖动在内容页弹红条）
 * - 一次 /summary 拉全书的课时状态，前端不逐课时打接口
 *
 * @param {{bookId: string|import('vue').Ref<string>, contentType: string,
 *   contentVersions: Map|object|import('vue').Ref}} options
 */
export function useReviewMarkers({ bookId, contentType, contentVersions } = {}) {
  const authStore = useAuthStore()

  /** contentId → 最新审核记录 */
  const records = ref(new Map())
  /** 整本书总体点评的最新记录 */
  const globalRecord = ref(null)
  const loading = ref(false)
  /** 是否成功拿到过一次数据（false 时一律不显示标记，避免把「没查到」误报成「待审核」） */
  const loaded = ref(false)
  const error = ref('')

  /** 已经加载过的目标，避免重复请求 */
  let loadedFor = ''
  let inflight = null

  const currentBookId = computed(() => toText(unref(bookId)))
  const currentType = computed(() => toText(unref(contentType)))
  const versions = computed(() => toVersionMap(contentVersions))
  const contentIds = computed(() =>
    Array.from(versions.value.keys())
      .map((id) => toText(id))
      .filter(Boolean)
  )

  /** 取某个课时的标记；数据没到手时返回 null（不渲染角标） */
  const getMarker = (contentId) => {
    if (!loaded.value) return null
    const key = toText(contentId)
    if (!key) return null
    return resolveReviewMarker(records.value.get(key) || null, versions.value.get(key))
  }

  const counts = computed(() => {
    if (!loaded.value) return emptyReviewCounts()
    return countReviewMarkers(contentIds.value, records.value, versions.value)
  })

  const summaryTitle = computed(() => formatReviewSummaryTitle(counts.value))
  /** 有可统计的内容且数据到手，才显示汇总条 */
  const hasSummary = computed(() => loaded.value && counts.value.total > 0)
  /** 全部干净（待复核 / 待审核 / 需修改都为 0）时汇总条走淡色，且不可点击 */
  const isClean = computed(() => counts.value.actionable === 0)
  /** 汇总条配色：有待复核就是最重的紫色 */
  const tone = computed(() => resolveReviewTone(counts.value))

  /** 目录顺序下第一个待复核课时，没有则退回待审核，再退回需修改 */
  const firstAttentionId = computed(() => {
    const ids = contentIds.value
    const stale = ids.find((id) => isStaleMarker(getMarker(id)))
    if (stale) return stale
    const pending = ids.find((id) => getMarker(id)?.key === 'pending')
    if (pending) return pending
    return ids.find((id) => getMarker(id)?.key === 'revision') || ''
  })

  /** 单个单元（项目）的计数：传该单元下的 lessonId 列表 */
  const countForIds = (ids) => {
    if (!loaded.value) return emptyReviewCounts()
    return countReviewMarkers(ids, records.value, versions.value)
  }

  const reset = () => {
    records.value = new Map()
    globalRecord.value = null
    loaded.value = false
    error.value = ''
    loadedFor = ''
  }

  /**
   * 拉取本书该资源类型的审核汇总。
   * force=true 强制刷新（例如重新提交审核后）；默认同目标只拉一次。
   */
  const load = ({ force = false } = {}) => {
    const targetBook = currentBookId.value
    const targetType = currentType.value
    if (!targetBook || !targetType) return Promise.resolve(null)
    if (!authStore.isReviewRole || !isReviewAvailable()) {
      reset()
      return Promise.resolve(null)
    }
    const key = `${targetBook}::${targetType}`
    if (!force && loaded.value && loadedFor === key) return Promise.resolve(null)
    if (inflight) return inflight

    loading.value = true
    error.value = ''
    inflight = (async () => {
      try {
        const data = await getReviewSummary({ bookId: targetBook, contentType: targetType })
        const map = new Map()
        for (const item of data.items) {
          const contentId = toText(item?.contentId) || toText(item?.lessonId)
          if (contentId) map.set(contentId, item)
        }
        records.value = map
        globalRecord.value = data.global || null
        loadedFor = key
        loaded.value = true
      } catch (e) {
        // 静默降级：不抛错、不弹提示，只是没有标记可看
        records.value = new Map()
        globalRecord.value = null
        loaded.value = false
        error.value = toText(e?.message)
      } finally {
        loading.value = false
        inflight = null
      }
      return records.value
    })()
    return inflight
  }

  /** 书籍或资源类型变化时重新拉（书籍切换后标记必须跟着换） */
  watch([currentBookId, currentType], () => {
    reset()
    load()
  })

  // 首屏探测是异步的：健康检查一通过就补一次加载，
  // 否则「进页面时后端还在探测中」会导致整页永远没有标记。
  watch(
    () => [reviewBackend.checked, reviewBackend.ok, authStore.isReviewRole],
    () => {
      if (isReviewAvailable() && authStore.isReviewRole) load()
    },
    { immediate: true }
  )

  return {
    records,
    globalRecord,
    loading,
    loaded,
    error,
    versions,
    contentIds,
    counts,
    summaryTitle,
    hasSummary,
    isClean,
    tone,
    firstAttentionId,
    getMarker,
    countForIds,
    load,
    reset
  }
}
