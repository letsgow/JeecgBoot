<template>
  <button
    v-if="visible"
    type="button"
    class="review-summary-bar"
    :data-tone="barTone"
    :disabled="isClean"
    :title="barTitle"
    @click="handleClick"
  >
    <span class="review-summary-dot" aria-hidden="true"></span>
    <!--
      复审通知是最强的待办信号（管理员明确说了「请复审」），排在汇总文案最前面，
      用实色紫色药丸和后面的「N 项待审核」明确区分。
    -->
    <span v-if="noticeCount > 0" class="review-summary-notice" data-notice-count="1">
      {{ noticeText }}
    </span>
    <span class="review-summary-text">{{ title }}</span>
    <span v-if="!isClean" class="review-summary-action" aria-hidden="true">定位 ›</span>
  </button>
</template>

<script setup>
/**
 * 目录顶部汇总条：一眼看出「这本书还有几项待复审 / 待复核 / 待审核 / 需修改」。
 *
 * 文案与配色档位由 useReviewMarkers 统一给出（resolveReviewTone），
 * 复审通知条数由 useReviewNotices 给出，本组件只负责展示与点击跳转。
 * 审核后端不可用时由父组件不挂载本组件（不渲染任何东西）。
 */
import { computed } from 'vue'

const props = defineProps({
  /** 汇总文案，例如「本书 2 项待复核 · 3 项待审核」 */
  title: {
    type: String,
    default: ''
  },
  /** 配色档位：stale（内容已更新，最重）/ revision（需修改）/ pending（待审核）/ clean */
  tone: {
    type: String,
    default: 'pending'
  },
  /** 是否渲染（父组件判定无数据时传 false） */
  show: {
    type: Boolean,
    default: true
  },
  /** 未读复审通知条数（>0 时前面加一枚紫色药丸，并把整条提到最重档） */
  noticeCount: {
    type: Number,
    default: 0
  }
})

const emit = defineEmits(['jump'])

const visible = computed(() => props.show && Boolean(props.title))
/** 有通知时整条走最重的 purple 档，通知没了再回落到 useReviewMarkers 给的档位 */
const barTone = computed(() => (props.noticeCount > 0 ? 'notice' : props.tone || 'pending'))
const isClean = computed(() => barTone.value === 'clean')
const noticeText = computed(() => `${props.noticeCount} 项待复审`)

const barTitle = computed(() => {
  if (props.noticeCount > 0) return '管理员已按你的意见处理，点开对应课时查看复审通知'
  return isClean.value ? '' : '点击定位到第一个需要处理的课时'
})

const handleClick = () => {
  if (isClean.value) return
  emit('jump')
}
</script>

<style scoped>
.review-summary-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  margin: 0;
  padding: 8px 12px;
  border: 1px solid rgba(124, 58, 237, 0.28);
  border-radius: 8px;
  background: #f7f2ff;
  color: #6d28d9;
  font-size: 12px;
  line-height: 18px;
  text-align: left;
  cursor: pointer;
  transition: background 0.15s ease, border-color 0.15s ease;
}

/* 悬停只做轻微加深，配色由 data-tone 决定，避免把橙色/蓝色条也刷成紫色 */
.review-summary-bar:not([data-tone='clean']):hover {
  filter: brightness(0.985);
  border-color: currentColor;
}

.review-summary-bar:focus-visible {
  outline: 2px solid rgba(124, 58, 237, 0.35);
  outline-offset: 1px;
}

.review-summary-dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}

.review-summary-text {
  flex: 1 1 auto;
  min-width: 0;
}

.review-summary-action {
  flex: none;
  font-size: 11px;
  opacity: 0.75;
}

/* 「N 项待复审」药丸：实色紫底白字，比同一行里的任何文字都重 */
.review-summary-notice {
  flex: none;
  padding: 0 8px;
  border-radius: 999px;
  background: #7c3aed;
  color: #ffffff;
  font-size: 11px;
  font-weight: 700;
  line-height: 18px;
  white-space: nowrap;
}

/* 四档配色：待复审 > 内容已更新 > 需修改 > 待审核，越靠前越重 */
.review-summary-bar[data-tone='notice'] {
  border-color: rgba(124, 58, 237, 0.55);
  background: #f3e8ff;
  color: #5b21b6;
  font-weight: 600;
  box-shadow: inset 0 0 0 1px rgba(124, 58, 237, 0.25);
}

.review-summary-bar[data-tone='stale'] {
  border-color: rgba(124, 58, 237, 0.38);
  background: #f3e8ff;
  color: #6d28d9;
  font-weight: 600;
  box-shadow: inset 0 0 0 1px rgba(124, 58, 237, 0.2);
}

.review-summary-bar[data-tone='revision'] {
  border-color: rgba(245, 158, 11, 0.4);
  background: #fffbeb;
  color: #b45309;
}

.review-summary-bar[data-tone='pending'] {
  border-color: rgba(59, 130, 246, 0.28);
  background: #f5f8ff;
  color: #2563eb;
}

/* 全部干净：淡到几乎只是背景色，不抢视线 */
.review-summary-bar[data-tone='clean'] {
  border-color: #ebeef5;
  background: #f7f9fc;
  color: #9aa3b2;
  cursor: default;
}
</style>
