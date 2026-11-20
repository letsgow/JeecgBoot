package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TextbookBlockParserTest {
    private static final String BOOK = "8407877133787013120";
    private static final String UNIT = "7989331510455501413";
    private static final String LESSON = "7989338958046233670";
    private static final String OTHER_BOOK = "9407877133787013120";
    private static final String GRAPH = "{\"entities\":[],\"relations\":[]}";

    @TempDir
    Path temp;

    @Test
    void storesCanonicalSnapshotAndBuildsDirectSectionTree() throws Exception {
        var input = source(block("intro", "paragraph", "前置😀\r\n正文", null),
                block("parent", "h3", "父标题", "shared"),
                block("body", "list_item", "父级正文", "shared"),
                block("child", "h5", "子标题", null),
                block("tail", "quote", "末尾", null));
        var bundle = parse(input);
        var lesson = bundle.lessons().get(0);
        assertNull(lesson.markdown());
        assertEquals(5, JSON.parseObject(lesson.blocksJson()).getJSONArray("blocks").size());
        assertEquals(2, JSON.parseObject(lesson.blocksJson()).getJSONArray("blocks").getJSONObject(2).getIntValue("ordinal"));
        assertEquals(3, bundle.sections().size());
        assertNull(bundle.sections().get(0).headingBlockId());
        assertEquals("前置😀\r\n正文", bundle.sections().get(0).content());
        var parent = bundle.sections().get(1);
        var child = bundle.sections().get(2);
        assertEquals("父标题\n\n父级正文", parent.content());
        assertEquals("parent", parent.headingBlockId());
        assertEquals("shared", parent.ref());
        assertNull(parent.startOffset());
        assertNull(parent.endOffset());
        assertEquals(parent.id(), child.parentId());
        assertEquals("父标题 / 子标题", child.titlePath());
        var parentChunk = bundle.chunks().stream().filter(chunk -> chunk.sectionId().equals(parent.id())).findFirst().orElseThrow();
        assertEquals(List.of("parent", "body"), parentChunk.sourceRefs().stream().map(TextbookParser.SourceRef::blockId).toList());
        checkSources(bundle);
    }

    @Test
    void acceptsEveryExplicitTextTypeAndRejectsUnknownTypes() throws Exception {
        var blocks = new ArrayList<JSONObject>();
        for (String type : List.of("h1", "h2", "h3", "h4", "h5", "h6", "paragraph", "list_item", "quote", "code", "table", "callout")) {
            blocks.add(block(type, type, "正文", null));
        }
        assertFalse(parse(source(blocks.toArray(JSONObject[]::new))).chunks().isEmpty());
        for (Object type : new Object[]{"", "image_magic", null, 1}) {
            var block = block("b", "paragraph", "正文", null);
            block.put("type", type);
            assertThrows(IOException.class, () -> parse(source(block)));
        }
    }

    @Test
    void validatesSchemaMetaIdsBlockIdentityOrdinalAndTextStrictly() throws Exception {
        var valid = JSON.parseObject(source(block("b", "paragraph", "正文", null)).content());
        for (Object version : new Object[]{"2", 1, null}) {
            var changed = JSON.parseObject(valid.toJSONString());
            changed.put("schemaVersion", version);
            assertThrows(IOException.class, () -> parse(new TextbookSourceInput("lesson.json", changed.toJSONString())));
        }
        for (Object id : new Object[]{8407877133787013120L, "840787713378701312", "8.407877E18", null}) {
            var changed = JSON.parseObject(valid.toJSONString());
            changed.getJSONObject("meta").put("textbookId", id);
            assertThrows(IOException.class, () -> parse(new TextbookSourceInput("lesson.json", changed.toJSONString())));
        }
        for (Object ordinal : new Object[]{1, -1, 0.0, "0", null}) {
            var changed = JSON.parseObject(valid.toJSONString());
            changed.getJSONArray("blocks").getJSONObject(0).put("ordinal", ordinal);
            assertThrows(IOException.class, () -> parse(new TextbookSourceInput("lesson.json",
                    JSON.toJSONString(changed, com.alibaba.fastjson2.JSONWriter.Feature.WriteNulls))));
        }
        assertThrows(IOException.class, () -> parse(source(block("same", "paragraph", "一", null), block("same", "paragraph", "二", null))));
        assertThrows(IOException.class, () -> parse(source(block(" ", "paragraph", "正文", null))));
        assertThrows(IOException.class, () -> parse(source(block("a".repeat(129), "paragraph", "正文", null))));
        var badText = block("b", "paragraph", "正文", null);
        badText.put("text", 7);
        assertThrows(IOException.class, () -> parse(source(badText)));
        var badRef = block("b", "paragraph", "正文", null);
        badRef.put("ref", 7);
        assertThrows(IOException.class, () -> parse(source(badRef)));
        assertThrows(IOException.class, () -> parse(new TextbookSourceInput("lesson.md", valid.toJSONString())));
        assertThrows(IOException.class, () -> parse(source(block("b", "paragraph", "正文 {data-hash=\"ref\"}", null))));
    }

    @Test
    void stripsOnlyMatchingHeadingPrefixAndMapsSourcesToOriginalText() throws Exception {
        var bundle = parse(source(block("heading", "h3", "### 标题😀", "ref"), block("body", "paragraph", " 原样 \r\n", null)));
        assertEquals("标题😀\n\n 原样 \r\n", bundle.sections().get(0).content());
        assertEquals("### 标题😀", JSON.parseObject(bundle.lessons().get(0).blocksJson()).getJSONArray("blocks").getJSONObject(0).getString("text"));
        assertEquals(new TextbookParser.SourceRef("heading", 4, 8), bundle.chunks().get(0).sourceRefs().get(0));
        assertThrows(IOException.class, () -> parse(source(block("heading", "h3", "## 冲突", null))));
        assertThrows(IOException.class, () -> parse(source(block("heading", "h3", "#### 冲突", null))));
        checkSources(bundle);
    }

    @Test
    void longBlocksSplitWithOverlapAndExactUtf16Sources() throws Exception {
        String text = "甲".repeat(999) + "😀" + "乙".repeat(1600);
        var bundle = parse(source(block("body", "paragraph", text, "external")));
        assertEquals(3, bundle.chunks().size());
        int covered = 0;
        for (var chunk : bundle.chunks()) {
            assertTrue(chunk.content().length() <= 1000);
            assertFalse(Character.isLowSurrogate(chunk.content().charAt(0)));
            assertFalse(Character.isHighSurrogate(chunk.content().charAt(chunk.content().length() - 1)));
            assertTrue(chunk.startOffset() <= covered);
            assertTrue(chunk.endOffset() > covered);
            assertEquals(new TextbookParser.SourceRef("body", chunk.startOffset(), chunk.endOffset()), chunk.sourceRefs().get(0));
            if (chunk.ordinal() > 0) assertTrue(covered - chunk.startOffset() >= 100);
            covered = chunk.endOffset();
        }
        assertEquals(text.length(), covered);
        checkSources(bundle);
    }

    @Test
    void splitsAcrossBlocksAndDoesNotAttributeSeparators() throws Exception {
        var bundle = parse(source(block("first", "paragraph", "甲".repeat(700), null),
                block("empty", "paragraph", "", null),
                block("second", "paragraph", "乙".repeat(700), "same"),
                block("third", "paragraph", "丙".repeat(700), "same")));
        assertTrue(bundle.chunks().stream().anyMatch(chunk -> chunk.sourceRefs().size() > 1));
        assertTrue(bundle.chunks().stream().flatMap(chunk -> chunk.sourceRefs().stream()).noneMatch(ref -> ref.blockId().equals("empty")));
        checkSources(bundle);
    }

    @Test
    void emptyTextsStayInSnapshotWithoutProducingSeparatorOnlyChunks() throws Exception {
        var blocks = new ArrayList<JSONObject>();
        for (int ordinal = 0; ordinal < 1200; ordinal++) blocks.add(block("empty-" + ordinal, "paragraph", "", null));
        blocks.add(block("whitespace", "paragraph", " \r\n\t", null));
        blocks.add(block("body", "paragraph", "正文", null));
        var bundle = parse(source(blocks.toArray(JSONObject[]::new)));
        assertEquals(1202, JSON.parseObject(bundle.lessons().get(0).blocksJson()).getJSONArray("blocks").size());
        assertEquals(" \r\n\t\n\n正文", bundle.sections().get(0).content());
        assertEquals(1, bundle.chunks().size());
        assertEquals(List.of(new TextbookParser.SourceRef("whitespace", 0, 4),
                new TextbookParser.SourceRef("body", 0, 2)), bundle.chunks().get(0).sourceRefs());
        checkSources(bundle);
        var onlyEmpty = parse(source(block("empty", "paragraph", "", null)));
        assertEquals("", onlyEmpty.sections().get(0).content());
        assertTrue(onlyEmpty.chunks().isEmpty());
        var onlyWhitespace = parse(source(block("whitespace", "paragraph", " \r\n\t", null)));
        assertEquals(" \r\n\t", onlyWhitespace.sections().get(0).content());
        assertTrue(onlyWhitespace.chunks().isEmpty());
    }

    @Test
    void fingerprintIgnoresFormattingAndFilenamesButTracksBlockMeaningAndOrder() throws Exception {
        var input = source(block("first", "paragraph", "一", "r"), block("second", "paragraph", "二", null));
        var initial = parse(input);
        var reorderedKeys = JSON.parseObject(input.content());
        var formatted = new TextbookSourceInput("renamed.json", JSON.toJSONString(reorderedKeys, com.alibaba.fastjson2.JSONWriter.Feature.PrettyFormat));
        assertEquals(initial.fingerprint(), parse(formatted).fingerprint());
        assertEquals(initial.fingerprint(), new TextbookParser(true).parseBlocks(List.of(input), "{\"relations\":[],\"entities\":[]}").fingerprint());
        for (String key : List.of("id", "type", "text", "ref")) {
            var changed = JSON.parseObject(input.content());
            changed.getJSONArray("blocks").getJSONObject(0).put(key, key.equals("type") ? "quote" : "changed");
            assertNotEquals(initial.fingerprint(), parse(new TextbookSourceInput("lesson.json", changed.toJSONString())).fingerprint());
        }
        var reordered = source(block("second", "paragraph", "二", null), block("first", "paragraph", "一", "r"));
        assertNotEquals(initial.fingerprint(), parse(reordered).fingerprint());
    }

    @Test
    void duplicateBusinessLessonsRejectedAndInputOrderIsCanonical() throws Exception {
        var input = source(block("b", "paragraph", "正文", null));
        var otherRoot = JSON.parseObject(input.content());
        otherRoot.getJSONObject("meta").put("lessonId", "7989338958046233671");
        var other = new TextbookSourceInput("other.json", otherRoot.toJSONString());
        assertThrows(IOException.class, () -> new TextbookParser().parseBlocks(List.of(input, new TextbookSourceInput("renamed.json", input.content())), GRAPH));
        var first = new TextbookParser().parseBlocks(List.of(input, other), GRAPH);
        var reversed = new TextbookParser().parseBlocks(List.of(other, input), GRAPH);
        assertEquals(first.fingerprint(), reversed.fingerprint());
        otherRoot.getJSONObject("meta").put("textbookId", OTHER_BOOK);
        assertThrows(IOException.class, () -> new TextbookParser().parseBlocks(List.of(input, new TextbookSourceInput("other.json", otherRoot.toJSONString())), GRAPH));
    }

    @Test
    void graphAcceptsCurrentAndLegacyRefLabelsAndDeduplicatesTheSameAnchor() throws Exception {
        var input = source(block("heading", "h2", "标题", "heading-ref"),
                block("body", "paragraph", "正文", "body-ref"));
        for (String label : List.of("ref", "data-hash")) {
            for (String ref : List.of("heading-ref", "body-ref")) {
                String graph = graphWithLocations(BOOK, ref).replace("\"data-hash\"", "\"" + label + "\"");
                var bundle = new TextbookParser().parseBlocks(List.of(input), graph);
                assertEquals(1, bundle.graphLinks().size());
                var link = bundle.graphLinks().get(0);
                assertEquals("matched", link.status());
                assertEquals(bundle.sections().get(0).id(), link.sectionId());
                var serializedLink = JSON.parseObject(JSON.toJSONString(link));
                assertEquals(ref, serializedLink.getString("ref"));
                assertFalse(serializedLink.containsKey("dataHash"));
                var serializedSection = JSON.parseObject(JSON.toJSONString(bundle.sections().get(0)));
                assertEquals("heading-ref", serializedSection.getString("ref"));
                assertFalse(serializedSection.containsKey("dataHash"));
            }
        }
        var graph = JSON.parseObject(graphWithLocations(BOOK, "heading-ref"));
        graph.getJSONArray("entities").getJSONObject(0).getJSONArray("attributes")
                .add(Map.of("label", "ref", "text", "heading-ref"));
        assertEquals(1, new TextbookParser().parseBlocks(List.of(input), graph.toJSONString()).graphLinks().size());
    }

    @Test
    void headingOnlySectionsKeepTheirTreeAndGraphAnchorsWithoutChunks() throws Exception {
        var input = source(block("parent", "h2", "知识准备", "parent-ref"),
                block("child", "h3", "任务一", "child-ref"),
                block("body", "paragraph", "任务正文", null),
                block("sibling", "h2", "小结", "sibling-ref"));
        var bundle = new TextbookParser().parseBlocks(List.of(input), graphWithLocations(BOOK, "parent-ref"));
        assertEquals(3, bundle.sections().size());
        var parent = bundle.sections().get(0);
        var child = bundle.sections().get(1);
        assertEquals("知识准备", parent.content());
        assertEquals("parent", parent.headingBlockId());
        assertEquals(parent.id(), child.parentId());
        assertEquals("知识准备 / 任务一", child.titlePath());
        assertNull(bundle.sections().get(2).parentId());
        assertEquals("matched", bundle.graphLinks().get(0).status());
        assertEquals(parent.id(), bundle.graphLinks().get(0).sectionId());
        assertEquals(1, bundle.chunks().size());
        assertEquals(child.id(), bundle.chunks().get(0).sectionId());
        assertEquals(List.of("child", "body"), bundle.chunks().get(0).sourceRefs().stream()
                .map(TextbookParser.SourceRef::blockId).toList());
        assertTrue(parse(source(block("only", "h2", "只有标题", "only-ref"))).chunks().isEmpty());
        checkSources(bundle);
    }

    @Test
    void graphMatchesHeadingRefAndKeepsRepeatedRefsAmbiguous() throws Exception {
        String graph = graphWithLocations(BOOK, "r");
        var matched = new TextbookParser().parseBlocks(List.of(source(block("heading", "h3", "标题", "r"), block("body", "paragraph", "正文", null))), graph);
        assertEquals("matched", matched.graphLinks().get(0).status());
        assertEquals(matched.sections().get(0).id(), matched.graphLinks().get(0).sectionId());
        var ambiguous = new TextbookParser().parseBlocks(List.of(source(block("first", "h3", "一", "r"), block("second", "h3", "二", "r"))), graph);
        assertEquals("ambiguous", ambiguous.graphLinks().get(0).status());
        assertNull(ambiguous.graphLinks().get(0).sectionId());
        assertThrows(IOException.class, () -> new TextbookParser().parseBlocks(List.of(source(block("b", "paragraph", "正文", null))), graphWithLocations(OTHER_BOOK, "r")));
    }

    @Test
    void graphMatchesRepeatedBodyRefsOnceWithinTheOwningSection() throws Exception {
        var bundle = new TextbookParser().parseBlocks(List.of(source(
                block("heading", "h3", "标题", "heading-ref"),
                block("first", "paragraph", "正文一", "body-ref"),
                block("second", "quote", "正文二", "body-ref"))), graphWithLocations(BOOK, "body-ref"));
        assertEquals("heading-ref", bundle.sections().get(0).ref());
        assertEquals(1, bundle.graphLinks().size());
        assertEquals("matched", bundle.graphLinks().get(0).status());
        assertEquals(bundle.sections().get(0).id(), bundle.graphLinks().get(0).sectionId());
        assertTrue(bundle.warnings().stream().noneMatch(warning -> warning.contains("Repeated hashes")));
    }

    @Test
    void headingRefWinsOverBodyRefsEvenWhenTheHeadingAppearsLater() throws Exception {
        var bundle = new TextbookParser().parseBlocks(List.of(source(
                block("first", "h3", "第一节", null),
                block("body", "paragraph", "正文", "shared"),
                block("second", "h3", "第二节", "shared"),
                block("tail", "paragraph", "尾文", "shared"))), graphWithLocations(BOOK, "shared"));
        assertEquals("matched", bundle.graphLinks().get(0).status());
        assertEquals(bundle.sections().get(1).id(), bundle.graphLinks().get(0).sectionId());
    }

    @Test
    void bodyRefAcrossSectionsIsAmbiguousButEmptyBodyStillProvidesAnAnchor() throws Exception {
        var ambiguous = new TextbookParser().parseBlocks(List.of(source(
                block("first", "h3", "第一节", null),
                block("body", "paragraph", "正文", "shared"),
                block("second", "h3", "第二节", null),
                block("tail", "paragraph", "尾文", "shared"))), graphWithLocations(BOOK, "shared"));
        assertEquals("ambiguous", ambiguous.graphLinks().get(0).status());
        assertNull(ambiguous.graphLinks().get(0).sectionId());
        var empty = new TextbookParser().parseBlocks(List.of(source(
                block("heading", "h3", "标题", null),
                block("empty", "paragraph", "", "empty-ref"))), graphWithLocations(BOOK, "empty-ref"));
        assertEquals("matched", empty.graphLinks().get(0).status());
        assertEquals(empty.sections().get(0).id(), empty.graphLinks().get(0).sectionId());
    }

    @Test
    void graphTextbookCanBeInferredOrExplicitButNeverMixed() throws Exception {
        assertEquals(BOOK, TextbookParser.resolveGraphTextbookId(graphWithLocations(BOOK, "r"), null));
        String attributes = "{\"entities\":[{\"id\":\"e\",\"attributes\":[{\"label\":\"textbookId\",\"text\":\"" + BOOK + "\"}]}],\"relations\":[]}";
        assertEquals(BOOK, TextbookParser.resolveGraphTextbookId(attributes, null));
        assertEquals(BOOK, TextbookParser.resolveGraphTextbookId(GRAPH, BOOK));
        assertThrows(IOException.class, () -> TextbookParser.resolveGraphTextbookId(GRAPH, null));
        assertThrows(IOException.class, () -> TextbookParser.resolveGraphTextbookId(GRAPH, "bad"));
        assertThrows(IOException.class, () -> TextbookParser.resolveGraphTextbookId(graphWithLocations(OTHER_BOOK, "r"), BOOK));
        var mixed = JSON.parseObject(graphWithLocations(BOOK, "r"));
        mixed.getJSONArray("entities").getJSONObject(0).getJSONArray("location_codes").add(Map.of("textbook_id", OTHER_BOOK, "unit_id", UNIT, "lesson_id", LESSON));
        assertThrows(IOException.class, () -> TextbookParser.resolveGraphTextbookId(mixed.toJSONString(), null));
        assertThrows(IOException.class, () -> TextbookParser.resolveGraphTextbookId(mixed.toJSONString(), BOOK));
    }

    @Test
    void directoryRequiresJsonAndMandatoryGraph() throws Exception {
        Files.writeString(temp.resolve("lesson.json"), source(block("b", "paragraph", "正文", null)).content());
        Path graph = temp.resolve("graph.json");
        Files.writeString(graph, GRAPH);
        assertEquals(1, new TextbookParser().parseBlockDirectory(temp, graph).lessons().size());
        assertThrows(IOException.class, () -> new TextbookParser().parseBlockDirectory(temp, temp.resolve("missing.json")));
        assertThrows(IOException.class, () -> new TextbookParser().parseBlocks(List.of(), GRAPH));
        assertThrows(IOException.class, () -> new TextbookParser().parseBlocks(List.of(source(block("b", "paragraph", "正文", null))), null));
    }

    private static void checkSources(TextbookParser.Bundle bundle) {
        var blocks = JSON.parseObject(bundle.lessons().get(0).blocksJson()).getJSONArray("blocks");
        for (var chunk : bundle.chunks()) {
            var section = bundle.sections().stream().filter(value -> value.id().equals(chunk.sectionId())).findFirst().orElseThrow();
            assertEquals(section.content().substring(chunk.startOffset(), chunk.endOffset()), chunk.content());
            int position = 0;
            for (var ref : chunk.sourceRefs()) {
                var block = blocks.stream().map(value -> (JSONObject) value).filter(value -> value.getString("id").equals(ref.blockId())).findFirst().orElseThrow();
                String text = block.getString("text");
                assertTrue(ref.startOffset() >= 0 && ref.endOffset() > ref.startOffset() && ref.endOffset() <= text.length());
                String slice = text.substring(ref.startOffset(), ref.endOffset());
                int location = chunk.content().indexOf(slice, position);
                assertTrue(location >= position);
                assertTrue(chunk.content().substring(position, location).chars().allMatch(value -> value == '\n'));
                position = location + slice.length();
            }
            assertTrue(chunk.content().substring(position).chars().allMatch(value -> value == '\n'));
        }
    }

    private static TextbookParser.Bundle parse(TextbookSourceInput input) throws IOException {
        return new TextbookParser().parseBlocks(List.of(input), GRAPH);
    }

    private static TextbookSourceInput source(JSONObject... blocks) {
        var root = new JSONObject();
        root.put("schemaVersion", "1");
        root.put("meta", Map.of("textbookId", BOOK, "unitId", UNIT, "lessonId", LESSON));
        root.put("blocks", new JSONArray(List.of(blocks)));
        return new TextbookSourceInput("lesson.json", root.toJSONString());
    }

    private static JSONObject block(String id, String type, String text, String ref) {
        var block = new JSONObject();
        block.put("id", id);
        block.put("type", type);
        block.put("text", text);
        if (ref != null) block.put("ref", ref);
        return block;
    }

    private static String graphWithLocations(String book, String hash) {
        return JSON.toJSONString(Map.of("entities", List.of(Map.of("id", "e", "attributes", List.of(Map.of("label", "data-hash", "text", hash)),
                "location_codes", List.of(Map.of("textbook_id", book, "unit_id", UNIT, "lesson_id", LESSON)))), "relations", List.of()));
    }
}
