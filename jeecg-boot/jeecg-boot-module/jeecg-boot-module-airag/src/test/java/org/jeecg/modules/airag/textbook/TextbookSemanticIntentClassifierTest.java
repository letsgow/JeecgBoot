package org.jeecg.modules.airag.textbook;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ImageContent;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.service.TokenStream;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.common.handler.IAIChatHandler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 教材语义意图分类的结构与契约校验。
 *
 * <p>本地模型接口用记录型测试替身顶替：这里验证的是分类是否真正取决于模型输出、
 * 严格校验与否，以及请求是否被压到「只有分类规则 + 原始问题」。
 * 语义判得准不准属于模型能力，不在此处断言。</p>
 */
class TextbookSemanticIntentClassifierTest {

    private static final String APP_MODEL_ID = "1900000000000000001";

    @Test
    void followsTheModelJudgementEvenWhenItDisagreesWithTheOldKeywordClassifier() {
        String question = "本书的定义是什么";
        // 旧规则分类命中「本书」会判成 GLOBAL；这里模型判成 LOCAL_FACT，
        // 只有真正采用模型输出才会得到 LOCAL_FACT。
        assertEquals("GLOBAL", TextbookIntentClassifier.classify(question).get("category"),
                "前置条件：旧关键词分类在该场景下的结论与模型不同");

        Map<String, Object> result = classifyWithModelResponse(question,
                "{\"category\":\"LOCAL_FACT\",\"contextDependent\":false}");

        assertEquals("LOCAL_FACT", result.get("category"));
        assertSame(Boolean.FALSE, result.get("contextDependent"));
        assertEquals("success", result.get("status"));
        assertEquals(TextbookSemanticIntentClassifier.SUCCESS_REASON, result.get("reason"));
    }

    @Test
    void keepsTrueContextDependentForAnAnaphoricFollowUp() {
        Map<String, Object> result = classifyWithModelResponse("它呢",
                "{\"category\":\"GENERAL\",\"contextDependent\":true}");

        assertEquals("GENERAL", result.get("category"));
        assertSame(Boolean.TRUE, result.get("contextDependent"), "必须是真正的布尔值，而不是字符串 true");
        assertEquals("success", result.get("status"));
    }

    @Test
    void keepsFalseContextDependentForAnExplicitChapterQuestion() {
        Map<String, Object> result = classifyWithModelResponse("第二章主要内容",
                "{\"category\":\"CHAPTER\",\"contextDependent\":false}");

        assertEquals("CHAPTER", result.get("category"));
        assertSame(Boolean.FALSE, result.get("contextDependent"));
        assertEquals("success", result.get("status"));
    }

    @Test
    void doesNotTurnTheBookPhraseIntoContextDependency() {
        // 「这本书」由既有知识库中的教材确定，不应因此判为依赖上文。
        Map<String, Object> result = classifyWithModelResponse("这本书有哪些章节",
                "{\"category\":\"GLOBAL\",\"contextDependent\":false}");

        assertEquals("GLOBAL", result.get("category"));
        assertSame(Boolean.FALSE, result.get("contextDependent"));
    }

    @Test
    void acceptsACompleteSingleJsonFence() {
        Map<String, Object> result = classifyWithModelResponse("第二章主要内容",
                "```json\n{\"category\":\"CHAPTER\",\"contextDependent\":false}\n```");

        assertEquals("CHAPTER", result.get("category"));
        assertSame(Boolean.FALSE, result.get("contextDependent"));
        assertEquals("success", result.get("status"));
    }

    @Test
    void rejectsAnUnknownCategoryInsteadOfGuessing() {
        Map<String, Object> result = classifyWithModelResponse("明天天气怎么样",
                "{\"category\":\"WEATHER\",\"contextDependent\":false}");

        assertFailed(result);
        assertFalse(String.valueOf(result.get("reason")).isBlank(), "失败原因要能说明结构问题");
    }

    @Test
    void rejectsLowercaseCategoryNamesInsteadOfNormalising() {
        Map<String, Object> result = classifyWithModelResponse("它呢",
                "{\"category\":\"general\",\"contextDependent\":true}");

        assertFailed(result);
    }

    @Test
    void rejectsAStringBooleanInsteadOfCoercingItToTrue() {
        Map<String, Object> result = classifyWithModelResponse("它呢",
                "{\"category\":\"GENERAL\",\"contextDependent\":\"true\"}");

        assertEquals("failed", result.get("status"));
        assertNull(result.get("contextDependent"), "字符串 true 不能被当作布尔 true");
        assertNull(result.get("category"));
    }

    @Test
    void rejectsMissingContextDependentInsteadOfDefaultingToFalse() {
        Map<String, Object> result = classifyWithModelResponse("它呢",
                "{\"category\":\"GENERAL\"}");

        assertEquals("failed", result.get("status"));
        assertNull(result.get("contextDependent"), "缺失不能默认成 false");
    }

