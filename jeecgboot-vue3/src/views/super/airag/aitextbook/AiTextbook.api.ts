import { defHttp } from '/@/utils/http/axios';
import { Modal } from 'ant-design-vue';

/**
 * 教材 Agent 管理接口。
 *
 * 复用现有 AI 应用接口，仅通过 type=chatTextbook 区分教材 agent。
 */
export enum Api {
  list = '/airag/app/list',
  save = '/airag/app/edit',
  delete = '/airag/app/delete',
  queryById = '/airag/app/queryById',
  queryBathById = '/airag/knowledge/query/batch/byId',
  chat = '/airag/textbook/chat/complete',
  chunk = '/airag/textbook/chunk',
  knowledgeList = '/airag/knowledge/list',
  sourceList = '/airag/textbook/source/list',
  sourceDetail = '/airag/textbook/source/detail',
  sourceUploadTextbook = '/airag/textbook/source/uploadTextbook',
  sourceUploadGraph = '/airag/textbook/source/uploadGraph',
  sourceDelete = '/airag/textbook/source/delete',
  sourceClear = '/airag/textbook/source/clear',
  sourceBuild = '/airag/textbook/source/build',
  sessionOpen = '/airag/textbook/session/open',
  sessionHistory = '/airag/textbook/session/history',
  sessionList = '/airag/textbook/session/list',
  sessionDelete = '/airag/textbook/session/delete',
}

/** 教材 agent 的应用类型标识，与 ai_app_type 字典的 chatTextbook 对应。 */
export const TEXTBOOK_APP_TYPE = 'chatTextbook';

/** 教材知识库的类型标识，与后端 LLMConsts.KNOWLEDGE_TYPE_TEXTBOOK 保持一致。 */
export const TEXTBOOK_KNOWLEDGE_TYPE = 'textbook';

/**
 * 拿原始 Result 报文的请求配置。
 *
 * 教材接口统一返回 Result{ success, code, message, result }，
 * 这里不做响应转换，由 unwrapTextbookResult 统一解包，
 * 避免业务错误码被自动转换吞掉、被当成正常数据继续用。
 * errorMessageMode 设为 none，错误提示由调用方按上下文自己展示。
 */
const RAW_RESULT_REQUEST_OPTIONS = { isTransformResponse: false, errorMessageMode: 'none' as const };

/**
 * 教材会话业务错误码，与后端 TextbookSessionException 的约定一一对应。
 */
export const TEXTBOOK_ERROR_CODES = {
  /** 参数不合法 */
  PARAM_INVALID: 40001,
  /** 会话不存在、不属于该业务用户，或已被删除 */
  SESSION_NOT_FOUND: 40401,
  /** 会话绑定的知识库与本次请求不一致：保持旧会话，提示用户显式新建会话 */
  KNOWLEDGE_CHANGED: 40901,
  /** 会话绑定的教材Agent与本次请求不一致 */
  AGENT_CHANGED: 40902,
  /** 同一会话已有回答正在生成，并发提问被拒绝 */
  CONCURRENT_TURN: 40903,
  /** 同一个 requestId 提交了不同内容 */
  REQUEST_ID_CONFLICT: 40904,
} as const;

/** 教材接口业务错误：code 为后端错误码，message 可直接展示给用户。 */
export interface TextbookApiError extends Error {
  name: 'TextbookApiError';
  code: number;
}

/**
 * 构造教材业务错误。
 *
 * 用工厂函数而不是 class extends Error，避免低编译目标下 instanceof 失效。
 */
export function createTextbookApiError(code: number, message: string): TextbookApiError {
  const error = new Error(message) as TextbookApiError;
  error.name = 'TextbookApiError';
  error.code = code;
  return error;
}

/** 判断是否教材业务错误，调用方据此拿到稳定错误码。 */
export function isTextbookApiError(error: any): error is TextbookApiError {
  return !!error && error.name === 'TextbookApiError' && typeof error.code === 'number';
}

/**
 * 统一解包 Result。
 *
 * 只有 success === true 且 code === 200 才返回 result；
 * 其余情况一律抛 TextbookApiError，绝不把错误码当成正常结果返回。
 *
 * @param body 原始 Result 报文
 * @param fallbackMessage 报文缺失 message 时的兜底提示
 */
function unwrapTextbookResult<T>(body: any, fallbackMessage: string): T {
  const isSuccess = !!body && typeof body === 'object' && body.success === true && body.code === 200;
  if (!isSuccess) {
    throw createTextbookApiError(Number(body?.code ?? -1), String(body?.message || fallbackMessage));
  }
  return body.result as T;
}

