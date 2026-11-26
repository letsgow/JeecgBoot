<template>
  <div v-if="visible" class="review-panel" :class="{ 'is-global': isGlobal, 'is-collapsed': !expanded }">
    <div class="review-header" @click="toggle">
      <div class="review-header-left">
        <span class="review-title">{{ displayTitle }}</span>
        <ReviewStatusTag :status="latestStatus" :stale="isStale" />
        <span v-if="latest && !isStale && latest.reviewerName" class="review-brief">
          {{ latest.reviewerName }} · {{ formatReviewTime(latest.created) }}
        </span>
      </div>
      <div class="review-header-right">
        <span v-if="isStale" class="review-stale-hint">内容已更新，需重新审核</span>
        <button
          type="button"
          class="review-toggle"
          :aria-expanded="expanded"
          @click.stop="toggle"
        >
          {{ expanded ? '收起' : '展开' }}
        </button>
      </div>
    </div>

    <div v-show="expanded" class="review-body">
      <!--
        审核服务不可用：只提示，不渲染任何可编辑控件。
        文案统一走 authHint（来源：/review-api/health 的 error 字段 + 前端兜底），
        这样「没配 DATABASE_URL」「表没建」「库连不上」「会话过期」四种原因各说各的话，
        不会都报成"未配置"误导运维。按钮也按原因区分：
          - 会话/权限问题 → 重新登录（重登能修好）
          - 库连不上 / 表没建 / 后端不通 → 重试（重登修不了）
          - 服务端没配置 → 不给按钮（老师点什么都没用，只能找管理员）
      -->
      <div v-if="!canReview" class="review-notice">
        <span class="notice-icon">⚠️</span>
        <span>{{ authHint }}<template v-if="browseOnly">，当前仅可浏览内容。</template></span>
        <a-button v-if="degradationAction === 'relogin'" type="link" size="small" @click="relogin">
          重新登录
        </a-button>
        <a-button v-else-if="degradationAction === 'retry'" type="link" size="small" @click="retryHealth">
          重试
        </a-button>
      </div>

      <template v-else>
        <div v-if="statusError" class="review-notice review-notice-error">
          <span class="notice-icon">⚠️</span>
          <span>{{ statusError }}</span>
          <a-button type="link" size="small" @click="refresh">重试</a-button>
        </div>

        <!-- 当前状态摘要 -->
        <div class="review-summary">
          <template v-if="latest">
            <div class="summary-row">
              <span class="summary-label">最近审核</span>
              <span class="summary-value">
                {{ latest.reviewerName || '未知审核人' }} · {{ formatReviewTime(latest.created) }}
              </span>
            </div>
            <div v-if="latest.comment" class="summary-row">
              <span class="summary-label">点评</span>
              <span class="summary-value">{{ latest.comment }}</span>
            </div>
            <div v-if="latest.suggestion" class="summary-row">
              <span class="summary-label">修改建议</span>
              <span class="summary-value">{{ latest.suggestion }}</span>
            </div>
          </template>
          <div v-else class="summary-row">
            <span class="summary-label">当前状态</span>
            <span class="summary-value">尚无审核记录，等待老师审核</span>
          </div>
        </div>

        <!--
          本机草稿恢复提示：老师上次填了但没提交的意见被读回来了，
          给个明确交代 + 「清空」，否则老师会以为是自己浏览器出错。
        -->
        <div v-if="draftRestored" class="review-draft-tip">
          <span class="review-draft-text">
            已恢复上次未提交的意见<template v-if="isStale">；内容已更新，请确认意见是否仍然适用</template>
          </span>
          <a-button
            type="link"
            size="small"
            class="review-draft-clear"
            :disabled="submitting"
            @click="clearDraft"
          >
            清空
          </a-button>
        </div>

        <!-- 审核表单 -->
        <div class="review-form">
          <a-textarea
            v-model:value="form.comment"
            :rows="2"
            :maxlength="1000"
            show-count
            placeholder="点评（可选）：对内容质量、知识点准确性的评价"
            :disabled="submitting"
          />
          <a-textarea
            v-model:value="form.suggestion"
            :rows="2"
            :maxlength="1000"
            show-count
            placeholder="修改建议（退回修改时必填）：希望作者如何改进"
            :disabled="submitting"
          />

          <div class="review-actions">
            <a-popconfirm
              title="确认通过？审核记录只能追加，提交后不可撤回。"
              ok-text="确认通过"
              cancel-text="再想想"
              :disabled="loadingStatus || submitting"
              @confirm="submit('approved')"
            >
              <a-button
                type="primary"
                size="small"
                :loading="submitting && pendingStatus === 'approved'"
                :disabled="loadingStatus || submitting"
              >
                确认通过
              </a-button>
            </a-popconfirm>

            <a-popconfirm
              title="确认退回修改？请确保已填写修改建议。"
              ok-text="确认退回"
              cancel-text="取消"
              :disabled="loadingStatus || submitting"
              @confirm="submit('revision_required')"
            >
              <a-button
                danger
                size="small"
                :loading="submitting && pendingStatus === 'revision_required'"
                :disabled="loadingStatus || submitting"
              >
                退回修改
              </a-button>
            </a-popconfirm>

            <span v-if="canSubmitHint" class="review-hint">{{ canSubmitHint }}</span>
          </div>
        </div>

        <!--
          管理员的「已按意见处理」出口。
          管理员改完内容之后，老师并不知道「可以去复审了」（内容版本变了只会让角标
          变成紫色「内容已更新」，看不出是谁、改了什么）。这里让管理员顺手留一句话，
          老师在课时角标旁会看到一个紫点，点开弹层就是这条通知。
          只做课时级：全书总体点评是管理员自己的事，不需要通知谁。
        -->
        <div v-if="isAdmin && !isGlobal" class="review-admin-notice">
          <button
            v-if="!noticeForm.open"
            type="button"
            class="review-notice-entry"
            :disabled="noticeSending"
            @click="openNoticeForm"
          >
            已按意见处理，通知老师复审
          </button>
          <div v-else class="review-notice-form">
            <a-textarea
              v-model:value="noticeForm.message"
              :rows="2"
              :maxlength="REVIEW_NOTICE_MAX_MESSAGE"
              show-count
              placeholder="处理说明（必填）：告诉老师你改了什么，例如「已补充客舱安全检查的要点」"
              :disabled="noticeSending"
            />
            <div class="review-notice-actions">
              <a-button
                type="primary"
                size="small"
                :loading="noticeSending"
                :disabled="noticeSending"
                @click="sendNotice"
              >
                发送复审通知
              </a-button>
              <a-button size="small" :disabled="noticeSending" @click="cancelNoticeForm">
                取消
              </a-button>
              <span class="review-hint">老师会在课时角标和「点评反馈」弹层里看到这条通知</span>
            </div>
          </div>
        </div>

        <!-- 历史记录 -->
        <div class="review-history-wrapper">
          <ReviewHistory
            :items="history.items"
            :loading="historyLoading"
            :error="historyError"
            :total-items="history.totalItems"
            :page="history.page"
            :per-page="history.perPage"
            :total-pages="history.totalPages"
            :content-version="contentVersion"
            empty-text="暂无审核记录"
            @page-change="loadHistory"
            @retry="refresh"
          />
        </div>
      </template>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { message } from 'ant-design-vue'
