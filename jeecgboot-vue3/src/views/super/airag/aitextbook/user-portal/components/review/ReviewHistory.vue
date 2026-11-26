<template>
  <div class="review-history">
    <div class="history-head">
      <span class="history-title">审核历史</span>
      <span v-if="totalItems" class="history-count">共 {{ totalItems }} 条</span>
    </div>

    <div v-if="loading" class="history-state">
      <a-spin size="small" />
      <span>加载审核历史…</span>
    </div>

    <div v-else-if="error" class="history-state history-error">
      <span>{{ error }}</span>
      <a-button type="link" size="small" @click="$emit('retry')">重试</a-button>
    </div>

    <div v-else-if="!items.length" class="history-state">
      <span>{{ emptyText }}</span>
    </div>

    <template v-else>
      <ul class="history-list">
        <li v-for="(item, index) in items" :key="item.id || index" class="history-item">
          <div class="history-rail" aria-hidden="true">
            <span class="history-dot" :class="`dot-${statusKey(item.status)}`"></span>
            <span v-if="index < items.length - 1" class="history-line"></span>
          </div>

          <div class="history-body">
            <div class="history-meta">
              <span class="history-reviewer">{{ item.reviewerName || '未知审核人' }}</span>
              <span class="history-time">{{ formatTime(item.created) }}</span>
              <ReviewStatusTag :status="item.status" :stale="isStale(item)" />
            </div>

            <div v-if="item.comment" class="history-block">
              <span class="block-label">点评</span>
              <p class="block-text">{{ item.comment }}</p>
            </div>

            <div v-if="item.suggestion" class="history-block">
              <span class="block-label">修改建议</span>
              <p class="block-text">{{ item.suggestion }}</p>
            </div>

            <div v-if="isStale(item)" class="history-stale">
              该审核针对的是旧版本内容，当前内容已更新
            </div>
          </div>
        </li>
      </ul>

      <div v-if="totalPages > 1" class="history-pager">
        <a-pagination
          size="small"
          :current="page"
          :page-size="perPage"
          :total="totalItems"
          :show-size-changer="false"
          @change="(next) => $emit('page-change', next)"
        />
      </div>
    </template>
  </div>
</template>

<script setup>
import { formatReviewTime } from '/@/views/super/airag/aitextbook/user-portal/adapters/reviewService'
import ReviewStatusTag from './ReviewStatusTag.vue'

const props = defineProps({
  items: {
    type: Array,
    default: () => []
  },
  loading: {
    type: Boolean,
    default: false
  },
  error: {
    type: String,
    default: ''
  },
  totalItems: {
    type: Number,
    default: 0
  },
  page: {
    type: Number,
    default: 1
  },
  perPage: {
    type: Number,
    default: 20
  },
  totalPages: {
    type: Number,
    default: 0
  },
  emptyText: {
    type: String,
    default: '暂无审核记录'
  },
  /** 当前内容版本号，用于标出「旧版本审核」 */
  contentVersion: {
    type: String,
    default: ''
  }
})

defineEmits(['page-change', 'retry'])

const formatTime = formatReviewTime

const statusKey = (status) => {
  if (status === 'approved') return 'approved'
  if (status === 'revision_required') return 'revision'
  return 'pending'
}

const isStale = (item) => {
  const current = String(props.contentVersion || '').trim()
  const recorded = String(item?.contentVersion || '').trim()
  if (!current || !recorded) return false
  return current !== recorded
}
</script>

<style scoped>
.review-history {
  font-size: 13px;
  color: #1f2937;
}

.history-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 10px;
}

.history-title {
  font-weight: 600;
  font-size: 13px;
  color: #111827;
}

.history-count {
  font-size: 12px;
  color: #9ca3af;
}

.history-state {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 0;
  color: #8b93a3;
  font-size: 12px;
}

.history-error {
  color: #d46b08;
}

.history-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.history-item {
  display: flex;
  gap: 10px;
}

.history-rail {
  position: relative;
  width: 10px;
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding-top: 5px;
}

.history-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #cbd5e1;
  flex: none;
}

.dot-approved {
  background: #52c41a;
}

.dot-revision {
  background: #fa8c16;
}

.history-line {
  flex: 1;
  width: 1px;
  background: #e5e7eb;
  margin: 4px 0 0;
}

.history-body {
  flex: 1;
  min-width: 0;
  padding-bottom: 14px;
}

.history-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  line-height: 20px;
}

.history-reviewer {
  font-weight: 600;
  color: #111827;
}

.history-time {
  font-size: 12px;
  color: #9ca3af;
}

.history-block {
  margin-top: 6px;
}

.block-label {
  display: inline-block;
  font-size: 11px;
  color: #6b7280;
  background: #f3f4f6;
  border-radius: 4px;
  padding: 1px 6px;
  margin-bottom: 3px;
}

.block-text {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  color: #374151;
  line-height: 1.65;
}

.history-stale {
  margin-top: 6px;
  font-size: 11px;
  color: #7c3aed;
  background: #f5f3ff;
  border-radius: 4px;
  padding: 2px 8px;
  display: inline-block;
}

.history-pager {
  display: flex;
  justify-content: flex-end;
  padding-top: 4px;
}
</style>
