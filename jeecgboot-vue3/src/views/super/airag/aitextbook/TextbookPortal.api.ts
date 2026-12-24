import { defHttp } from '/@/utils/http/axios';

const CONTENT_BASE = '/airag/textbook/content';
const GRAPH_BASE = '/airag/textbook/graph';
const REVIEW_BASE = '/airag/textbook/review';

export type TextbookContentType = 'kp' | 'ideology' | 'card' | 'podcast' | 'unitGraph';
export type ReviewContentType = 'kp' | 'ideology' | 'card' | 'podcast';
export type ReviewStatus = 'approved' | 'revision_required';
export type TextbookAiModuleCode =
  | 'self-learning'
  | 'knowledge-cards'
  | 'knowledge-points'
  | 'ideological'
  | 'podcast'
  | 'knowledge-graph'
  | 'unit-graph';

export const TEXTBOOK_AI_MODULE_DEFS: { code: TextbookAiModuleCode; name: string; scope: 'book' | 'lesson' }[] = [
  { code: 'self-learning', name: 'AI伴学问答', scope: 'book' },
  { code: 'knowledge-cards', name: '知识卡片', scope: 'lesson' },
  { code: 'knowledge-points', name: '核心知识点', scope: 'lesson' },
  { code: 'ideological', name: '课程思政', scope: 'lesson' },
  { code: 'podcast', name: 'AI播客', scope: 'lesson' },
  { code: 'knowledge-graph', name: '全书知识图谱', scope: 'lesson' },
  { code: 'unit-graph', name: '单元图谱', scope: 'lesson' },
];

export interface TextbookChatAppBinding {
  appId: string;
  appName: string;
  knowledgeId: string;
  importId: string;
}

export interface TextbookModuleState {
  code: TextbookAiModuleCode;
  name: string;
  scope: 'book' | 'lesson';
  hasData: boolean;
  switchEnabled: boolean;
  online: boolean;
  count: number;
  appId?: string;
  appName?: string;
  knowledgeId?: string;
  importId?: string;
}

export interface TextbookModulesResponse {
  bookId: string;
  title: string;
  exists: boolean;
  bookEnabled: boolean;
  switchConfigured: boolean;
  enabledModules: TextbookAiModuleCode[];
  onlineModules: TextbookAiModuleCode[];
  chatApp: TextbookChatAppBinding | null;
  boundChatApp: TextbookChatAppBinding | null;
  modules: TextbookModuleState[];
  lessons?: Record<string, TextbookAiModuleCode[]>;
  lesson?: {
    lessonId: string;
    lessonModules: TextbookAiModuleCode[];
    onlineModules: TextbookAiModuleCode[];
  };
}

export const CONTENT_TYPE_LABELS: Record<TextbookContentType | 'graph', string> = {
  ideology: '课程思政',
  kp: '知识点 (KP)',
  podcast: '教材播客',
  card: '知识卡片',
  unitGraph: '单元图谱',
  graph: '全书知识图谱',
};

export interface TextbookBookItem {
  id: string;
  bookId: string;
  title: string;
  subtitle?: string;
  description?: string;
  cover?: string;
  author?: string;
  category?: string;
  enabled: boolean;
  updatedAt?: string;
  counts: Record<string, number>;
  graphEntityCount: number;
  switchConfigured?: boolean;
  enabledModules?: TextbookAiModuleCode[];
  onlineModules?: TextbookAiModuleCode[];
  chatApp?: TextbookChatAppBinding | null;
  boundChatApp?: TextbookChatAppBinding | null;
  modules?: TextbookModuleState[];
}

export interface TextbookBookDetail extends TextbookBookItem {
  meta?: Record<string, any>;
  catalog?: any[];
  podcasts?: any[];
}

export interface ContentFileItem {
  id: string;
  rev: number;
  status: string;
  source: string;
  updatedBy?: string;
  updatedAt?: string;
  size: number;
}

export interface ContentDocument {
  bookId: string;
  type: TextbookContentType;
  id: string;
  content: string;
  rev: number;
  status: string;
  updatedBy?: string;
  updatedAt?: string;
}

export interface ContentVersionItem {
  rev: number;
  file: string;
  actorId?: string;
  actorName?: string;
  createdAt?: string;
  size: number;
}

export interface GraphData {
  bookId: string;
  docVersion: number;
  updatedBy?: string;
  updatedAt?: string;
  metadata: Record<string, any>;
  entities: Record<string, any>[];
  relations: Record<string, any>[];
}