import ReviewHistory from './ReviewHistory.vue'
import ReviewStatusTag from './ReviewStatusTag.vue'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import {
  checkReviewHealth,
  createReview,
  getLatestReview,
  getReviewHistory,
  getReviewUnavailableReason,
  isReviewAvailable,
  postReviewNotice,
  reviewBackend,
  formatReviewTime,
  validateNoticePayload,
  validateReviewPayload,
  REVIEW_NOTICE_MAX_MESSAGE
} from '/@/views/super/airag/aitextbook/user-portal/adapters/reviewService'
import { GLOBAL_CONTENT_TITLES, toText } from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'

const props = defineProps({
  /** card | podcast | ideology */
  contentType: { type: String, required: true },
  /** Lesson 级用 lessonId；全局级用 `${bookId}:${contentType}:global` */
  contentId: { type: String, required: true },
  /** 内容标题（展示 & 记录快照） */
  contentTitle: { type: String, default: '' },
  bookId: { type: String, required: true },
  unitId: { type: String, default: '' },
  lessonId: { type: String, default: '' },
  /** lesson | global */
  reviewLevel: { type: String, default: 'lesson' },
  /** 内容版本号，用于识别「内容更新后旧审核失效」 */
  contentVersion: { type: String, default: '' },
  /** 默认是否展开 */
  defaultExpanded: { type: Boolean, default: true }
})

