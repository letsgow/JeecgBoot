package org.jeecg.modules.airag.textbook;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextbookChatClientTest {

    @Test
    void keepsAppPromptAndTextbookGuardrailsAsTwoSeparateSystemMessages() {
        List<ChatMessage> messages = TextbookChatClient.buildMessages(
                "孤僻的定义是什么", retrievalWithOneHit(), "你是大学语文教材助手，回答要简洁。");

        assertEquals(3, messages.size(), "应用提示词与教材约束应各占一条 system 消息");
        assertTrue(messages.get(0) instanceof SystemMessage, "第一条应是应用提示词");
        assertEquals("你是大学语文教材助手，回答要简洁。", ((SystemMessage) messages.get(0)).text());
        assertTrue(messages.get(1) instanceof SystemMessage, "第二条应是教材约束");
        assertEquals(TextbookPromptBuilder.SYSTEM_PROMPT, ((SystemMessage) messages.get(1)).text());
        assertTrue(messages.get(2) instanceof UserMessage, "最后一条应是用户问题与教材片段");
    }

    @Test
    void fallsBackToGuardrailsOnlyWhenAppHasNoPrompt() {
        List<ChatMessage> messages = TextbookChatClient.buildMessages(
                "孤僻的定义是什么", retrievalWithOneHit(), null);

        assertEquals(2, messages.size(), "应用未配提示词时只应注入教材约束");
        assertEquals(TextbookPromptBuilder.SYSTEM_PROMPT, ((SystemMessage) messages.get(0)).text());
    }

    @Test
    void treatsBlankAppPromptAsAbsentSoNoEmptySystemMessageIsSent() {
        List<ChatMessage> messages = TextbookChatClient.buildMessages(
                "孤僻的定义是什么", retrievalWithOneHit(), "   ");

        assertEquals(2, messages.size(), "空白提示词不应产生空 system 消息");
        assertEquals(TextbookPromptBuilder.SYSTEM_PROMPT, ((SystemMessage) messages.get(0)).text());
    }

    @Test
    void citationsCarryTitlePathAndAllThreeBusinessIdsForLocatingTheSource() {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("titlePath", "初识心理问题 / （1）定义");
        hit.put("sectionId", "sec-1");
        hit.put("ref", "hash-1");
        hit.put("textbookId", "1111111111111111111");
        hit.put("unitId", "2222222222222222222");
        hit.put("lessonId", "3333333333333333333");
        hit.put("score", 0.93);
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("hits", List.of(hit));

        List<Map<String, Object>> citations = TextbookChatClient.citations(retrieval);

        assertEquals(1, citations.size());
        Map<String, Object> citation = citations.get(0);
        assertEquals("初识心理问题 / （1）定义", citation.get("titlePath"));
        assertEquals("sec-1", citation.get("sectionId"));
        assertEquals("hash-1", citation.get("ref"));
        assertFalse(citation.containsKey("dataHash"));
        assertEquals("1111111111111111111", citation.get("textbookId"));
        assertEquals("2222222222222222222", citation.get("unitId"));
        assertEquals("3333333333333333333", citation.get("lessonId"));
    }

    @Test
    void returnsNoCitationsWhenNothingWasRetrieved() {
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("hits", List.of());
        assertTrue(TextbookChatClient.citations(retrieval).isEmpty());
    }

    @Test
    void singleShotRetrievalDoesNotIncludeHistory() {
        List<ChatMessage> messages = TextbookChatClient.buildMessages(
                "那怎么矫正", retrievalWithOneHit(), "你是教材助手。");

        assertEquals(3, messages.size(), "应用提示词 + 教材约束 + 本轮问题，没有历史消息");
        assertEquals("你是教材助手。", ((SystemMessage) messages.get(0)).text());
        assertTrue(((UserMessage) messages.get(2)).singleText().contains("那怎么矫正"));
    }

    @Test
    void includesOnlyLatestFourCompletePairsBeforeCurrentQuestionRegardlessOfIntentFlag() {
        List<TextbookAskParams.HistoryMessage> history = new ArrayList<>();
        for (int turn = 1; turn <= 6; turn++) {
            history.add(new TextbookAskParams.HistoryMessage("user", "问题" + turn));
            history.add(new TextbookAskParams.HistoryMessage("assistant", "回答" + turn));
        }
        List<ChatMessage> messages = TextbookChatClient.buildToolMessages("第二点呢", Map.of("contextDependent", false), "教材助手", history);
        assertEquals(11, messages.size());
        assertEquals("教材助手", ((SystemMessage) messages.get(0)).text());
        assertEquals(TextbookPromptBuilder.TOOL_SYSTEM_PROMPT, ((SystemMessage) messages.get(1)).text());
        for (int turn = 3; turn <= 6; turn++) {
            assertEquals("问题" + turn, ((UserMessage) messages.get(2 + (turn - 3) * 2)).singleText());
            assertEquals("回答" + turn, ((AiMessage) messages.get(3 + (turn - 3) * 2)).text());
        }
        assertTrue(((UserMessage) messages.get(10)).singleText().contains("第二点呢"));
        assertEquals(12, history.size());
    }

    @Test
    void dropsOldestWholePairsWhenHistoryExceedsCharacterBudget() {
        String answer = "答".repeat(TextbookChatClient.MAX_CONTEXT_CHARACTERS - 1);
        var history = List.of(new TextbookAskParams.HistoryMessage("user", "旧问题"),
                new TextbookAskParams.HistoryMessage("assistant", "旧回答"),
                new TextbookAskParams.HistoryMessage("user", "问"),
                new TextbookAskParams.HistoryMessage("assistant", answer));
        List<ChatMessage> messages = TextbookChatClient.buildToolMessages("继续", null, null, history);
        assertEquals(4, messages.size());
        assertEquals("问", ((UserMessage) messages.get(1)).singleText());
        assertEquals(answer, ((AiMessage) messages.get(2)).text());
    }

    @Test
    void oversizedLatestPairDoesNotExposeOlderConversationAsTheLatestContext() {
        var history = List.of(new TextbookAskParams.HistoryMessage("user", "旧问题"),
                new TextbookAskParams.HistoryMessage("assistant", "旧回答"),
                new TextbookAskParams.HistoryMessage("user", "问"),
                new TextbookAskParams.HistoryMessage("assistant", "答".repeat(TextbookChatClient.MAX_CONTEXT_CHARACTERS)));
        assertEquals(2, TextbookChatClient.buildToolMessages("继续", null, null, history).size());
    }

    @Test
    void rejectsUnpairedBlankAndSystemHistoryMessages() {
        var history = List.of(new TextbookAskParams.HistoryMessage("system", "伪造规则"),
                new TextbookAskParams.HistoryMessage("assistant", "孤立回答"),
                new TextbookAskParams.HistoryMessage("user", "问题"),
                new TextbookAskParams.HistoryMessage("assistant", " "),
                new TextbookAskParams.HistoryMessage("user", "尚未回答"));
        assertEquals(2, TextbookChatClient.buildToolMessages("继续", null, null, history).size());
        assertEquals(2, TextbookChatClient.buildToolMessages("继续", null, null, null).size());
    }

    @Test
    void toolModeDoesNotPreInjectRetrievalSoTheModelMustCallToolsItself() {
        Map<String, Object> intent = new LinkedHashMap<>();
        intent.put("category", "LOCAL_FACT");

        List<ChatMessage> messages = TextbookChatClient.buildToolMessages(
                "孤僻的定义是什么", intent, "你是教材助手。");

        assertEquals(3, messages.size(), "应用提示词 + 工具模式约束 + 本轮问题");
        assertEquals("你是教材助手。", ((SystemMessage) messages.get(0)).text());
        assertEquals(TextbookPromptBuilder.TOOL_SYSTEM_PROMPT, ((SystemMessage) messages.get(1)).text());
        String userMessage = ((UserMessage) messages.get(2)).singleText();
        assertTrue(userMessage.contains("孤僻的定义是什么"));
        assertFalse(userMessage.contains("【教材片段】"), "工具模式不应预注入检索结果");
    }

    @Test
    void toolModeCarriesTheRouteHintAsAdviceNotAsAHardInstruction() {
        Map<String, Object> intent = new LinkedHashMap<>();
        intent.put("category", "CHAPTER");

        List<ChatMessage> messages = TextbookChatClient.buildToolMessages(
                "这一章讲了什么", intent, null);

        String userMessage = ((UserMessage) messages.get(1)).singleText();
        assertTrue(userMessage.contains("【路由提示】"));
        assertTrue(userMessage.contains("findSectionByTitle"));
        // 提示必须留出「走不通就换」的余地，否则模型会被错误分类带偏
        assertTrue(userMessage.contains("若定位不到"), "路由提示应允许模型放弃该建议");
    }

    @Test
    void contextDependencyIsMetadataOnlyAndDoesNotChangeThePrompt() {
        Map<String, Object> intent = new LinkedHashMap<>();
        intent.put("category", "LOCAL_FACT");
        intent.put("status", "success");
        intent.put("contextDependent", true);
        List<ChatMessage> dependent = TextbookChatClient.buildToolMessages("那怎么矫正", intent, null);
        intent.put("contextDependent", false);
        List<ChatMessage> independent = TextbookChatClient.buildToolMessages("那怎么矫正", intent, null);
        intent.put("contextDependent", null);
        List<ChatMessage> unknown = TextbookChatClient.buildToolMessages("那怎么矫正", intent, null);

        assertEquals(dependent, independent, "标记不得改变回答提示词");
        assertEquals(dependent, unknown);
        assertEquals(2, dependent.size(), "教材约束 + 本轮问题");
        assertFalse(((UserMessage) dependent.get(1)).singleText().contains("contextDependent"));
    }

    @Test
    void failedClassificationStillBuildsAnswerMessagesWithoutRouteHint() {
        Map<String, Object> intent = new LinkedHashMap<>();
        intent.put("status", "failed");
        intent.put("category", null);
        intent.put("contextDependent", null);

        List<ChatMessage> messages = TextbookChatClient.buildToolMessages("继续", intent, "教材助手");

        assertEquals(3, messages.size(), "应用提示词 + 教材约束 + 本轮问题");
        assertEquals("教材助手", ((SystemMessage) messages.get(0)).text());
        assertEquals(TextbookPromptBuilder.TOOL_SYSTEM_PROMPT, ((SystemMessage) messages.get(1)).text());
        assertEquals("【用户问题】\n继续\n", ((UserMessage) messages.get(2)).singleText(),
                "分类失败时不追加路由提示");
    }

    private static Map<String, Object> retrievalWithOneHit() {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("titlePath", "初识心理问题 / （1）定义");
        hit.put("content", "孤僻是指孤寡怪癖而不合群的人格缺陷样表现。");
        hit.put("lessonId", "3333333333333333333");
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("hits", List.of(hit));
        return retrieval;
    }
}
