<template>
  <div v-if="enabled" class="review-feedback-entry">
    <!-- 悬浮触发：只有具备审核权的角色才渲染（只读账号一个像素都不出） -->
    <button
      type="button"
      class="review-feedback-trigger"
      :title="triggerTitle"
      :aria-label="triggerTitle"
      @click="open"
    >
      <span class="review-feedback-dot" :class="`is-${dotKey}`" aria-hidden="true"></span>
      <span class="review-feedback-label">点评反馈</span>
      <!-- 有未读复审通知时，先报「几项待复审」，比「需修改」更值得老师动手 -->
      <span v-if="unreadNoticeCount > 0" class="review-feedback-notice-chip">
        {{ unreadNoticeCount }} 项待复审
      </span>
      <span v-else-if="markerLabel" class="review-feedback-state">{{ markerLabel }}</span>
    </button>

    <a-modal
      v-model:open="visible"
      :title="modalTitle"
      :width="'min(720px, 92vw)'"
      :footer="null"
      :mask-closable="false"
      :keyboard="false"
      :centered="true"
      :destroy-on-close="false"
      wrap-class-name="review-feedback-modal"
      @cancel="close"
    >
      <!--
        复审通知区（只读）。
        管理员改完内容后在这里留了一句「我按你的意见改好了，请复审」，
        同时把「有没有通知」和「内容版本有没有变」交叉核对后给出一句结论：
          · 有通知 + 版本变了   → 放心复审
          · 有通知 + 版本没变   → 提醒老师先确认「到底改了没有」（不臆测原因）
        通知本身不可删除也不可关闭 —— 老师要照着它去复审。
      -->
      <div v-if="relatedNotices?.length" class="review-feedback-notices" data-notice-area="1">
        <div class="review-feedback-notices-head">
          <span class="review-feedback-notices-title">复审通知</span>
          <span
            v-if="crossCheck"
            class="review-feedback-notices-cross"
            :class="`is-${crossCheck.key}`"
            data-notice-crosscheck="1"
          >
            {{ crossCheck.label }}
          </span>
        </div>
        <ul class="review-feedback-notices-list">
          <li
            v-for="notice in displayedNotices || []"
            :key="notice.id"
            class="review-feedback-notice"
          >
            <div class="review-feedback-notice-meta">
              <span class="review-feedback-notice-actor">{{ noticeActor(notice) }}</span>
              <span class="review-feedback-notice-time">{{ formatNoticeTime(notice.createdAt) }}</span>
            </div>
            <div class="review-feedback-notice-message">{{ notice.message }}</div>
          </li>
        </ul>
        <button
          v-if="(relatedNotices?.length || 0) > NOTICE_PREVIEW_LIMIT"
          type="button"
          class="review-feedback-notices-more"
          @click="showAllNotices = !showAllNotices"
        >
          {{ showAllNotices ? '收起' : `展开全部 ${relatedNotices?.length || 0} 条` }}
        </button>
      </div>

      <div class="review-feedback-meta">
        <span class="review-feedback-meta-name">{{ lessonTitleForMeta }}</span>
        <LessonReviewBadge v-if="marker" :marker="marker" :version-checkable="versionCheckable" />
        <span v-if="isStale" class="review-feedback-stale">内容已更新，建议重新审核</span>
      </div>

      <!-- 正文自己滚，弹层本身不产生整页滚动 -->
      <div class="review-feedback-scroll">
        <div v-if="!lessonBound" class="review-feedback-unbound">
          {{ unboundTip }}
        </div>
        <ReviewPanel
          v-else
          :content-type="contentType"
          :content-id="lessonContentId"
          :content-title="lessonContentTitle"
          :book-id="bookId"
          :unit-id="unitId"
          :lesson-id="lessonId"
          review-level="lesson"
          :content-version="contentVersion"
          @submitted="handleSubmitted"
          @notified="handleNotified"
        />

        <!-- 全书总体点评：保持默认收起，避免一进来就发请求 -->
        <ReviewPanel
          :content-type="contentType"
          :content-id="globalContentId"
          :content-title="globalContentTitle"
          :book-id="bookId"
          review-level="global"
          :default-expanded="false"
          @submitted="handleSubmitted"
        />
      </div>

      <div class="review-feedback-footer">
        <span class="review-feedback-footnote">意见会先暂存在本机，关闭后重新打开仍在</span>
        <a-button class="review-feedback-close" @click="close">关闭</a-button>
      </div>
    </a-modal>
  </div>
