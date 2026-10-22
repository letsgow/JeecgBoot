package org.jeecg.modules.airag.textbook;

import lombok.Data;

import java.util.List;

/**
 * 教材问答入参。
 *
 * <p>所有业务 ID 按字符串传递，避免 19 位整数精度丢失。</p>
 */
@Data
public class TextbookAskParams {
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
     * 历史对话，用于多轮追问。
     *
     * <p>后端不保存会话，由调用方回传；只保留最近若干轮，避免上下文过长。</p>
     */
    private List<HistoryMessage> history;

    /**
     * 单条历史消息。
     *
     * @param role    角色：user 或 assistant
     * @param content 消息内容
     */
    public record HistoryMessage(String role, String content) {
    }
}