/** 教材会话视图，字段与后端 SessionView 一一对应。 */
export interface TextbookSessionView {
  /** 会话 ID，业务侧自定义或服务端生成 */
  sessionId: string;
  /** 业务用户标识，当前调试接口只用于归属校验，不是登录身份 */
  userId: string;
  /** 会话绑定的教材Agent应用 ID */
  appId: string;
  /** 会话绑定的教材知识库 ID，恢复时以它为准，不要用当前选择覆盖旧会话 */
  knowledgeId: string;
  /** 会话标题，默认取首轮问题 */
  title: string;
  /** 已开启的轮次数量，含失败轮次 */
  turnCount: number;
  /** 最后活跃时间 */
  lastActiveTime: string;
}

/** 教材会话单轮视图，字段与后端 TurnView 一一对应。 */
export interface TextbookTurnView {
  turnId: string;
  /** 会话内轮次序号，从 1 开始 */
  turnIndex: number;
  question: string;
  /** 生成失败时这里是已生成的部分正文，可能不为空 */
  answer: string;
  /** generating：服务端仍标记为生成中（多为上次中断）；completed / failed 为终态 */
  status: 'generating' | 'completed' | 'failed';
  /** 失败原因 */
  error: string;
  /** 意图对象，原样回传 */
  intent: any;
  /** 工具调用轨迹，原样回传；hits 里只有分片标识，正文需另查 */
  tools: TextbookToolEvent[];
  citations?: TextbookHit[];
  createTime: string;
}

/**
 * 会话历史分页。
 *
 * turns 按轮次升序，取的是「最近一页」；
 * 想看更早的消息时把 nextBeforeTurnIndex 回传，是向前翻页而不是向后增量。
 */
export interface TextbookHistoryPage {
  session: TextbookSessionView;
  turns: TextbookTurnView[];
  /** 会话总轮次 */
  total: number;
  hasMore: boolean;
  /** 再往前翻页要用的 beforeTurnIndex，没有更早的轮次时为 null */
  nextBeforeTurnIndex: number | null;
}

/** 会话列表分页，按业务 userId 查询，可按 appId 过滤当前教材Agent。 */
export interface TextbookSessionPage {
  records: TextbookSessionView[];
  total: number;
}

export interface SourceRef {
  blockId: string;
  startOffset: number;
  endOffset: number;
  ref?: string;
  type?: string;
  text?: string;
}

export interface TextbookHit {
  chunkId: string;
  importId?: string;
  sectionId?: string;
  lessonRecordId?: string;
  textbookId?: string;
  unitId?: string;
  lessonId?: string;
  titlePath?: string;
  ref?: string;
  score?: number;
}

export interface TextbookToolStep {
  action?: string;
  summary?: string;
  mode?: string;
  entities?: string[];
  relations?: string[];
  sections?: string[];
}

export interface TextbookToolEvent {
  toolName: string;
  arguments?: string | Record<string, unknown>;
  resultLength?: number;
  hitCount?: number;
  hits?: TextbookHit[];
  resultPreview?: string;
  step?: TextbookToolStep;
}

export interface TextbookChunkDetail extends TextbookHit {
  ordinal?: number;
  content: string;
  startOffset?: number | null;
  endOffset?: number | null;
  headingBlockId?: string | null;
  title?: string;
  level?: number;
  unitId?: string;
  filename?: string;
  sourceRefs?: SourceRef[] | null;
}

export type TextbookSourceCategory = 'textbook' | 'graph';

export interface TextbookSourceItem {
  id: string;
  category: TextbookSourceCategory;
  filename: string;
  textbookId: string | null;
  unitId: string | null;
  lessonId: string | null;
  size: number;
  createTime: string;
  contentFormat?: 'blocks' | 'graph' | 'markdown';
}

export interface TextbookSourceDetail extends TextbookSourceItem {
  content: string;
}

export interface TextbookSourceParams {
  knowledgeId: string;
  category?: TextbookSourceCategory;
  textbookId?: string;
}

export interface TextbookResult<T> {
  success: boolean;
  code: number;
  message?: string;
  result: T;
}

// ==================== 教材会话（MySQL 全历史 + 恢复 / 列表 / 删除） ====================

/**
 * 打开（创建或恢复）教材会话。
 *
 * sessionId 留空时由服务端生成；传入自定义值时按该 ID 绑定。
 * 恢复已有会话时服务端会核对 appId / knowledgeId 与会话绑定是否一致，
 * 不一致分别返回 40902 / 40901。此时必须提示用户显式新建会话，
 * 不要改旧会话的绑定，旧历史仍保留、可随时恢复。
 *
 * @param params { sessionId?, userId, appId, knowledgeId }
 */
export const textbookSessionOpen = async (params: {
  sessionId?: string;
  userId: string;
  appId: string;
  knowledgeId: string;
}): Promise<TextbookSessionView> => {
  const body = await defHttp.post({ url: Api.sessionOpen, params }, RAW_RESULT_REQUEST_OPTIONS);
  return unwrapTextbookResult<TextbookSessionView>(body, '打开会话失败');
};