const emit = defineEmits(['submitted', 'notified'])

const router = useRouter()
const authStore = useAuthStore()

const expanded = ref(props.defaultExpanded)
const loadingStatus = ref(false)
const submitting = ref(false)
const pendingStatus = ref('')
const statusError = ref('')
const historyError = ref('')
const historyLoading = ref(false)
// 是否已经拉过一次状态：避免「无记录」时每次展开都重复请求
const loadedOnce = ref(false)
const latest = ref(null)
const history = reactive({
  items: [],
  page: 1,
  perPage: 20,
  totalItems: 0,
  totalPages: 0
})
const form = reactive({ comment: '', suggestion: '' })

const isGlobal = computed(() => props.reviewLevel === 'global')

/** 主站角色：admin/teacher 才具备审核权，也才渲染面板 */
const mainRole = computed(() => toText(authStore.currentUser?.role))
const isReviewRole = computed(() => ['admin', 'teacher'].includes(mainRole.value))
/** 只有管理员能发布「已按意见处理」的复审通知（服务端同样只放行 admin） */
const isAdmin = computed(() => mainRole.value === 'admin')

/** 能否审核 = 角色合规 且 审核后端可用（响应式，后端恢复后自动可用） */
const canReview = computed(() => isReviewRole.value && isReviewAvailable())

/**
 * 只有「后端本身是健康的、只是这次请求被拒（会话过期 / 权限不足）」才值得重新登录。
 * 数据库连不上、表没建、后端进程没起，重新登录都修不好，给「重试」更有意义。
 */
const canRelogin = computed(() => {
  if (!reviewBackend.checked || !reviewBackend.reachable) return false
  if (toText(reviewBackend.database) !== 'ok') return false
  return !reviewBackend.ok
})

/** 降级时的操作按钮：relogin | retry | ''（空 = 什么按钮都不给） */
const degradationAction = computed(() => {
  if (canRelogin.value) return 'relogin'
  // 后端进程没起 / 网络不通
  if (!reviewBackend.reachable) return 'retry'
  const database = toText(reviewBackend.database)
  if (database === 'down' || database === 'missing-table') return 'retry'
  // 服务端没配置数据库：老师点什么都没用，只能找管理员
  return ''
})

/** 降级时补一句「只能看不能改」（会话失效时也成立，但那时文案已说明原因，就不再赘述） */
const browseOnly = computed(() => !canRelogin.value)

/**
 * 可见性：
 *  - admin / teacher → 总是显示（后端未配置或不可用时给出降级提示）
 *  - 其它角色（含登录前）→ 完全不渲染，普通用户看不到任何审核入口
 */
const visible = computed(() => isReviewRole.value)

const displayTitle = computed(() => {
  if (props.contentTitle) return props.contentTitle
  if (isGlobal.value) return GLOBAL_CONTENT_TITLES[props.contentType] || '总体点评'
  return '内容审核'
})

/** 不可用原因（未配置 / 网络不通 / 库异常 / 会话失效），直接展示给老师 */
const authHint = computed(
  () => toText(getReviewUnavailableReason()) || '审核服务当前不可用'
)

const latestStatus = computed(() => latest.value?.status || '')

/** 内容改过但审核记录还是旧版本 → 视为待审核 */
const isStale = computed(() => {
  const current = toText(props.contentVersion)
  const recorded = toText(latest.value?.contentVersion)
  if (!latest.value) return false
  if (!current || !recorded) return false
  return current !== recorded
})

const canSubmitHint = computed(() => {
  if (isGlobal.value) return '全局点评与具体课时无关，作用于整本书的该类资源'
  return ''
})

/* ---------------- 管理员：发布复审通知 ----------------
 * 「处理说明」是必填的：没有说明的通知等于给老师发个红点让他自己猜改了什么。
 * 通知只追加、不能撤回，所以提交前不做 popconfirm —— 但它不改变任何审核结论，
 * 发错了再发一条说明即可，不需要二次确认打断管理员。
 */
const noticeForm = reactive({ open: false, message: '' })
const noticeSending = ref(false)

const openNoticeForm = () => {
  noticeForm.open = true
  noticeForm.message = ''
}

const cancelNoticeForm = () => {
  noticeForm.open = false
  noticeForm.message = ''
}