</template>

<script setup>
/**
 * 老师「点评反馈」弹层。
 *
 * 背景：内联面板长在正文最下面，老师要点评得先滚到底，播客/思政长文尤其痛苦；
 * 而且误点遮罩 / 按 ESC 就把填了一半的意见弄丢了。所以：
 *   - 右下角悬浮入口，状态圆点跟课时角标同一套四态色（颜色只来自 REVIEW_MARKER_META）
 *   - 遮罩不可关、ESC 不可关，只能 X / 「关闭」按钮关
 *   - 提交成功后不自动关（老师要当场看到角标/状态变化）
 *   - 正文自己 max-height + overflow 滚动，弹层不撑出整页滚动条
 *
 * 标记（marker）由父组件用 useReviewMarkers().getMarker 算好传进来，
 * 这样角标、汇总条、悬浮点三处结论永远一致，不会各算一套。
 */
import { computed, ref, toRef, watch } from 'vue'
import ReviewPanel from './ReviewPanel.vue'
import LessonReviewBadge from './LessonReviewBadge.vue'
import { REVIEW_MARKER_META, isStaleMarker } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewMarkers'
import { useReviewNotices } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewNotices'
import { formatNoticeTime } from '/@/views/super/airag/aitextbook/user-portal/adapters/reviewService'
import { useAuthStore } from '/@/views/super/airag/aitextbook/user-portal/adapters/auth'
import { toText } from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'

const props = defineProps({
  /** card | podcast | ideology */
  contentType: { type: String, required: true },
  bookId: { type: String, default: '' },
  /** 课时级内容 ID（= lessonId 或播客课时 ID） */
  lessonContentId: { type: String, default: '' },
  lessonContentTitle: { type: String, default: '' },
  unitId: { type: String, default: '' },
  lessonId: { type: String, default: '' },
  /** 当前课时内容版本号（识别「内容更新后旧审核失效」） */
  contentVersion: { type: String, default: '' },
  /** 全书总体点评目标 */
  globalContentId: { type: String, default: '' },
  globalContentTitle: { type: String, default: '' },
  /** useReviewMarkers().getMarker 的结果；为空时圆点按「待审核」灰显示 */
  marker: { type: Object, default: null },
  /**
   * 这条课时的审核结论是否真的经过版本核对（isVersionCheckable(record, contentVersion)）。
   * false 时角标 tooltip 会补一句「无内容版本 · 无法判断内容是否更新」。
   */
  versionCheckable: { type: Boolean, default: true },
  /** 播客可能匹配不到课时：false 时只显示提示，不渲染课时级面板 */
  lessonBound: { type: Boolean, default: true },
  unboundTip: {
    type: String,
    default: '未能从课程目录中匹配到该播客所属课时，暂不可提交课时点评。'
  }
})

const emit = defineEmits(['submitted'])

const authStore = useAuthStore()
const visible = ref(false)

/**
 * 是否渲染任何东西：
 *  - 只有 admin / teacher（isReviewRole）才有审核入口
 *  - contentType / bookId / 内容 ID 还没就绪时也不渲染，避免点开一个空弹层
 */
const enabled = computed(() => {
  if (!authStore.isReviewRole) return false
  if (!toText(props.contentType) || !toText(props.bookId)) return false
  // 课时级目标缺失时，只有「播客匹配不到课时」这种场景仍可打开（至少还能做全书点评）
  if (toText(props.lessonContentId)) return true
  return props.lessonBound === false && Boolean(toText(props.globalContentId))
})

const markerLabel = computed(() => (props.marker?.key ? REVIEW_MARKER_META[props.marker.key]?.label || '' : ''))
const isStale = computed(() => isStaleMarker(props.marker))

/* ---------------- 复审通知（只读） ----------------
 * 管理员改完内容后说一句「我按你的意见改好了，请复审」。
 * 数据来自 useReviewNotices 的模块级单例：和目录页的角标 / 汇总条共用一次请求，
 * 打开弹层不会再多打一发。
 */
const NOTICE_PREVIEW_LIMIT = 3
const showAllNotices = ref(false)
const {
  notices,
  unreadCount: bookUnreadCount,
  unreadCountFor,
  noticesFor,
  markSeen,
  crossCheckFor,
  load: loadNotices
} = useReviewNotices({
  bookId: toRef(props, 'bookId'),
  contentType: toRef(props, 'contentType')
})

