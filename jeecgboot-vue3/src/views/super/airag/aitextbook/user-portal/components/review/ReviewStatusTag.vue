<template>
  <a-tag :color="meta.color" class="review-status-tag" :bordered="false">
    {{ meta.label }}
  </a-tag>
</template>

<script setup>
import { computed } from 'vue'
import { getReviewStatusMeta } from '/@/views/super/airag/aitextbook/user-portal/adapters/reviewService'

const props = defineProps({
  /** approved | revision_required | 空值（待审核） */
  status: {
    type: String,
    default: ''
  },
  /** 内容版本与审核时不一致时，强制显示为待审核 */
  stale: {
    type: Boolean,
    default: false
  }
})

const meta = computed(() => {
  if (props.stale) {
    return { key: 'stale', label: '内容已更新', color: 'purple' }
  }
  return getReviewStatusMeta(props.status)
})
</script>

<style scoped>
.review-status-tag {
  margin: 0;
  font-size: 12px;
  line-height: 20px;
  padding: 0 8px;
  border-radius: 10px;
}
</style>
