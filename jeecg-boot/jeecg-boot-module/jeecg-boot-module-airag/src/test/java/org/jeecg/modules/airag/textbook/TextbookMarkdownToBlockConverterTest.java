package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TextbookMarkdownToBlockConverterTest {
    private static final String BOOK = "1234567890123456789";
    private static final String UNIT = "2234567890123456789";
    private static final String LESSON = "3234567890123456789";
    private static final String FILENAME = BOOK + "_" + UNIT + "_" + LESSON + ".md";
    private static final String FRONTMATTER = "---\ntextbookId: \"" + BOOK + "\"\nunitId: '" + UNIT
            + "'\nlessonId: " + LESSON + "\n---\n";
    private final TextbookMarkdownToBlockConverter converter = new TextbookMarkdownToBlockConverter();

    @Test
    void validatesConstrainedFrontmatterAndFilenameWithoutNumericPrecisionLoss() throws Exception {
        JSONObject lesson = JSON.parseObject(converter.convert(FILENAME, FRONTMATTER + "正文"));
        assertEquals("1", lesson.get("schemaVersion"));
        assertEquals(Map.of("textbookId", BOOK, "unitId", UNIT, "lessonId", LESSON), lesson.getJSONObject("meta"));
        for (String invalid : List.of("正文", FRONTMATTER.substring(0, FRONTMATTER.length() - 4) + "正文",
                FRONTMATTER.replace("unitId: '" + UNIT + "'\n", ""),
                FRONTMATTER.replace("lessonId:", "otherId:"),
                FRONTMATTER.replace(LESSON, "323456789012345678"),
                FRONTMATTER.replace(LESSON, "3.234567890123456789E18"),
                FRONTMATTER.replace("---\ntextbookId:", "---\nunitId: " + UNIT + "\ntextbookId:"),
                FRONTMATTER.replace(UNIT, BOOK),
                "---\ntextbookId: " + BOOK + "\nunitId: " + UNIT + "\nlessonId: " + LESSON)) {
            assertThrows(IOException.class, () -> converter.convert(FILENAME, invalid), invalid);
        }
        for (String filename : List.of("lesson.md", FILENAME.replace(".md", ".txt"),
                FILENAME.replace(LESSON, BOOK))) {
            assertThrows(IOException.class, () -> converter.convert(filename, FRONTMATTER + "正文"));
        }
        assertThrows(IOException.class, () -> converter.convert(null, FRONTMATTER));
        assertThrows(IOException.class, () -> converter.convert(FILENAME, null));
    }

    @Test
    void mapsHeadingLevelsSetextAndExtensionLinesInTheirOriginalOrder() throws Exception {
        JSONArray blocks = blocks("# 一级 {data-hash=one}\n\n## 二级\n\n### 三级\n\n#### 四级\n\n"
                + "##### 五级\n\n###### 六级\n\nSetext {data-hash='setext'}\n---\n\n"
                + "正文开头\n扩展阅读 ### 拓展 {data-hash=extra} ###\n正文结尾");
        assertEquals(List.of("h1", "h2", "h3", "h4", "h5", "h6", "h2", "paragraph", "h3", "paragraph"),
                blocks.toJavaList(JSONObject.class).stream().map(block -> block.getString("type")).toList());
        assertEquals("一级", blocks.getJSONObject(0).getString("text"));
        assertEquals("one", blocks.getJSONObject(0).getString("ref"));
        assertEquals("Setext", blocks.getJSONObject(6).getString("text"));
        assertEquals("拓展", blocks.getJSONObject(8).getString("text"));
        assertEquals("extra", blocks.getJSONObject(8).getString("ref"));
        assertEquals("正文结尾", blocks.getJSONObject(9).getString("text"));
    }

    @Test
    void preservesFullInlineMarkdownListsQuotesCodeTablesAndHtml() throws Exception {
        String inline = "完整 **加粗**、*斜体*、`代码`、[链接](https://example.com)、![图片](pic.png)😀";
        JSONArray blocks = blocks(inline + " {data-hash=body}\n第二行\n\n"
                + "- 无序项 {data-hash=list}\n  - 嵌套项\n\n1. 有序项\n\n"
                + "> 引用 {data-hash=quote}\n> 下一行\n\n"
                + "```md\n# 代码中的标题\n扩展阅读 ### 代码中的扩展\n\n代码尾行 {data-hash=code}\n```\n\n"
                + "    缩进代码\n\n"
                + "表前文字\n| 列一 | 列二 |\n| :--- | ---: |\n| 值一 | 值二 |\n表后文字\n\n"
                + "<div>完整 HTML {data-hash=html}</div>\n\n---\n\n[ref]: https://example.org \"链接定义\"");
        assertEquals(inline + "\n第二行", blocks.getJSONObject(0).getString("text"));
        assertEquals("body", blocks.getJSONObject(0).getString("ref"));
        List<JSONObject> values = blocks.toJavaList(JSONObject.class);
        assertEquals(List.of("无序项", "嵌套项", "有序项"), values.stream()
                .filter(block -> "list_item".equals(block.getString("type"))).map(block -> block.getString("text")).toList());
        assertEquals("> 引用\n> 下一行", first(values, "quote").getString("text"));
        assertEquals("```md\n# 代码中的标题\n扩展阅读 ### 代码中的扩展\n\n代码尾行\n```", first(values, "code").getString("text"));
        assertTrue(values.stream().anyMatch(block -> "code".equals(block.getString("type"))
                && block.getString("text").contains("缩进代码")));
        assertEquals("| 列一 | 列二 |\n| :--- | ---: |\n| 值一 | 值二 |", first(values, "table").getString("text"));
        assertTrue(values.stream().anyMatch(block -> "表前文字".equals(block.getString("text"))));
        assertTrue(values.stream().anyMatch(block -> "表后文字".equals(block.getString("text"))));
        assertEquals("<div>完整 HTML</div>", first(values, "callout").getString("text"));
        assertTrue(values.stream().anyMatch(block -> "---".equals(block.getString("text"))));
        assertTrue(values.stream().anyMatch(block -> "[ref]: https://example.org \"链接定义\"".equals(block.getString("text"))));
        assertTrue(values.stream().noneMatch(block -> block.getString("type").startsWith("h")));
        assertTrue(values.stream().noneMatch(block -> block.getString("text").contains("data-hash")));
    }

    @Test
    void splitsDifferentHashesByLineIncludingUnanchoredLines() throws Exception {
        JSONArray blocks = blocks("第一行 {data-hash=first}\n无锚点中间行\n第二行 {data-hash='second'}\n末行");
        assertEquals(List.of("第一行", "无锚点中间行", "第二行", "末行"), blocks.toJavaList(JSONObject.class)
                .stream().map(block -> block.getString("text")).toList());
        assertEquals("first", blocks.getJSONObject(0).getString("ref"));
        assertFalse(blocks.getJSONObject(1).containsKey("ref"));
        assertEquals("second", blocks.getJSONObject(2).getString("ref"));
        assertFalse(blocks.getJSONObject(3).containsKey("ref"));
    }

    @Test
    void preservesEveryInlineHashAndAllTextWhenSeveralAppearOnOneLine() throws Exception {
        JSONArray blocks = blocks("首段 {data-hash=first}中段 {data-hash=second}尾段");
        assertEquals(2, blocks.size());
        assertEquals("首段", blocks.getJSONObject(0).getString("text"));
        assertEquals("first", blocks.getJSONObject(0).getString("ref"));
        assertEquals("中段尾段", blocks.getJSONObject(1).getString("text"));
        assertEquals("second", blocks.getJSONObject(1).getString("ref"));
    }

    @Test
    void repeatedHashesNeverCollideWithBlockIdsAndUnanchoredBlocksRemainValid() throws Exception {
        String markdown = FRONTMATTER + "# 第一节 {data-hash=same}\n正文 {data-hash=same}\n\n"
                + "# 第二节 {data-hash=same}\n无锚点正文\n\n{data-hash=empty}";
        String result = converter.convert(FILENAME, markdown);
        assertEquals(result, converter.convert(FILENAME, markdown));
        JSONArray blocks = JSON.parseObject(result).getJSONArray("blocks");
        Set<String> ids = new HashSet<>();
        for (int ordinal = 0; ordinal < blocks.size(); ordinal++) {
            JSONObject block = blocks.getJSONObject(ordinal);
            assertTrue(ids.add(block.getString("id")));
            assertNotEquals("same", block.getString("id"));
            assertEquals(ordinal, block.getIntValue("ordinal"));
        }
        assertFalse(blocks.getJSONObject(3).containsKey("ref"));
        assertEquals("", blocks.getJSONObject(4).getString("text"));
        assertEquals("empty", blocks.getJSONObject(4).getString("ref"));
        assertEquals(result, TextbookParser.validateBlockSource(new TextbookSourceInput(FILENAME, result)).blocksJson());
    }

    @Test
    void conversionFeedsBlockParserDirectlyAndMatchesGraphByHeadingRef() throws Exception {
        String result = converter.convert(FILENAME, FRONTMATTER + "## 标题 {data-hash=heading}\n完整正文😀");
        String graph = JSON.toJSONString(Map.of("entities", List.of(Map.of("id", "entity", "attributes",
                List.of(Map.of("label", "data-hash", "text", "heading")), "location_codes",
                List.of(Map.of("textbook_id", BOOK, "unit_id", UNIT, "lesson_id", LESSON)))), "relations", List.of()));
        TextbookParser.Bundle bundle = new TextbookParser().parseBlocks(List.of(new TextbookSourceInput(FILENAME, result)), graph);
        assertEquals("heading", bundle.sections().get(0).ref());
        assertEquals("标题\n\n完整正文😀", bundle.sections().get(0).content());
        assertEquals("matched", bundle.graphLinks().get(0).status());
        assertEquals(bundle.sections().get(0).id(), bundle.graphLinks().get(0).sectionId());
        assertFalse(bundle.chunks().isEmpty());
        assertTrue(bundle.chunks().stream().allMatch(chunk -> !chunk.sourceRefs().isEmpty()));
    }

    @Test
    void normalizesCrLfAndAcceptsEmptyBodyWithoutInventingBlocks() throws Exception {
        assertEquals(0, blocks("").size());
        JSONObject lesson = JSON.parseObject(converter.convert(FILENAME.toUpperCase(),
                (FRONTMATTER + "## 标题\n正文\n第二行").replace("\n", "\r\n")));
        assertEquals("正文\n第二行", lesson.getJSONArray("blocks").getJSONObject(1).getString("text"));
    }

    @Test
    void preservesHashPrefixesAndTrailingHashesThatArePartOfTheHeadingTitle() throws Exception {
        String converted = converter.convert(FILENAME, FRONTMATTER + "## ### 字面井号 {data-hash=prefix}\n正文\n\n"
                + "Setext 尾部 ###\n---\n正文\n\n####### 七个井号\n---\n正文");
        TextbookParser.Bundle bundle = new TextbookParser().parseBlocks(List.of(new TextbookSourceInput(FILENAME, converted)),
                "{\"entities\":[],\"relations\":[]}");
        assertEquals(List.of("### 字面井号", "Setext 尾部 ###", "####### 七个井号"),
                bundle.sections().stream().map(TextbookParser.Section::title).toList());
        assertEquals("prefix", bundle.sections().get(0).ref());
    }

    @Test
    void recognizesTablesWithoutOuterPipesAndRetainsUnanchoredCodeBlankLines() throws Exception {
        JSONArray blocks = blocks("列一 | 列二\n--- | :---:\n值一 | 值二\n\n"
                + "~~~text\n首行\n\n\n尾行\n~~~");
        assertEquals("table", blocks.getJSONObject(0).getString("type"));
        assertEquals("列一 | 列二\n--- | :---:\n值一 | 值二", blocks.getJSONObject(0).getString("text"));
        assertEquals("~~~text\n首行\n\n\n尾行\n~~~", blocks.getJSONObject(1).getString("text"));
        assertFalse(blocks.getJSONObject(1).containsKey("ref"));
    }

    @Test
    void retainsEmptyHeadingsAndAnchoredEmptyHeadingText() throws Exception {
        JSONArray blocks = blocks("#\n\n## {data-hash=empty-heading}\n\n正文");
        assertEquals(3, blocks.size());
        assertEquals("h1", blocks.getJSONObject(0).getString("type"));
        assertEquals("", blocks.getJSONObject(0).getString("text"));
        assertEquals("h2", blocks.getJSONObject(1).getString("type"));
        assertEquals("", blocks.getJSONObject(1).getString("text"));
        assertEquals("empty-heading", blocks.getJSONObject(1).getString("ref"));
    }

    private JSONArray blocks(String body) throws IOException {
        return JSON.parseObject(converter.convert(FILENAME, FRONTMATTER + body)).getJSONArray("blocks");
    }

    private static JSONObject first(List<JSONObject> values, String type) {
        return values.stream().filter(block -> type.equals(block.getString("type"))).findFirst().orElseThrow();
    }
}