/**
 * 查询会话历史（按轮次升序，最近一页）。
 *
 * 不传 beforeTurnIndex 时取最近一页；要看更早的消息时传上一次返回的
 * nextBeforeTurnIndex，属于向前翻页，不是向后的增量拉取。
 *
 * @param params { sessionId, userId, beforeTurnIndex?, pageSize? 1..100 }
 */
export const textbookSessionHistory = async (params: {
  sessionId: string;
  userId: string;
  beforeTurnIndex?: number | null;
  pageSize?: number;
}): Promise<TextbookHistoryPage> => {
  const body = await defHttp.get({ url: Api.sessionHistory, params }, RAW_RESULT_REQUEST_OPTIONS);
  return unwrapTextbookResult<TextbookHistoryPage>(body, '加载会话历史失败');
};

/**
 * 查询会话列表（分页）。
 *
 * 按业务 userId 查询；传 appId 时只返回当前教材Agent下的会话。
 *
 * @param params { userId, appId?, pageNo, pageSize }
 */
export const textbookSessionList = async (params: {
  userId: string;
  appId?: string;
  pageNo?: number;
  pageSize?: number;
}): Promise<TextbookSessionPage> => {
  const body = await defHttp.get({ url: Api.sessionList, params }, RAW_RESULT_REQUEST_OPTIONS);
  return unwrapTextbookResult<TextbookSessionPage>(body, '加载会话列表失败');
};

/**
 * 逻辑删除会话：删除后该会话不会再被查到，历史也不会再进入模型上下文。
 *
 * @param params { sessionId, userId }
 */
export const textbookSessionDelete = async (params: { sessionId: string; userId: string }): Promise<boolean> => {
  const body = await defHttp.post({ url: Api.sessionDelete, params }, RAW_RESULT_REQUEST_OPTIONS);
  return unwrapTextbookResult<boolean>(body, '删除会话失败');
};

/**
 * 查询教材 agent 列表。
 *
 * @param params 分页与查询参数
 */
export const textbookAppList = (params) => {
  return defHttp.get({ url: Api.list, params: { ...params, type: TEXTBOOK_APP_TYPE } }, { isTransformResponse: false });
};

/**
 * 查询知识库列表。
 *
 * 复用知识库管理接口，后端对 type 做等值过滤，
 * 因此传 type=textbook 时只会返回教材知识库。
 *
 * @param params { pageNo, pageSize, name, type, column, order }
 */
export const queryKnowledgeList = (params) => {
  return defHttp.get({ url: Api.knowledgeList, params }, { isTransformResponse: false });
};

/**
 * 查询知识库（批量，按 id）。
 *
 * @param params { ids: '逗号分隔的知识库id' }
 */
export const queryKnowledgeBathById = (params) => {
  return defHttp.get({ url: Api.queryBathById, params }, { isTransformResponse: false });
};

/**
 * 根据 id 查询教材 agent。
 *
 * @param params { id }
 */
export const queryById = (params) => {
  return defHttp.get({ url: Api.queryById, params }, { isTransformResponse: false });
};

/**
 * 新增或修改教材 agent。
 *
 * @param params 应用数据，调用方需保证 type 为 chatTextbook
 */
export const saveApp = (params) => {
  return defHttp.put({ url: Api.save, params });
};

/**
 * 删除教材 agent。
 *
 * @param params { id, name }
 * @param handleSuccess 删除成功回调
 */
export const deleteApp = (params, handleSuccess) => {
  Modal.confirm({
    title: '确认删除',
    content: '是否删除名称为' + params.name + '的教材Agent吗？',
    okText: '确认',
    cancelText: '取消',
    onOk: () => {
      return defHttp.delete({ url: Api.delete, params }, { joinParamsToUrl: true }).then(() => {
        handleSuccess();
      });
    },
  });
};

/**
 * 教材问答调试接口（SSE 流式）。
 *
 * 返回原始 ReadableStream，由调用方按 SSE 协议解析，
 * 这样调试面板能同时拿到 intent / tool / message 各类事件。
 *
 * 历史不再由前端回传：服务端按 sessionId 取最近 5 个成功轮次作为上下文，
 * 全量历史保存在 MySQL。requestId 每次新问题生成一个，网络重试复用同一个，
 * 在同一 sessionId 内做幂等，重试不会重复保存。
 * sessionId 省略或为空时新建会话，调用方须保存 SSE session 事件中的新 ID。
 * 未拿到新 ID 时再次空值提交会另建会话；需要首次请求可幂等重试时先调用 session/open。
 *
 * 注意：tool 事件里只带轻量命中标识（含 importId / lessonRecordId / textbookId），
 * 正文与 sourceRefs 需再用 textbookChunkDetail 按 chunkId 和可选 importId 拉取。
 *
 * 事件协议：session / intent / tool / message / done / error。
 * done / error 中 persist=saved 表示终态已保存；只有 done.status=ok 表示生成成功。
 * error 兼容纯文本或 { code, message, persist, answer }；done/error.answer 是最终正文。
 *
 * @param params { sessionId?, userId, appId, knowledgeId, question, requestId, input? }
 */