/**
 * 与当前课时相关的通知；播客匹配不到课时时退化成「整本书的通知」。
 * 无论底层数据处于什么状态（还没拉回 / 接口降级 / 表缺失 / 异常），
 * 这里都保证返回数组 —— 模板里 `relatedNotices.length` 不允许再拿到 undefined。
 */
const relatedNotices = computed(() => {
  const contentId = toText(props.lessonContentId)
  const list = contentId ? noticesFor(contentId) : notices.value
  return Array.isArray(list) ? list : []
})

/** 默认只显示最近 3 条，其余折叠（通知只会越来越多，不能把弹层撑长） */
const displayedNotices = computed(() => {
  const list = relatedNotices.value
  return showAllNotices.value ? list : list.slice(0, NOTICE_PREVIEW_LIMIT)
})

const unreadNoticeCount = computed(() => {
  const contentId = toText(props.lessonContentId)
  return contentId ? unreadCountFor(contentId) || 0 : bookUnreadCount.value || 0
})

/**
 * 交叉核对结论：只在「课时级目标 + 确实有通知」时才有意义。
 *  - 没有通知 → null，把这句话交回给既有的紫色「内容已更新」角标去表达；
 *  - 全书总体点评（contentId 形如 `book:type:global`）→ null。
 *    书级记录按设计没有单一正文可哈希，contentVersion 恒为空串，
 *    既不该算进 stale 判断，也不能因为「没有版本号」就误报黄色「内容版本没变」。
 */
const crossCheck = computed(() => {
  const contentId = toText(props.lessonContentId)
  if (!contentId || contentId.endsWith(':global')) return null
  if (!relatedNotices.value.length) return null
  return crossCheckFor(contentId, { isStale: isStale.value })
})

const noticeActor = (notice) => toText(notice?.actorName) || '管理员'

/** 圆点：未读复审通知优先（紫色实心），其次才是四态审核结论 */
const dotKey = computed(() => {
  if (unreadNoticeCount.value > 0) return 'notice'
  return ['pending', 'approved', 'revision', 'stale'].includes(props.marker?.key)
    ? props.marker.key
    : 'pending'
})

const lessonTitleForMeta = computed(
  () => toText(props.lessonContentTitle) || '当前课时'
)

const modalTitle = computed(() => `${lessonTitleForMeta.value} · 点评反馈`)

const triggerTitle = computed(() =>
  markerLabel.value ? `点评反馈（${markerLabel.value}）` : '点评反馈'
)

const open = () => {
  visible.value = true
  // 打开即视为已读：小圆点消失，但通知正文仍留在弹层里给老师对照
  markSeen({ contentId: toText(props.lessonContentId) })
}

const close = () => {
  visible.value = false
}

/** 面板提交成功后原样往外透传，外层负责刷新角标 / 汇总条；这里绝不自动关闭 */
const handleSubmitted = (payload) => {
  emit('submitted', payload)
}

/**
 * 通知可能在弹层打开之后才到（首屏是异步拉的）：到了就补一次已读，
 * 否则老师会看到「紫点还在 / 弹层里已经读过了」的割裂状态。
 */
watch([visible, notices], () => {
  if (!visible.value) return
  markSeen({ contentId: toText(props.lessonContentId) })
})

/** 管理员刚发完通知：立刻强制刷新，让本页的角标 / 汇总条同步变化 */
const handleNotified = () => {
  loadNotices({ force: true })
}

defineExpose({ open, close })
</script>

<style scoped>
.review-feedback-entry {
  position: static;
}

/* 右下角悬浮入口：不占文档流，不影响正文排版 */
.review-feedback-trigger {
  position: fixed;
  right: 24px;
  bottom: 24px;
  z-index: 900;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 40px;
  padding: 0 16px;
  border: 1px solid rgba(37, 99, 235, 0.28);
  border-radius: 999px;
  background: #ffffff;
  box-shadow: 0 6px 20px rgba(23, 43, 77, 0.16);
  color: #1d4ed8;
  font-size: 13px;
  font-weight: 600;
  line-height: 1;
  cursor: pointer;
  transition: transform 0.15s ease, box-shadow 0.15s ease, background 0.15s ease;
}

.review-feedback-trigger:hover {
  transform: translateY(-1px);
  box-shadow: 0 10px 26px rgba(23, 43, 77, 0.22);
  background: #f5f8ff;
}

