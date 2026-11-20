package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TextbookGraphToolFlowTest {
    @Test
    void graphToolExpandsSubtreesReportsRawHitsAndCompactsAllModelFields() throws Exception {
        TextbookImportService service = service();
        List<Map<String, Object>> hits = List.of(hit("one"), hit("two"), hit("three"));
        doReturn(hits).when(service).search("民航", List.of("parent", "child", "neighbor"), 8);
        List<String> names = new ArrayList<>();
        List<Map<String, Object>> reported = new ArrayList<>();
        try (MockedConstruction<TextbookQueryService> queries = graphQueries(List.of("parent", "child", "neighbor"))) {
            JSONObject result = JSON.parseObject(TextbookToolBuilder.buildTools(service, (name, raw) -> {
                names.add(name);
                reported.addAll(raw);
            }).entrySet().stream().filter(entry -> "searchByGraph".equals(entry.getKey().name()))
                    .findFirst().orElseThrow().getValue().execute(ToolExecutionRequest.builder()
                            .name("searchByGraph").arguments("{\"query\":\"民航\"}").build(), null));
            assertEquals("graph_guided", result.getString("mode"));
            assertEquals(List.of("searchByGraph"), names);
            assertEquals(hits, reported);
            assertSame(hits.get(0), reported.get(0));
            assertEquals("run-1", reported.get(0).get("importId"));
            assertEquals("record-1", reported.get(0).get("lessonRecordId"));
            assertEquals("one", reported.get(0).get("chunkId"));
            assertTrue(reported.get(0).containsKey("sourceRefs"));
            for (Object value : result.getJSONArray("hits")) {
                assertEquals(Set.of("titlePath", "sectionId", "content"), ((JSONObject) value).keySet());
            }
            assertEquals(Set.of("name", "description", "sectionTitlePaths"),
                    result.getJSONArray("entities").getJSONObject(0).keySet());
            assertEquals(Set.of("source", "relation", "target"),
                    result.getJSONArray("relations").getJSONObject(0).keySet());
            assertEquals(List.of("民航概论"), result.getJSONArray("entities").getJSONObject(0)
                    .getJSONArray("sectionTitlePaths").toJavaList(String.class));
            verify(queries.constructed().get(0)).searchGraph("民航", 10, 16);
            verify(service, never()).search("民航", null, 8);
        }
    }

    @Test
    void insufficientGraphRecallAddsGlobalHitsByChunkIdWithoutReorderingGraphHits() throws Exception {
        TextbookImportService service = service();
        Map<String, Object> guided = hit("one");
        Map<String, Object> duplicate = new java.util.LinkedHashMap<>(guided);
        duplicate.put("titlePath", "另一个标题不能绕过去重");
        doReturn(List.of(guided)).when(service).search("民航", List.of("parent", "child"), 4);
        doReturn(List.of(duplicate, hit("two"), hit("three"), hit("four"), hit("five")))
                .when(service).search("民航", null, 4);
        List<Map<String, Object>> reported = new ArrayList<>();
        try (MockedConstruction<TextbookQueryService> queries = graphQueries(List.of("parent"))) {
            Map<String, Object> result = service.searchByGraphForTool("民航", 4, (name, hits) -> reported.addAll(hits));
            assertEquals("graph_plus_global", result.get("mode"));
            assertEquals(List.of("one", "two", "three", "four"), reported.stream().map(hit -> hit.get("chunkId")).toList());
            assertSame(guided, reported.get(0));
            assertEquals(4, ((List<?>) result.get("hits")).size());
            verify(service).search("民航", null, 4);
        }
    }

    @Test
    void noGraphMatchFallsBackGloballyAndEmptyRecallDoesNotReport() throws Exception {
        TextbookImportService service = service();
        doReturn(List.of(hit("global")), List.of()).when(service).search("民航", null, 5);
        List<Map<String, Object>> reported = new ArrayList<>();
        try (MockedConstruction<TextbookQueryService> queries = mockConstruction(TextbookQueryService.class,
                (query, context) -> when(query.searchGraph("民航", 10, 16))
                        .thenReturn(Map.of("entities", List.of(), "relations", List.of(), "sectionIds", List.of())))) {
            Map<String, Object> result = service.searchByGraphForTool("民航", 5, (name, hits) -> reported.addAll(hits));
            assertEquals("global_fallback", result.get("mode"));
            assertEquals(List.of(hit("global")), reported);
            assertEquals(List.of(), result.get("entities"));
            Map<String, Object> empty = service.searchByGraphForTool("民航", 5,
                    (name, hits) -> fail("没有命中时不应上报"));
            assertEquals(List.of(), empty.get("hits"));
            verify(queries.constructed().get(0), never()).collectSectionIds(anyString());
            verify(service, never()).search(anyString(), anyList(), anyInt());
        }
    }

    @Test
    void unlinkedEntitiesStillUseGlobalFallbackAndKeepGraphContext() throws Exception {
        TextbookImportService service = service();
        doReturn(List.of(hit("global"))).when(service).search("民航", null, 5);
        try (MockedConstruction<TextbookQueryService> queries = graphQueries(List.of())) {
            Map<String, Object> result = service.searchByGraphForTool("民航", 5);
            assertEquals("global_fallback", result.get("mode"));
            assertFalse(((List<?>) result.get("entities")).isEmpty());
            verify(service, never()).search(anyString(), anyList(), anyInt());
        }
    }

    @Test
    void smallTopKUsesItsOwnRecallThresholdAndDoesNotForceGlobalSearch() throws Exception {
        TextbookImportService service = service();
        doReturn(List.of(hit("one"), hit("two"))).when(service).search("民航", List.of("parent", "child"), 2);
        try (MockedConstruction<TextbookQueryService> queries = graphQueries(List.of("parent"))) {
            assertEquals("graph_guided", service.searchByGraphForTool("民航", 2).get("mode"));
            verify(service, never()).search("民航", null, 2);
        }
    }

    @Test
    void invalidQueryIsRejectedBeforeReadingGraphOrVectors() throws Exception {
        TextbookImportService service = service();
        assertThrows(IllegalArgumentException.class, () -> service.searchByGraphForTool(" ", 8));
        assertThrows(IllegalArgumentException.class, () -> service.searchByGraphForTool(null, 8));
        assertThrows(IllegalArgumentException.class, () -> service.searchByGraphForTool("甲".repeat(2001), 8));
        verify(service, never()).search(anyString(), any(), anyInt());
    }

    private MockedConstruction<TextbookQueryService> graphQueries(List<String> sections) {
        return mockConstruction(TextbookQueryService.class, (query, context) -> {
            when(query.searchGraph("民航", 10, 16)).thenReturn(Map.of(
                    "sectionIds", sections,
                    "entities", List.of(Map.of("id", "entity-1", "name", "民航", "description", "图谱参考",
                            "sectionTitlePaths", List.of("民航概论"))),
                    "relations", List.of(Map.of("source", "民航", "relation", "包含", "target", "航空运输",
                            "sourceId", "entity-1", "targetId", "entity-2"))));
            when(query.collectSectionIds("parent")).thenReturn(List.of("parent", "child"));
            when(query.collectSectionIds("child")).thenReturn(List.of("child"));
            when(query.collectSectionIds("neighbor")).thenReturn(List.of("neighbor"));
        });
    }

    private TextbookImportService service() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet rows = mock(ResultSet.class);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getString(1)).thenReturn("run-1");
        TextbookImportService service = mock(TextbookImportService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "mysql", connection);
        ReflectionTestUtils.setField(service, "knowledgeId", "knowledge-1");
        return service;
    }

    private Map<String, Object> hit(String chunkId) {
        return Map.of("chunkId", chunkId, "importId", "run-1", "lessonRecordId", "record-1",
                "sectionId", "child", "titlePath", "民航概论", "content", "教材正文",
                "sourceRefs", List.of(Map.of("blockId", "body", "ref", "body-ref")));
    }
}