export interface ReviewRecord {
  id: string;
  bookId: string;
  contentType: ReviewContentType;
  reviewLevel: 'lesson' | 'global';
  unitId: string;
  lessonId: string;
  contentId: string;
  contentTitle: string;
  contentVersion: string;
  status: ReviewStatus;
  comment: string;
  suggestion: string;
  reviewerId: string;
  reviewerName: string;
  reviewerTag: string;
  createdAt: string;
}

export interface ReviewNotice {
  id: string;
  bookId: string;
  contentType: ReviewContentType;
  contentId: string;
  unitId?: string;
  lessonId?: string;
  kind: string;
  message: string;
  actorId: string;
  actorName?: string;
  createdAt: string;
}

export interface ReviewAssignment {
  id?: number;
  bookId: string;
  tag: string;
  scopeType: 'book' | 'unit' | 'lesson';
  scopeId: string;
  role: 'reviewer' | 'graph_editor';
  createdAt?: string;
}

/** 轻量内容指纹（FNV-1a 8位十六进制，与 AIBOOK-CHAT 同口径） */
export function computeContentVersion(text: string): string {
  let hash = 0x811c9dc5;
  const s = String(text ?? '');
  for (let i = 0; i < s.length; i++) {
    hash ^= s.charCodeAt(i);
    hash = Math.imul(hash, 0x01000193);
  }
  return (hash >>> 0).toString(16).padStart(8, '0');
}

// ── 内容文档接口 ────────────────────────────────────────────────────────
export const fetchTextbookHealth = () => defHttp.get({ url: `${CONTENT_BASE}/health` });

export const fetchTextbookBooks = () =>
  defHttp.get<TextbookBookItem[]>({ url: `${CONTENT_BASE}/books` });

export const fetchTextbookBookDetail = (bookId: string) =>
  defHttp.get<TextbookBookDetail>({ url: `${CONTENT_BASE}/book`, params: { bookId } });

export const saveTextbookBook = (params: {
  bookId: string;
  title: string;
  subtitle?: string;
  description?: string;
  cover?: string;
  author?: string;
  category?: string;
  catalog?: string | Record<string, any> | any[];
  podcasts?: string | Record<string, any> | any[];
  enabled?: boolean;
  enabledModules?: TextbookAiModuleCode[];
}) => defHttp.put({ url: `${CONTENT_BASE}/book`, params });

export const fetchTextbookModules = (bookId: string, options?: { includeLessons?: boolean; lessonId?: string }) =>
  defHttp.get<TextbookModulesResponse>({
    url: `${CONTENT_BASE}/modules/check`,
    params: {
      bookId,
      ...(options?.includeLessons ? { includeLessons: true } : {}),
      ...(options?.lessonId ? { lessonId: options.lessonId } : {}),
    },
  });

export const fetchTextbookModulesBatch = (bookIds: string[]) =>
  defHttp.get<Record<string, TextbookModulesResponse>>({
    url: `${CONTENT_BASE}/modules/batch`,
    params: { bookIds: bookIds.join(',') },
  });

export const saveTextbookModules = (params: { bookId: string; enabledModules: TextbookAiModuleCode[] }) =>
  defHttp.put<TextbookModulesResponse>({ url: `${CONTENT_BASE}/modules`, params });

export const fetchTextbookManifest = (bookId: string) =>
  defHttp.get<Record<TextbookContentType, string[]>>({ url: `${CONTENT_BASE}/manifest`, params: { bookId } });

export const fetchTextbookFiles = (bookId: string, type: TextbookContentType) =>
  defHttp.get<ContentFileItem[]>({ url: `${CONTENT_BASE}/files`, params: { bookId, type } });

export const fetchTextbookFile = (bookId: string, type: TextbookContentType, id: string) =>
  defHttp.get<ContentDocument>({ url: `${CONTENT_BASE}/file`, params: { bookId, type, id } }, { isTransformResponse: true });

export const saveTextbookFile = (params: {
  bookId: string;
  type: TextbookContentType;
  id: string;
  content: string;
  rev?: number | null;
  force?: boolean;
}) => defHttp.put({ url: `${CONTENT_BASE}/file`, params }, { isTransformResponse: false });

export const batchImportTextbookFiles = (params: {
  bookId: string;
  files: { type: TextbookContentType; id: string; content: string }[];
}) => defHttp.post({ url: `${CONTENT_BASE}/batch`, params });

export const deleteTextbookFile = (bookId: string, type: TextbookContentType, id: string) =>
  defHttp.delete({ url: `${CONTENT_BASE}/file`, params: { bookId, type, id } }, { joinParamsToUrl: true });

export const fetchTextbookFileVersions = (bookId: string, type: TextbookContentType, id: string) =>
  defHttp.get<ContentVersionItem[]>({ url: `${CONTENT_BASE}/versions`, params: { bookId, type, id } });