.review-feedback-trigger:focus-visible {
  outline: 2px solid rgba(37, 99, 235, 0.45);
  outline-offset: 2px;
}

/* 状态圆点：四态配色与课时角标保持一致（灰 / 绿 / 橙 / 紫） */
.review-feedback-dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #818999;
}

.review-feedback-dot.is-pending {
  background: #818999;
}

.review-feedback-dot.is-approved {
  background: #16a34a;
}

.review-feedback-dot.is-revision {
  background: #d97706;
}

.review-feedback-dot.is-stale {
  background: #7c3aed;
  box-shadow: 0 0 0 3px rgba(124, 58, 237, 0.18);
}

/* 有未读复审通知：紫色实心 + 更外扩的光环，和「内容已更新」区分开（后者只是描边感） */
.review-feedback-dot.is-notice {
  background: #7c3aed;
  box-shadow: 0 0 0 3px rgba(124, 58, 237, 0.32), 0 0 0 6px rgba(124, 58, 237, 0.12);
}

.review-feedback-notice-chip {
  padding: 1px 7px;
  border-radius: 9px;
  background: #7c3aed;
  color: #ffffff;
  font-size: 11px;
  font-weight: 700;
  line-height: 16px;
  white-space: nowrap;
}

.review-feedback-state {
  padding: 1px 7px;
  border-radius: 9px;
  background: #f2f4f8;
  color: #5b6472;
  font-size: 11px;
  font-weight: 500;
}

.review-feedback-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
  padding-bottom: 8px;
  border-bottom: 1px dashed #e8edf5;
  font-size: 12px;
  color: #5b6472;
}

.review-feedback-meta-name {
  font-weight: 600;
  color: #1f2937;
}

.review-feedback-meta :deep(.lesson-review-badge) {
  margin: 0;
}

.review-feedback-stale {
  color: #7c3aed;
  font-weight: 600;
}

/* ---- 复审通知区 ---- */
.review-feedback-notices {
  margin-bottom: 10px;
  padding: 10px 12px;
  border: 1px solid rgba(124, 58, 237, 0.32);
  border-radius: 10px;
  background: #faf7ff;
}

.review-feedback-notices-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.review-feedback-notices-title {
  font-size: 12px;
  font-weight: 700;
  color: #5b21b6;
}

.review-feedback-notices-cross {
  font-size: 12px;
  line-height: 18px;
}

/* 版本变了：放心复审 */
.review-feedback-notices-cross.is-revised {
  color: #15803d;
  font-weight: 600;
}

/* 版本没变：提醒先别急，可能是上传还没完成 */
.review-feedback-notices-cross.is-unverified {
  color: #b45309;
  font-weight: 600;
}

.review-feedback-notices-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 180px;
  margin: 0;
  padding: 0;
  overflow: auto;
  list-style: none;
}

.review-feedback-notice {
  padding-bottom: 8px;
  border-bottom: 1px dashed #ede9fe;
}

.review-feedback-notice:last-child {
  padding-bottom: 0;
  border-bottom: 0;
}

.review-feedback-notice-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 11px;
  color: #9aa3b2;
}

.review-feedback-notice-actor {
  color: #5b21b6;
  font-weight: 600;
}

.review-feedback-notice-message {
  margin-top: 2px;
  font-size: 12px;
  line-height: 19px;
  color: #1f2937;
  word-break: break-word;
  white-space: pre-wrap;
}

.review-feedback-notices-more {
  margin-top: 8px;
  padding: 0;
  border: 0;
  background: transparent;
  color: #6d28d9;
  font-size: 11px;
  cursor: pointer;
}

.review-feedback-notices-more:hover {
  text-decoration: underline;
}

/* 正文区独立滚动：70vh 封顶，弹层永远不会把整页撑高 */
.review-feedback-scroll {
  max-height: 70vh;
  overflow: auto;
  padding-right: 4px;
}

.review-feedback-unbound {
  margin: 12px 0;
  padding: 10px 12px;
  border: 1px solid #ffe0b2;
  border-radius: 8px;
  background: #fffbf2;
  color: #b45309;
  font-size: 12px;
  line-height: 18px;
}

.review-feedback-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid #f0f2f7;
}

.review-feedback-footnote {
  color: #9aa3b2;
  font-size: 12px;
}
</style>

<style>
/* 弹层是 teleport 到 body 的，wrapClassName 让内容可预测 */
.review-feedback-modal .ant-modal-body {
  padding-bottom: 8px;
}
</style>
