package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 教材目录、章节、图谱的只读查询。
 *
 * <p>只读：不写任何表，不调用对话模型。向量检索由 {@link TextbookImportService#search} 提供，
 * 这里只负责结构化读取与章节定位。所有业务 ID 按字符串原样返回。</p>
 */
public final class TextbookQueryService {
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 60;
    private static final int DEFAULT_SECTION_CHARS = 4000;
    /** 单次顺序读取的字符预算：上下文保护上限，而不是精确 token 数。 */
    static final int READ_BUDGET_CHARS = 12000;

    private final Connection mysql;
    private final String knowledgeId;
    private final String runId;

    public TextbookQueryService(Connection mysql, String knowledgeId, String runId) {
        this.mysql = mysql;
        this.knowledgeId = knowledgeId;
        this.runId = runId;
    }

    /** 全书标题一次性读取，无深度或条数截断；排序与既有目录查询一致。 */
    private List<TextbookOutline.Entry> bookOutlineEntries() throws SQLException {
        List<TextbookOutline.Entry> entries = new ArrayList<>();
        try (PreparedStatement statement = mysql.prepareStatement("SELECT s.id,s.parent_id,s.title,s.title_path,"
                + "s.level,l.lesson_id FROM airag_textbook_section s JOIN airag_textbook_lesson l"
                + " ON l.import_id=s.import_id AND l.id=s.lesson_record_id WHERE s.import_id=?"
                + " ORDER BY l.filename,s.ordinal,s.id")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    entries.add(new TextbookOutline.Entry(rows.getString("id"), rows.getString("parent_id"),
                            rows.getString("title"), rows.getString("title_path"),
                            rows.getString("lesson_id"), rows.getInt("level")));
                }
            }
        }
        return entries;
    }

    public String getBookOutline() throws SQLException {
        return TextbookOutline.render(bookOutlineEntries());
    }

    public Map<String, Object> resolveSections(String keyword, int limit) throws SQLException {
        return TextbookOutline.resolve(bookOutlineEntries(), keyword, clamp(limit));
    }

    /** 顺序读取原始章节正文，而非有重叠的向量分片；不依赖向量索引。 */
    public Map<String, Object> readSectionTree(String sectionId, int offset, int maxChars) throws SQLException {
        Map<String, Object> meta = getSectionMeta(sectionId);
        if (meta == null) throw new IllegalArgumentException("章节不存在：" + sectionId);
        List<String> ids = collectSectionIds(sectionId);
        List<Map<String, Object>> bodies = new ArrayList<>();
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        try (PreparedStatement statement = mysql.prepareStatement("SELECT s.id,s.title_path,s.content,l.lesson_id"
                + " FROM airag_textbook_section s JOIN airag_textbook_lesson l"
                + " ON l.import_id=s.import_id AND l.id=s.lesson_record_id WHERE s.import_id=?"
                + " AND s.id IN (" + placeholders + ") ORDER BY l.filename,s.ordinal,s.id")) {
            statement.setString(1, runId);
            for (int i = 0; i < ids.size(); i++) statement.setString(i + 2, ids.get(i));
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("sectionId", rows.getString("id"));
                    body.put("titlePath", rows.getString("title_path"));
                    body.put("lessonId", rows.getString("lesson_id"));
                    body.put("content", rows.getString("content"));
                    bodies.add(body);
                }
            }
        }
        Map<String, Object> result = sectionPage(bodies, offset, maxChars);
        result.put("sectionId", sectionId);
        result.put("titlePath", meta.get("titlePath"));
        result.put("sectionCount", ids.size());
        return result;
    }

    /** 字符预算是上下文保护上限，并非精确 token 计数；nextOffset 保证超长单节点也能续读。 */
    static Map<String, Object> sectionPage(List<Map<String, Object>> bodies, int offset, int maxChars) {
        int budget = maxChars <= 0 ? READ_BUDGET_CHARS : Math.max(2, Math.min(maxChars, 20000));
        StringBuilder text = new StringBuilder();
        List<Integer> starts = new ArrayList<>();
        for (Map<String, Object> body : bodies) {
            starts.add(text.length());
            text.append("## ").append(body.get("titlePath")).append('\n');
            text.append(TextbookParser.stripDataHash(java.util.Objects.toString(body.get("content"), "")))
                    .append("\n\n");
        }
        if (offset < 0 || offset > text.length()) throw new IllegalArgumentException("offset 超出章节正文范围");
        if (offset > 0 && offset < text.length() && Character.isLowSurrogate(text.charAt(offset))
                && Character.isHighSurrogate(text.charAt(offset - 1))) {
            throw new IllegalArgumentException("offset 不能截断 Unicode 字符，请使用返回的 nextOffset");
        }
        int end = (int) Math.min((long) offset + budget, text.length());
        if (end > offset && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))
                && Character.isLowSurrogate(text.charAt(end))) end--;
        List<Map<String, Object>> sources = new ArrayList<>();
        for (int i = 0; i < bodies.size(); i++) {
            int bodyEnd = i + 1 < starts.size() ? starts.get(i + 1) : text.length();
            if (starts.get(i) >= end || bodyEnd <= offset) continue;
            Map<String, Object> source = new LinkedHashMap<>();
            for (String key : List.of("sectionId", "titlePath", "lessonId")) source.put(key, bodies.get(i).get(key));
            sources.add(source);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", "sequential");
        result.put("content", text.substring(offset, end));
        result.put("sources", sources);
        result.put("offset", offset);
        result.put("returnedChars", end - offset);
        result.put("totalChars", text.length());
        result.put("charBudget", budget);
        result.put("truncated", end < text.length());
        result.put("coverage", offset == 0 && end == text.length() ? "full" : "partial");
        if (end < text.length()) result.put("nextOffset", end);
        return result;
    }

    /** 目录树：按课时或父节点分页读取标题节点，不含正文。 */
    public List<Map<String, Object>> listOutline(String lessonId, String parentId, Integer limit) throws SQLException {
        int size = clamp(limit);
        StringBuilder sql = new StringBuilder("SELECT s.id,s.source_ref,s.title,s.level,s.parent_id,s.ordinal,"
                + "s.title_path,l.lesson_id,l.unit_id,l.textbook_id FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=?");
        List<Object> params = new ArrayList<>();
        params.add(runId);
        if (lessonId != null && !lessonId.isBlank()) {
            sql.append(" AND l.lesson_id=?");
            params.add(lessonId);
        }
        if (parentId != null && !parentId.isBlank()) {
            sql.append(" AND s.parent_id=?");
            params.add(parentId);
        }
        sql.append(" ORDER BY l.filename, s.ordinal LIMIT ?");
        params.add(size);
        List<Map<String, Object>> result = new ArrayList<>();
        try (PreparedStatement statement = mysql.prepareStatement(sql.toString())) {
            bind(statement, params);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("sectionId", rows.getString("id"));
                    item.put("ref", rows.getString("source_ref"));
                    item.put("title", rows.getString("title"));
                    item.put("level", rows.getInt("level"));
                    item.put("parentId", rows.getString("parent_id"));
                    item.put("ordinal", rows.getInt("ordinal"));
                    item.put("titlePath", rows.getString("title_path"));
                    item.put("textbookId", rows.getString("textbook_id"));
                    item.put("unitId", rows.getString("unit_id"));
                    item.put("lessonId", rows.getString("lesson_id"));
                    result.add(item);
                }
            }
        }
        return result;
    }

    /**
     * 目录工具专用查询：默认返回「顶层 + 其直接子节点」两层，传入 {@code parentId} 时只返回该节点的直接子节点。
     *
     * <p>按父子关系限定深度，不依赖 Markdown 标题级别。范围内仍按文档顺序取前 N 条，
     * 超限通过 {@code truncated} 显式标记；更深的层级可用 {@code sectionId} 继续下钻。</p>
     *
     * @param lessonId 可选，限定某个课时
     * @param parentId 可选，留空时返回顶层及其直接子节点
     * @param limit    返回节点数上限，超出时 {@code truncated} 为 true
     * @return {@code {nodes, returned, total, truncated}}
     */
    public Map<String, Object> outlineNodesForTool(String lessonId, String parentId, Integer limit)
            throws SQLException {
        int size = clamp(limit);
        List<Object> params = new ArrayList<>();
        params.add(runId);
        StringBuilder sql = new StringBuilder("SELECT s.id,s.title,s.level,s.title_path,l.lesson_id"
                + " FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=?");
        sql.append(outlineScope(runId, lessonId, parentId, params));
        sql.append(" ORDER BY l.filename, s.ordinal LIMIT ?");
        params.add(size);
        List<Map<String, Object>> nodes = new ArrayList<>();
        try (PreparedStatement statement = mysql.prepareStatement(sql.toString())) {
            bind(statement, params);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    nodes.add(outlineNode(rows.getString("id"), rows.getString("title"), rows.getInt("level"),
                            rows.getString("title_path"), rows.getString("lesson_id")));
                }
            }
        }
        markHasChildren(nodes);
        return outlineResponse(nodes, countOutlineNodes(lessonId, parentId));
    }

    /**
     * 目录范围：留空 {@code parentId} 时取「顶层 + 其直接子节点」，否则只取该节点的直接子节点。
     *
     * <p>两层用子查询表达而不是递归查询，避免不同数据库对递归语法的兼容差异。</p>
     *
     * @param params 追加本范围需要绑定的参数，顺序与拼出的 SQL 一致
     */
    static String outlineScope(String runId, String lessonId, String parentId, List<Object> params) {
        StringBuilder scope = new StringBuilder();
        if (parentId == null || parentId.isBlank()) {
            scope.append(" AND (s.parent_id IS NULL OR s.parent_id IN (SELECT p.id FROM")
                    .append(" airag_textbook_section p WHERE p.import_id=? AND p.parent_id IS NULL))");
            params.add(runId);
        } else {
            scope.append(" AND s.parent_id=?");
            params.add(parentId);
        }
        if (lessonId != null && !lessonId.isBlank()) {
            scope.append(" AND l.lesson_id=?");
            params.add(lessonId);
        }
        return scope.toString();
    }

    /** 同一范围下的节点总数，用于判断是否被截断。 */
    private long countOutlineNodes(String lessonId, String parentId) throws SQLException {
        List<Object> params = new ArrayList<>();
        params.add(runId);
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=?");
        sql.append(outlineScope(runId, lessonId, parentId, params));
        try (PreparedStatement statement = mysql.prepareStatement(sql.toString())) {
            bind(statement, params);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0L;
            }
        }
    }

    /** 一次性标出哪些节点还有下级：让模型不必对叶子节点发起注定为空的下钻。 */
    private void markHasChildren(List<Map<String, Object>> nodes) throws SQLException {
        if (nodes.isEmpty()) {
            return;
        }
        StringBuilder sql = new StringBuilder("SELECT DISTINCT parent_id FROM airag_textbook_section"
                + " WHERE import_id=? AND parent_id IN (");
        sql.append("?,".repeat(nodes.size()));
        sql.setLength(sql.length() - 1);
        sql.append(")");
        Set<String> parentsWithChildren = new HashSet<>();
        try (PreparedStatement statement = mysql.prepareStatement(sql.toString())) {
            statement.setString(1, runId);
            for (int i = 0; i < nodes.size(); i++) {
                statement.setString(i + 2, String.valueOf(nodes.get(i).get("sectionId")));
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    parentsWithChildren.add(rows.getString(1));
                }
            }
        }
        for (Map<String, Object> node : nodes) {
            node.put("hasChildren", parentsWithChildren.contains(String.valueOf(node.get("sectionId"))));
        }
    }

    /** 保留定位、引用及课时筛选字段，不下发 ref、ordinal、parentId、textbookId、unitId。 */
    static Map<String, Object> outlineNode(String sectionId, String title, int level, String titlePath,
                                          String lessonId) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("sectionId", sectionId);
        item.put("title", title);
        item.put("level", level);
        item.put("titlePath", titlePath);
        item.put("lessonId", lessonId);
        return item;
    }

    /** 组装目录工具的返回体；截断必须显式告知，否则模型会把「本层的前 N 条」当成完整目录。 */
    static Map<String, Object> outlineResponse(List<Map<String, Object>> nodes, long total) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("nodes", nodes);
        result.put("returned", nodes.size());
        result.put("total", total);
        result.put("truncated", total > nodes.size());
        return result;
    }

    /** 某章节及其直接子节点，用于「这一章讲了什么」这类问题。 */
    public Map<String, Object> getChapterOutline(String sectionId) throws SQLException {
        Map<String, Object> chapter = getSectionMeta(sectionId);
        if (chapter == null) throw new IllegalArgumentException("章节不存在：" + sectionId);
        List<Map<String, Object>> children = listOutline(null, sectionId, MAX_LIMIT);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("chapter", chapter);
        result.put("children", children);
        result.put("childCount", children.size());
        return result;
    }

    /**
     * 递归收集该节点及其所有子孙的 sectionId，用于按章节过滤向量召回。
     *
     * <p>章级标题节点自身正文往往很短，真正的正文在子孙节点里；
     * 因此章节问答需要拿到整棵子树的 id 才能召回完整内容。</p>
     */
    public List<String> collectSectionIds(String sectionId) throws SQLException {
        List<String> ids = new ArrayList<>();
        if (sectionId == null || sectionId.isBlank()) return ids;
        ids.add(sectionId);
        // 逐层展开，避免递归 CTE 在不同数据库上的兼容问题。
        List<String> frontier = List.of(sectionId);
        while (!frontier.isEmpty()) {
            List<String> children = new ArrayList<>();
            StringBuilder sql = new StringBuilder("SELECT id FROM airag_textbook_section WHERE import_id=? AND parent_id IN (");
            sql.append("?,".repeat(frontier.size()));
            sql.setLength(sql.length() - 1);
            sql.append(")");
            try (PreparedStatement statement = mysql.prepareStatement(sql.toString())) {
                statement.setString(1, runId);
                for (int i = 0; i < frontier.size(); i++) statement.setString(i + 2, frontier.get(i));
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) children.add(rows.getString("id"));
                }
            }
            ids.addAll(children);
            frontier = children;
        }
        return ids;
    }

    /** 章节正文，超长按 maxChars 截断并标注。 */
    public Map<String, Object> getSection(String sectionId, Integer maxChars) throws SQLException {
        int limit = maxChars == null || maxChars <= 0 ? DEFAULT_SECTION_CHARS : Math.min(maxChars, 20000);
        Map<String, Object> result = new LinkedHashMap<>();
        try (PreparedStatement statement = mysql.prepareStatement("SELECT s.id,s.source_ref,s.title,s.level,"
                + "s.title_path,s.content,l.textbook_id,l.unit_id,l.lesson_id,l.filename FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=? AND s.id=?")) {
            statement.setString(1, runId);
            statement.setString(2, sectionId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new IllegalArgumentException("章节不存在：" + sectionId);
                String content = rows.getString("content");
                boolean truncated = content != null && content.length() > limit;
                result.put("sectionId", rows.getString("id"));
                result.put("ref", rows.getString("source_ref"));
                result.put("title", rows.getString("title"));
                result.put("level", rows.getInt("level"));
                result.put("titlePath", rows.getString("title_path"));
                result.put("textbookId", rows.getString("textbook_id"));
                result.put("unitId", rows.getString("unit_id"));
                result.put("lessonId", rows.getString("lesson_id"));
                result.put("filename", rows.getString("filename"));
                result.put("content", truncated ? content.substring(0, limit) : content);
                result.put("truncated", truncated);
                result.put("contentLength", content == null ? 0 : content.length());
            }
        }
        return result;
    }

    /** 章节关联的图谱实体；只返回能定位到正文的映射。 */
    public List<Map<String, Object>> getEntitiesBySection(String sectionId) throws SQLException {
        List<Map<String, Object>> result = new ArrayList<>();
        try (PreparedStatement statement = mysql.prepareStatement("SELECT e.id,e.payload,g.status"
                + " FROM airag_textbook_graph_link g JOIN airag_textbook_graph_entity e"
                + " ON e.import_id=g.import_id AND e.id=g.entity_id"
                + " WHERE g.import_id=? AND g.section_id=? AND g.status='matched' ORDER BY e.id")) {
            statement.setString(1, runId);
            statement.setString(2, sectionId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    result.add(entitySummary(rows.getString("id"), rows.getString("payload"), rows.getString("status")));
                }
            }
        }
        return result;
    }

    public Map<String, Object> searchGraph(String query, int maxEntities, int maxRelations) throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> entities = new ArrayList<>();
        List<Map<String, Object>> relations = new ArrayList<>();
        result.put("entities", entities);
        result.put("relations", relations);
        result.put("sectionIds", List.of());
        if (query == null || query.isBlank() || maxEntities <= 0) return result;
        String normalizedQuery = normalizeGraphText(query);
        Set<String> terms = graphTerms(normalizedQuery);
        List<GraphEntity> ranked = new ArrayList<>();
        try (PreparedStatement statement = mysql.prepareStatement(
                "SELECT id,payload FROM airag_textbook_graph_entity WHERE import_id=? ORDER BY id")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    JSONObject payload = JSON.parseObject(rows.getString("payload"));
                    int score = graphScore(payload, normalizedQuery, terms);
                    if (score > 0) ranked.add(new GraphEntity(rows.getString("id"), payload, score));
                }
            }
        }
        ranked.sort(Comparator.comparingInt(GraphEntity::score).reversed().thenComparing(GraphEntity::id));
        List<GraphEntity> selected = ranked.stream().limit(Math.min(maxEntities, MAX_LIMIT)).toList();
        if (selected.isEmpty()) return result;
        Set<String> entityIds = new LinkedHashSet<>();
        for (GraphEntity entity : selected) {
            entityIds.add(entity.id());
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("id", entity.id());
            summary.put("name", graphEntityName(entity.payload(), entity.id()));
            summary.put("description", entity.payload().getString("description"));
            summary.put("sectionTitlePaths", List.of());
            entities.add(summary);
        }
        Set<String> linkedIds = new LinkedHashSet<>(entityIds);
        if (maxRelations > 0) {
            String placeholders = String.join(",", Collections.nCopies(entityIds.size(), "?"));
            try (PreparedStatement statement = mysql.prepareStatement("SELECT r.id,r.source_id,r.target_id,r.payload,"
                    + "source.payload source_payload,target.payload target_payload FROM airag_textbook_graph_relation r"
                    + " LEFT JOIN airag_textbook_graph_entity source ON source.import_id=r.import_id AND source.id=r.source_id"
                    + " LEFT JOIN airag_textbook_graph_entity target ON target.import_id=r.import_id AND target.id=r.target_id"
                    + " WHERE r.import_id=? AND (r.source_id IN (" + placeholders + ") OR r.target_id IN ("
                    + placeholders + ")) ORDER BY r.id LIMIT ?")) {
                statement.setString(1, runId);
                int parameter = 2;
                for (String id : entityIds) statement.setString(parameter++, id);
                for (String id : entityIds) statement.setString(parameter++, id);
                statement.setInt(parameter, Math.min(maxRelations, MAX_LIMIT));
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String sourceId = rows.getString("source_id");
                        String targetId = rows.getString("target_id");
                        JSONObject payload = JSON.parseObject(rows.getString("payload"));
                        Map<String, Object> relation = new LinkedHashMap<>();
                        relation.put("sourceId", sourceId);
                        relation.put("targetId", targetId);
                        relation.put("source", firstGraphText(payload.getString("source_text"),
                                graphEntityName(JSON.parseObject(rows.getString("source_payload")), sourceId)));
                        relation.put("relation", firstGraphText(payload.getString("label"), payload.getString("text")));
                        relation.put("target", firstGraphText(payload.getString("target_text"),
                                graphEntityName(JSON.parseObject(rows.getString("target_payload")), targetId)));
                        relations.add(relation);
                        if (sourceId != null && !sourceId.isBlank()) linkedIds.add(sourceId);
                        if (targetId != null && !targetId.isBlank()) linkedIds.add(targetId);
                    }
                }
            }
        }
        Map<String, Map<String, String>> sectionsByEntity = new LinkedHashMap<>();
        String placeholders = String.join(",", Collections.nCopies(linkedIds.size(), "?"));
        try (PreparedStatement statement = mysql.prepareStatement("SELECT DISTINCT g.entity_id,g.section_id,s.title_path,s.ordinal"
                + " FROM airag_textbook_graph_link g JOIN airag_textbook_section s ON s.import_id=g.import_id AND s.id=g.section_id"
                + " WHERE g.import_id=? AND g.status='matched' AND g.entity_id IN (" + placeholders + ")"
                + " ORDER BY s.ordinal,g.section_id,g.entity_id")) {
            statement.setString(1, runId);
            int parameter = 2;
            for (String id : linkedIds) statement.setString(parameter++, id);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    sectionsByEntity.computeIfAbsent(rows.getString("entity_id"), ignored -> new LinkedHashMap<>())
                            .put(rows.getString("section_id"), rows.getString("title_path"));
                }
            }
        }
        for (Map<String, Object> entity : entities) {
            entity.put("sectionTitlePaths", new ArrayList<>(new LinkedHashSet<>(sectionsByEntity
                    .getOrDefault(String.valueOf(entity.get("id")), Map.of()).values())));
        }
        Set<String> sectionIds = new LinkedHashSet<>();
        for (String id : linkedIds) sectionIds.addAll(sectionsByEntity.getOrDefault(id, Map.of()).keySet());
        result.put("sectionIds", new ArrayList<>(sectionIds));
        return result;
    }

    private record GraphEntity(String id, JSONObject payload, int score) {
    }

    private static int graphScore(JSONObject payload, String query, Set<String> terms) {
        if (payload == null) return 0;
        int score = 0;
        for (String field : List.of("normalized_name", "text", "description", "code")) {
            String value = normalizeGraphText(payload.getString(field));
            if (value.isBlank()) continue;
            int weight = "description".equals(field) ? 1 : 8;
            if (value.length() >= 2 && query.contains(value)) score += weight * (20 + value.length());
            for (String term : terms) {
                if (value.contains(term)) score += weight * term.length();
            }
        }
        return score;
    }

    private static Set<String> graphTerms(String query) {
        Set<String> terms = new LinkedHashSet<>();
        if (query.length() >= 2) terms.add(query);
        Matcher words = Pattern.compile("[\\p{IsHan}]+|[\\p{L}\\p{N}]+").matcher(query);
        while (words.find()) {
            String word = words.group();
            if (word.length() >= 2) terms.add(word);
            if (!word.codePoints().allMatch(codePoint -> Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN)) {
                continue;
            }
            int[] codePoints = word.codePoints().toArray();
            for (int index = 0; index + 1 < codePoints.length; index++) {
                terms.add(new String(codePoints, index, 2));
            }
        }
        return terms;
    }

    private static String normalizeGraphText(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).trim();
    }

    private static String graphEntityName(JSONObject payload, String fallback) {
        return payload == null ? fallback : firstGraphText(payload.getString("normalized_name"),
                payload.getString("text"), payload.getString("code"), fallback);
    }

    private static String firstGraphText(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return "";
    }

    /** 实体一跳关系；推断来源如实标注，不当作教材原文。 */
    public Map<String, Object> getEntityRelations(String entityId) throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        String payload = null;
        try (PreparedStatement statement = mysql.prepareStatement(
                "SELECT payload FROM airag_textbook_graph_entity WHERE import_id=? AND id=?")) {
            statement.setString(1, runId);
            statement.setString(2, entityId);
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) payload = rows.getString("payload");
            }
        }
        if (payload == null) throw new IllegalArgumentException("图谱实体不存在：" + entityId);
        result.put("entity", entitySummary(entityId, payload, "matched"));
        List<Map<String, Object>> relations = new ArrayList<>();
        try (PreparedStatement statement = mysql.prepareStatement("SELECT r.id,r.source_id,r.target_id,r.payload"
                + " FROM airag_textbook_graph_relation r WHERE r.import_id=? AND (r.source_id=? OR r.target_id=?)"
                + " ORDER BY r.id LIMIT ?")) {
            statement.setString(1, runId);
            statement.setString(2, entityId);
            statement.setString(3, entityId);
            statement.setInt(4, MAX_LIMIT);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Map<String, Object> relation = new LinkedHashMap<>();
                    relation.put("relationId", rows.getString("id"));
                    relation.put("sourceId", rows.getString("source_id"));
                    relation.put("targetId", rows.getString("target_id"));
                    com.alibaba.fastjson.JSONObject json =
                            com.alibaba.fastjson.JSON.parseObject(rows.getString("payload"));
                    relation.put("label", json.getString("label"));
                    relation.put("text", json.getString("text"));
                    relation.put("sources", json.getJSONArray("sources"));
                    relation.put("inferred", isInferred(json));
                    relations.add(relation);
                }
            }
        }
        result.put("relations", relations);
        result.put("relationCount", relations.size());
        return result;
    }

    /** 按章节标题路径或 data-hash 精确定位章节，不做模糊猜测。 */
    public List<Map<String, Object>> findSectionsByTitle(String keyword, Integer limit) throws SQLException {
        if (keyword == null || keyword.isBlank()) throw new IllegalArgumentException("请提供章节关键词");
        int size = clamp(limit);
        List<Map<String, Object>> result = new ArrayList<>();
        try (PreparedStatement statement = mysql.prepareStatement("SELECT s.id,s.source_ref,s.title,s.title_path,"
                + "l.lesson_id,l.unit_id,l.textbook_id FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=? AND (s.title LIKE ? OR s.title_path LIKE ? OR s.source_ref=?)"
                + " ORDER BY s.ordinal LIMIT ?")) {
            statement.setString(1, runId);
            statement.setString(2, "%" + keyword + "%");
            statement.setString(3, "%" + keyword + "%");
            statement.setString(4, keyword);
            statement.setInt(5, size);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("sectionId", rows.getString("id"));
                    item.put("ref", rows.getString("source_ref"));
                    item.put("title", rows.getString("title"));
                    item.put("titlePath", rows.getString("title_path"));
                    item.put("textbookId", rows.getString("textbook_id"));
                    item.put("unitId", rows.getString("unit_id"));
                    item.put("lessonId", rows.getString("lesson_id"));
                    result.add(item);
                }
            }
        }
        return result;
    }

    private Map<String, Object> getSectionMeta(String sectionId) throws SQLException {
        try (PreparedStatement statement = mysql.prepareStatement("SELECT s.id,s.source_ref,s.title,s.level,"
                + "s.title_path,l.textbook_id,l.unit_id,l.lesson_id FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=? AND s.id=?")) {
            statement.setString(1, runId);
            statement.setString(2, sectionId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) return null;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("sectionId", rows.getString("id"));
                item.put("ref", rows.getString("source_ref"));
                item.put("title", rows.getString("title"));
                item.put("level", rows.getInt("level"));
                item.put("titlePath", rows.getString("title_path"));
                item.put("textbookId", rows.getString("textbook_id"));
                item.put("unitId", rows.getString("unit_id"));
                item.put("lessonId", rows.getString("lesson_id"));
                return item;
            }
        }
    }

    private static Map<String, Object> entitySummary(String id, String payload, String status) {
        com.alibaba.fastjson.JSONObject json = com.alibaba.fastjson.JSON.parseObject(payload);
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("entityId", id);
        item.put("text", json.getString("text"));
        item.put("label", json.getString("label"));
        item.put("description", json.getString("description"));
        item.put("code", json.getString("code"));
        item.put("status", status);
        return item;
    }

    private static boolean isInferred(com.alibaba.fastjson.JSONObject relation) {
        com.alibaba.fastjson.JSONArray sources = relation.getJSONArray("sources");
        if (sources == null) return true;
        for (Object source : sources) {
            if ("editorial_inference".equals(String.valueOf(source))) return true;
        }
        return sources.isEmpty();
    }

    private static int clamp(Integer limit) {
        if (limit == null || limit <= 0) return DEFAULT_LIMIT;
        return Math.min(limit, MAX_LIMIT);
    }

    private static void bind(PreparedStatement statement, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) statement.setObject(i + 1, params.get(i));
    }

    public String knowledgeId() {
        return knowledgeId;
    }

    public String runId() {
        return runId;
    }
}
