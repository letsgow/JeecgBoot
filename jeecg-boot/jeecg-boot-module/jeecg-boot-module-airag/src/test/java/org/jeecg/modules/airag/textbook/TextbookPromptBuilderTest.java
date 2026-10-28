package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextbookPromptBuilderTest {

    @Test
    void rendersHitsWithTitlePathAndLessonIdSoAnswersCanBeTracedBack() {
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("hits", List.of(hit("认识心理健康 / （1）定义", "孤僻是指……", "1001")));

        String message = TextbookPromptBuilder.buildUserMessage("孤僻的定义是什么", retrieval);

        assertTrue(message.contains("孤僻的定义是什么"), "问题必须出现在用户消息里");
        assertTrue(message.contains("《认识心理健康 / （1）定义》"), "片段需带标题路径作为来源");
        assertTrue(message.contains("课时 1001"), "片段需带课时 ID");
        assertTrue(message.contains("孤僻是指……"), "片段正文需完整注入");
    }

    @Test
    void truncatesOverlongChunkInsteadOfBlowingUpTheContext() {
        String longContent = "甲".repeat(TextbookPromptBuilder.MAX_CHUNK_CHARS + 500);
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("hits", List.of(hit("标题", longContent, "1001")));

        String message = TextbookPromptBuilder.buildUserMessage("问题", retrieval);

        assertTrue(message.contains("（已截断）"), "超长片段需标注截断");
        assertFalse(message.contains("甲".repeat(TextbookPromptBuilder.MAX_CHUNK_CHARS + 1)),
                "截断后不应保留超出上限的正文");
    }

    @Test
    void statesNoContentWhenNothingWasRetrievedSoTheModelDoesNotInvent() {
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("hits", List.of());

        String message = TextbookPromptBuilder.buildUserMessage("孤僻的定义是什么", retrieval);

        assertTrue(message.contains("（未检索到相关内容）"), "无召回时需明确告知模型");
    }

    @Test
    void includesGraphEntitiesAndRetrievalGapsSoInferenceIsNotMistakenForText() {
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("hits", List.of(hit("标题", "正文", "1001")));
        retrieval.put("sectionCount", 9);
        retrieval.put("entities", List.of(Map.of("text", "孤僻", "label", "概念", "description", "一种行为表现")));
        retrieval.put("graphFallback", "该章节无关联实体，已回退到目录与正文");

        String message = TextbookPromptBuilder.buildUserMessage("问题", retrieval);

        assertTrue(message.contains("【知识图谱】"), "有实体时需输出图谱段落");
        assertTrue(message.contains("孤僻（概念）：一种行为表现"), "实体需带标签与描述");
        assertTrue(message.contains("【检索说明】"), "检索缺口需显式告知模型");
        assertTrue(message.contains("该章节无关联实体"), "缺口文案需原样透传");
    }

    @Test
    void systemPromptForbidsUsingKnowledgeOutsideTheProvidedChunks() {
        assertTrue(TextbookPromptBuilder.SYSTEM_PROMPT.contains("只使用【教材片段】中的内容作答"));
        assertTrue(TextbookPromptBuilder.SYSTEM_PROMPT.contains("不得当作教材原文陈述"));
    }

    @Test
    void failedOrMissingClassificationDoesNotBecomeAGeneralRouteSuggestion() {
        assertEquals("", TextbookPromptBuilder.buildRouteHint(null));
        assertEquals("", TextbookPromptBuilder.buildRouteHint(Map.of()));
        assertEquals("", TextbookPromptBuilder.buildRouteHint(Map.of("status", "failed", "category", "CHAPTER")));
        assertFalse(TextbookPromptBuilder.buildToolUserMessage("问题", Map.of("status", "failed"))
                .contains("【路由提示】"));
        assertTrue(TextbookPromptBuilder.buildRouteHint(Map.of("category", "GENERAL", "status", "success"))
                .contains("searchContent"), "成功分类为 GENERAL 时仍保留既有路由建议");
    }

    @Test
    void capsInjectedChunksAndEntitiesToKeepContextBounded() {
        List<Map<String, Object>> manyHits = new java.util.ArrayList<>();
        for (int i = 0; i < TextbookPromptBuilder.MAX_CHUNKS + 5; i++) {
            manyHits.add(hit("标题" + i, "正文" + i, "1001"));
        }
        List<Map<String, Object>> manyEntities = new java.util.ArrayList<>();
        for (int i = 0; i < TextbookPromptBuilder.MAX_ENTITIES + 5; i++) {
            manyEntities.add(Map.of("text", "实体" + i));
        }
        Map<String, Object> retrieval = new LinkedHashMap<>();
        retrieval.put("hits", manyHits);
        retrieval.put("entities", manyEntities);

        String message = TextbookPromptBuilder.buildUserMessage("问题", retrieval);

        assertTrue(message.contains("[" + TextbookPromptBuilder.MAX_CHUNKS + "]"), "应注入到上限条数");
        assertFalse(message.contains("[" + (TextbookPromptBuilder.MAX_CHUNKS + 1) + "]"), "超出上限的片段不应注入");
        assertTrue(message.contains("实体" + (TextbookPromptBuilder.MAX_ENTITIES - 1)), "实体应注入到上限");
        assertFalse(message.contains("实体" + TextbookPromptBuilder.MAX_ENTITIES), "超出上限的实体不应注入");
    }

    private static Map<String, Object> hit(String titlePath, String content, String lessonId) {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("titlePath", titlePath);
        hit.put("content", content);
        hit.put("lessonId", lessonId);
        return hit;
    }
}