export const fetchTextbookFileVersion = (bookId: string, type: TextbookContentType, id: string, rev: number) =>
  defHttp.get<{ rev: number; content: string; actorName?: string; createdAt?: string }>({
    url: `${CONTENT_BASE}/version`,
    params: { bookId, type, id, rev },
  });

export const rollbackTextbookFile = (params: {
  bookId: string;
  type: TextbookContentType;
  id: string;
  rev: number;
}) => defHttp.post({ url: `${CONTENT_BASE}/rollback`, params });

// ── 知识图谱接口 ────────────────────────────────────────────────────────
export const fetchGraphBooks = () => defHttp.get({ url: `${GRAPH_BASE}/books` });

export const fetchGraphData = (bookId: string) =>
  defHttp.get<GraphData>({ url: `${GRAPH_BASE}/data`, params: { bookId } });

export const saveGraphData = (params: {
  bookId: string;
  ops?: Record<string, any>[];
  metadata?: Record<string, any>;
  entities?: Record<string, any>[];
  relations?: Record<string, any>[];
}) => defHttp.post({ url: `${GRAPH_BASE}/save`, params });

export const importGraphJson = (params: { bookId: string; graph: string | Record<string, any> }) =>
  defHttp.post({ url: `${GRAPH_BASE}/import`, params });

export const fetchGraphSnapshots = (bookId: string) =>
  defHttp.get({ url: `${GRAPH_BASE}/snapshots`, params: { bookId } });

export const restoreGraphSnapshot = (params: { bookId: string; label?: string }) =>
  defHttp.post({ url: `${GRAPH_BASE}/restore`, params });

export const fetchGraphOps = (bookId: string, limit = 50) =>
  defHttp.get({ url: `${GRAPH_BASE}/ops`, params: { bookId, limit } });

// ── 审核流接口 ──────────────────────────────────────────────────────────
export const fetchReviewLatest = (params: {
  bookId: string;
  contentType: ReviewContentType;
  reviewLevel?: 'lesson' | 'global';
  contentId: string;
}) => defHttp.get<{ record: ReviewRecord | null }>({ url: `${REVIEW_BASE}/latest`, params });

export const fetchReviewHistory = (params: {
  bookId: string;
  contentType: ReviewContentType;
  reviewLevel?: 'lesson' | 'global';
  contentId: string;
  page?: number;
  pageSize?: number;
}) => defHttp.get<{ items: ReviewRecord[]; total: number }>({ url: `${REVIEW_BASE}/history`, params });

export const fetchReviewSummary = (bookId: string, contentType?: ReviewContentType) =>
  defHttp.get<{ bookId: string; items: ReviewRecord[] }>({
    url: `${REVIEW_BASE}/summary`,
    params: { bookId, contentType },
  });

export const fetchReviewRecords = (params: {
  bookId?: string;
  contentType?: ReviewContentType | '';
  status?: ReviewStatus | '';
  reviewerId?: string;
  page?: number;
  pageSize?: number;
}) => defHttp.get<{ items: ReviewRecord[]; total: number; page: number; pageSize: number }>({
  url: `${REVIEW_BASE}/records`,
  params,
});

export const submitReviewRecord = (params: {
  bookId: string;
  contentType: ReviewContentType;
  reviewLevel?: 'lesson' | 'global';
  unitId?: string;
  lessonId?: string;
  contentId: string;
  contentTitle: string;
  contentVersion?: string;
  status: ReviewStatus;
  comment?: string;
  suggestion?: string;
}) => defHttp.post<ReviewRecord>({ url: `${REVIEW_BASE}/records`, params });

export const fetchReviewNotices = (params: {
  bookId: string;
  contentType?: ReviewContentType;
  contentId?: string;
}) => defHttp.get<ReviewNotice[]>({ url: `${REVIEW_BASE}/notices`, params });

export const publishReviewNotice = (params: {
  bookId: string;
  contentType: ReviewContentType;
  contentId: string;
  unitId?: string;
  lessonId?: string;
  message: string;
}) => defHttp.post<ReviewNotice>({ url: `${REVIEW_BASE}/notices`, params });

export const fetchReviewAssignments = (bookId: string, tag?: string) =>
  defHttp.get<ReviewAssignment[]>({ url: `${REVIEW_BASE}/assignments`, params: { bookId, tag } });

export const saveReviewAssignments = (params: {
  bookId: string;
  tag: string;
  scopes: { scopeType: 'book' | 'unit' | 'lesson'; scopeId: string; role: 'reviewer' | 'graph_editor' }[];
}) => defHttp.put({ url: `${REVIEW_BASE}/assignments`, params });
