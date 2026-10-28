package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONException;
import com.alibaba.fastjson2.JSONObject;
import org.commonmark.node.AbstractVisitor;
import org.commonmark.node.Code;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Node;
import org.commonmark.node.SourceSpan;
import org.commonmark.node.Text;
import org.commonmark.parser.IncludeSourceSpans;
import org.commonmark.parser.Parser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure, deterministic import preparation. This class never writes data or calls external services. */
public class TextbookParser {
    /**
     * 解析器版本参与指纹计算。任何影响产出的解析或映射规则变更都必须升版本，
     * 否则输入未变时指纹不变，导入会被判为 SKIPPED_UNCHANGED 而跳过重建。
     * v2：失效锚点不再生成 missing 映射。
     * v3：分片前先剥离 {data-hash} 锚点（边界按清洗后正文计算），MySQL 分片仍保留锚点 id。
     */
    private static final String VERSION = "textbook-parser-v3";
    private static final Pattern FILENAME = Pattern.compile("(\\d{19})_(\\d{19})_(\\d{19})\\.md");
    private static final Pattern ID = Pattern.compile("\\d{19}");
    private static final Pattern HASH = Pattern.compile("\\{data-hash\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)'|([^\\s}]+))\\s*}");
    private static final Pattern EXTENSION = Pattern.compile("^ {0,3}扩展阅读[ \\t]+(#{1,6})[ \\t]+(.+)$");
    private static final Pattern PARAGRAPH = Pattern.compile("\\r?\\n[ \\t]*\\r?\\n");
    private static final int CHUNK_SIZE = 1000;
    private static final int OVERLAP = 100;

    /**
     * 是否把标题行（含 `{data-hash="..."}` 锚点标记）纳入章节正文与分片正文。
     *
     * <p>页面导入使用 {@code true}：MySQL 分片正文保留锚点 id，
     * 便于按 id 与图谱实体对应；真正写入向量库的文本会在入库前用
     * {@link #stripDataHash(String)} 去掉锚点标记。分片边界始终按「剥离锚点后的正文」
     * 计算（见 {@link #chunks(Section)}），锚点 id 不参与长度与段落判断，
     * 但会通过 {@code rawIndexOf} 映射保留在 MySQL 分片正文里。</p>
     *
     * <p>默认为 {@code false}，保持命令行既有分片形态（标题行不进正文）。</p>
     */
    private final boolean keepHeadingInContent;

    public TextbookParser() {
        this(false);
    }

    public TextbookParser(boolean keepHeadingInContent) {
        this.keepHeadingInContent = keepHeadingInContent;
    }

    public record Bundle(List<Lesson> lessons, List<Section> sections, List<Chunk> chunks,
                         String graphJson, List<GraphLink> graphLinks, List<String> warnings,
                         String fingerprint) { }

    public record Lesson(String id, String textbookId, String unitId, String lessonId,
                         String filename, String markdown) { }

    /** Offsets are UTF-16 indices of the direct body in Lesson.markdown, excluding its heading. */
    public record Section(String id, String lessonRecordId, String dataHash, String title, int level,
                          String parentId, int ordinal, int startOffset, int endOffset, String content,
                          String titlePath) { }

    /** Offsets are UTF-16 indices in Section.content; content is an exact substring. */
    public record Chunk(String id, String sectionId, int ordinal, int startOffset, int endOffset,
                        String content) { }

    /** status: matched, missing, ambiguous, or unanchored; unresolved anchors have no sectionId. */
    public record GraphLink(String entityId, String sectionId, String textbookId, String unitId,
                            String lessonId, String dataHash, String status) { }

    private record Tuple(String textbook, String unit, String lesson) { }
    private record Mark(int start, int bodyStart, int level, String title, String hash) { }
    private record SourceLine(int start, int end, int after, String text) { }

