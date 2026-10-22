package org.jeecg.modules.airag.textbook;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.service.tool.ToolExecutor;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextbookToolBuilderTest {

    @Test
    void exposesTheFiveRetrievalToolsTheModelCanChooseFrom() {
        Map<ToolSpecification, ToolExecutor> tools = TextbookToolBuilder.buildTools(null);

        Set<String> names = tools.keySet().stream().map(ToolSpecification::name).collect(Collectors.toSet());
        assertEquals(Set.of("searchContent", "listOutline", "getChapterContent",
                "getChapterEntities", "findSectionByTitle"), names);
    }

    @Test
    void everyToolTellsTheModelWhatToDoWhenItFindsNothing() {
        Map<ToolSpecification, ToolExecutor> tools = TextbookToolBuilder.buildTools(null);

        for (ToolSpecification spec : tools.keySet()) {
            String description = spec.description();
            assertFalse(description.isBlank(), spec.name() + " 必须有描述，否则模型无法判断何时调用");
            // 检索类工具必须给出「没找到怎么办」的指引，避免模型编造
            if (!"getChapterEntities".equals(spec.name())) {
                assertTrue(description.contains("改用") || description.contains("不要编造")
                                || description.contains("如实告知"),
                        spec.name() + " 应说明检索失败时的处理方式");
            }
        }
    }

    @Test
    void requiresTheParametersEachToolCannotWorkWithout() {
        Map<ToolSpecification, ToolExecutor> tools = TextbookToolBuilder.buildTools(null);

        Map<String, Set<String>> expectedRequired = Map.of(
                "searchContent", Set.of("query"),
                "getChapterContent", Set.of("sectionId"),
                "getChapterEntities", Set.of("sectionId"),
                "findSectionByTitle", Set.of("keyword"));
        for (ToolSpecification spec : tools.keySet()) {
            Set<String> expected = expectedRequired.get(spec.name());
            if (expected == null) continue;
            assertTrue(spec.parameters().required().containsAll(expected),
                    spec.name() + " 缺少必填参数声明：" + expected);
        }
    }

    @Test
    void listOutlineTakesNoRequiredParameterSoTheModelCanAskForTheWholeBook() {
        Map<ToolSpecification, ToolExecutor> tools = TextbookToolBuilder.buildTools(null);

        ToolSpecification outline = tools.keySet().stream()
                .filter(spec -> "listOutline".equals(spec.name()))
                .findFirst().orElseThrow();
        assertTrue(outline.parameters().required() == null || outline.parameters().required().isEmpty(),
                "查看整本书目录时不应强制传参");
    }

    @Test
    void compactsHitByDroppingInternalIdsAndTruncatingOverlongContent() {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("titlePath", "认识心理健康 / （1）定义");
        hit.put("sectionId", "sec-1");
        hit.put("lessonId", "lesson-1");
        hit.put("dataHash", "hash-1");
        hit.put("score", 0.93);
        hit.put("importId", "run-1");
        hit.put("chunkId", "chunk-1");
        hit.put("textbookId", "1111111111111111111");
        hit.put("unitId", "2222222222222222222");
        hit.put("content", "甲".repeat(2000));

        Map<String, Object> compact = TextbookToolBuilder.compactHitForTool(hit);

        assertEquals("认识心理健康 / （1）定义", compact.get("titlePath"));
        assertEquals("sec-1", compact.get("sectionId"));
        assertFalse(compact.containsKey("importId"), "内部字段不应暴露给模型");
        assertFalse(compact.containsKey("textbookId"), "内部字段不应暴露给模型");
        // chunkId 必须保留：SSE 的 tool 事件靠它认出分片，调试面板靠它查详情
        assertEquals("chunk-1", compact.get("chunkId"));
        assertTrue(String.valueOf(compact.get("content")).contains("（已截断）"));
        assertTrue(String.valueOf(compact.get("content")).length() < 1300);
    }

    @Test
    void keepsShortContentIntactSoTheModelSeesTheFullOriginalText() {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("titlePath", "标题");
        hit.put("content", "孤僻是指孤寡怪癖而不合群的人格缺陷样表现。");

        Map<String, Object> compact = TextbookToolBuilder.compactHitForTool(hit);

        assertEquals("孤僻是指孤寡怪癖而不合群的人格缺陷样表现。", compact.get("content"));
    }

    @Test
    void toolFailuresAreReportedWithTheRootCauseInsteadOfNull() {
        // 工具异常 message 常为 null，只取 message 会得到「检索失败：null」而无法定位问题
        Exception wrapped = new RuntimeException(new java.sql.SQLException("Connection is closed"));

        String described = TextbookToolBuilder.describeForTool(wrapped);

        assertTrue(described.contains("SQLException"), "应带上最内层异常类型：" + described);
        assertTrue(described.contains("Connection is closed"), "应带上最内层异常信息：" + described);
        assertFalse(described.contains("null"), "不应出现 null：" + described);
    }

    @Test
    void toolFailureWithoutAnyMessageStillIdentifiesTheExceptionType() {
        String described = TextbookToolBuilder.describeForTool(new IllegalStateException());

        assertEquals("IllegalStateException", described);
    }

    @Test
    void identifiesHitWithoutContentSoSseEventsStaySmall() {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("chunkId", "chunk-1");
        hit.put("sectionId", "sec-1");
        hit.put("titlePath", "认识心理健康 / （1）定义");
        hit.put("lessonId", "lesson-1");
        hit.put("dataHash", "hash-1");
        hit.put("score", 0.93);
        hit.put("content", "甲".repeat(1200));

        Map<String, Object> identity = TextbookToolBuilder.identifyHit(hit);

        // 调试面板靠这几个字段认出分片，正文由 /chunk 接口按需拉取
        assertEquals("chunk-1", identity.get("chunkId"));
        assertEquals("sec-1", identity.get("sectionId"));
        assertEquals("认识心理健康 / （1）定义", identity.get("titlePath"));
        assertEquals("lesson-1", identity.get("lessonId"));
        assertEquals("hash-1", identity.get("dataHash"));
        assertEquals(0.93, identity.get("score"));
        assertFalse(identity.containsKey("content"), "标识里不应带正文，否则 SSE 事件会很大");
    }

    @Test
    void compactedHitsCanBeRecognisedAsHitsByTheSseReporter() {
        // 回归：SSE 上报靠 chunkId 判断「这是分片」。
        // 若 compactHitForTool 把 chunkId 去掉，上报会静默回退成文本预览，
        // 调试面板就看不到分片列表了。
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("chunkId", "chunk-1");
        hit.put("titlePath", "大学生心理健康");
        hit.put("sectionId", "sec-1");
        hit.put("lessonId", "lesson-1");
        hit.put("dataHash", "hash-1");
        hit.put("score", 0.9);
        hit.put("content", "正文");

        String toolResult = com.alibaba.fastjson.JSON.toJSONString(
                java.util.List.of(TextbookToolBuilder.compactHitForTool(hit)));

        assertTrue(toolResult.startsWith("["), "分片列表应是 JSON 数组");
        assertTrue(toolResult.contains("\"chunkId\""),
                "工具返回里必须带 chunkId，否则 SSE 上报认不出分片：" + toolResult);
    }
}
