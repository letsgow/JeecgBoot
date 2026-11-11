package org.jeecg.modules.airag.app.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;

/** 非流式聊天结果，正文原样保留，不推断应用自身的业务 JSON 结构。 */
@Data
@AllArgsConstructor
@Schema(description = "非流式聊天结果")
public class ChatCompletionResult {
    private String requestId;
    private String conversationId;
    private String topicId;
    @Schema(description = "模型完整回答；结构化输出应用可将此字段作为 JSON 文本解析")
    private String content;
}
