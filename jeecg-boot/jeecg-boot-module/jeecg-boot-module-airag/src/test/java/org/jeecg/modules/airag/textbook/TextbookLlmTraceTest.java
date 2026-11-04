package org.jeecg.modules.airag.textbook;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型输入追踪的纯函数测试：不连数据库、不调模型。
 *
 * <p>追踪的用途是排查「模型为什么这样回答」，因此断言的是「关键内容确实写出来了」：
 * 消息正文、工具定义、工具参数与返回，以及超长内容的截断标注。</p>
 */
class TextbookLlmTraceTest {

    @Test
    void recordsMessagesAndToolDefinitionsOfTheFirstRequest(@TempDir Path directory) {
        TextbookLlmTrace trace = TextbookLlmTrace.forDirectory(directory);
        trace.begin("session-1", "turn-1", 3, "model-1", "这本书有哪些章节", "{\"category\":\"GLOBAL\"}");
        trace.request(List.of(SystemMessage.from("你是教材阅读助手"), UserMessage.from("这本书有哪些章节")),
                Map.of(outlineSpecification(), (request, memoryId) -> "unused"));

        String text = persistAndRead(trace, "ok");

        assertTrue(text.contains("会话：session-1"), text);
        assertTrue(text.contains("意图分类：{\"category\":\"GLOBAL\"}"), text);
        assertTrue(text.contains("[0] system"), text);
        assertTrue(text.contains("你是教材阅读助手"), text);
        assertTrue(text.contains("[1] user"), text);
        assertTrue(text.contains("这本书有哪些章节"), text);
        assertTrue(text.contains("工具：listOutline"), text);
        assertTrue(text.contains("listOutline 的说明"), text);
        assertTrue(text.contains("lessonId"), text);
        assertTrue(text.contains("parentId"), text);
    }

    @Test
    void recordsToolArgumentsAndResultBecauseThatIsWhatTheModelSeesNext(@TempDir Path directory) {
        TextbookLlmTrace trace = TextbookLlmTrace.forDirectory(directory);
        trace.begin("session-1", "turn-1", 1, "model-1", "问题", "{}");

        trace.toolCall("listOutline", "{\"parentId\":\"sec-1\"}", "{\"nodes\":[],\"truncated\":false}");

        String text = persistAndRead(trace, "ok");
        assertTrue(text.contains("【工具调用】listOutline"), text);
        assertTrue(text.contains("{\"parentId\":\"sec-1\"}"), text);
        assertTrue(text.contains("{\"nodes\":[],\"truncated\":false}"), text);
    }

    @Test
    void marksOverlongContentSoATruncatedPromptIsNotMistakenForTheWholeThing(@TempDir Path directory) {
        TextbookLlmTrace trace = TextbookLlmTrace.forDirectory(directory);
        trace.begin("session-1", "turn-1", 1, "model-1", "问题", "{}");
        int rawLength = TextbookLlmTrace.MAX_CONTENT_CHARS + 50;
        trace.response("甲".repeat(rawLength));

        String text = persistAndRead(trace, "error：模型调用失败");

        assertTrue(text.contains("已截断，原始长度 " + rawLength + " 字符"), text);
        assertTrue(text.contains("状态：error：模型调用失败"), text);
    }

    @Test
    void writesNoFileWhenNoTurnWasEverStarted(@TempDir Path directory) throws IOException {
        TextbookLlmTrace trace = TextbookLlmTrace.forDirectory(directory);

        assertNull(trace.persist("ok"));
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count(), "没开始记录就不应产生文件");
        }
    }

    @Test
    void onlyAnExplicitOffSwitchesTracingOffSoAStrayValueCannotHideIt() {
        assertFalse(TextbookLlmTrace.isEnabled("off"));
        assertFalse(TextbookLlmTrace.isEnabled("OFF"));
        assertFalse(TextbookLlmTrace.isEnabled("false"));
        assertFalse(TextbookLlmTrace.isEnabled("none"));
        assertTrue(TextbookLlmTrace.isEnabled(null));
        assertTrue(TextbookLlmTrace.isEnabled(""));
        assertTrue(TextbookLlmTrace.isEnabled("file"));
    }

    private static ToolSpecification outlineSpecification() {
        return ToolSpecification.builder()
                .name("listOutline")
                .description("listOutline 的说明")
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("lessonId", "课时")
                        .addStringProperty("parentId", "父节点")
                        .build())
                .build();
    }

    private static String persistAndRead(TextbookLlmTrace trace, String status) {
        Path file = trace.persist(status);
        assertNotNull(file, "应写出追踪文件");
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