    public Bundle parse(Path markdownDir, Path graphPath) throws IOException {
        if (!Files.isDirectory(markdownDir)) {
            throw new IOException("Markdown source directory does not exist");
        }
        List<Path> files;
        try (var stream = Files.list(markdownDir)) {
            files = stream.filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
        }
        if (files.isEmpty()) {
            throw new IOException("No Markdown source files found");
        }
        List<Lesson> lessons = new ArrayList<>();
        List<Section> sections = new ArrayList<>();
        List<Chunk> chunks = new ArrayList<>();
        Set<Tuple> tuples = new HashSet<>();
        Map<Tuple, Map<String, List<Section>>> anchors = new HashMap<>();
        MessageDigest digest = sha256();
        fingerprintPart(digest, VERSION);
        // 分片正文形态参与指纹：命令行与页面导入产出不同，避免互相判为未变更而跳过重建。
        fingerprintPart(digest, Boolean.toString(keepHeadingInContent));
        for (Path file : files) {
            String filename = file.getFileName().toString();
            String markdown = Files.readString(file, StandardCharsets.UTF_8);
            List<SourceLine> lines = lines(markdown);
            Tuple tuple = frontmatter(filename, lines);
            if (!tuples.add(tuple)) {
                throw new IOException("Duplicate lesson tuple in " + filename);
            }
            Lesson lesson = new Lesson(stableId("lesson", tuple), tuple.textbook(), tuple.unit(),
                    tuple.lesson(), filename, markdown);
            lessons.add(lesson);
            Map<String, List<Section>> lessonAnchors = new HashMap<>();
            anchors.put(tuple, lessonAnchors);
            List<Section> lessonSections = sections(lesson, tuple, lines, lessonAnchors);
            sections.addAll(lessonSections);
            for (Section section : lessonSections) {
                chunks.addAll(chunks(section));
            }
            fingerprintPart(digest, filename);
            fingerprintPart(digest, markdown);
        }
        String graphJson = Files.readString(graphPath, StandardCharsets.UTF_8);
        fingerprintPart(digest, graphJson);
        List<String> warnings = new ArrayList<>();
        long repeatedAnchors = anchors.values().stream().flatMap(a -> a.values().stream()).filter(a -> a.size() > 1).count();
        if (repeatedAnchors > 0) warnings.add("Repeated hashes inside a lesson: " + repeatedAnchors
                + " (all sections preserved; graph links remain ambiguous)");
        List<GraphLink> links = graph(graphJson, anchors, lessons.size(), warnings);
        return new Bundle(List.copyOf(lessons), List.copyOf(sections), List.copyOf(chunks), graphJson,
                List.copyOf(links), List.copyOf(warnings), HexFormat.of().formatHex(digest.digest()));
    }