export const textbookChat = (params: {
  sessionId?: string | null;
  userId: string;
  appId: string;
  knowledgeId: string;
  /** input.biz_params 有键时允许省略。 */
  question?: string;
  requestId: string;
  /** 仅本轮生效，例如 input: { biz_params: { kp_list: ['函数', '极限'] } } */
  input?: { biz_params?: Record<string, unknown> };
}) => {
  return defHttp.post(
    {
      url: Api.chat,
      params,
      adapter: 'fetch',
      responseType: 'stream',
      timeout: 5 * 60 * 1000,
    },
    RAW_RESULT_REQUEST_OPTIONS
  );
};

/**
 * 按分片 ID 查询分片详情（含正文）。
 *
 * 问答的 SSE 事件里只带分片标识，调试面板展开某条分片时才调用本接口，
 * 避免把正文塞进 SSE 事件。
 *
 * @param params { knowledgeId, chunkId, importId? }
 */
export const textbookChunkDetail = async (params: { knowledgeId: string; chunkId: string; importId?: string }): Promise<TextbookChunkDetail> => {
  const body = await defHttp.get({ url: Api.chunk, params }, RAW_RESULT_REQUEST_OPTIONS);
  return unwrapTextbookResult<TextbookChunkDetail>(body, '查询分片失败');
};

// ==================== 教材知识库「教材 / 知识图谱」分类上传 ====================

/**
 * 查询教材知识库已上传的「教材 / 图谱」暂存清单（不含正文）。
 *
 * @param params { knowledgeId, category?, textbookId? } category 为 textbook / graph，留空返回全部
 */
export const textbookSourceList = (params: TextbookSourceParams) => {
  return defHttp.get<TextbookResult<TextbookSourceItem[]>>({ url: Api.sourceList, params }, { isTransformResponse: false });
};

export const textbookSourceDetail = (params: { knowledgeId: string; id: string }) => {
  return defHttp.get<TextbookResult<TextbookSourceDetail>>({ url: Api.sourceDetail, params }, RAW_RESULT_REQUEST_OPTIONS);
};

/**
 * 上传单个 lesson 块 JSON 文件（meta + blocks）或教材 Markdown，由后端自动转换为课时块 JSON。
 *
 * 浏览器一次只可靠提交一个文件，选择整个文件夹时由调用方逐个调用本接口。
 *
 * @param file 教材课时 .json 或旧版教材 .md 文件
 * @param knowledgeId 目标教材知识库 id
 */
export const textbookSourceUpload = (file: File, knowledgeId: string) => {
  return defHttp.uploadFile({ url: Api.sourceUploadTextbook }, { file, data: { knowledgeId } }, { isReturnResponse: true });
};

/**
 * 上传知识图谱 graph.json（可按教材隔离）。
 *
 * @param file graph.json 文件
 * @param knowledgeId 目标教材知识库 id
 * @param textbookId 可选的教材业务 ID
 */
export const textbookGraphUpload = (file: File, knowledgeId: string, textbookId?: string) => {
  return defHttp.uploadFile(
    { url: Api.sourceUploadGraph },
    { file, data: { knowledgeId, ...(textbookId ? { textbookId } : {}) } },
    { isReturnResponse: true }
  );
};

/**
 * 删除暂存的教材 / 图谱文件。
 *
 * @param params { knowledgeId, ids: '逗号分隔的暂存记录id' }
 */
export const textbookSourceDelete = (params: { knowledgeId: string; ids: string }) => {
  return defHttp.post({ url: Api.sourceDelete, params }, { joinParamsToUrl: true, isTransformResponse: false });
};

/**
 * 清空暂存文件；category 留空时清空指定教材全部分类，textbookId 留空时不限定教材。
 *
 * @param params { knowledgeId, category?, textbookId? }
 */
export const textbookSourceClear = (params: TextbookSourceParams) => {
  return defHttp.post({ url: Api.sourceClear, params }, { joinParamsToUrl: true, isTransformResponse: false });
};

/**
 * 把当前「教材 + 知识图谱」合并构建成教材索引。
 *
 * 构建包含远端向量化，耗时可能较长，这里单独放宽超时。
 *
 * @param params { knowledgeId, textbookId? }
 */
export const textbookSourceBuild = (params: { knowledgeId: string; textbookId?: string }) => {
  return defHttp.post({ url: Api.sourceBuild, params, timeout: 30 * 60 * 1000 }, { joinParamsToUrl: true, isTransformResponse: false });
};
