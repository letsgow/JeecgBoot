package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 目录工具返回结构的纯函数测试：不连数据库，覆盖范围、截断与字段集合。
 *
 * <p>目录查询本身走 JDBC，这里覆盖的是能独立验证的两件事：
 * 范围不再退化成「按文档顺序取前 N 条」，以及内部字段不会重新混进返回体。</p>
 */
class TextbookQueryServiceTest {

    @Test
    void sectionAndOutlineQueriesExposeRefAndNeverTheLegacyField() throws Exception {
        Connection connection = mock(Connection.class);
        List<String> queries = new ArrayList<>();
        when(connection.prepareStatement(anyString())).thenAnswer(invocation -> {
            queries.add(invocation.getArgument(0));
            PreparedStatement statement = mock(PreparedStatement.class);
            stubRows(statement, List.of(Map.of("id", "section", "source_ref", "heading-ref",
                    "title", "知识准备", "title_path", "知识准备", "content", "知识准备")));
            return statement;
        });
        TextbookQueryService service = new TextbookQueryService(connection, "knowledge", "run");
        for (Map<String, Object> result : List.of(service.listOutline(null, null, 20).get(0),
                service.findSectionsByTitle("heading-ref", 20).get(0), service.getSection("section", 100))) {
            assertEquals("heading-ref", result.get("ref"));
            assertFalse(result.containsKey("dataHash"));
        }
        Map<?, ?> chapter = (Map<?, ?>) service.getChapterOutline("section").get("chapter");
        assertEquals("heading-ref", chapter.get("ref"));
        assertFalse(chapter.containsKey("dataHash"));
        assertTrue(queries.stream().filter(query -> query.startsWith("SELECT s.id,s.source_ref")).count() >= 4);
        assertTrue(queries.stream().noneMatch(query -> query.contains("data_hash")));
        assertTrue(queries.stream().filter(query -> query.contains("s.source_ref"))
                .noneMatch(query -> query.contains("airag_textbook_chunk")));
    }

    @Test
    @SuppressWarnings("unchecked")
    void graphSearchRanksEntitiesFindsOneHopRelationsAndPrioritizesDirectSections() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement entities = mock(PreparedStatement.class);
        PreparedStatement relations = mock(PreparedStatement.class);
        PreparedStatement links = mock(PreparedStatement.class);
        List<String> sql = new ArrayList<>();
        when(connection.prepareStatement(anyString())).thenAnswer(invocation -> {
            sql.add(invocation.getArgument(0));
            return List.of(entities, relations, links).get(sql.size() - 1);
        });
        stubRows(entities, List.of(
                Map.of("id", "noise", "payload", "{\"text\":\"航空历史\",\"description\":\"民航运输的背景\"}"),
                Map.of("id", "transport", "payload", "{\"normalized_name\":\"民航运输\",\"text\":\"运输\",\"description\":\"运输定义\"}"),
                Map.of("id", "unrelated", "payload", "{\"text\":\"机场消防\"}")));
        stubRows(relations, List.of(Map.of(
                "id", "relation-1", "source_id", "transport", "target_id", "neighbor",
                "payload", "{\"source_text\":\"民航运输\",\"label\":\"包括\",\"target_text\":\"航空货运\"}",
                "source_payload", "{\"text\":\"民航运输\"}", "target_payload", "{\"text\":\"航空货运\"}")));
        stubRows(links, List.of(
                Map.of("entity_id", "neighbor", "section_id", "neighbor-section", "title_path", "航空货运"),
                Map.of("entity_id", "transport", "section_id", "direct-section", "title_path", "民航运输 / 定义"),
                Map.of("entity_id", "neighbor", "section_id", "direct-section", "title_path", "民航运输 / 定义")));

        Map<String, Object> result = new TextbookQueryService(connection, "knowledge", "current-run")
                .searchGraph("民航运输的定义是什么", 1, 16);