const buildNoticePayload = () => ({
  bookId: props.bookId,
  contentType: props.contentType,
  contentId: props.contentId,
  unitId: props.unitId,
  lessonId: props.lessonId,
  message: noticeForm.message,
  // 顺手把最近这条「需修改」记录挂上，回溯时能对上是处理了哪一条意见
  resolvedRecordId: latest.value?.status === 'revision_required' ? latest.value?.id || '' : ''
})

const sendNotice = async () => {
  if (noticeSending.value) return
  const payload = buildNoticePayload()
  const check = validateNoticePayload(payload)
  if (!check.valid) {
    message.warning(check.error)
    return
  }

  noticeSending.value = true
  try {
    await postReviewNotice(payload)
    message.success('已通知老师复审')
    cancelNoticeForm()
    // 通知是内容侧的事，不改变审核结论；只让外层把通知列表刷新一下
    emit('notified', { contentId: props.contentId, contentType: props.contentType })
  } catch (error) {
    message.error(toText(error?.message) || '发送复审通知失败，请稍后重试')
  } finally {
    noticeSending.value = false
  }
}

/* ---------------- 未提交意见的本机暂存 ----------------
 * 老师经常写一半被叫走，以前关掉弹层/切课时意见就没了，只能重写。
 * 所以每敲一次（防抖 300ms）落到 localStorage，下次打开自动读回。
 *
 * 键必须精确到「谁 + 哪本书 + 哪类内容 + 哪个内容」：
 *   aibook:review-draft:v1:{username}:{bookId}:{contentType}:{contentId}
 * 同一台电脑上换账号、换课时，都不会串到别人的意见。
 * 只在 canReview 为真时读写（只读账号即使本地有残留也不会被灌进表单），
 * 所有 localStorage 访问都包 try/catch（隐私模式会抛错，不能因此白屏）。
 */
const DRAFT_KEY_PREFIX = 'aibook:review-draft:v1'
const DRAFT_SAVE_DELAY = 300

const draftKey = computed(() => {
  if (!canReview.value) return ''
  const username = toText(authStore.currentUser?.username)
  const bookId = toText(props.bookId)
  const contentType = toText(props.contentType)
  const contentId = toText(props.contentId)
  if (!username || !bookId || !contentType || !contentId) return ''
  return `${DRAFT_KEY_PREFIX}:${username}:${bookId}:${contentType}:${contentId}`
})

/** 是否刚从本机恢复了草稿（决定要不要显示提示条） */
const draftRestored = ref(false)
let draftTimer = null

const readDraftRaw = (key) => {
  try {
    return window.localStorage.getItem(key)
  } catch (error) {
    return null
  }
}
const writeDraftRaw = (key, value) => {
  try {
    window.localStorage.setItem(key, value)
  } catch (error) {
    // 隐私模式 / 配额写满：写不进去就算了，绝不打断审核
  }
}
const removeDraftRaw = (key) => {
  try {
    window.localStorage.removeItem(key)
  } catch (error) {
    // 同上，删不掉也不影响使用
  }
}

/** 按给定的键和内容落盘；两个框都空就删键，不留空对象垃圾 */
const persistDraft = (key, comment, suggestion) => {
  if (!key) return
  if (!toText(comment) && !toText(suggestion)) {
    removeDraftRaw(key)
    return
  }
  writeDraftRaw(key, JSON.stringify({ comment, suggestion, savedAt: Date.now() }))
}

/** 把「当前」输入落盘（卸载兜底用） */
const flushDraft = () => {
  if (!canReview.value) return
  persistDraft(draftKey.value, form.comment, form.suggestion)
}

/**
 * 防抖落盘。键和内容都在「安排的时候」就取好快照：
 * 否则老师敲完最后一个字立刻切课时，定时器到点时 form 已经被清空、
 * draftKey 也已经换成下一课，那份刚写的意见会被当成空草稿删掉。
 */
const scheduleDraftSave = () => {
  if (!canReview.value) return
  if (draftTimer) clearTimeout(draftTimer)
  const key = draftKey.value
  const comment = form.comment
  const suggestion = form.suggestion
  draftTimer = setTimeout(() => {
    draftTimer = null
    persistDraft(key, comment, suggestion)
  }, DRAFT_SAVE_DELAY)
}

