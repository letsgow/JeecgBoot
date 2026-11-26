<template>
  <span v-if="meta" class="lesson-review-badge-wrap">
    <a-tag
      :color="meta.color"
      :class="['lesson-review-badge', `lesson-review-badge--${meta.key}`]"
      :data-state="meta.key"
      :data-version-checked="versionCheckable ? '1' : '0'"
      :title="badgeTitle"
      :bordered="false"
    >
      {{ meta.label }}
    </a-tag>
    <!--
      未读复审通知：管理员说「已按你的意见改好了，请复审」。
      四态角标表达的是「审核结论」，这里是「有新消息」，两者互不替代，
      所以只在角标旁边加一个小圆点，不改角标本身的颜色和文案。
    -->
    <span
      v-if="hasNotice"
      class="lesson-review-notice-dot"
      role="img"
      :title="noticeHint"
      :aria-label="noticeHint"
      data-notice-dot="1"
    ></span>
  </span>
</template>

<script setup>
/**
 * 课时卡片上的审核角标。
 *
 * 只负责「把标记画出来」，四态语义（含版本号比对）全部来自
 * src/composables/useReviewMarkers.js —— 这里不做任何判断，
 * 避免角标和汇总条各算一套、结论打架。
 *
 * hasNotice 由 useReviewNotices().hasUnreadFor() 算好传进来，
 * 这里同样不做判断：有未读复审通知就在角标旁点一个小紫点。
 */
import { computed } from 'vue'
import { NO_VERSION_HINT, STALE_HINT } from '/@/views/super/airag/aitextbook/user-portal/composables/useReviewMarkers'
import { toText } from '/@/views/super/airag/aitextbook/user-portal/utils/reviewTarget'

const props = defineProps({
  /** useReviewMarkers 产出的标记对象 { key, label, color }；为空则不渲染 */
  marker: {
    type: Object,
    default: null
  },
  /** 是否有未读的复审通知（管理员已按意见处理并请复审） */
  hasNotice: {
    type: Boolean,
    default: false
  },
  /**
   * 这条结论是否真的经过版本核对。
   * 由调用方用 isVersionCheckable(最新审核记录, 页面算出的 contentVersion) 算好传进来：
   * 书级（review_level='global'）记录、版本号机制上线前的老记录、正文缺失算不出版本，
   * 三种情况都是 false —— 此时不能静默显示「已通过」，要在 tooltip 里明说判断不了。
   */
  versionCheckable: {
    type: Boolean,
    default: true
  }
})

const staleHint = STALE_HINT
const noticeHint = '管理员已按意见处理，请复审'
const meta = computed(() => (props.marker?.key ? props.marker : null))

/**
 * tooltip 三档：
 *   1. 内容已更新 —— 提示「需重新审核」，版本比对已经给出明确结论；
 *   2. 版本判断不了 —— 补一句 NO_VERSION_HINT，别让老师以为内容确认没变；
 *   3. 其余 —— 只显示结论本身。
 *
 * 第 2 档只对「已有审核结论」的课时生效（approved / revision）：
 * 「待审核」意味着这条内容**从来没审过**，此时「无内容版本」虽然是真话却毫无信息量，
 * 反而像一条警告，让老师以为哪里坏了。没有记录就没有「判断不了」这回事。
 */
const badgeTitle = computed(() => {
  const label = toText(meta.value?.label)
  const key = meta.value?.key
  if (key === 'stale') return staleHint
  const hasConclusion = key === 'approved' || key === 'revision'
  if (hasConclusion && !props.versionCheckable) return `${label} · ${NO_VERSION_HINT}`
  return label
})
</script>

<style scoped>
.lesson-review-badge-wrap {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.lesson-review-badge {
  margin: 0;
  font-size: 11px;
  line-height: 18px;
  padding: 0 7px;
  border-radius: 9px;
  white-space: nowrap;
}

/* 待审核：压到最淡，只是提醒「还没人看」 */
.lesson-review-badge--pending {
  color: #818999;
  background: #f2f4f8;
}

/* 内容已更新：老师最需要看见的状态，用实色描边把它顶出来 */
.lesson-review-badge--stale {
  color: #7c3aed;
  background: #f3e8ff;
  box-shadow: inset 0 0 0 1px rgba(124, 58, 237, 0.45);
  font-weight: 600;
}

/* 未读复审通知小圆点：紫色 + 外环，扫一眼就能从一堆角标里挑出来 */
.lesson-review-notice-dot {
  flex: none;
  display: inline-block;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #7c3aed;
  box-shadow: 0 0 0 2px rgba(124, 58, 237, 0.2);
}
</style>
