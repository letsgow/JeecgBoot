package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 真实工具执行器 → 服务分支 → JDBC 查询，只有 JDBC/语义搜索打桩，不连接外部服务。 */
class TextbookToolFlowTest {
    private final List<String> sqls = new ArrayList<>();

    @Test
    void completeOutlineResolvesAndReadsDescendantsWithoutEmbeddingOrChunkLimits() throws Exception {
        TextbookImportService service = jdbcService("父正文");

        String outline = execute(service, "getBookOutline", "{}");
        assertEquals("- 认识心理健康\n  - 四、大学生心理健康标准\n", outline);
        assertFalse(outline.contains("parent"));
        String outlineSql = sqls.get(sqls.size() - 1);
        assertTrue(outlineSql.contains("s.import_id=?"));
        assertFalse(outlineSql.toUpperCase().contains("LIMIT"), "全书目录 SQL 不能提前截掉后续课时");

        JSONObject resolved = JSON.parseObject(execute(service, "findSectionByTitle",
                "{\"keyword\":\"认识心理健康 / 大学生心理健康标准\"}"));
        assertTrue(resolved.getBooleanValue("matched"));
        JSONObject candidate = resolved.getJSONArray("candidates").getJSONObject(0);
        assertEquals("child", candidate.getString("sectionId"));
        assertFalse(candidate.containsKey("lessonId"), "候选里的课时 ID 模型用不上：" + candidate);

        JSONObject read = JSON.parseObject(execute(service, "getChapterContent", "{\"sectionId\":\"parent\"}"));
        assertEquals("sequential", read.getString("mode"));
        assertEquals("full", read.getString("coverage"));
        assertFalse(read.getBooleanValue("truncated"));
        assertTrue(read.getString("content").indexOf("父正文") < read.getString("content").indexOf("末节标准"));
        for (Object source : read.getJSONArray("sources")) {
            assertEquals(Set.of("sectionId", "titlePath"), ((JSONObject) source).keySet(),
                    "sources 只保留定位与下钻所需字段：" + source);
        }
        verify(service, never()).search(anyString(), anyList(), anyInt());
        assertTrue(sqls.stream().anyMatch(sql -> sql.contains("s.id IN (?,?)") && sql.contains("ORDER BY l.filename,s.ordinal")),
                "顺序正文查询必须包含子孙 ID 且按文档顺序，而非遍历层次顺序");
        assertFalse(sqls.stream().anyMatch(sql -> sql.contains("airag_textbook_chunk")),
                "顺序读取不能重用含 overlap 的分片，避免重复正文");
    }

    @Test
    void longLeafCanBeContinuedThroughTheRegisteredTool() throws Exception {
        TextbookImportService service = jdbcService("甲😀乙".repeat(4000));
        JSONObject first = JSON.parseObject(execute(service, "getChapterContent", "{\"sectionId\":\"parent\"}"));
        assertTrue(first.getBooleanValue("truncated"));
        assertTrue(first.getIntValue("returnedChars") <= 12000);
        int next = first.getIntValue("nextOffset");

        JSONObject last = JSON.parseObject(execute(service, "getChapterContent",
                "{\"sectionId\":\"parent\",\"offset\":" + next + "}"));
        assertFalse(last.getBooleanValue("truncated"));
        String combined = first.getString("content") + last.getString("content");
        assertEquals(first.getIntValue("totalChars"), combined.length());
        assertTrue(combined.endsWith("末节标准\n\n"));
        assertEquals("partial", last.getString("coverage"));
        verify(service, never()).search(anyString(), anyList(), anyInt());
    }