/** 读回本机草稿；坏数据（JSON 坏了/结构不对/全是空串）直接清掉，当没有草稿 */
const restoreDraft = () => {
  draftRestored.value = false
  const key = draftKey.value
  if (!key) return
  const raw = readDraftRaw(key)
  if (!raw) return
  let parsed = null
  try {
    parsed = JSON.parse(raw)
  } catch (error) {
    removeDraftRaw(key)
    return
  }
  if (!parsed || typeof parsed !== 'object') {
    removeDraftRaw(key)
    return
  }
  const comment = typeof parsed.comment === 'string' ? parsed.comment : ''
  const suggestion = typeof parsed.suggestion === 'string' ? parsed.suggestion : ''
  if (!comment && !suggestion) {
    removeDraftRaw(key)
    return
  }
  form.comment = comment
  form.suggestion = suggestion
  draftRestored.value = true
}

/** 「清空」：表单和本机草稿一起清，之后重新打开不会再冒出来 */
const clearDraft = () => {
  const key = draftKey.value
  if (key) removeDraftRaw(key)
  draftRestored.value = false
  form.comment = ''
  form.suggestion = ''
}

const toggle = () => {
  expanded.value = !expanded.value
  // 首次展开时才补一次加载（默认收起时完全不发请求）
  if (expanded.value && isReviewRole.value && !loadedOnce.value && !loadingStatus.value) {
    refresh()
  }
}

const buildTarget = () => ({
  bookId: toText(props.bookId),
  contentType: props.contentType,
  contentId: toText(props.contentId),
  reviewLevel: props.reviewLevel,
  unitId: toText(props.unitId),
  lessonId: toText(props.lessonId)
})

const loadHistory = async (page = 1) => {
  if (!canReview.value) return
  historyLoading.value = true
  historyError.value = ''
  try {
    const result = await getReviewHistory(buildTarget(), { page, perPage: history.perPage })
    history.items = result.items
    history.page = result.page
    history.perPage = result.perPage
    history.totalItems = result.totalItems
    history.totalPages = result.totalPages
  } catch (error) {
    historyError.value = error.message || '加载审核历史失败'
    history.items = []
  } finally {
    historyLoading.value = false
  }
}

const refresh = async () => {
  loadingStatus.value = true
  statusError.value = ''
  try {
    // 后端健康度只探一次（多个面板共享同一份结果），探测本身失败不会抛错
    if (!reviewBackend.checked) await checkReviewHealth()
    if (!canReview.value) {
      latest.value = null
      return
    }
    latest.value = await getLatestReview(buildTarget())
  } catch (error) {
    statusError.value = error.message || '加载审核状态失败'
    latest.value = null
  } finally {
    loadingStatus.value = false
    loadedOnce.value = true
  }
  if (canReview.value) await loadHistory(1)
}

/**
 * 降级状态下的「重试」：强制重新探一次后端健康度（绕过缓存结论），
 * 后端恢复后立即补拉当前审核状态，老师不用刷新整页。
 */
const retryHealth = async () => {
  statusError.value = ''
  try {
    await checkReviewHealth({ force: true })
  } catch (error) {
    // 探测本身不抛错，这里只是兜底
    statusError.value = error.message || '重试失败'
  }
  if (canReview.value) await refresh()
}

const submit = async (status) => {
  if (submitting.value) return

  const payload = {
    ...buildTarget(),
    contentTitle: displayTitle.value,
    contentVersion: toText(props.contentVersion),
    status,
    comment: form.comment,
    suggestion: form.suggestion
  }

  const check = validateReviewPayload(payload)
  if (!check.valid) {
    message.warning(check.error)
    return
  }

  submitting.value = true
  pendingStatus.value = status
  try {
    await createReview(payload)
    message.success(status === 'approved' ? '已通过' : '已退回修改')
    // 已经提交入库了，本机草稿没用了：立刻删掉，免得下次打开又恢复一份旧意见
    if (draftKey.value) removeDraftRaw(draftKey.value)
    draftRestored.value = false
    form.comment = ''
    form.suggestion = ''
    await refresh()
    emit('submitted', { ...payload })
  } catch (error) {
    message.error(error.message || '提交审核失败')
  } finally {
    submitting.value = false
    pendingStatus.value = ''
  }
}

const relogin = () => {
  router.push({ path: '/login', query: { redirect: router.currentRoute.value.fullPath } })
}

// 输入变化 → 防抖落盘（草稿与提交互不影响，提交成功会显式删键）
watch(() => [form.comment, form.suggestion], scheduleDraftSave)

