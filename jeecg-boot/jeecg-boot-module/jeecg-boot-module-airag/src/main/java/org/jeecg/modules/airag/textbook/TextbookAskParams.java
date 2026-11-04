package org.jeecg.modules.airag.textbook;

import lombok.Data;

/**
 * 教材问答入参。
 *
 * <p>所有业务 ID 按字符串传递，避免 19 位整数精度丢失。</p>
 */
@Data
public class TextbookAskParams {
    /** 会话 ID；省略或为空时新建会话，并由 SSE session 事件返回新 ID；续聊须传回该 ID。 */
    private String sessionId;
    /** 业务侧用户 ID，当前内部调试接口只校验归属，不作为身份凭证。 */
    private String userId;
    /** 同一次提交的稳定 ID；幂等重试须复用 sessionId 与 requestId，省略时由服务端生成。 */
    private String requestId;
    /** 用户问题，必填。 */
    private String question;
    /** 目标知识库 ID，必填。 */
    private String knowledgeId;
    /** 教材 agent 对应的 AI 应用 ID，决定远端模型与提示词，必填。 */
    private String appId;
    /**
     * 当前阅读位置对应的章节，可选。
     *
     * <p>检索已改为模型自主调用工具，模型会自己定位章节，因此本字段目前不参与检索。
     * 保留是为了兼容前端已有的传参，后续做「选中段落/当前页面」时再启用。</p>
     */
    private String sectionId;

    /**
     * 会话里的一条历史消息。
     *
     * <p>问答链路已不再把历史拼进模型消息（多轮记忆由模型服务端维护），
     * 这个类型现在只被会话服务用来表达历史轮次。</p>
     *
     * @param role    角色：user 或 assistant
     * @param content 消息内容
     */
    public record HistoryMessage(String role, String content) {
    }
}
