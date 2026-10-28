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
  chat = '/airag/textbook/chat',
  chunk = '/airag/textbook/chunk',
  knowledgeList = '/airag/knowledge/list',
  sourceList = '/airag/textbook/source/list',
  sourceUploadTextbook = '/airag/textbook/source/uploadTextbook',
  sourceUploadGraph = '/airag/textbook/source/uploadGraph',
  sourceDelete = '/airag/textbook/source/delete',
  sourceClear = '/airag/textbook/source/clear',
  sourceBuild = '/airag/textbook/source/build',
}

/** 教材 agent 的应用类型标识，与 ai_app_type 字典的 chatTextbook 对应。 */
export const TEXTBOOK_APP_TYPE = 'chatTextbook';

/** 教材知识库的类型标识，与后端 LLMConsts.KNOWLEDGE_TYPE_TEXTBOOK 保持一致。 */
export const TEXTBOOK_KNOWLEDGE_TYPE = 'textbook';

/**
 * 查询教材 agent 列表。
 *
 * @param params 分页与查询参数
 */
export const textbookAppList = (params) => {
  return defHttp.get(
    { url: Api.list, params: { ...params, type: TEXTBOOK_APP_TYPE } },
    { isTransformResponse: false }
  );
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
 * 注意：tool 事件里只带分片标识（chunkId/titlePath/score），
 * 正文需再用 textbookChunkDetail 按 chunkId 拉取。
 *
 * @param params { question, knowledgeId, appId, history }
 */
export const textbookChat = (params) => {
  return defHttp.post(
    {
      url: Api.chat,
      params,
      adapter: 'fetch',
      responseType: 'stream',
      timeout: 5 * 60 * 1000,
    },
    {
      isTransformResponse: false,
    }
  );
};

/**
 * 按分片 ID 查询分片详情（含正文）。
 *
 * 问答的 SSE 事件里只带分片标识，调试面板展开某条分片时才调用本接口，
 * 避免把正文塞进 SSE 事件。
 *
 * @param params { knowledgeId, chunkId }
 */
export const textbookChunkDetail = (params) => {
  return defHttp.get({ url: Api.chunk, params });
};

// ==================== 教材知识库「教材 / 知识图谱」分类上传 ====================

/**
 * 查询教材知识库已上传的「教材 / 图谱」暂存清单（不含正文）。
 *
 * @param params { knowledgeId, category? } category 为 textbook / graph，留空返回全部
 */
export const textbookSourceList = (params: { knowledgeId: string; category?: string }) => {
  return defHttp.get({ url: Api.sourceList, params }, { isTransformResponse: false });
};

/**
 * 上传单个教材 Markdown 文件。
 *
 * 浏览器一次只可靠提交一个文件，选择整个文件夹时由调用方逐个调用本接口。
 *
 * @param file 教材 .md 文件
 * @param knowledgeId 目标教材知识库 id
 */
export const textbookSourceUpload = (file: File, knowledgeId: string) => {
  return defHttp.uploadFile(
    { url: Api.sourceUploadTextbook },
    { file, data: { knowledgeId } },
    { isReturnResponse: true }
  );
};

/**
 * 上传知识图谱 graph.json（同一知识库只保留一份）。
 *
 * @param file graph.json 文件
 * @param knowledgeId 目标教材知识库 id
 */
export const textbookGraphUpload = (file: File, knowledgeId: string) => {
  return defHttp.uploadFile(
    { url: Api.sourceUploadGraph },
    { file, data: { knowledgeId } },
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
 * 清空暂存文件；category 留空时清空全部。
 *
 * @param params { knowledgeId, category? }
 */
export const textbookSourceClear = (params: { knowledgeId: string; category?: string }) => {
  return defHttp.post({ url: Api.sourceClear, params }, { joinParamsToUrl: true, isTransformResponse: false });
};

/**
 * 把当前「教材 + 知识图谱」合并构建成教材索引。
 *
 * 构建包含远端向量化，耗时可能较长，这里单独放宽超时。
 *
 * @param params { knowledgeId }
 */
export const textbookSourceBuild = (params: { knowledgeId: string }) => {
  return defHttp.post({ url: Api.sourceBuild, params, timeout: 30 * 60 * 1000 }, { joinParamsToUrl: true, isTransformResponse: false });
};