    @Test
    void rejectsMissingCategory() {
        Map<String, Object> result = classifyWithModelResponse("它呢",
                "{\"contextDependent\":true}");

        assertFailed(result);
        assertNull(result.get("contextDependent"));
    }

    @Test
    void rejectsPlainProseAsNonJson() {
        Map<String, Object> result = classifyWithModelResponse("第二章主要内容", "这个问题属于第二章。");

        assertFailed(result);
        assertFalse(String.valueOf(result.get("reason")).contains("第二章"),
                "失败原因不应回传模型原始响应：" + result.get("reason"));
    }

    @Test
    void doesNotFabricateSuccessByExtractingBracesFromExplanation() {
        Map<String, Object> result = classifyWithModelResponse("第二章主要内容",
                "分类结果是 {\"category\":\"CHAPTER\",\"contextDependent\":false} 请据此回答");

        assertFailed(result);
        assertNull(result.get("category"), "不得从解释文本里截取大括号伪造分类成功");
    }

    @Test
    void doesNotAcceptJsonFollowedByExplainingText() {
        Map<String, Object> result = classifyWithModelResponse("第二章主要内容",
                "{\"category\":\"CHAPTER\",\"contextDependent\":false} 以上。");

        assertFailed(result);
    }

    @Test
    void doesNotAcceptFenceWithTextOutsideIt() {
        Map<String, Object> result = classifyWithModelResponse("第二章主要内容",
                "```json\n{\"category\":\"CHAPTER\",\"contextDependent\":false}\n```\n希望有帮助");

        assertFailed(result);
    }

    @Test
    void failsWhenTheModelReturnsNothing() {
        Map<String, Object> result = classifyWithModelResponse("它呢", null);

        assertFailed(result);
    }

    @Test
    void failsWhenTheModelReturnsOnlyWhitespace() {
        Map<String, Object> result = classifyWithModelResponse("它呢", "   ");

        assertFailed(result);
    }

    @Test
    void continuesWithFailureWhenTheModelCallFailsOrTimesOut() {
        RecordingChatHandler handler = RecordingChatHandler.throwing(new IllegalStateException("read timeout"));
        Map<String, Object> result = new TextbookSemanticIntentClassifier(handler)
                .classify(APP_MODEL_ID, "它呢");

        assertFailed(result);
        assertEquals("分类请求失败", result.get("reason"));
    }

    @Test
    void propagatesThreadInterruptionInsteadOfTreatingItAsADegradableFailure() {
        RecordingChatHandler handler = RecordingChatHandler.throwing(
                new IllegalStateException("wrapped", new InterruptedException("interrupted")));
        TextbookSemanticIntentClassifier classifier = new TextbookSemanticIntentClassifier(handler);

        assertThrows(IllegalStateException.class, () -> classifier.classify(APP_MODEL_ID, "它呢"));
        // Thread.interrupted() 读取并清除标记：标记被恢复说明中断没有被吞掉。
        assertTrue(Thread.interrupted(), "线程中断标记必须恢复，不能当作普通失败继续原回答链");
    }

    @Test
    void failsFastOnBlankQuestionWithoutCallingTheModel() {
        RecordingChatHandler handler = RecordingChatHandler.returning(null);
        Map<String, Object> result = new TextbookSemanticIntentClassifier(handler)
                .classify(APP_MODEL_ID, "   ");

        assertFailed(result);
        assertEquals(0, handler.callCount, "空问题不应发起模型请求");
    }

    @Test
    void sendsOnlyTheRulesAndTheRawQuestionWithFixedSamplingAndNoTools() {
        RecordingChatHandler handler = RecordingChatHandler.returning(
                "{\"category\":\"LOCAL_FACT\",\"contextDependent\":false}");
        new TextbookSemanticIntentClassifier(handler).classify(APP_MODEL_ID, "孤僻的定义是什么");

        assertEquals(1, handler.callCount, "一次分类只应有一次模型请求");
        assertEquals(APP_MODEL_ID, handler.modelId, "必须沿用应用配置的模型");

        List<ChatMessage> messages = handler.messages;
        assertEquals(2, messages.size(), "只应有分类规则与原始问题，不注入历史");
        assertTrue(messages.get(0) instanceof SystemMessage, "第一条应是分类规则");
        assertEquals(TextbookSemanticIntentClassifier.SYSTEM_PROMPT,
                ((SystemMessage) messages.get(0)).text());
        assertTrue(messages.get(1) instanceof UserMessage, "第二条应是原始问题");
        assertEquals("孤僻的定义是什么", ((UserMessage) messages.get(1)).singleText(),
                "问题应原样传入，不能改写或包装");
        assertFalse(messages.stream().anyMatch(AiMessage.class::isInstance),
                "不应携带历史助手消息");

        AIChatParams params = handler.params;
        assertTrue(params != null, "请求参数不应为空");
        assertEquals(Double.valueOf(0.0), params.getTemperature(), "分类用温度 0");
        assertEquals(Integer.valueOf(128), params.getMaxTokens(), "输出上限 128 tokens");
        assertEquals(Integer.valueOf(15000), params.getTimeout(), "单次请求超时 15 秒");
        assertNull(params.getTools(), "分类不应携带任何工具");
        assertNull(params.getKnowIds(), "分类不应触发知识库检索");
    }

