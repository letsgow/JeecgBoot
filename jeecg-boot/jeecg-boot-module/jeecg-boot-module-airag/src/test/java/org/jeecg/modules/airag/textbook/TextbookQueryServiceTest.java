package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 目录工具返回结构的纯函数测试：不连数据库，覆盖范围、截断与字段集合。
 *
 * <p>目录查询本身走 JDBC，这里覆盖的是能独立验证的两件事：
 * 范围不再退化成「按文档顺序取前 N 条」，以及内部字段不会重新混进返回体。</p>
 */
class TextbookQueryServiceTest {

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
