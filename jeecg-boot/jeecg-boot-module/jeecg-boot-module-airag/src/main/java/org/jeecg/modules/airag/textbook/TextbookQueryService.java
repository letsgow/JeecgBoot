package org.jeecg.modules.airag.textbook;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    private final Connection mysql;
    private final String knowledgeId;
    private final String runId;

    public TextbookQueryService(Connection mysql, String knowledgeId, String runId) {
        this.mysql = mysql;
        this.knowledgeId = knowledgeId;
        this.runId = runId;
    }

    /** 目录树：按课时或父节点分页读取标题节点，不含正文。 */
    public List<Map<String, Object>> listOutline(String lessonId, String parentId, Integer limit) throws SQLException {
        int size = clamp(limit);
        StringBuilder sql = new StringBuilder("SELECT s.id,s.data_hash,s.title,s.level,s.parent_id,s.ordinal,"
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
                    item.put("dataHash", rows.getString("data_hash"));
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
        try (PreparedStatement statement = mysql.prepareStatement("SELECT s.id,s.data_hash,s.title,s.level,"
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
                result.put("dataHash", rows.getString("data_hash"));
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
        try (PreparedStatement statement = mysql.prepareStatement("SELECT s.id,s.data_hash,s.title,s.title_path,"
                + "l.lesson_id,l.unit_id,l.textbook_id FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=? AND (s.title LIKE ? OR s.title_path LIKE ? OR s.data_hash=?)"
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
                    item.put("dataHash", rows.getString("data_hash"));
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
        try (PreparedStatement statement = mysql.prepareStatement("SELECT s.id,s.data_hash,s.title,s.level,"
                + "s.title_path,l.textbook_id,l.unit_id,l.lesson_id FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=? AND s.id=?")) {
            statement.setString(1, runId);
            statement.setString(2, sectionId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) return null;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("sectionId", rows.getString("id"));
                item.put("dataHash", rows.getString("data_hash"));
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