    @Test
    void queryIsOnlyRecalledWithinTheResolvedSubtreeAndNeverClaimsFullCoverage() throws Exception {
        TextbookImportService service = jdbcService("父正文");
        Map<String, Object> rawHit = Map.of("chunkId", "chunk-child", "sectionId", "child", "titlePath", "标准",
                "content", "情绪稳定", "importId", "run-1", "lessonRecordId", "record-1", "sourceRefs",
                List.of(Map.of("blockId", "body", "ref", "body-ref")));
        doReturn(List.of(rawHit))
                .when(service).search("情绪", List.of("parent", "child"), 8);
        List<Map<String, Object>> reported = new ArrayList<>();
        List<String> toolNames = new ArrayList<>();

        JSONObject result = JSON.parseObject(TextbookToolBuilder.buildTools(service, (name, hits) -> {
            toolNames.add(name);
            reported.addAll(hits);
        }).entrySet().stream().filter(entry -> "getChapterContent".equals(entry.getKey().name()))
                .findFirst().orElseThrow().getValue().execute(ToolExecutionRequest.builder()
                        .name("getChapterContent").arguments("{\"sectionId\":\"parent\",\"query\":\"情绪\"}")
                        .build(), null));

        assertEquals("search", result.getString("mode"));
        assertEquals("partial", result.getString("coverage"));
        JSONObject hit = result.getJSONArray("hits").getJSONObject(0);
        assertEquals("child", hit.getString("sectionId"), "子树内召回的片段要能继续下钻");
        assertEquals("情绪稳定", hit.getString("content"));
        assertEquals(Set.of("titlePath", "sectionId", "content"), hit.keySet());
        assertEquals(List.of("getChapterContent"), toolNames);
        assertEquals(List.of(rawHit), reported);
        assertSame(rawHit, reported.get(0));
        assertEquals("run-1", reported.get(0).get("importId"));
        assertEquals("record-1", reported.get(0).get("lessonRecordId"));
        verify(service).search("情绪", List.of("parent", "child"), 8);
        assertThrows(IllegalArgumentException.class,
                () -> service.getChapterContentForTool("parent", "情绪", 8, 10));
    }

    private String execute(TextbookImportService service, String name, String arguments) {
        return TextbookToolBuilder.buildTools(service).entrySet().stream()
                .filter(entry -> name.equals(entry.getKey().name())).findFirst().orElseThrow()
                .getValue().execute(ToolExecutionRequest.builder().name(name).arguments(arguments).build(), null);
    }

    private TextbookImportService jdbcService(String parentContent) throws Exception {
        Connection connection = mock(Connection.class);
        AtomicInteger expansion = new AtomicInteger();
        when(connection.prepareStatement(anyString())).thenAnswer(call -> {
            String sql = call.getArgument(0);
            sqls.add(sql);
            ResultSet result;
            if (sql.startsWith("SELECT b.active_import_id")) {
                result = rows(List.of(Map.of("first", "run-1")));
            } else if (sql.startsWith("SELECT s.id,s.parent_id")) {
                result = rows(List.of(
                        Map.of("id", "parent", "title", "认识心理健康", "title_path", "认识心理健康", "level", 2, "lesson_id", "lesson-1"),
                        Map.of("id", "child", "parent_id", "parent", "title", "四、大学生心理健康标准",
                                "title_path", "认识心理健康 / 四、大学生心理健康标准", "level", 5, "lesson_id", "lesson-1")));
            } else if (sql.startsWith("SELECT id FROM")) {
                result = rows(expansion.getAndIncrement() % 2 == 0 ? List.of(Map.of("id", "child")) : List.of());
            } else if (sql.startsWith("SELECT s.id,s.title_path,s.content")) {
                result = rows(List.of(
                        Map.of("id", "parent", "title_path", "认识心理健康", "content", parentContent, "lesson_id", "lesson-1"),
                        Map.of("id", "child", "title_path", "认识心理健康 / 四、大学生心理健康标准", "content", "末节标准", "lesson_id", "lesson-1")));
            } else if (sql.startsWith("SELECT s.id,s.source_ref")) {
                result = rows(List.of(Map.of("id", "parent", "title_path", "认识心理健康", "title", "认识心理健康",
                        "level", 2, "content", parentContent, "lesson_id", "lesson-1")));
            } else {
                throw new AssertionError("未声明的数据库访问：" + sql);
            }
            PreparedStatement statement = mock(PreparedStatement.class);
            when(statement.executeQuery()).thenReturn(result);
            return statement;
        });
        // 不运行服务构造函数（它会加载真实配置），只注入本例的 JDBC；其余方法仍执行真实实现。
        TextbookImportService service = mock(TextbookImportService.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "mysql", connection);
        ReflectionTestUtils.setField(service, "knowledgeId", "knowledge-1");
        return service;
    }

    private ResultSet rows(List<Map<String, Object>> data) throws Exception {
        ResultSet rows = mock(ResultSet.class);
        AtomicInteger index = new AtomicInteger(-1);
        when(rows.next()).thenAnswer(call -> index.incrementAndGet() < data.size());
        when(rows.getString(anyString())).thenAnswer(call -> data.get(index.get()).get(call.getArgument(0)));
        when(rows.getString(anyInt())).thenAnswer(call -> data.get(index.get()).get("first"));
        when(rows.getInt(anyString())).thenAnswer(call -> ((Number) data.get(index.get())
                .getOrDefault(call.getArgument(0), 0)).intValue());
        return rows;
    }
}
