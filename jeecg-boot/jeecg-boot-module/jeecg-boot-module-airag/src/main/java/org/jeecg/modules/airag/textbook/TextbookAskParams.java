package org.jeecg.modules.airag.textbook;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 教材问答入参。
 *
 * <p>所有业务 ID 按字符串传递，避免 19 位整数精度丢失。</p>
 */
@Data
@Schema(description = "教材问答入参")
public class TextbookAskParams {
    /** 会话 ID；省略或为空时新建会话，并由 SSE session 事件返回新 ID；续聊须传回该 ID。 */
    @Schema(description = "会话 ID；省略或为空时新建会话，并由 SSE session 事件返回新 ID；续聊须传回该 ID")
    private String sessionId;
    /** 业务侧用户 ID，当前内部调试接口只校验归属，不作为身份凭证。 */
    @Schema(description = "业务侧用户 ID；内部调试接口只校验归属，不作为身份凭证")
    private String userId;
    /** 同一次提交的稳定 ID；幂等重试须复用 sessionId 与 requestId，省略时由服务端生成。 */
    @Schema(description = "本轮请求 ID，会话内幂等键；重试同一轮问答须复用同一组 sessionId + requestId，省略时由服务端生成")
    private String requestId;
    /** 用户问题，必填。 */
    @Schema(description = "用户问题，必填", requiredMode = Schema.RequiredMode.REQUIRED)
    private String question;
    /** 目标知识库 ID；网页问答可不传，由应用绑定的知识库决定，调试接口仍必填。 */
    @Schema(description = "目标知识库 ID；网页问答可不传，由应用绑定的知识库决定，调试接口仍必填")
    private String knowledgeId;
    /** 教材 agent 对应的 AI 应用 ID，决定远端模型与提示词，必填。 */
    @Schema(description = "教材 Agent 对应的 AI 应用 ID，决定远端模型与提示词，必填",
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String appId;
    /**
     * 当前阅读位置对应的章节，可选。
     *
     * <p>检索已改为模型自主调用工具，模型会自己定位章节，因此本字段目前不参与检索。
     * 保留是为了兼容前端已有的传参，后续做「选中段落/当前页面」时再启用。</p>
     */
    @Schema(description = "当前阅读章节，保留字段，目前不参与检索")
    private String sectionId;

    /**
     * 会话里的一条历史消息。
     *
     * <p>由会话服务读取成功轮次并注入模型请求，不接受客户端提供的历史。</p>
     *
     * @param role    角色：user 或 assistant
     * @param content 消息内容
     */
    public record HistoryMessage(String role, String content) {
    }
}
