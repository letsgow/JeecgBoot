import { reactive } from 'vue';
import {
  fetchReviewHistory,
  fetchReviewLatest,
  fetchReviewNotices as apiFetchNotices,
  fetchReviewRecords,
  fetchReviewSummary,
  fetchTextbookHealth,
  publishReviewNotice,
  submitReviewRecord,
  type ReviewContentType,
  type ReviewRecord,
} from '../../TextbookPortal.api';

export const REVIEW_NOTICE_MAX_MESSAGE = 500;

export const reviewBackend = reactive({
  checked: true,
  reachable: true,
  configured: true,
  ok: true,
  database: 'ok',
  error: '',
  detail: '',
});

export function isReviewAvailable() {
  return reviewBackend.ok;
}

export function isReviewConfigured() {
  return reviewBackend.configured;
}

export function getReviewUnavailableReason() {
  return reviewBackend.ok ? '' : reviewBackend.error || '审核服务暂不可用';
}

export async function checkReviewHealth() {
  try {
    const res: any = await fetchTextbookHealth();
    reviewBackend.checked = true;
    reviewBackend.reachable = true;
    reviewBackend.configured = true;
    reviewBackend.ok = Boolean(res?.ok ?? true);
    reviewBackend.database = res?.database || 'ok';
    reviewBackend.error = res?.error || '';
  } catch (e: any) {
    reviewBackend.checked = true;
    reviewBackend.reachable = false;
    reviewBackend.ok = false;
    reviewBackend.error = e?.message || '无法连接审核服务';
  }
  return { ...reviewBackend };
}

export function resetReviewBackend() {
  reviewBackend.checked = false;
}

function normalizeRecord(r: ReviewRecord | null | undefined) {
  if (!r) return null;
  return {
    ...r,
    created: r.createdAt,
    createdAt: r.createdAt,
  };
}

export async function getLatestReview(params: {
  bookId: string;
  contentType: ReviewContentType;
  reviewLevel?: 'lesson' | 'global';
  contentId: string;
}) {
  const res = await fetchReviewLatest(params);
  return normalizeRecord(res?.record);
}

export async function getReviewHistory(params: {
  bookId: string;
  contentType: ReviewContentType;
  reviewLevel?: 'lesson' | 'global';
  contentId: string;
  page?: number;
  pageSize?: number;
}) {
  const res = await fetchReviewHistory(params);
  return {
    items: (res?.items || []).map(normalizeRecord),
    total: res?.total || 0,
    totalItems: res?.total || 0,
    page: params.page || 1,
    pageSize: params.pageSize || 20,
  };
}

export async function getReviewSummary(params: { bookId: string; contentType?: ReviewContentType } | string, contentType?: ReviewContentType) {
  const bookId = typeof params === 'string' ? params : params.bookId;
  const type = typeof params === 'string' ? contentType : params.contentType;
  const res = await fetchReviewSummary(bookId, type);
  const items = (res?.items || []).map(normalizeRecord);
  const byContentId: Record<string, any> = {};
  for (const item of items) {
    if (item?.contentId) byContentId[item.contentId] = item;
  }
  return { bookId, items, byContentId, map: byContentId };
}

export async function submitReview(payload: any) {
  const rec = await submitReviewRecord({
    bookId: payload.bookId,
    contentType: payload.contentType,
    reviewLevel: payload.reviewLevel || 'lesson',
    unitId: payload.unitId,
    lessonId: payload.lessonId,
    contentId: payload.contentId,
    contentTitle: payload.contentTitle || payload.contentId,
    contentVersion: payload.contentVersion || '',
    status: payload.status,
    comment: payload.comment || '',
    suggestion: payload.suggestion || '',
  });
  return normalizeRecord(rec);
}

export const createReview = submitReview;

export async function listReviewRecords(params: any) {
  const res = await fetchReviewRecords(params || {});
  return {
    items: (res?.items || []).map(normalizeRecord),
    total: res?.total || 0,
    page: res?.page || 1,
    pageSize: res?.pageSize || 20,
  };
}

export async function fetchReviewNotices(params: {
  bookId: string;
  contentType?: ReviewContentType;
  contentId?: string;
}) {
  const list = (await apiFetchNotices(params)) || [];
  return list.map((n) => ({ ...n, created: n.createdAt }));
}

export async function createReviewNotice(payload: {
  bookId: string;
  contentType: ReviewContentType;
  contentId: string;
  unitId?: string;
  lessonId?: string;
  message: string;
}) {
  const res = await publishReviewNotice(payload);
  return { ...res, created: res?.createdAt };
}

export const postReviewNotice = createReviewNotice;

export function validateReviewPayload(payload: any) {
  const errors: string[] = [];
  if (!payload?.status || !['approved', 'revision_required'].includes(payload.status)) {
    errors.push('请选择审核结论');
  }
  if (payload?.status === 'revision_required' && !String(payload.suggestion || '').trim()) {
    errors.push('退回修改时必须填写修改建议');
  }
  return { valid: errors.length === 0, errors, message: errors[0] || '' };
}

export function validateNoticePayload(payload: any) {
  const msg = String(payload?.message || '').trim();
  if (!msg) return { valid: false, message: '请填写处理说明' };
  if (msg.length > REVIEW_NOTICE_MAX_MESSAGE) {
    return { valid: false, message: `处理说明不能超过 ${REVIEW_NOTICE_MAX_MESSAGE} 字` };
  }
  return { valid: true, message: '' };
}

export function getReviewStatusMeta(status?: string) {
  if (status === 'approved') return { label: '已通过', color: 'green', badge: 'success' };
  if (status === 'revision_required') return { label: '需修改', color: 'orange', badge: 'warning' };
  return { label: '待审核', color: 'default', badge: 'default' };
}

export function formatReviewTime(iso?: string) {
  if (!iso) return '';
  try {
    return new Date(iso).toLocaleString('zh-CN');
  } catch {
    return String(iso);
  }
}

export const formatNoticeTime = formatReviewTime;