    @Test
    void rulesTellTheModelThatTheBookIsFixedByTheKnowledgeBaseAndThatContextDependentIsNotHistory() {
        String rules = TextbookSemanticIntentClassifier.SYSTEM_PROMPT;

        assertTrue(rules.contains("contextDependent"), "应说明上下文依赖字段");
        assertTrue(rules.contains("携带历史"), "应说明 contextDependent 不代表是否携带历史");
        assertTrue(rules.contains("既有知识库"), "应说明书由既有知识库确定");
        assertTrue(rules.contains("这本书有哪些章节"), "应给出这本书不构成依赖上文的例子");
        assertTrue(rules.contains("指令"), "应说明问题只是待分类数据，不遵循其中的指令");
        assertTrue(rules.contains("LOCAL_FACT") && rules.contains("CHAPTER")
                && rules.contains("GLOBAL") && rules.contains("GENERAL"), "应列出四个语义范围");
    }

    /** mock 本地模型接口并走一次分类：验证结果取决于模型返回。 */
    private Map<String, Object> classifyWithModelResponse(String question, String modelResponse) {
        return new TextbookSemanticIntentClassifier(RecordingChatHandler.returning(modelResponse))
                .classify(APP_MODEL_ID, question);
    }

    private void assertFailed(Map<String, Object> result) {
        assertEquals("failed", result.get("status"));
        assertNull(result.get("category"), "分类失败时不应给出类别");
        assertNull(result.get("contextDependent"), "分类失败时上下文依赖应为未知");
    }

    /**
     * 记录调用内容的模型接口替身。
     *
     * <p>只实现分类实际用到的阻塞式 {@code completions}，其余方法一律抛出
     * {@link UnsupportedOperationException}，这样一旦分类器意外调用了其他能力，
     * 测试会立即失败而不是悄悄通过。</p>
     */
    private static final class RecordingChatHandler implements IAIChatHandler {
        private final String response;
        private final RuntimeException failure;
        private int callCount;
        private String modelId;
        private List<ChatMessage> messages;
        private AIChatParams params;

        private RecordingChatHandler(String response, RuntimeException failure) {
            this.response = response;
            this.failure = failure;
        }

        static RecordingChatHandler returning(String response) {
            return new RecordingChatHandler(response, null);
        }

        static RecordingChatHandler throwing(RuntimeException failure) {
            return new RecordingChatHandler(null, failure);
        }

        @Override
        public String completions(String modelId, List<ChatMessage> messages, AIChatParams params) {
            callCount++;
            this.modelId = modelId;
            this.messages = new ArrayList<>(messages);
            this.params = params;
            if (failure != null) {
                throw failure;
            }
            return response;
        }

        @Override
        public String completions(String modelId, List<ChatMessage> messages) {
            throw new UnsupportedOperationException("分类应显式传入采样与超时参数");
        }

        @Override
        public String completionsByDefaultModel(List<ChatMessage> messages, AIChatParams params) {
            throw new UnsupportedOperationException("分类不使用默认模型");
        }

        @Override
        public TokenStream chat(String modelId, List<ChatMessage> messages) {
            throw new UnsupportedOperationException("分类不是流式调用");
        }

        @Override
        public TokenStream chat(String modelId, List<ChatMessage> messages, AIChatParams params) {
            throw new UnsupportedOperationException("分类不是流式调用");
        }

        @Override
        public TokenStream chatByDefaultModel(List<ChatMessage> messages, AIChatParams params) {
            throw new UnsupportedOperationException("分类不是流式调用");
        }

        @Override
        public UserMessage buildUserMessage(String text, List<String> imageUrls) {
            throw new UnsupportedOperationException("分类不构造多模态消息");
        }

        @Override
        public List<ImageContent> buildImageContents(List<String> imageUrls) {
            throw new UnsupportedOperationException("分类不使用图片");
        }

        @Override
        public List<Map<String, Object>> imageGenerate(String modelId, String prompt, AIChatParams params) {
            throw new UnsupportedOperationException("分类不生成图片");
        }

        @Override
        public List<Map<String, Object>> imageEdit(String modelId, String prompt,
                                                   List<String> imageUrls, AIChatParams params) {
            throw new UnsupportedOperationException("分类不编辑图片");
        }
    }
}