watch(
  () => [props.bookId, props.contentType, props.contentId, props.reviewLevel, props.unitId, props.lessonId],
  () => {
    latest.value = null
    form.comment = ''
    form.suggestion = ''
    statusError.value = ''
    history.items = []
    history.totalItems = 0
    history.totalPages = 0
    loadedOnce.value = false
    // 换了课时/换了一本书：表单必须换成「那个目标自己的」草稿，
    // 否则会把上一课写了一半的意见带到这一课。
    restoreDraft()
    if (expanded.value) refresh()
  }
)

// 后端健康检查是异步的：canReview 由 false 变 true 时才读得到草稿（键里要带权限判断）
watch(canReview, (ready) => {
  if (ready) restoreDraft()
})

onMounted(() => {
  restoreDraft()
  if (expanded.value && isReviewRole.value) refresh()
})

// 面板被关掉/切走时，把还在防抖窗口里的输入补写一次，别丢最后几个字
onUnmounted(() => {
  if (draftTimer) {
    clearTimeout(draftTimer)
    draftTimer = null
    flushDraft()
  }
})

defineExpose({ refresh })
</script>

<style scoped>
.review-panel {
  margin-top: 14px;
  border: 1px solid #e8edf5;
  border-radius: 10px;
  background: #fff;
  overflow: hidden;
}

.review-panel.is-global {
  border-style: dashed;
  background: #fcfdff;
}

.review-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  background: #f7f9fc;
  cursor: pointer;
  user-select: none;
}

.review-panel.is-global .review-header {
  background: #f6f8fd;
}

.review-header-left {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
}

.review-title {
  font-size: 13px;
  font-weight: 600;
  color: #111827;
}

.review-brief {
  font-size: 12px;
  color: #9ca3af;
}

.review-header-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex: none;
}

.review-stale-hint {
  font-size: 12px;
  color: #7c3aed;
}

.review-toggle {
  border: 0;
  background: transparent;
  color: #2563eb;
  font-size: 12px;
  cursor: pointer;
  padding: 2px 4px;
}

.review-body {
  padding: 12px 14px 14px;
  border-top: 1px solid #eef2f7;
}

.review-notice {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: #8b6d2f;
  background: #fffbe6;
  border: 1px solid #ffe58f;
  border-radius: 6px;
  padding: 8px 10px;
}

.review-notice-error {
  color: #b45309;
  background: #fff7ed;
  border-color: #fed7aa;
}

.notice-icon {
  font-size: 13px;
}

.review-summary {
  margin-top: 10px;
  background: #fafbfd;
  border-radius: 6px;
  padding: 8px 10px;
}

.summary-row {
  display: flex;
  gap: 10px;
  font-size: 12px;
  line-height: 1.9;
}

.summary-label {
  flex: none;
  width: 56px;
  color: #8b93a3;
}

.summary-value {
  flex: 1;
  min-width: 0;
  color: #374151;
  white-space: pre-wrap;
  word-break: break-word;
}

.review-draft-tip {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 10px;
  padding: 6px 10px;
  border: 1px solid #dbe7ff;
  border-radius: 8px;
  background: #f5f8ff;
  font-size: 12px;
  line-height: 18px;
  color: #3b6fd4;
}

.review-draft-text {
  flex: 1;
  min-width: 0;
}

.review-draft-clear {
  flex: none;
  padding: 0;
  height: auto;
  font-size: 12px;
}

.review-form {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.review-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.review-hint {
  font-size: 11px;
  color: #9ca3af;
}

.review-history-wrapper {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed #eef2f7;
}

/* ---- 管理员：发布复审通知 ---- */
.review-admin-notice {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed #eef2f7;
}

/* 入口做成描边按钮：它是「顺手一做」的附加动作，不能比「确认通过 / 退回修改」更抢眼 */
.review-notice-entry {
  padding: 4px 12px;
  border: 1px dashed rgba(124, 58, 237, 0.45);
  border-radius: 999px;
  background: #fbf7ff;
  color: #6d28d9;
  font-size: 12px;
  line-height: 20px;
  cursor: pointer;
  transition: background 0.15s ease, border-color 0.15s ease;
}

.review-notice-entry:hover {
  background: #f3e8ff;
  border-color: #7c3aed;
}

.review-notice-entry:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.review-notice-form {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.review-notice-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
</style>
