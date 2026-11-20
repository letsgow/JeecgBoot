package org.jeecg.modules.airag.textbook;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolExecutor;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

class TextbookToolBuilderTest {

    @Test
    void exposesTheSixRetrievalToolsTheModelCanChooseFrom() {
        Map<ToolSpecification, ToolExecutor> tools = TextbookToolBuilder.buildTools(null);

        Set<String> names = tools.keySet().stream().map(ToolSpecification::name).collect(Collectors.toSet());
        assertEquals(Set.of("searchContent", "searchByGraph", "getBookOutline", "getChapterContent",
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
                "searchByGraph", Set.of("query"),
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
    void getBookOutlineTakesNoRequiredParameterSoTheModelCanAskForTheWholeBook() {
        Map<ToolSpecification, ToolExecutor> tools = TextbookToolBuilder.buildTools(null);

        ToolSpecification outline = tools.keySet().stream()
                .filter(spec -> "getBookOutline".equals(spec.name()))
                .findFirst().orElseThrow();
        assertTrue(outline.parameters().required() == null || outline.parameters().required().isEmpty(),
                "查看整本书目录时不应强制传参");
        assertTrue(outline.description().contains("Markdown"));
        assertTrue(outline.description().contains("不带 ID"));
        assertTrue(outline.description().contains("无条数/深度截断"));
        assertFalse(tools.keySet().stream().anyMatch(spec -> "listOutline".equals(spec.name())),
                "旧 listOutline 保留实现，但不再与新目录工具同时暴露");
    }

    @Test
    void chapterReadingExplainsBothModesAndExposesContinuation() {
        ToolSpecification spec = TextbookToolBuilder.buildTools(null).keySet().stream()
                .filter(tool -> "getChapterContent".equals(tool.name())).findFirst().orElseThrow();
        assertTrue(spec.parameters().properties().containsKey("offset"));
        assertFalse(spec.parameters().required().contains("query"));
        assertFalse(spec.parameters().required().contains("offset"));
        assertTrue(spec.description().contains("不传 query"));
        assertTrue(spec.description().contains("nextOffset"));
        assertTrue(spec.description().contains("不依赖向量化"));
        assertTrue(spec.description().contains("coverage 恒为 partial"));
    }

    @Test
    void compactsHitByDroppingEveryIdTheModelDoesNotNeedAndTruncatingOverlongContent() {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("titlePath", "认识心理健康 / （1）定义");
        hit.put("sectionId", "sec-1");
        hit.put("lessonId", "lesson-1");
        hit.put("ref", "hash-1");
        hit.put("score", 0.93);
        hit.put("importId", "run-1");
        hit.put("chunkId", "chunk-1");
        hit.put("textbookId", "1111111111111111111");
        hit.put("unitId", "2222222222222222222");
        hit.put("lessonRecordId", "record-1");
        hit.put("sourceRefs", List.of(Map.of("blockId", "block-1", "startOffset", 0, "endOffset", 4)));
        hit.put("content", "甲".repeat(2000));

        Map<String, Object> compact = TextbookToolBuilder.compactHitForTool(hit);

        assertEquals("认识心理健康 / （1）定义", compact.get("titlePath"));
        assertEquals("sec-1", compact.get("sectionId"));
        assertEquals(Set.of("titlePath", "sectionId", "content"), compact.keySet(),
                "模型只看这三个字段，多一个标识就多一次串号机会");
        assertFalse(compact.containsKey("chunkId"), "分片 ID 模型用不到，却会和标题错配");
        assertFalse(compact.containsKey("lessonId"), "课时 ID 会诱使模型把它写进引用");
        assertFalse(compact.containsKey("ref"), "锚点标识与正文无关，不应进入模型上下文");
        assertFalse(compact.containsKey("score"), "相似度是内部排序依据，模型不需要");
        assertFalse(compact.containsKey("importId"), "内部字段不应暴露给模型");
        assertFalse(compact.containsKey("textbookId"), "内部字段不应暴露给模型");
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
        hit.put("importId", "run-1");
        hit.put("lessonRecordId", "record-1");
        hit.put("textbookId", "1111111111111111111");
        hit.put("unitId", "2222222222222222222");
        hit.put("lessonId", "lesson-1");
        hit.put("ref", "hash-1");
        hit.put("score", 0.93);
        hit.put("content", "甲".repeat(1200));

        Map<String, Object> identity = TextbookToolBuilder.identifyHit(hit);

        // 调试面板靠这几个字段认出分片，正文由 /chunk 接口按需拉取
        assertEquals("chunk-1", identity.get("chunkId"));
        assertEquals("run-1", identity.get("importId"));
        assertEquals("record-1", identity.get("lessonRecordId"));
        assertEquals("1111111111111111111", identity.get("textbookId"));
        assertEquals("2222222222222222222", identity.get("unitId"));
        assertEquals(Set.of("importId", "chunkId", "sectionId", "titlePath", "lessonRecordId",
                "textbookId", "unitId", "lessonId", "ref", "score"), identity.keySet());
        assertEquals("sec-1", identity.get("sectionId"));
        assertEquals("认识心理健康 / （1）定义", identity.get("titlePath"));
        assertEquals("lesson-1", identity.get("lessonId"));
        assertEquals("hash-1", identity.get("ref"));
        assertFalse(identity.containsKey("dataHash"));
        assertEquals(0.93, identity.get("score"));
        assertFalse(identity.containsKey("content"), "标识里不应带正文，否则 SSE 事件会很大");
    }

    @Test
    void sseReporterStillGetsTheChunkIdAlthoughTheModelNoLongerSeesIt() throws Exception {
        // 回归：调试面板要靠 chunkId 查详情，模型侧不能再带 ID。
        // 两者由上报通道解耦，不能为了面板把 ID 塞回模型上下文。
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("chunkId", "chunk-1");
        hit.put("titlePath", "大学生心理健康");
        hit.put("sectionId", "sec-1");
        hit.put("lessonId", "lesson-1");
        hit.put("ref", "hash-1");
        hit.put("score", 0.9);
        hit.put("content", "正文");

        TextbookImportService service = mock(TextbookImportService.class);
        doReturn(List.of(hit)).when(service).search(anyString(), isNull(), anyInt());
        List<Map<String, Object>> reported = new ArrayList<>();

        String modelResult = TextbookToolBuilder.buildTools(service, (toolName, hits) -> reported.addAll(hits))
                .entrySet().stream()
                .filter(entry -> "searchContent".equals(entry.getKey().name())).findFirst().orElseThrow()
                .getValue().execute(ToolExecutionRequest.builder()
                        .name("searchContent").arguments("{\"query\":\"心理\"}").build(), null);

        assertEquals(1, reported.size(), "原始命中必须走上报通道，否则调试面板看不到分片");
        assertEquals("chunk-1", reported.get(0).get("chunkId"));
        assertEquals("chunk-1", TextbookToolBuilder.identifyHit(reported.get(0)).get("chunkId"));
        assertFalse(modelResult.contains("chunkId"), "模型返回里不能再出现分片 ID：" + modelResult);
        assertFalse(modelResult.contains("lessonId"), "模型返回里不能再出现课时 ID：" + modelResult);
    }

    @Test
    void sectionCandidatesDropTheLessonIdTheModelHasNoWayToUse() {
        Map<String, Object> candidate = new LinkedHashMap<>();
        candidate.put("sectionId", "sec-1");
        candidate.put("title", "（一）定义");
        candidate.put("titlePath", "个性 / （一）定义");
        candidate.put("lessonId", "7989338958046233671");
        candidate.put("confidence", 0.96);
        candidate.put("resolvedBy", "exact");
        Map<String, Object> resolved = new LinkedHashMap<>();
        resolved.put("candidates", List.of(candidate));
        resolved.put("matched", true);
        resolved.put("ambiguous", false);

        Map<String, Object> compact = TextbookToolBuilder.compactCandidatesForTool(resolved);

        @SuppressWarnings("unchecked")
        Map<String, Object> compactCandidate = ((List<Map<String, Object>>) compact.get("candidates")).get(0);
        assertEquals(Set.of("sectionId", "title", "titlePath", "confidence", "resolvedBy"),
                compactCandidate.keySet(), "候选只需要下钻凭据与匹配信息");
        assertEquals(true, compact.get("matched"), "歧义标记必须原样保留，模型要靠它决定是否澄清");
        assertFalse(String.valueOf(compact).contains("7989338958046233671"), "课时 ID 不应出现在候选里");
    }

    @Test
    void sequentialReadSourcesKeepOnlyTheSectionIdNeededForDrillDown() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("sectionId", "sec-1");
        first.put("titlePath", "个性");
        first.put("lessonId", "7989338958046233671");
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("mode", "sequential");
        content.put("content", "正文");
        content.put("sources", List.of(first));
        content.put("truncated", false);

        Map<String, Object> compact = TextbookToolBuilder.compactChapterContentForTool(content);

        assertEquals(List.of(Map.of("sectionId", "sec-1", "titlePath", "个性")), compact.get("sources"));
        assertEquals("正文", compact.get("content"), "正文不能被压缩改动");
        assertEquals("sequential", compact.get("mode"));
    }

    @Test
    void graphEntitiesDropTheIdStatusCodeTrioThatCarriesNoMeaning() {
        Map<String, Object> entity = new LinkedHashMap<>();
        entity.put("entityId", "29aa071c873048f18097cd804b665034");
        entity.put("text", "认识心理健康");
        entity.put("label", "心理概念");
        entity.put("description", "指个体能够正确认识自我");
        entity.put("code", null);
        entity.put("status", "matched");

        List<Map<String, Object>> compact = TextbookToolBuilder.compactEntitiesForTool(List.of(entity));

        assertEquals(Set.of("text", "label", "description"), compact.get(0).keySet());
        assertEquals("认识心理健康", compact.get(0).get("text"));
        assertFalse(String.valueOf(compact).contains("29aa071c873048f18097cd804b665034"), "实体 ID 不该给模型");
        assertFalse(String.valueOf(compact).contains("matched"), "status 是查询条件常量，不是信息");
    }
}
