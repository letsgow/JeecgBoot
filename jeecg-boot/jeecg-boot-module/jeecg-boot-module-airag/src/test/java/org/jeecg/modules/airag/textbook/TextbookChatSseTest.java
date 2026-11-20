package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.service.tool.ToolExecution;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class TextbookChatSseTest {
    @ParameterizedTest
    @CsvSource({"graph_guided,图谱引导", "graph_plus_global,图谱+全库补查", "global_fallback,全库兜底"})
    void summarizesGraphCountsAndRecallMode(String mode, String description) {
        List<Map<String, Object>> hits = IntStream.range(0, 8)
                .mapToObj(index -> hit("run", "chunk-" + index, 0.8)).toList();
        Map<String, Object> result = Map.of("mode", mode,
                "entities", List.of(Map.of("name", "喷气式发动机"), Map.of("name", "空气喷气式发动机"),
                        Map.of("name", "火箭发动机")),
                "relations", IntStream.range(0, 4).mapToObj(index -> Map.of(
                        "source", "喷气式发动机", "relation", "包含", "target", "空气喷气式发动机")).toList(),
                "hits", hits.stream().map(TextbookToolBuilder::compactHitForTool).toList());

        Map<String, Object> step = summarize("searchByGraph", "{}", JSON.toJSONString(result), hits);

        assertEquals("图谱过筛 + 章节子树向量召回", step.get("action"));
        assertEquals("命中 3 个图谱实体、4 条关系（" + description + "），召回 8 条分片", step.get("summary"));
        assertEquals(mode, step.get("mode"));
        assertEquals(List.of("喷气式发动机", "空气喷气式发动机", "火箭发动机"), step.get("entities"));
        assertEquals(List.of("喷气式发动机 —包含→ 空气喷气式发动机"), step.get("relations"));
        assertEquals(List.of("第一章 / 发动机"), step.get("sections"));
    }

    @Test
    void boundsGraphDetailsWithoutTruncatingSummaryCounts() {
        Map<String, Object> result = Map.of("mode", "graph_guided",
                "entities", IntStream.range(0, 12).mapToObj(index -> Map.of("name", "实体" + index)).toList(),
                "relations", IntStream.range(0, 12).mapToObj(index -> Map.of(
                        "source", "实体" + index, "relation", "包含", "target", "目标")).toList(),
                "hits", IntStream.range(0, 12).mapToObj(index -> Map.of("titlePath", "章节" + index)).toList());

        Map<String, Object> step = summarize("searchByGraph", "{}", JSON.toJSONString(result), null);

        assertTrue(step.get("summary").toString().contains("12 个图谱实体、12 条关系"));
        assertTrue(step.get("summary").toString().contains("召回 12 条分片"));
        assertEquals(8, ((List<?>) step.get("entities")).size());
        assertEquals(8, ((List<?>) step.get("relations")).size());
        assertEquals(6, ((List<?>) step.get("sections")).size());
    }

    @Test
    void summarizesGlobalSearchAndUsesReportedHits() {
        List<Map<String, Object>> hits = List.of(hit("run", "one", 0.9), hit("run", "two", 0.8));
        Map<String, Object> step = summarize("searchContent", "{\"query\":\"发动机\"}", "[]", hits);
        assertEquals("全库向量语义检索", step.get("action"));
        assertEquals("召回 2 条分片", step.get("summary"));
        assertEquals(List.of("第一章 / 发动机"), step.get("sections"));
    }

    @Test
    void summarizesCandidateSectionsAndDeduplicatesPaths() {
        Map<String, Object> step = summarize("findSectionByTitle", "{}", """
                {"candidates":[{"titlePath":"第一章 / 发动机"}],"matched":true,"total":1}
                """, null);
        assertEquals("按标题定位章节", step.get("action"));
        assertEquals("定位到 1 个候选章节", step.get("summary"));
        assertEquals(List.of("第一章 / 发动机"), step.get("sections"));
    }

    @Test
    void summarizesChapterSubtreeSearchFromResultWithoutReporter() {
        Map<String, Object> step = summarize("getChapterContent", "{\"query\":\"发动机\"}", """
                {"mode":"search","hits":[{"titlePath":"发动机"},{"titlePath":"发动机"}]}
                """, null);
        assertEquals("章节子树向量召回", step.get("action"));
        assertEquals("search", step.get("mode"));
        assertEquals("召回 2 条分片", step.get("summary"));
        assertEquals(List.of("发动机"), step.get("sections"));
    }

    @Test
    void summarizesSequentialReadAndSourceSections() {
        Map<String, Object> step = summarize("getChapterContent", "{}", """
                {"mode":"sequential","returnedChars":1312,"totalChars":1312,"content":"教材正文",
                 "sources":[{"titlePath":"发动机"},{"titlePath":"发动机"},{"titlePath":"发动机 / 分类"}]}
                """, null);
        assertEquals("顺序通读章节正文", step.get("action"));
        assertEquals("sequential", step.get("mode"));
        assertEquals("顺序读取 1312/1312 字符", step.get("summary"));
        assertEquals(List.of("发动机", "发动机 / 分类"), step.get("sections"));
        assertFalse(JSON.toJSONString(step).contains("教材正文"));
    }

    @Test
    void summarizesMarkdownOutline() {
        Map<String, Object> step = summarize("getBookOutline", "{}", "- 第一章\n  - 发动机\n\n- 第二章\n", null);
        assertEquals("读取全书目录树", step.get("action"));
        assertEquals("读取到 3 个目录标题", step.get("summary"));
    }

    @Test
    void summarizesChapterEntitiesUsingTextNames() {
        List<Map<String, String>> entities = IntStream.range(0, 10)
                .mapToObj(index -> Map.of("text", "实体" + index, "label", "概念")).toList();
        Map<String, Object> step = summarize("getChapterEntities", "{}", JSON.toJSONString(entities), null);
        assertEquals("读取章节图谱实体", step.get("action"));
        assertEquals("读取到 10 个图谱实体", step.get("summary"));
        assertEquals(IntStream.range(0, 8).mapToObj(index -> "实体" + index).toList(), step.get("entities"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"检索失败：连接超时", "{broken", "null", "42", "{\"entities\":7,\"relations\":[null,4]}",
            "{\"mode\":\"search\",\"returnedChars\":\"invalid\"}"})
    void malformedResultsAndArgumentsAlwaysProduceAReadableStep(String result) {
        for (String tool : List.of("searchByGraph", "searchContent", "findSectionByTitle", "getChapterContent",
                "getBookOutline", "getChapterEntities", "unknownTool")) {
            Map<String, Object> step = assertDoesNotThrow(() -> summarize(tool, "{broken", result, null));
            assertFalse(step.get("action").toString().isBlank());
            assertFalse(step.get("summary").toString().isBlank());
            if ("检索失败：连接超时".equals(result)) assertEquals(result, step.get("summary"));
        }
    }

    @Test
    void chapterSearchFailureKeepsItsActionFromArguments() {
        Map<String, Object> step = summarize("getChapterContent", "{\"query\":\"发动机\"}", "读取章节失败：连接超时", null);
        assertEquals("章节子树向量召回", step.get("action"));
        assertEquals("search", step.get("mode"));
        assertEquals("读取章节失败：连接超时", step.get("summary"));
    }

    @Test
    void toolEventsAlwaysContainStepAndKeepLegacyFields() {
        TextbookChatService service = new TextbookChatService();
        ToolExecution execution = execution("searchContent", "[]");
        Map<String, Object> empty = ReflectionTestUtils.invokeMethod(service, "toolEvent", execution, null);
        assertNotNull(empty);
        assertEquals(Set.of("toolName", "arguments", "resultLength", "resultPreview", "step"), empty.keySet());
        assertEquals("[]", empty.get("resultPreview"));
        assertEquals("召回 0 条分片", ((Map<?, ?>) empty.get("step")).get("summary"));

        Map<String, Object> hit = hit("run", "one", 0.9);
        Map<String, Object> found = ReflectionTestUtils.invokeMethod(service, "toolEvent", execution, List.of(hit));
        assertNotNull(found);
        assertEquals(Set.of("toolName", "arguments", "resultLength", "hitCount", "hits", "step"), found.keySet());
        assertEquals("searchContent", found.get("toolName"));
        assertEquals("{}", found.get("arguments"));
        assertEquals(2, found.get("resultLength"));
        assertEquals(1, found.get("hitCount"));
        assertEquals(List.of(TextbookToolBuilder.identifyHit(hit)), found.get("hits"));
    }

    @Test
    void doneCitationsDeduplicateAcrossToolsKeepHighestScoreAndSortBeforeTakingEight() {
        TextbookChatService service = service();
        CapturingEmitter emitter = new CapturingEmitter();
        var stream = service.new TurnStream(turn(null), emitter);
        List<Map<String, Object>> initial = IntStream.range(0, 12)
                .mapToObj(index -> hit("run-a", "chunk-" + index, index / 20.0)).toList();
        stream.tool(execution("searchContent", "[]"), initial);
        Map<String, Object> best = hit("run-a", "chunk-0", 0.99);
        best.put("titlePath", "最高分命中的章节");
        stream.tool(execution("searchByGraph", "{}"), List.of(best,
                hit("run-b", "chunk-0", 0.98), hit("run-a", "chunk-0", 0.1)));
        stream.finish("最终答案", null);

        List<JSONObject> citations = emitter.event("done").getJSONArray("citations").toJavaList(JSONObject.class);
        assertEquals(8, citations.size());
        assertEquals("最高分命中的章节", citations.get(0).getString("titlePath"));
        assertEquals("run-b", citations.get(1).getString("importId"));
        assertEquals(List.of("chunk-0", "chunk-0", "chunk-11", "chunk-10", "chunk-9", "chunk-8", "chunk-7", "chunk-6"),
                citations.stream().map(value -> value.getString("chunkId")).toList());
        assertEquals(0.99, citations.get(0).getDoubleValue("score"));
        for (JSONObject citation : citations) {
            assertEquals(Set.of("importId", "chunkId", "sectionId", "lessonRecordId", "textbookId", "lessonId",
                    "titlePath", "ref", "score"), citation.keySet());
            assertEquals("hash", citation.getString("ref"));
            assertFalse(citation.containsKey("dataHash"));
        }
        assertFalse(JSON.toJSONString(citations).contains("content"));
        assertFalse(JSON.toJSONString(citations).contains("sourceRefs"));
    }

    @Test
    void doneWithoutChunkHitsHasAnEmptyCitationArray() {
        TextbookChatService service = service();
        CapturingEmitter emitter = new CapturingEmitter();
        var stream = service.new TurnStream(turn(null), emitter);
        stream.tool(execution("getBookOutline", "- 第一章\n"), null);
        stream.finish("最终答案", null);
        assertEquals(List.of(), emitter.event("done").getJSONArray("citations"));
    }

    @Test
    void citationsWithMissingScoresSortAfterScoredHits() {
        TextbookChatService service = service();
        CapturingEmitter emitter = new CapturingEmitter();
        var stream = service.new TurnStream(turn(null), emitter);
        stream.tool(execution("searchContent", "[]"), List.of(hit("run", "missing", null), hit("run", "scored", -0.1)));
        stream.tool(execution("searchContent", "[]"), List.of(hit("run", "scored", null)));
        stream.finish("最终答案", null);
        assertEquals(List.of("scored", "missing"), emitter.event("done").getJSONArray("citations").stream()
                .map(value -> ((JSONObject) value).getString("chunkId")).toList());
    }

    @Test
    void replayRebuildsCitationsFromPersistedToolHits() {
        TextbookChatService service = service();
        CapturingEmitter emitter = new CapturingEmitter();
        var replay = new TextbookSessionService.TurnView("turn", 1, "问题", "答案", "completed", null, null,
                List.of(Map.of("toolName", "searchContent", "hits", List.of(TextbookToolBuilder.identifyHit(hit("run", "one", 0.1)))),
                        Map.of("toolName", "searchByGraph", "hits", List.of(TextbookToolBuilder.identifyHit(hit("run", "one", 0.9))))),
                new Date());
        service.new TurnStream(turn(replay), emitter).replay();
        assertTrue(emitter.event("done").getBooleanValue("replayed"));
        assertEquals(1, emitter.event("done").getJSONArray("citations").size());
        assertEquals(0.9, emitter.event("done").getJSONArray("citations").getJSONObject(0).getDoubleValue("score"));
        assertEquals("hash", emitter.event("done").getJSONArray("citations").getJSONObject(0).getString("ref"));
        assertFalse(emitter.event("done").getJSONArray("citations").getJSONObject(0).containsKey("dataHash"));
    }

    private Map<String, Object> summarize(String tool, String arguments, String result, List<Map<String, Object>> hits) {
        return TextbookChatService.summarizeToolStep(tool, arguments, result, hits);
    }

    private ToolExecution execution(String tool, String result) {
        return ToolExecution.builder().request(ToolExecutionRequest.builder().name(tool).arguments("{}").build())
                .result(result).invocationContext(mock(InvocationContext.class)).build();
    }

    private Map<String, Object> hit(String importId, String chunkId, Object score) {
        Map<String, Object> hit = new LinkedHashMap<>();
        hit.put("importId", importId);
        hit.put("chunkId", chunkId);
        hit.put("sectionId", "section");
        hit.put("lessonRecordId", "record");
        hit.put("textbookId", "textbook");
        hit.put("lessonId", "lesson");
        hit.put("titlePath", "第一章 / 发动机");
        hit.put("ref", "hash");
        hit.put("score", score);
        hit.put("content", "教材正文");
        hit.put("sourceRefs", List.of(Map.of("blockId", "body")));
        return hit;
    }

    private TextbookChatService service() {
        TextbookChatService service = new TextbookChatService();
        ReflectionTestUtils.setField(service, "sessionService", mock(TextbookSessionService.class));
        return service;
    }

    private TextbookSessionService.StartedTurn turn(TextbookSessionService.TurnView replay) {
        var session = new TextbookSessionService.SessionView("session", "user", "101", "202", "标题", 1, new Date());
        return new TextbookSessionService.StartedTurn(session, "turn", 1, System.currentTimeMillis() + 150000, replay);
    }

    private static final class CapturingEmitter extends SseEmitter {
        private final List<Map.Entry<String, JSONObject>> events = new ArrayList<>();

        @Override
        public void send(SseEventBuilder builder) {
            String wire = builder.build().stream().map(part -> String.valueOf(part.getData())).collect(Collectors.joining());
            String name = wire.substring("event:".length(), wire.indexOf('\n'));
            events.add(Map.entry(name, JSON.parseObject(wire.substring(wire.indexOf("data:") + "data:".length()).strip())));
        }

        JSONObject event(String name) {
            return events.stream().filter(event -> name.equals(event.getKey())).map(Map.Entry::getValue)
                    .findFirst().orElseThrow();
        }
    }
}
