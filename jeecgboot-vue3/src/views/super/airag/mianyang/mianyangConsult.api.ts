import { defHttp } from '/@/utils/http/axios';

enum Api {
  daily = '/airag/chat/history/daily',
  list = '/airag/chat/history/list',
  detail = '/airag/chat/history/detail',
}

/** 绵阳招生咨询只查看这一个应用的归档会话。 */
export const MIANYANG_APP_ID = '2120397233243033602';

export interface DailyCount {
  date: string;
  sessionCount: number;
}

export interface SessionSummary {
  appId: string;
  appName: string;
  conversationId: string;
  firstQuestion: string;
  firstAnswer?: string | null;
  firstTime: string;
  lastTime: string;
  turnCount: number;
}

export interface RecallChunk {
  id: string;
  docName?: string | null;
  knowledgeName?: string | null;
  score: number;
  scoreMetric?: string | null;
  rankNo: number;
  usedInContext?: number | null;
  chunkText: string;
  contextText?: string | null;
}

export interface HistoryTurn {
  historyId: string;
  appName?: string | null;
  question: string;
  answer?: string | null;
  status?: string | null;
  retrievalCaptureStatus?: string | null;
  createTime?: string | null;
  finishTime?: string | null;
  chunks: RecallChunk[];
}

export interface SessionDetail {
  appId: string;
  appName: string;
  conversationId: string;
  turns: HistoryTurn[];
}

export interface HistoryQuery {
  startDate?: string;
  endDate?: string;
  appId?: string;
  date?: string;
  pageNo?: number;
  pageSize?: number;
  sortField?: string;
  sortOrder?: string;
}

/** 按天统计当前租户的会话数。 */
export const daily = (params: HistoryQuery) =>
  defHttp.get<DailyCount[]>({ url: Api.daily, params: { ...params, appId: MIANYANG_APP_ID } });

/** 分页查询会话摘要。返回 MyBatis Page，含 records 与 total。 */
export const list = (params: HistoryQuery) => defHttp.get({ url: Api.list, params: { ...params, appId: MIANYANG_APP_ID } });

/** 查询一个会话的全部归档轮次和召回分片。 */
export const detail = (params: { conversationId: string; appId?: string }) =>
  defHttp.get<SessionDetail>({ url: Api.detail, params: { ...params, appId: MIANYANG_APP_ID } });