    private static Tuple frontmatter(String filename, List<SourceLine> lines) throws IOException {
        Matcher name = FILENAME.matcher(filename);
        if (!name.matches() || lines.isEmpty() || !lines.get(0).text().equals("---")) {
            throw new IOException("Invalid lesson filename or missing frontmatter: " + filename);
        }
        Map<String, String> ids = new HashMap<>();
        boolean closed = false;
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i).text().trim();
            if (line.equals("---")) {
                closed = true;
                break;
            }
            if (line.isEmpty()) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon < 0) {
                throw new IOException("Invalid constrained frontmatter: " + filename);
            }
            String key = line.substring(0, colon).trim();
            String value = line.substring(colon + 1).trim();
            if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                    || (value.startsWith("'") && value.endsWith("'")))) {
                value = value.substring(1, value.length() - 1);
            }
            if (!Set.of("textbookId", "unitId", "lessonId").contains(key)
                    || !ID.matcher(value).matches() || ids.putIfAbsent(key, value) != null) {
                throw new IOException("Invalid or duplicate frontmatter ID: " + filename);
            }
        }
        Tuple tuple = new Tuple(ids.get("textbookId"), ids.get("unitId"), ids.get("lessonId"));
        if (!closed || !name.group(1).equals(tuple.textbook()) || !name.group(2).equals(tuple.unit())
                || !name.group(3).equals(tuple.lesson())) {
            throw new IOException("Filename and frontmatter IDs do not match: " + filename);
        }
        return tuple;
    }

    private List<Section> sections(Lesson lesson, Tuple tuple, List<SourceLine> lines,
                                   Map<String, List<Section>> anchors) throws IOException {
        String source = lesson.markdown();
        int frontmatterEnd = 1;
        while (!lines.get(frontmatterEnd).text().trim().equals("---")) {
            frontmatterEnd++;
        }
        // Mask metadata without shifting source offsets or letting its YAML separators become headings.
        String masked = source.substring(0, lines.get(frontmatterEnd).after()).replaceAll("[^\\r\\n]", " ")
                + source.substring(lines.get(frontmatterEnd).after());
        List<Mark> marks = new ArrayList<>();
        Set<Integer> excludedLines = new HashSet<>();
        Node root = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build().parse(masked);
        root.accept(new AbstractVisitor() {
            @Override
            public void visit(Heading heading) {
                List<SourceSpan> spans = heading.getSourceSpans();
                if (!spans.isEmpty()) {
                    int first = spans.get(0).getLineIndex();
                    int last = spans.get(spans.size() - 1).getLineIndex();
                    StringBuilder title = new StringBuilder();
                    heading.accept(new AbstractVisitor() {
                        @Override
                        public void visit(Text text) {
                            title.append(text.getLiteral());
                        }

                        @Override
                        public void visit(Code code) {
                            title.append(code.getLiteral());
                        }
                    });
                    marks.add(mark(lines.get(first).start(), lines.get(last).after(),
                            heading.getLevel(), title.toString()));
                }
            }

            private void exclude(Node node) {
                for (SourceSpan span : node.getSourceSpans()) {
                    excludedLines.add(span.getLineIndex());
                }
            }

            @Override
            public void visit(FencedCodeBlock block) {
                exclude(block);
            }

            @Override
            public void visit(IndentedCodeBlock block) {
                exclude(block);
            }

            @Override
            public void visit(HtmlBlock block) {
                exclude(block);
            }
        });
        for (int i = frontmatterEnd + 1; i < lines.size(); i++) {
            Matcher extension = EXTENSION.matcher(lines.get(i).text());
            if (!excludedLines.contains(i) && extension.matches()) {
                marks.add(mark(lines.get(i).start(), lines.get(i).after(), extension.group(1).length(),
                        extension.group(2).replaceFirst("[ \\t]+#+[ \\t]*$", "")));
            }
        }
        marks.sort(Comparator.comparingInt(Mark::start));
        List<Section> result = new ArrayList<>();
        int introStart = lines.get(frontmatterEnd).after();
        int introEnd = marks.isEmpty() ? source.length() : marks.get(0).start();
        if (!source.substring(introStart, introEnd).isBlank()) {
            result.add(new Section(stableId("section", tuple, "intro"), lesson.id(), null, "导言", 0,
                    null, 0, introStart, introEnd, source.substring(introStart, introEnd), "导言"));
        }
        Deque<Section> parents = new ArrayDeque<>();
        for (int i = 0; i < marks.size(); i++) {
            Mark mark = marks.get(i);
            int end = i + 1 < marks.size() ? marks.get(i + 1).start() : source.length();
            while (!parents.isEmpty() && parents.peekLast().level() >= mark.level()) {
                parents.removeLast();
            }
            Section parent = parents.peekLast();
            String titlePath = parent == null ? mark.title() : parent.titlePath() + " / " + mark.title();
            int occurrence = mark.hash() == null ? 0 : anchors.getOrDefault(mark.hash(), List.of()).size();
            String sectionId = stableId("section", tuple,
                    mark.hash() == null ? "offset:" + mark.start() : "hash:" + mark.hash() + ":" + occurrence);
            // 页面导入保留标题行（含 {data-hash="..."} 标记）作为正文起点，使 MySQL 分片保留锚点 id。
            int contentStart = keepHeadingInContent ? mark.start() : mark.bodyStart();
            Section section = new Section(sectionId, lesson.id(), mark.hash(), mark.title(), mark.level(),
                    parent == null ? null : parent.id(), result.size(), contentStart, end,
                    source.substring(contentStart, end), titlePath);
            if (mark.hash() != null) anchors.computeIfAbsent(mark.hash(), ignored -> new ArrayList<>()).add(section);
            result.add(section);
            parents.addLast(section);
        }
        return result;
    }

    /**
     * 去掉正文里的 `{data-hash="..."}` 锚点标记，供写入向量库前调用。
     *
     * <p>MySQL 分片正文保留锚点 id，只有向量文本剥离，
     * 避免锚点字符串进入语义向量、干扰检索。</p>
     *
     * @param text 原始正文，可为 null
     * @return 去掉锚点标记（连同标记前的水平空白）后的文本
     */
    public static String stripDataHash(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return withoutAnchors(text).clean();
    }

    /**
     * 剥离锚点后的正文，以及「清洗后下标 -> 原文下标」的映射。
     *
     * <p>分片按清洗后的正文计算边界（id 不参与长度与换行判断），
     * 写回 MySQL 时再用 {@code rawIndexOf} 还原成原文坐标，
     * 使 MySQL 分片正文仍然保留 `{data-hash="..."}` 锚点 id。</p>
     *
     * @param clean      剥离锚点后的正文
     * @param rawIndexOf 长度 clean.length()+1；rawIndexOf[i] 为 clean 第 i 个字符在原文中的下标，
     *                   末位映射到原文长度
     */
    private record AnchoredText(String clean, int[] rawIndexOf) { }

    /** 移除锚点标记及其前面的水平空白，并记录清洗后字符到原文位置的映射。 */
    private static AnchoredText withoutAnchors(String raw) {
        boolean[] removed = new boolean[raw.length()];
        Matcher matcher = HASH.matcher(raw);
        while (matcher.find()) {
            int anchorStart = matcher.start();
            // 一并吃掉锚点前的空格/制表符，避免清洗后留下「标题 」这样的尾随空白。
            while (anchorStart > 0 && !removed[anchorStart - 1]
                    && (raw.charAt(anchorStart - 1) == ' ' || raw.charAt(anchorStart - 1) == '\t')) {
                anchorStart--;
            }
            for (int index = anchorStart; index < matcher.end(); index++) {
                removed[index] = true;
            }
        }
        StringBuilder clean = new StringBuilder(raw.length());
        int[] rawIndexOf = new int[raw.length() + 1];
        int position = 0;
        for (int index = 0; index < raw.length(); index++) {
            if (!removed[index]) {
                rawIndexOf[position++] = index;
                clean.append(raw.charAt(index));
            }
        }
        rawIndexOf[position] = raw.length();
        return new AnchoredText(clean.toString(), rawIndexOf);
    }

    private static Mark mark(int start, int bodyStart, int level, String title) {
        Matcher matcher = HASH.matcher(title);
        String hash = null;
        if (matcher.find()) {
            hash = matcher.group(1) != null ? matcher.group(1)
                    : matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
        }
        return new Mark(start, bodyStart, level, HASH.matcher(title).replaceAll("").trim(), hash);
    }

    private static List<Chunk> chunks(Section section) {
        String raw = section.content();
        List<Chunk> result = new ArrayList<>();
        if (raw.isBlank()) {
            return result;
        }
        // 先剥离 {data-hash="..."} 锚点，再按同一套段落规则分片：
        // 锚点 id 不参与长度与换行判断，避免把 id 当正文切进某个分片。
        AnchoredText anchored = withoutAnchors(raw);
        String text = anchored.clean();
        int[] rawIndexOf = anchored.rawIndexOf();
        if (text.isBlank()) {
            // 极端情况：正文只剩锚点标记，仍按一个分片覆盖全文，保证偏移连续。
            result.add(new Chunk(stableId("chunk", section.id(), 0, raw.length()), section.id(), 0,
                    0, raw.length(), raw));
            return result;
        }
        int start = 0;
        int coveredEnd = 0;
        while (start < text.length()) {
            int end = Math.min(start + CHUNK_SIZE, text.length());
            if (end < text.length()) {
                Matcher paragraphs = PARAGRAPH.matcher(text);
                paragraphs.region(start, end);
                int boundary = -1;
                while (paragraphs.find()) {
                    if (paragraphs.end() > Math.max(coveredEnd, start + CHUNK_SIZE / 2)) {
                        boundary = paragraphs.end();
                    }
                }
                if (boundary > 0) {
                    end = boundary;
                }
                if (Character.isHighSurrogate(text.charAt(end - 1)) && Character.isLowSurrogate(text.charAt(end))) {
                    end--;
                }
            }
            // 边界在清洗后坐标上确定，这里还原成原文坐标：MySQL 分片正文保留锚点 id。
            int rawStart = rawIndexOf[start];
            int rawEnd = end == text.length() ? raw.length() : rawIndexOf[end];
            result.add(new Chunk(stableId("chunk", section.id(), rawStart, rawEnd), section.id(), result.size(),
                    rawStart, rawEnd, raw.substring(rawStart, rawEnd)));
            coveredEnd = end;
            if (end == text.length()) {
                break;
            }
            start = Math.max(start + 1, end - OVERLAP);
            if (start > 0 && Character.isLowSurrogate(text.charAt(start))
                    && Character.isHighSurrogate(text.charAt(start - 1))) {
                start--;
            }
        }
        return result;
    }

    private static List<GraphLink> graph(String json, Map<Tuple, Map<String, List<Section>>> anchors,
                                          int lessonCount, List<String> warnings) throws IOException {
        try {
            JSONObject root = JSON.parseObject(json);
            if (root == null) {
                throw new IOException("Graph must be a JSON object");
            }
            JSONArray entities = requiredArray(root, "entities");
            JSONArray relations = requiredArray(root, "relations");
            Set<String> entityIds = uniqueIds(entities, "entity");
            uniqueIds(relations, "relation");
            int missingEndpoints = 0;
            for (Object value : relations) {
                JSONObject relation = object(value);
                if (!entityIds.contains(string(relation.get("source_id")))
                        || !entityIds.contains(string(relation.get("target_id")))) {
                    missingEndpoints++;
                }
            }
            if (missingEndpoints > 0) {
                warnings.add("Graph relations with missing endpoints: " + missingEndpoints + " (preserved)");
            }
            Object metadataValue = root.get("metadata");
            if (metadataValue != null) {
                JSONObject metadata = object(metadataValue);
                countWarning(metadata, "entity_count", entities.size(), warnings);
                countWarning(metadata, "relation_count", relations.size(), warnings);
                countWarning(metadata, "merged_sources", lessonCount, warnings);
            }
            List<GraphLink> result = new ArrayList<>();
            Set<Tuple> missingSources = new HashSet<>();
            int staleAnchors = 0;
            int ambiguous = 0;
            int unanchored = 0;
            for (Object value : entities) {
                JSONObject entity = object(value);
                String entityId = string(entity.get("id"));
                Set<String> hashes = new LinkedHashSet<>();
                Map<String, Set<String>> attributes = new HashMap<>();
                Object attributeValue = entity.get("attributes");
                if (attributeValue != null) {
                    for (Object attribute : array(attributeValue)) {
                        JSONObject entry = object(attribute);
                        String label = string(entry.get("label"));
                        if ("data-hash".equals(label)) {
                            String hash = string(entry.get("text"));
                            if (hash != null && !hash.isBlank()) {
                                hashes.add(hash);
                            }
                        } else if (Set.of("textbookId", "unitId", "lessonId").contains(label == null ? "" : label)) {
                            attributes.computeIfAbsent(label, ignored -> new LinkedHashSet<>())
                                    .add(identifier(entry.get("text")));
                        }
                    }
                }
                Set<Tuple> locations = new LinkedHashSet<>();
                if (attributes.size() == 3 && attributes.values().stream().allMatch(values -> values.size() == 1)) {
                    locations.add(new Tuple(first(attributes, "textbookId"), first(attributes, "unitId"),
                            first(attributes, "lessonId")));
                }
                Object locationValue = entity.get("location_codes");
                if (locationValue != null) {
                    for (Object location : array(locationValue)) {
                        JSONObject item = object(location);
                        locations.add(new Tuple(identifier(item.get("textbook_id")), identifier(item.get("unit_id")),
                                identifier(item.get("lesson_id"))));
                    }
                }
                for (Tuple location : locations) {
                    if (!anchors.containsKey(location)) {
                        missingSources.add(location);
                    }
                }
                Tuple only = locations.size() == 1 ? locations.iterator().next() : null;
                if (hashes.isEmpty()) {
                    result.add(link(entityId, null, only, null, "unanchored"));
                    unanchored++;
                }
                for (String hash : hashes) {
                    Map<Tuple, Section> matches = new LinkedHashMap<>();
                    int matchCount = 0;
                    for (Tuple location : locations) {
                        List<Section> candidates = anchors.getOrDefault(location, Map.of()).getOrDefault(hash, List.of());
                        matchCount += candidates.size();
                        if (!candidates.isEmpty()) {
                            matches.put(location, candidates.get(0));
                        }
                    }
                    if (matchCount == 1) {
                        var match = matches.entrySet().iterator().next();
                        result.add(link(entityId, match.getValue().id(), match.getKey(), hash, "matched"));
                    } else if (matchCount == 0) {
                        // 失效锚点不再生成映射；实体和关系原样保留，只统计数量。
                        staleAnchors++;
                    } else {
                        result.add(link(entityId, null, null, hash, "ambiguous"));
                        ambiguous++;
                    }
                }
            }
            if (!missingSources.isEmpty()) {
                warnings.add("Graph lesson locations without source Markdown: " + missingSources.size());
            }
            if (staleAnchors > 0 || ambiguous > 0 || unanchored > 0) {
                warnings.add("Graph anchors: stale=" + staleAnchors + " (dropped), ambiguous=" + ambiguous
                        + ", unanchored=" + unanchored);
            }
            return result;
        } catch (JSONException | IllegalArgumentException | ClassCastException ex) {
            throw new IOException("Invalid graph JSON structure", ex);
        }
    }

    private static GraphLink link(String entity, String section, Tuple tuple, String hash, String status) {
        return new GraphLink(entity, section, tuple == null ? null : tuple.textbook(),
                tuple == null ? null : tuple.unit(), tuple == null ? null : tuple.lesson(), hash, status);
    }

    private static String first(Map<String, Set<String>> attributes, String key) {
        return attributes.get(key).iterator().next();
    }

    private static Set<String> uniqueIds(JSONArray values, String kind) throws IOException {
        Set<String> ids = new HashSet<>();
        for (Object value : values) {
            String id = string(object(value).get("id"));
            if (id == null || id.isBlank() || !ids.add(id)) {
                throw new IOException("Missing or duplicate graph " + kind + " ID");
            }
        }
        return ids;
    }

    private static String identifier(Object value) throws IOException {
        String id = value instanceof String || value instanceof Long || value instanceof java.math.BigInteger
                ? value.toString() : null;
        if (id == null || !ID.matcher(id).matches()) {
            throw new IOException("Graph location ID must be an exact 19-digit integer or string");
        }
        return id;
    }

    private static String string(Object value) throws IOException {
        if (value == null || value instanceof String) {
            return (String) value;
        }
        throw new IOException("Graph string field has an invalid type");
    }

    private static JSONObject object(Object value) throws IOException {
        if (value instanceof JSONObject object) {
            return object;
        }
        throw new IOException("Graph object has an invalid type");
    }

    private static JSONArray array(Object value) throws IOException {
        if (value instanceof JSONArray array) {
            return array;
        }
        throw new IOException("Graph array has an invalid type");
    }

    private static JSONArray requiredArray(JSONObject root, String key) throws IOException {
        return array(root.get(key));
    }

    private static void countWarning(JSONObject metadata, String key, int actual, List<String> warnings) {
        Object declared = metadata.get(key);
        if (declared != null && !Integer.toString(actual).equals(declared.toString())) {
            warnings.add("Graph metadata " + key + " differs from actual count " + actual);
        }
    }

    private static List<SourceLine> lines(String text) {
        List<SourceLine> lines = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int newline = text.indexOf('\n', start);
            int after = newline < 0 ? text.length() : newline + 1;
            int end = newline < 0 ? text.length() : newline;
            if (end > start && text.charAt(end - 1) == '\r') {
                end--;
            }
            lines.add(new SourceLine(start, end, after, text.substring(start, end)));
            start = after;
        }
        return lines;
    }

    private static String stableId(Object... values) {
        StringBuilder key = new StringBuilder(VERSION);
        for (Object value : values) {
            String part = String.valueOf(value);
            key.append('|').append(part.length()).append(':').append(part);
        }
        return UUID.nameUUIDFromBytes(key.toString().getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", ex);
        }
    }

    private static void fingerprintPart(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update((bytes.length + ":").getBytes(StandardCharsets.US_ASCII));
        digest.update(bytes);
    }
}
