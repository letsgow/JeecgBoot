<template>
  <a-drawer
    :open="open"
    :title="`审核与复审 — ${contentTitle || contentId}`"
    width="520"
    @close="$emit('update:open', false)"
  >
    <div v-if="latestRecord" class="mb-4 p-3 rounded border" style="background: #fafafa">
      <div class="flex items-center justify-between mb-2">
        <span class="font-medium">当前最新结论</span>
        <a-tag :color="statusTag.color">{{ statusTag.label }}</a-tag>
      </div>
      <div class="text-xs text-gray-500 mb-2">
        审核人：{{ latestRecord.reviewerName || latestRecord.reviewerId }} ·
        {{ formatTime(latestRecord.createdAt) }}
      </div>
      <div v-if="latestRecord.comment" class="text-sm mb-1">
        <strong>点评：</strong>{{ latestRecord.comment }}
      </div>
      <div v-if="latestRecord.suggestion" class="text-sm text-orange-700">
        <strong>修改建议：</strong>{{ latestRecord.suggestion }}
      </div>
      <a-alert
        v-if="isVersionStale"
        class="mt-2"
        type="warning"
        show-icon
        message="正文版本已更新，当前内容与上次审核时不一致，请重新审核确认"
      />
    </div>
    <a-alert v-else class="mb-4" type="info" show-icon message="当前内容暂无审核记录（待审核）" />

    <div v-if="notices.length" class="mb-4">
      <div class="font-medium mb-2">复审通知</div>
      <div
        v-for="n in notices"
        :key="n.id"
        class="p-2 mb-2 rounded border text-sm"
        style="background: #f6ffed; border-color: #b7eb8f"
      >
        <div class="text-xs text-gray-500 mb-1">
          {{ n.actorName || n.actorId }} · {{ formatTime(n.createdAt) }}
        </div>
        <div>{{ n.message }}</div>
      </div>
    </div>

    <a-tabs v-model:activeKey="activeTab">
      <a-tab-pane key="review" tab="提交审核">
        <a-form layout="vertical">
          <a-form-item label="审核结论">
            <a-radio-group v-model:value="form.status">
              <a-radio value="approved">通过</a-radio>
              <a-radio value="revision_required">退回修改</a-radio>
            </a-radio-group>
          </a-form-item>
          <a-form-item label="审核点评（选填）">
            <a-textarea v-model:value="form.comment" :rows="3" placeholder="输入整体评价或说明" />
          </a-form-item>
          <a-form-item v-if="form.status === 'revision_required'" label="修改建议（退回时必填）" required>
            <a-textarea v-model:value="form.suggestion" :rows="3" placeholder="请写明需要修改的具体内容" />
          </a-form-item>
          <a-button type="primary" :loading="submitting" @click="handleSubmitReview">提交审核结论</a-button>
        </a-form>
      </a-tab-pane>

      <a-tab-pane key="notice" tab="发布复审通知">
        <a-form layout="vertical">
          <a-form-item label="修改处理说明（通知老师复审）" required>
            <a-textarea
              v-model:value="noticeMessage"
              :rows="3"
              :maxlength="500"
              show-count
              placeholder="例如：已按意见补充思政案例并修正表述，请老师复审"
            />
          </a-form-item>
          <a-button type="primary" :loading="submittingNotice" @click="handlePublishNotice">
            发送复审通知
          </a-button>
        </a-form>
      </a-tab-pane>

      <a-tab-pane key="history" :tab="`历史记录 (${history.length})`">
        <a-spin :spinning="loading">
          <a-empty v-if="!history.length" description="暂无历史记录" />
          <a-timeline v-else class="mt-2">
            <a-timeline-item
              v-for="item in history"
              :key="item.id"
              :color="item.status === 'approved' ? 'green' : 'red'"
            >
              <div class="flex items-center gap-2">
                <a-tag :color="item.status === 'approved' ? 'green' : 'orange'">
                  {{ item.status === 'approved' ? '已通过' : '需修改' }}
                </a-tag>
                <span class="text-xs text-gray-500">
                  {{ item.reviewerName || item.reviewerId }} · {{ formatTime(item.createdAt) }}
                </span>
              </div>
              <div v-if="item.comment" class="text-sm mt-1">点评：{{ item.comment }}</div>
              <div v-if="item.suggestion" class="text-sm text-orange-700 mt-1">建议：{{ item.suggestion }}</div>
            </a-timeline-item>
          </a-timeline>
        </a-spin>
      </a-tab-pane>
    </a-tabs>
  </a-drawer>
</template>

