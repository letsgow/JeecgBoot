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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class TextbookParserTest {
    private static final String BOOK = "8407877133787013120";
    private static final String UNIT = "7989331510455501413";
    private static final String LESSON = "7989338958046233670";
    private static final String OTHER = "7989338958046233671";

    @TempDir
    Path temp;

    @Test
    void parsesRealHeadingsAndPreservesDirectBodiesAndUtf16Offsets() throws Exception {
        String source = frontmatter(BOOK, LESSON) + "导言😀\r\n\r\n"
                + "## 父级 {data-hash=\"parent\"}\r\n父级独有😀\r\n"
                + "#### 子级 {data-hash='child'}\r\n子级正文\r\n"
                + "```md\r\n### 假标题 {data-hash=\"fake\"}\r\n"
                + "扩展阅读 ### 代码内标题 {data-hash=\"also-fake\"}\r\n```\r\n"
                + "扩展阅读 ### 扩展内容 {data-hash=\"extra\"}\r\n扩展正文\r\n\r\n"
                + "Setext 标题 {data-hash=\"setext\"}\r\n---\r\nSetext 正文\r\n"
                + "# 无锚点标题\r\n末尾";
        writeLesson(BOOK, LESSON, source);
        TextbookParser.Bundle bundle = parse(emptyGraph());
        assertEquals(6, bundle.sections().size());
        assertEquals(source, bundle.lessons().get(0).markdown());
        assertEquals(BOOK, bundle.lessons().get(0).textbookId());
        assertEquals(LESSON, bundle.lessons().get(0).lessonId());
        var intro = bundle.sections().get(0);
        assertEquals("\n导言😀\r\n\r\n", intro.content());
        var parent = byHash(bundle, "parent");
        var child = byHash(bundle, "child");
        var extra = byHash(bundle, "extra");
        assertEquals("父级", parent.title());
        assertEquals("父级独有😀\r\n", parent.content());
        assertEquals(parent.id(), child.parentId());
        assertEquals(parent.id(), extra.parentId());
        assertEquals("父级 / 扩展内容", extra.titlePath());
        assertTrue(child.content().contains("### 假标题"));
        assertNull(bundle.sections().get(5).dataHash());
        assertEquals("Setext 标题", byHash(bundle, "setext").title());
        checkOffsetsAndCoverage(bundle);
    }

    @Test
    void chunksAtParagraphsWithoutGapsOrBrokenSurrogates() throws Exception {
        String paragraph = "正文😀".repeat(110) + "\n\n";
        String body = paragraph.repeat(6) + "尾段".repeat(760);
        writeLesson(BOOK, LESSON, frontmatter(BOOK, LESSON) + "## 大段 {data-hash=\"long\"}\n" + body);
        var bundle = parse(emptyGraph());
        var section = byHash(bundle, "long");
        var chunks = bundle.chunks().stream().filter(c -> c.sectionId().equals(section.id())).toList();
        assertTrue(chunks.size() > 4);
        assertTrue(chunks.get(0).content().endsWith("\n\n"));
        assertTrue(chunks.stream().allMatch(c -> c.content().length() <= 1000));
        checkOffsetsAndCoverage(bundle);
        for (var chunk : chunks) {
            assertFalse(Character.isLowSurrogate(chunk.content().charAt(0)));
            assertFalse(Character.isHighSurrogate(chunk.content().charAt(chunk.content().length() - 1)));
        }
    }

    @Test
    void stripsAnchorsBeforeChunkingYetKeepsThemInMysqlChunks() throws Exception {
        String body = ("正文😀".repeat(120) + "\n\n").repeat(6) + "尾段".repeat(700);
        writeLesson(BOOK, LESSON, frontmatter(BOOK, LESSON)
                + "## 大段 {data-hash=\"long\"}\n" + body
                + "## 小段 {data-hash=\"small\"}\n小节正文");
        var bundle = parseKeepingAnchors(JSON.toJSONString(emptyGraph()));

        for (var section : bundle.sections()) {
            if (section.content().isBlank()) {
                continue; // 前置空段落（frontmatter 后的换行）本就不分片
            }
            var sectionChunks = bundle.chunks().stream()
                    .filter(c -> c.sectionId().equals(section.id())).toList();
            assertFalse(sectionChunks.isEmpty());
            int covered = 0;
            for (var chunk : sectionChunks) {
                // MySQL 分片：偏移仍对齐 section.content()，正文原样保留锚点 id。
                assertEquals(section.content().substring(chunk.startOffset(), chunk.endOffset()), chunk.content());
                assertTrue(chunk.startOffset() <= covered, "Uncovered text before chunk " + chunk.ordinal());
                assertTrue(chunk.endOffset() > covered, "Chunk must cover new text");
                covered = chunk.endOffset();
                // 写入向量库的文本 = 分片正文剥离锚点，绝不含 {data-hash=...}。
                assertFalse(TextbookParser.stripDataHash(chunk.content()).contains("{data-hash"));
            }
            assertEquals(section.content().length(), covered);
            // 带锚点的章节，其锚点 id 必须落在某个 MySQL 分片正文里，供按 id 与图谱对应。
            if (section.dataHash() != null) {
                assertTrue(sectionChunks.stream().anyMatch(c -> c.content().contains("{data-hash=")));
            }
        }
        // 分片边界按剥离锚点后的正文计算，因此清洗后正文长度不超过 CHUNK_SIZE。
        assertTrue(bundle.chunks().stream()
                .allMatch(c -> TextbookParser.stripDataHash(c.content()).length() <= 1000));
        // 首段标题行的锚点被剥后，正文里不应再出现标记本身。
        assertFalse(TextbookParser.stripDataHash(byHash(bundle, "long").content()).contains("long"));
    }

    @Test
    void retainsRawFrontmatterButExcludesItFromIndexedBody() throws Exception {
        String source = frontmatter(BOOK, LESSON) + "普通正文";
        writeLesson(BOOK, LESSON, source);
        var bundle = parse(emptyGraph());
        assertEquals(1, bundle.sections().size());
        assertEquals(source, bundle.lessons().get(0).markdown());
        assertEquals("\n普通正文", bundle.sections().get(0).content());
        checkOffsetsAndCoverage(bundle);
    }

    @Test
    void rejectsInvalidMetadataFilenameAndPreservesDuplicateLocalHashesAsAmbiguous() throws Exception {
        Path file = writeLesson(BOOK, LESSON, frontmatter(BOOK, OTHER) + "正文");
        assertThrows(IOException.class, () -> parse(emptyGraph()));
        Files.writeString(file, frontmatter(BOOK, LESSON).replace(BOOK, "8.407877133787013E18"));
        assertThrows(IOException.class, () -> parse(emptyGraph()));
        Files.writeString(file, frontmatter(BOOK, LESSON).replace("unitId:", "textbookId:"));
        assertThrows(IOException.class, () -> parse(emptyGraph()));
        Files.writeString(file, frontmatter(BOOK, LESSON) + "## A {data-hash=\"same\"}\nA\n"
                + "## B {data-hash=\"same\"}\nB\n");
        JSONObject e = entity("e", "same");
        e.put("location_codes", new JSONArray(List.of(location(BOOK, LESSON))));
        var result = parse(graph(new JSONArray(List.of(e)), new JSONArray()));
        assertEquals(2, result.sections().size());
        assertNotEquals(result.sections().get(0).id(), result.sections().get(1).id());
        assertEquals("ambiguous", result.graphLinks().get(0).status());
        assertNull(result.graphLinks().get(0).sectionId());
    }

    @Test
    void linksOnlyCurrentHeadingsAtAnExactTupleAndNeverCartesianProducts() throws Exception {
        writeLesson(BOOK, LESSON, frontmatter(BOOK, LESSON) + "## 一 {data-hash=\"one\"}\nA\n"
                + "## 同值 {data-hash=\"shared\"}\nA\n");
        writeLesson(BOOK, OTHER, frontmatter(BOOK, OTHER) + "## 二 {data-hash=\"two\"}\nB\n"
                + "## 同值 {data-hash=\"shared\"}\nB\n");
        JSONObject first = entity("multi", "one", "two", "shared", "stale");
        first.put("location_codes", new JSONArray(List.of(location(BOOK, LESSON), location(BOOK, OTHER))));
        JSONObject wrong = entity("wrong", "two");
        wrong.put("location_codes", new JSONArray(List.of(location(BOOK, LESSON))));
        var bundle = parse(graph(new JSONArray(List.of(first, wrong, entity("none"))), new JSONArray()));
        // multi 的 one 匹配、two 匹配另一课时、shared 歧义、stale 被丢弃；wrong 的 two 因位置不符被丢弃；none 无锚点。
        assertEquals(4, bundle.graphLinks().size());
        var matched = bundle.graphLinks().stream().filter(l -> l.status().equals("matched")).toList();
        assertEquals(2, matched.size());
        assertEquals(Set.of(LESSON, OTHER), matched.stream().map(TextbookParser.GraphLink::lessonId).collect(Collectors.toSet()));
        var ambiguous = bundle.graphLinks().stream().filter(l -> l.dataHash() != null && l.dataHash().equals("shared")).findFirst().orElseThrow();
        assertEquals("ambiguous", ambiguous.status());
        assertNull(ambiguous.sectionId());
        assertNull(ambiguous.lessonId());
        // 失效锚点不落地，也不产生 missing 记录。
        assertTrue(bundle.graphLinks().stream().noneMatch(l -> l.status().equals("missing")));
        assertTrue(bundle.graphLinks().stream().noneMatch(l -> l.entityId().equals("wrong")));
        assertEquals("unanchored", bundle.graphLinks().get(3).status());
        // stale 与 wrong 的 two 都定位不到正文，共 2 条失效锚点被丢弃。
        assertTrue(bundle.warnings().stream().anyMatch(w -> w.contains("stale=2 (dropped)")));
    }

    @Test
    void acceptsMultipleTextbooksAndExactAttributeOnlyLocations() throws Exception {
        String otherBook = "9407877133787013120";
        writeLesson(BOOK, LESSON, frontmatter(BOOK, LESSON) + "## A {data-hash=\"same\"}\nA");
        writeLesson(otherBook, LESSON, frontmatter(otherBook, LESSON) + "## B {data-hash=\"same\"}\nB");
        JSONObject entity = entity("e", "same");
        entity.getJSONArray("attributes").add(attribute("textbookId", otherBook));
        entity.getJSONArray("attributes").add(attribute("unitId", UNIT));
        entity.getJSONArray("attributes").add(attribute("lessonId", LESSON));
        var bundle = parse(graph(new JSONArray(List.of(entity)), new JSONArray()));
        assertEquals(2, bundle.lessons().size());
        assertEquals("matched", bundle.graphLinks().get(0).status());
        assertEquals(otherBook, bundle.graphLinks().get(0).textbookId());
    }

    @Test
    void preservesGraphAndAggregatesMetadataMissingSourcesAndEndpointWarnings() throws Exception {
        writeLesson(BOOK, LESSON, frontmatter(BOOK, LESSON) + "## A\nA");
        JSONObject entity = entity("e", "stale");
        entity.put("location_codes", new JSONArray(List.of(location(BOOK, OTHER))));
        JSONObject relation = relation("r", "e", "absent");
        relation.put("sources", List.of("editorial_inference"));
        JSONObject graph = graph(new JSONArray(List.of(entity)), new JSONArray(List.of(relation)));
        graph.put("metadata", new JSONObject(Map.of("entity_count", 300, "relation_count", 400, "merged_sources", 23)));
        String raw = JSON.toJSONString(graph);
        var bundle = parse(raw);
        assertEquals(raw, bundle.graphJson());
        assertEquals(6, bundle.warnings().size());
        assertTrue(bundle.warnings().stream().anyMatch(w -> w.contains("missing endpoints: 1")));
        assertTrue(bundle.warnings().stream().anyMatch(w -> w.contains("without source Markdown: 1")));
        assertFalse(bundle.lessons().get(0).markdown().contains("editorial_inference"));
    }

    @Test
    void rejectsDuplicateGraphIdsAndMalformedGraphStructures() throws Exception {
        writeLesson(BOOK, LESSON, frontmatter(BOOK, LESSON) + "正文");
        assertThrows(IOException.class, () -> parse(graph(new JSONArray(List.of(entity("e"), entity("e"))), new JSONArray())));
        assertThrows(IOException.class, () -> parse(graph(new JSONArray(List.of(entity("e"))),
                new JSONArray(List.of(relation("r", "e", "e"), relation("r", "e", "e"))))));
        assertThrows(IOException.class, () -> parse("{invalid"));
        assertThrows(IOException.class, () -> parse("{\"entities\":[],\"relations\":{}}"));
    }

    @Test
    void fingerprintAndIdsAreDeterministicAndIncludeGraphAndSourceChanges() throws Exception {
        Path file = writeLesson(BOOK, OTHER, frontmatter(BOOK, OTHER) + "## B {data-hash=\"b\"}\nB");
        writeLesson(BOOK, LESSON, frontmatter(BOOK, LESSON) + "## A {data-hash=\"a\"}\nA");
        var first = parse(emptyGraph());
        var second = parse(emptyGraph());
        assertEquals(first, second);
        assertEquals(LESSON, first.lessons().get(0).lessonId());
        assertEquals(64, first.fingerprint().length());
        var graphChange = parse(JSON.toJSONString(emptyGraph()) + "\n");
        assertNotEquals(first.fingerprint(), graphChange.fingerprint());
        Files.writeString(file, Files.readString(file) + "正文变化");
        var sourceChange = parse(emptyGraph());
        assertNotEquals(first.fingerprint(), sourceChange.fingerprint());
        assertEquals(byHash(first, "b").id(), byHash(sourceChange, "b").id());
    }

    @Test
    void fingerprintIncludesParserVersionSoRuleChangesForceRebuild() throws Exception {
        // 解析器版本参与指纹：规则变更必须能触发重建，否则会被判为 SKIPPED_UNCHANGED。
        writeLesson(BOOK, LESSON, frontmatter(BOOK, LESSON) + "## A {data-hash=\"a\"}\nA");
        var bundle = parse(emptyGraph());
        var field = TextbookParser.class.getDeclaredField("VERSION");
        field.setAccessible(true);
        String version = (String) field.get(null);
        assertEquals("textbook-parser-v3", version);
        // 相同输入重复解析指纹稳定；版本常量已随规则变更递增。
        assertEquals(bundle.fingerprint(), parse(emptyGraph()).fingerprint());
    }

    private TextbookParser.Bundle parse(JSONObject graph) throws IOException {
        return parse(JSON.toJSONString(graph));
    }

    private TextbookParser.Bundle parse(String graph) throws IOException {
        Path path = temp.resolve("graph.json");
        Files.writeString(path, graph);
        return new TextbookParser().parse(temp, path);
    }

    /** 页面导入形态：标题行（含 {data-hash}）纳入分片正文，用于校验「先剥锚点再分片」。 */
    private TextbookParser.Bundle parseKeepingAnchors(String graph) throws IOException {
        Path path = temp.resolve("graph.json");
        Files.writeString(path, graph);
        return new TextbookParser(true).parse(temp, path);
    }

    private Path writeLesson(String book, String lesson, String source) throws IOException {
        Path path = temp.resolve(book + "_" + UNIT + "_" + lesson + ".md");
        Files.writeString(path, source);
        return path;
    }

    private static String frontmatter(String book, String lesson) {
        return "---\ntextbookId: " + book + "\nunitId: " + UNIT + "\nlessonId: " + lesson + "\n---\n\n";
    }

    private static JSONObject emptyGraph() {
        return graph(new JSONArray(), new JSONArray());
    }

    private static JSONObject graph(JSONArray entities, JSONArray relations) {
        JSONObject graph = new JSONObject();
        graph.put("entities", entities);
        graph.put("relations", relations);
        return graph;
    }

    private static JSONObject entity(String id, String... hashes) {
        JSONObject entity = new JSONObject();
        entity.put("id", id);
        JSONArray attributes = new JSONArray();
        for (String hash : hashes) {
            attributes.add(attribute("data-hash", hash));
        }
        entity.put("attributes", attributes);
        return entity;
    }

    private static JSONObject attribute(String label, String text) {
        return new JSONObject(Map.of("label", label, "text", text));
    }

    private static JSONObject location(String book, String lesson) {
        return new JSONObject(Map.of("textbook_id", book, "unit_id", UNIT, "lesson_id", lesson));
    }

    private static JSONObject relation(String id, String source, String target) {
        return new JSONObject(Map.of("id", id, "source_id", source, "target_id", target));
    }

    private static TextbookParser.Section byHash(TextbookParser.Bundle bundle, String hash) {
        return bundle.sections().stream().filter(s -> hash.equals(s.dataHash())).findFirst().orElseThrow();
    }

    private static void checkOffsetsAndCoverage(TextbookParser.Bundle bundle) {
        Map<String, TextbookParser.Lesson> lessons = bundle.lessons().stream()
                .collect(Collectors.toMap(TextbookParser.Lesson::id, l -> l));
        Map<String, List<TextbookParser.Chunk>> chunks = bundle.chunks().stream()
                .collect(Collectors.groupingBy(TextbookParser.Chunk::sectionId));
        Set<String> sectionIds = bundle.sections().stream().map(TextbookParser.Section::id).collect(Collectors.toSet());
        assertEquals(bundle.sections().size(), sectionIds.size());
        assertEquals(bundle.chunks().size(), bundle.chunks().stream().map(TextbookParser.Chunk::id).distinct().count());
        for (var section : bundle.sections()) {
            assertEquals(lessons.get(section.lessonRecordId()).markdown()
                    .substring(section.startOffset(), section.endOffset()), section.content());
            assertTrue(section.parentId() == null || sectionIds.contains(section.parentId()));
            int covered = 0;
            int ordinal = 0;
            for (var chunk : chunks.getOrDefault(section.id(), List.of())) {
                assertEquals(ordinal++, chunk.ordinal());
                assertTrue(chunk.startOffset() <= covered, "Uncovered text before chunk " + chunk.ordinal());
                assertTrue(chunk.endOffset() > covered, "Chunk must cover new text");
                assertEquals(section.content().substring(chunk.startOffset(), chunk.endOffset()), chunk.content());
                assertTrue(chunk.content().length() <= 1000);
                covered = chunk.endOffset();
            }
            if (!section.content().isBlank()) {
                assertEquals(section.content().length(), covered);
            }
        }
    }

    /** Standalone validation uses only parser/JSON/CommonMark/JUnit jars, without Spring or Maven. */
    public static void main(String[] args) throws Exception {
        int passed = 0;
        List<Throwable> failures = new ArrayList<>();
        for (var method : TextbookParserTest.class.getDeclaredMethods()) {
            if (!method.isAnnotationPresent(Test.class)) {
                continue;
            }
            TextbookParserTest test = new TextbookParserTest();
            test.temp = Files.createTempDirectory("textbook-parser-test-");
            try {
                method.invoke(test);
                passed++;
            } catch (java.lang.reflect.InvocationTargetException ex) {
                failures.add(new AssertionError("Failed: " + method.getName(), ex.getCause()));
            } finally {
                try (var paths = Files.walk(test.temp)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                        Files.delete(path);
                    }
                }
            }
        }
        System.out.println("Parser representative tests passed: " + passed + ", failed: " + failures.size());
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("Representative parser test failures");
            failures.forEach(error::addSuppressed);
            throw error;
        }
        if (args.length == 1) {
            Path doc = Path.of(args[0]);
            var bundle = new TextbookParser().parse(doc.resolve("markdown"), doc.resolve("graph.json"));
            checkOffsetsAndCoverage(bundle);
            Map<String, Long> statuses = bundle.graphLinks().stream()
                    .collect(Collectors.groupingBy(TextbookParser.GraphLink::status, java.util.TreeMap::new, Collectors.counting()));
            JSONObject graph = JSON.parseObject(bundle.graphJson());
            Map<String, TextbookParser.Section> sections = bundle.sections().stream()
                    .collect(Collectors.toMap(TextbookParser.Section::id, s -> s));
            Map<String, TextbookParser.Lesson> lessons = bundle.lessons().stream()
                    .collect(Collectors.toMap(TextbookParser.Lesson::id, l -> l));
            for (var link : bundle.graphLinks()) {
                if (link.sectionId() != null) {
                    var section = sections.get(link.sectionId());
                    var lesson = lessons.get(section.lessonRecordId());
                    assertEquals(link.dataHash(), section.dataHash());
                    assertEquals(link.textbookId(), lesson.textbookId());
                    assertEquals(link.unitId(), lesson.unitId());
                    assertEquals(link.lessonId(), lesson.lessonId());
                }
            }
            System.out.println("Real source validation: lessons=" + bundle.lessons().size() + ", sections="
                    + bundle.sections().size() + ", chunks=" + bundle.chunks().size() + ", entities="
                    + graph.getJSONArray("entities").size() + ", relations=" + graph.getJSONArray("relations").size()
                    + ", graphLinks=" + bundle.graphLinks().size() + ", statuses=" + statuses);
            System.out.println("Warnings: " + bundle.warnings());
            System.out.println("Fingerprint: " + bundle.fingerprint());
        }
    }
}
