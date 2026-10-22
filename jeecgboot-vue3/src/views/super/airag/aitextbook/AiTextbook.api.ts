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
}

/** 教材 agent 的应用类型标识，与 ai_app_type 字典的 chatTextbook 对应。 */
export const TEXTBOOK_APP_TYPE = 'chatTextbook';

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