<script lang="ts" setup>
  import { computed, reactive, ref, watch } from 'vue';
  import { message } from 'ant-design-vue';
  import {
    fetchReviewHistory,
    fetchReviewLatest,
    fetchReviewNotices,
    publishReviewNotice,
    submitReviewRecord,
    type ReviewContentType,
    type ReviewNotice,
    type ReviewRecord,
    type ReviewStatus,
  } from '../../TextbookPortal.api';

  const props = defineProps<{
    open: boolean;
    bookId: string;
    contentType: ReviewContentType;
    contentId: string;
    contentTitle?: string;
    unitId?: string;
    lessonId?: string;
    contentVersion?: string;
  }>();

  const emit = defineEmits<{
    (e: 'update:open', v: boolean): void;
    (e: 'updated'): void;
  }>();

  const activeTab = ref('review');
  const loading = ref(false);
  const submitting = ref(false);
  const submittingNotice = ref(false);
  const latestRecord = ref<ReviewRecord | null>(null);
  const history = ref<ReviewRecord[]>([]);
  const notices = ref<ReviewNotice[]>([]);
  const noticeMessage = ref('');

  const form = reactive<{ status: ReviewStatus; comment: string; suggestion: string }>({
    status: 'approved',
    comment: '',
    suggestion: '',
  });

  const isVersionStale = computed(() => {
    if (!latestRecord.value || !props.contentVersion || !latestRecord.value.contentVersion) return false;
    return latestRecord.value.contentVersion !== props.contentVersion;
  });

  const statusTag = computed(() => {
    if (!latestRecord.value) return { color: 'default', label: '待审核' };
    if (isVersionStale.value) return { color: 'purple', label: '内容已更新' };
    return latestRecord.value.status === 'approved'
      ? { color: 'green', label: '已通过' }
      : { color: 'orange', label: '需修改' };
  });

  async function loadAll() {
    if (!props.open || !props.bookId || !props.contentId) return;
    loading.value = true;
    try {
      const [latestRes, histRes, noticeRes] = await Promise.all([
        fetchReviewLatest({
          bookId: props.bookId,
          contentType: props.contentType,
          contentId: props.contentId,
        }),
        fetchReviewHistory({
          bookId: props.bookId,
          contentType: props.contentType,
          contentId: props.contentId,
        }),
        fetchReviewNotices({
          bookId: props.bookId,
          contentType: props.contentType,
          contentId: props.contentId,
        }),
      ]);
      latestRecord.value = latestRes?.record || null;
      history.value = histRes?.items || [];
      notices.value = Array.isArray(noticeRes) ? noticeRes : [];
    } catch (e: any) {
      message.error(e?.message || '加载审核数据失败');
    } finally {
      loading.value = false;
    }
  }

  async function handleSubmitReview() {
    if (form.status === 'revision_required' && !form.suggestion.trim()) {
      message.warning('退回修改时必须填写修改建议');
      return;
    }
    submitting.value = true;
    try {
      await submitReviewRecord({
        bookId: props.bookId,
        contentType: props.contentType,
        reviewLevel: 'lesson',
        unitId: props.unitId || 'default',
        lessonId: props.lessonId || props.contentId,
        contentId: props.contentId,
        contentTitle: props.contentTitle || props.contentId,
        contentVersion: props.contentVersion || '',
        status: form.status,
        comment: form.comment.trim(),
        suggestion: form.suggestion.trim(),
      });
      message.success('审核记录已提交');
      form.comment = '';
      form.suggestion = '';
      await loadAll();
      emit('updated');
    } catch (e: any) {
      message.error(e?.message || '提交审核失败');
    } finally {
      submitting.value = false;
    }
  }

  async function handlePublishNotice() {
    if (!noticeMessage.value.trim()) {
      message.warning('请填写处理说明');
      return;
    }
    submittingNotice.value = true;
    try {
      await publishReviewNotice({
        bookId: props.bookId,
        contentType: props.contentType,
        contentId: props.contentId,
        unitId: props.unitId,
        lessonId: props.lessonId,
        message: noticeMessage.value.trim(),
      });
      message.success('复审通知已发送');
      noticeMessage.value = '';
      await loadAll();
      emit('updated');
    } catch (e: any) {
      message.error(e?.message || '发送复审通知失败');
    } finally {
      submittingNotice.value = false;
    }
  }

  function formatTime(iso?: string) {
    if (!iso) return '';
    return new Date(iso).toLocaleString('zh-CN');
  }

  watch(
    () => [props.open, props.bookId, props.contentType, props.contentId],
    () => {
      if (props.open) loadAll();
    }
  );
</script>