        List<Map<String, Object>> found = (List<Map<String, Object>>) result.get("entities");
        assertEquals(1, found.size());
        assertEquals("transport", found.get(0).get("id"));
        assertEquals("民航运输", found.get(0).get("name"));
        assertEquals(List.of("民航运输 / 定义"), found.get(0).get("sectionTitlePaths"));
        assertEquals(List.of("direct-section", "neighbor-section"), result.get("sectionIds"));
        Map<String, Object> relation = ((List<Map<String, Object>>) result.get("relations")).get(0);
        assertEquals("民航运输", relation.get("source"));
        assertEquals("包括", relation.get("relation"));
        assertEquals("航空货运", relation.get("target"));
        assertTrue(sql.get(1).contains("r.source_id IN (?) OR r.target_id IN (?)"));
        assertTrue(sql.get(2).contains("g.status='matched'"));
        assertTrue(sql.get(2).contains("s.import_id=g.import_id"));
        verify(entities).setString(1, "current-run");
        verify(relations).setString(1, "current-run");
        verify(relations).setString(2, "transport");
        verify(relations).setString(3, "transport");
        verify(relations).setInt(4, 16);
        verify(links).setString(1, "current-run");
    }

    @Test
    @SuppressWarnings("unchecked")
    void graphSearchMatchesChinesePhrasesDescriptionAndCaseInsensitiveCode() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement entities = mock(PreparedStatement.class);
        PreparedStatement links = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(entities, links);
        stubRows(entities, List.of(
                Map.of("id", "code", "payload", "{\"text\":\"仪表飞行\",\"code\":\"IFR\"}"),
                Map.of("id", "description", "payload", "{\"text\":\"相关业务\",\"description\":\"航空货运流程\"}"),
                Map.of("id", "phrase", "payload", "{\"text\":\"民航机场设施\"}")));
        stubRows(links, List.of());

        Map<String, Object> result = new TextbookQueryService(connection, "knowledge", "run")
                .searchGraph("ifr、货运与机场的关系", 10, 0);

        List<Map<String, Object>> found = (List<Map<String, Object>>) result.get("entities");
        assertEquals(Set.of("code", "description", "phrase"),
                found.stream().map(entity -> entity.get("id")).collect(java.util.stream.Collectors.toSet()));
        assertEquals(List.of(), result.get("relations"));
        assertEquals(List.of(), result.get("sectionIds"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void graphSearchAlsoFollowsIncomingRelationsAndFallsBackToEntityNamesAndRelationText() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement entities = mock(PreparedStatement.class);
        PreparedStatement relations = mock(PreparedStatement.class);
        PreparedStatement links = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(entities, relations, links);
        stubRows(entities, List.of(Map.of("id", "airport", "payload", "{\"text\":\"机场\"}")));
        stubRows(relations, List.of(Map.of("source_id", "airline", "target_id", "airport",
                "payload", "{\"text\":\"使用\"}", "source_payload", "{\"normalized_name\":\"航空公司\"}",
                "target_payload", "{\"text\":\"机场\"}")));
        stubRows(links, List.of(Map.of("entity_id", "airline", "section_id", "neighbor", "title_path", "航空公司")));

        Map<String, Object> result = new TextbookQueryService(connection, "knowledge", "run")
                .searchGraph("机场", 10, 1);

        Map<String, Object> relation = ((List<Map<String, Object>>) result.get("relations")).get(0);
        assertEquals("航空公司", relation.get("source"));
        assertEquals("使用", relation.get("relation"));
        assertEquals("机场", relation.get("target"));
        assertEquals(List.of("neighbor"), result.get("sectionIds"));
        verify(links).setString(2, "airport");
        verify(links).setString(3, "airline");
        verify(relations).setInt(4, 1);
    }

    @Test
    void graphMissDoesNotQueryRelationsOrLinksAndBlankQueriesAvoidDatabase() throws Exception {
        Connection connection = mock(Connection.class);
        PreparedStatement entities = mock(PreparedStatement.class);
        when(connection.prepareStatement(anyString())).thenReturn(entities);
        stubRows(entities, List.of(Map.of("id", "entity", "payload", "{\"text\":\"机场\"}")));
        TextbookQueryService service = new TextbookQueryService(connection, "knowledge", "run");

        assertEquals(Map.of("entities", List.of(), "relations", List.of(), "sectionIds", List.of()),
                service.searchGraph("火车铁路", 10, 16));
        verify(connection).prepareStatement(anyString());
        Connection unused = mock(Connection.class);
        assertEquals(List.of(), new TextbookQueryService(unused, "knowledge", "run")
                .searchGraph("  ", 10, 16).get("entities"));
        verify(unused, never()).prepareStatement(anyString());
    }

    private static ResultSet rows(List<Map<String, String>> values) throws Exception {
        ResultSet result = mock(ResultSet.class);
        int[] index = {-1};
        when(result.next()).thenAnswer(invocation -> ++index[0] < values.size());
        when(result.getString(anyString())).thenAnswer(invocation -> values.get(index[0]).get(invocation.getArgument(0)));
        return result;
    }

    private static void stubRows(PreparedStatement statement, List<Map<String, String>> values) throws Exception {
        ResultSet result = rows(values);
        when(statement.executeQuery()).thenReturn(result);
    }

    @Test
    void outlineWithoutParentCoversTopLevelAndItsDirectChildren() {
        List<Object> params = new ArrayList<>();

        String scope = TextbookQueryService.outlineScope("run-1", null, null, params);

        assertTrue(scope.contains("s.parent_id IS NULL"), "未传 parentId 时应从顶层开始");
        assertTrue(scope.contains("p.parent_id IS NULL"), "第二层应取顶层节点的直接子节点");
        assertEquals(List.of("run-1"), params);
    }

    @Test
    void outlineWithParentReturnsOnlyThatNodesDirectChildren() {
        List<Object> params = new ArrayList<>();

        String scope = TextbookQueryService.outlineScope("run-1", null, "sec-1", params);

        assertTrue(scope.contains("s.parent_id=?"), "传了 parentId 时应只返回它的直接子节点");
        assertFalse(scope.contains("p.parent_id IS NULL"), "传了 parentId 时不应再附带两层范围");
        assertEquals(List.of("sec-1"), params);
    }

    @Test
    void outlineScopeKeepsLessonFilter() {
        List<Object> params = new ArrayList<>();

        String scope = TextbookQueryService.outlineScope("run-1", "lesson-9", null, params);

        assertTrue(scope.contains("l.lesson_id=?"));
        assertEquals(List.of("run-1", "lesson-9"), params);
    }

    @Test
    void outlineResponseMarksTruncationOnlyWhenNodesAreMissing() {
        Map<String, Object> complete = TextbookQueryService.outlineResponse(List.of(outlineNode()), 1);
        assertEquals(1, complete.get("returned"));
        assertEquals(1L, complete.get("total"));
        assertEquals(false, complete.get("truncated"));

        Map<String, Object> cut = TextbookQueryService.outlineResponse(List.of(outlineNode()), 46);
        assertEquals(true, cut.get("truncated"));
    }

    @Test
    void outlineResponseOnEmptyResultIsEmptyRatherThanTruncated() {
        Map<String, Object> empty = TextbookQueryService.outlineResponse(List.of(), 0);

        assertEquals(0, empty.get("returned"));
        assertEquals(0L, empty.get("total"));
        assertEquals(false, empty.get("truncated"));
    }

    @Test
    void outlineNodeCarriesOnlyFieldsTheModelCanUse() {
        Map<String, Object> node = TextbookQueryService.outlineNode(
                "sec-1", "第一章 安检基础知识", 2, "民航安全检查实务 / 第一章 安检基础知识", "lesson-1");

        assertEquals(Set.of("sectionId", "title", "level", "titlePath", "lessonId"), node.keySet());
    }

    @Test
    void sequentialPageKeepsEveryChildInOrderWithoutEightHitLimit() {
        List<Map<String, Object>> bodies = new ArrayList<>();
        for (int i = 0; i < 12; i++) bodies.add(body("sec-" + i, "标题" + i, "正文" + i));

        Map<String, Object> page = TextbookQueryService.sectionPage(bodies, 0, 12000);

        assertEquals("sequential", page.get("mode"));
        assertEquals("full", page.get("coverage"));
        assertEquals(false, page.get("truncated"));
        assertFalse(page.containsKey("nextOffset"));
        String content = String.valueOf(page.get("content"));
        assertTrue(content.contains("正文11"), "第九段之后也要读取，不能沿用 MAX_HITS=8");
        assertTrue(content.indexOf("正文0") < content.indexOf("正文11"));
        assertEquals(content.length(), page.get("totalChars"));
    }

    @Test
    void continuationReassemblesTheWholeChapterIncludingASingleLongLeaf() {
        List<Map<String, Object>> bodies = List.of(body("one", "父 / 子", "甲😀乙".repeat(100)
                + " {data-hash=\"private-hash\"}正文尾部"), body("two", "父 / 尾", "末节正文"));
        String expected = "## 父 / 子\n" + "甲😀乙".repeat(100) + "正文尾部\n\n## 父 / 尾\n末节正文\n\n";
        StringBuilder actual = new StringBuilder();
        int offset = 0;
        boolean first = true;
        while (true) {
            Map<String, Object> page = TextbookQueryService.sectionPage(bodies, offset, 37);
            String text = (String) page.get("content");
            assertFalse(text.isEmpty());
            assertFalse(Character.isLowSurrogate(text.charAt(0)));
            assertFalse(Character.isHighSurrogate(text.charAt(text.length() - 1)));
            assertEquals("partial", page.get("coverage"), "最后一页也不能单独声称是全文");
            actual.append(text);
            if (!(boolean) page.get("truncated")) break;
            int next = (int) page.get("nextOffset");
            assertTrue(next > offset, "必须能前进，不能陷入空页循环");
            offset = next;
            first = false;
        }
        assertFalse(first, "必须实际覆盖多页场景");
        assertEquals(expected, actual.toString(), "续读不能漏字、重复文字或丢掉末节");
    }

    @Test
    void pageSourcesDescribeOnlyTheReturnedRangeAndInvalidOffsetsFail() {
        List<Map<String, Object>> bodies = List.of(body("one", "甲", "父正文"), body("two", "乙", "子正文"));
        int secondStart = "## 甲\n父正文\n\n".length();
        Map<String, Object> page = TextbookQueryService.sectionPage(bodies, secondStart, 12000);
        assertEquals(List.of(Map.of("sectionId", "two", "titlePath", "乙", "lessonId", "lesson-1")), page.get("sources"));
        assertThrows(IllegalArgumentException.class, () -> TextbookQueryService.sectionPage(bodies, -1, 10));
        assertThrows(IllegalArgumentException.class, () -> TextbookQueryService.sectionPage(bodies, 99999, 10));
    }

    @Test
    void pageNumberOnlyChunksAreNotWorthShowingTheModel() {
        Map<String, Object> pageNumberOnly = new HashMap<>();
        pageNumberOnly.put("titlePath", "认识心理健康");
        pageNumberOnly.put("content", "\n1 \n");

        Map<String, Object> realContent = new HashMap<>();
        realContent.put("titlePath", "认识心理健康 / 三、心理健康");
        realContent.put("content", "心理健康是指各类心理活动正常、人际关系协调。");

        assertFalse(TextbookImportService.usableHit(pageNumberOnly), "只有页码的分片会挤掉真正的正文");
        assertTrue(TextbookImportService.usableHit(realContent), "正常正文必须保留");
    }

    @Test
    void chunksWhoseContentIsOnlyAnAnchorAreFilteredOut() {
        Map<String, Object> anchorOnly = new HashMap<>();
        anchorOnly.put("content", "{data-hash=\"fm-doc-id-311ee71116e42c6f\"}");

        assertFalse(TextbookImportService.usableHit(anchorOnly), "去掉锚点后没有正文，不能交给模型");
        assertFalse(TextbookImportService.usableHit(new HashMap<>()), "缺正文时按不可用处理");
    }

    private static Map<String, Object> body(String id, String title, String content) {
        return Map.of("sectionId", id, "titlePath", title, "lessonId", "lesson-1", "content", content);
    }

    private static Map<String, Object> outlineNode() {
        return TextbookQueryService.outlineNode("sec-1", "第一章", 2, "第一章", "lesson-1");
    }
}
