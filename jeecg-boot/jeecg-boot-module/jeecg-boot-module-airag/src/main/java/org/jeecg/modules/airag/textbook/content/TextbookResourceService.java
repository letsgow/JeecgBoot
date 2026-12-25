package org.jeecg.modules.airag.textbook.content;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 消费端 AI 资源统一只读加载服务（配合 PortalLoginVerifier 学习凭证使用）。
 *
 * <p>核心约束：</p>
 * <ul>
 *   <li>严格受教材启用状态（{@code textbook_books.enabled}）与模块开关（{@code meta_json.enabledModules}）控制；</li>
 *   <li>统一按标准模块编码读取 7 类 AI 模块资源，屏蔽底层存储差异；</li>
 *   <li>对播客相对路径按前端一致规则补齐 OSS 绝对播放地址，并关联台词逐字稿。</li>
 * </ul>
 */
@Slf4j
@Service
public class TextbookResourceService {

    public static final String DEFAULT_PODCAST_OSS_BASE =
            "https://fm-ai-book-aisource-review.oss-cn-shenzhen.aliyuncs.com";

    private static final Pattern PODCAST_REL_RE = Pattern.compile(
            "^(?:(?:src/)?config/bookData|textbook-covers)/([^/]+)/podcast/(.+)$");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired
    private TextbookModuleService moduleService;

    @Value("${jeecg.textbook.podcast-oss-base:" + DEFAULT_PODCAST_OSS_BASE + "}")
    private String podcastOssBase = DEFAULT_PODCAST_OSS_BASE;

    public TextbookResourceService() {
    }

    TextbookResourceService(TextbookModuleService moduleService, String podcastOssBase) {
        this.moduleService = moduleService;
        this.podcastOssBase = podcastOssBase == null ? DEFAULT_PODCAST_OSS_BASE : podcastOssBase;
    }

    public static final class ResourceException extends RuntimeException {
        private final int code;

        public ResourceException(int code, String message) {
            super(message);
            this.code = code;
        }

        public int getCode() {
            return code;
        }
    }

    public record DocRecord(String docId, String content, long rev, String updatedAt) {
    }

    /**
     * 按标准模块编码加载消费端只读资源。
     */
    public Map<String, Object> loadResource(Connection conn, String bookId, String module,
                                            String lessonId, String unitId, String podcastId) throws Exception {
        String mod = module == null ? "" : module.trim();
        if (!TextbookModuleService.ALL_MODULE_CODES.contains(mod)) {
            throw new ResourceException(400, "不支持的 AI 模块编码：" + mod);
        }

        TextbookModuleService.BookRow row = loadBookRow(conn, bookId);
        if (row == null) {
            throw new ResourceException(404, "未找到教材：" + bookId);
        }
        if (!row.enabled()) {
            throw new ResourceException(403, "该教材未启用");
        }
        TextbookModuleService.SwitchConfig sw = TextbookModuleService.parseSwitchConfig(row.meta());
        if (!sw.enabledSet().contains(mod)) {
            throw new ResourceException(403, "该教材未开启此 AI 模块：" + mod);
        }

        String lid = trimToNull(lessonId);
        String uid = trimToNull(unitId);
        String pid = trimToNull(podcastId);

        return switch (mod) {
            case TextbookModuleService.MODULE_SELF_LEARNING -> loadSelfLearning(conn, row);
            case TextbookModuleService.MODULE_KNOWLEDGE_CARDS -> loadLessonDoc(conn, row, mod, "card", lid, true);
            case TextbookModuleService.MODULE_KNOWLEDGE_POINTS -> loadLessonDoc(conn, row, mod, "kp", lid, false);
            case TextbookModuleService.MODULE_IDEOLOGICAL -> loadLessonDoc(conn, row, mod, "ideology", lid, false);
            case TextbookModuleService.MODULE_UNIT_GRAPH -> loadUnitGraph(conn, row, uid, lid);
            case TextbookModuleService.MODULE_PODCAST -> loadPodcast(conn, row, lid, pid);
            case TextbookModuleService.MODULE_KNOWLEDGE_GRAPH -> loadKnowledgeGraph(conn, row, lid, uid);
            default -> throw new ResourceException(400, "不支持的 AI 模块编码：" + mod);
        };
    }

    private Map<String, Object> loadSelfLearning(Connection conn, TextbookModuleService.BookRow row) {
        TextbookModuleService.ChatAppBinding chatApp =
                moduleService.loadChatAppBindings(conn, List.of(row.bookId())).get(row.bookId());
        if (chatApp == null) {
            throw new ResourceException(404, "该教材暂未配置可用的 AI 伴学应用");
        }
        Map<String, Object> out = baseEnvelope(row, TextbookModuleService.MODULE_SELF_LEARNING, "chat-app");
        out.put("chatApp", chatApp.toMap());
        Map<String, String> endpoints = new LinkedHashMap<>();
        endpoints.put("chat", "/airag/textbook/chat");
        endpoints.put("sessionOpen", "/airag/textbook/session/open");
        endpoints.put("sessionHistory", "/airag/textbook/session/history");
        endpoints.put("sessionList", "/airag/textbook/session/list");
        endpoints.put("sessionDelete", "/airag/textbook/session/delete");
        endpoints.put("chunk", "/airag/textbook/chunk");
        out.put("endpoints", endpoints);
        return out;
    }

    private Map<String, Object> loadLessonDoc(Connection conn, TextbookModuleService.BookRow row,
                                              String module, String docType, String lessonId,
                                              boolean parseAsJson) throws Exception {
        if (lessonId == null) {
            throw new ResourceException(400, "查询 " + module + " 必须传入 lessonId");
        }
        DocRecord doc = readDoc(conn, row.bookId(), docType, lessonId);
        if (doc == null) {
            throw new ResourceException(404, "未找到该课时的 " + module + " 资源：" + lessonId);
        }
        Map<String, Object> out = baseEnvelope(row, module, parseAsJson ? "json" : "markdown");
        out.put("lessonId", lessonId);
        out.put("rev", doc.rev());
        out.put("updatedAt", doc.updatedAt());
        if (parseAsJson) {
            out.put("data", parseJsonOrRaw(doc.content()));
        } else {
            out.put("content", doc.content());
        }
        return out;
    }

    private Map<String, Object> loadUnitGraph(Connection conn, TextbookModuleService.BookRow row,
                                              String unitId, String lessonId) throws Exception {
        if (unitId != null || lessonId != null) {
            String targetUnitId = unitId != null ? unitId : resolveUnitIdForLesson(row.catalogRaw(), lessonId);
            DocRecord doc = null;
            if (targetUnitId != null) {
                doc = readDoc(conn, row.bookId(), "unitGraph", targetUnitId);
            }
            if (doc == null && unitId == null && lessonId != null) {
                doc = readDoc(conn, row.bookId(), "unitGraph", lessonId);
                if (doc != null) targetUnitId = lessonId;
            }
            if (doc == null) {
                String ref = unitId != null ? unitId : lessonId;
                throw new ResourceException(404, "未找到对应的单元图谱资源：" + ref);
            }
            Map<String, Object> out = baseEnvelope(row, TextbookModuleService.MODULE_UNIT_GRAPH, "json");
            out.put("unitId", targetUnitId);
            if (lessonId != null) out.put("lessonId", lessonId);
            out.put("rev", doc.rev());
            out.put("updatedAt", doc.updatedAt());
            out.put("data", parseJsonOrRaw(doc.content()));
            return out;
        }

        List<DocRecord> all = readDocsByType(conn, row.bookId(), "unitGraph");
        if (all.isEmpty()) {
            throw new ResourceException(404, "该教材暂无单元图谱资源");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (DocRecord d : all) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("unitId", d.docId());
            item.put("rev", d.rev());
            item.put("updatedAt", d.updatedAt());
            item.put("data", parseJsonOrRaw(d.content()));
            items.add(item);
        }
        Map<String, Object> out = baseEnvelope(row, TextbookModuleService.MODULE_UNIT_GRAPH, "json-list");
        out.put("total", items.size());
        out.put("items", items);
        return out;
    }

    private Map<String, Object> loadPodcast(Connection conn, TextbookModuleService.BookRow row,
                                            String lessonId, String podcastId) throws Exception {
        List<DocRecord> transcriptDocs = readDocsByType(conn, row.bookId(), "podcast");
        Map<String, DocRecord> docById = new LinkedHashMap<>();
        for (DocRecord d : transcriptDocs) {
            docById.put(d.docId(), d);
        }

        List<Map<String, Object>> episodes = assemblePodcastEpisodes(
                row.podcastsRaw(), docById, lessonId, podcastId, podcastOssBase);

        if (episodes.isEmpty()) {
            throw new ResourceException(404, "未找到匹配的 AI 播客资源");
        }
        Map<String, Object> out = baseEnvelope(row, TextbookModuleService.MODULE_PODCAST, "podcast");
        if (lessonId != null) out.put("lessonId", lessonId);
        if (podcastId != null) out.put("podcastId", podcastId);
        out.put("total", episodes.size());
        out.put("episodes", episodes);
        return out;
    }

    private Map<String, Object> loadKnowledgeGraph(Connection conn, TextbookModuleService.BookRow row,
                                                   String lessonId, String unitId) throws Exception {
        Map<String, Object> metadata = new LinkedHashMap<>();
        long docVersion = 0;
        String updatedAt = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT metadata::text, doc_version, updated_at FROM public.graph_meta WHERE book_id = ?")) {
            ps.setString(1, row.bookId());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    metadata = TextbookModuleService.parseJsonMap(rs.getString("metadata"));
                    docVersion = rs.getLong("doc_version");
                    updatedAt = formatTs(rs.getTimestamp("updated_at"));
                }
            }
        }

        List<Map<String, Object>> allEntities = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, payload::text, unit_id, lesson_id FROM public.graph_entities "
                        + "WHERE book_id = ? AND deleted_at IS NULL ORDER BY seq, id")) {
            ps.setString(1, row.bookId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> payload = TextbookModuleService.parseJsonMap(rs.getString("payload"));
                    payload.put("id", rs.getString("id"));
                    if (rs.getString("unit_id") != null) payload.putIfAbsent("unit_id", rs.getString("unit_id"));
                    if (rs.getString("lesson_id") != null) payload.putIfAbsent("lesson_id", rs.getString("lesson_id"));
                    allEntities.add(payload);
                }
            }
        }
        if (allEntities.isEmpty()) {
            throw new ResourceException(404, "该教材暂无全书知识图谱资源");
        }

        List<Map<String, Object>> allRelations = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, payload::text, source_id, target_id FROM public.graph_relations "
                        + "WHERE book_id = ? AND deleted_at IS NULL ORDER BY seq, id")) {
            ps.setString(1, row.bookId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> payload = TextbookModuleService.parseJsonMap(rs.getString("payload"));
                    payload.put("id", rs.getString("id"));
                    payload.put("source_id", rs.getString("source_id"));
                    payload.put("target_id", rs.getString("target_id"));
                    allRelations.add(payload);
                }
            }
        }

        List<Map<String, Object>> entities = filterGraphEntities(allEntities, lessonId, unitId);
        List<Map<String, Object>> relations = (lessonId == null && unitId == null)
                ? allRelations
                : filterGraphRelations(allRelations, entities);

        Map<String, Object> out = baseEnvelope(row, TextbookModuleService.MODULE_KNOWLEDGE_GRAPH, "graph");
        if (lessonId != null) out.put("lessonId", lessonId);
        if (unitId != null) out.put("unitId", unitId);
        out.put("scope", lessonId != null ? "lesson" : (unitId != null ? "unit" : "book"));
        out.put("docVersion", docVersion);
        out.put("updatedAt", updatedAt);
        out.put("metadata", metadata);
        out.put("entityCount", entities.size());
        out.put("relationCount", relations.size());
        out.put("entities", entities);
        out.put("relations", relations);
        return out;
    }

    /** 组装并过滤播客列表，补齐 OSS 绝对播放地址与逐字稿（纯逻辑，便于单元测试）。 */
    static List<Map<String, Object>> assemblePodcastEpisodes(Object podcastsRaw,
                                                             Map<String, DocRecord> docById,
                                                             String lessonId, String podcastId,
                                                             String ossBase) {
        List<?> rawList = extractPodcastList(podcastsRaw);
        List<Map<String, Object>> out = new ArrayList<>();

        if (!rawList.isEmpty()) {
            for (Object item : rawList) {
                if (!(item instanceof Map<?, ?> m)) continue;
                String epId = firstNonBlank(m.get("id"));
                String epLessonId = firstNonBlank(m.get("lessonid"), m.get("lessonId"), m.get("lesson_id"));
                if (podcastId != null && !podcastId.equals(epId)) continue;
                if (lessonId != null && !lessonId.equals(epLessonId)) continue;

                Map<String, Object> ep = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : m.entrySet()) {
                    if (entry.getKey() != null) {
                        ep.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                }
                String audioUrl = resolvePodcastOssUrl(firstNonBlank(m.get("audioUrl")), ossBase);
                String coverUrl = resolvePodcastOssUrl(firstNonBlank(m.get("cover")), ossBase);
                String srtUrl = resolvePodcastOssUrl(firstNonBlank(m.get("srtfile")), ossBase);
                if (audioUrl != null) ep.put("audioOssUrl", audioUrl);
                if (coverUrl != null) ep.put("coverOssUrl", coverUrl);
                if (srtUrl != null) ep.put("srtOssUrl", srtUrl);

                DocRecord transcriptDoc = null;
                if (epId != null) transcriptDoc = docById.get(epId);
                if (transcriptDoc == null && epLessonId != null) transcriptDoc = docById.get(epLessonId);
                if (transcriptDoc != null) {
                    ep.put("transcript", parseJsonOrRaw(transcriptDoc.content()));
                    ep.put("transcriptRev", transcriptDoc.rev());
                    ep.put("transcriptUpdatedAt", transcriptDoc.updatedAt());
                }
                out.add(ep);
            }
            return out;
        }

        // 兜底：若 textbook_books.podcasts_json 为空，回落直接读取 content_documents(type='podcast')
        for (DocRecord d : docById.values()) {
            if (podcastId != null && !podcastId.equals(d.docId())) continue;
            if (lessonId != null && !lessonId.equals(d.docId())) continue;
            Map<String, Object> ep = new LinkedHashMap<>();
            ep.put("id", d.docId());
            if (d.docId().length() >= 10) ep.put("lessonid", d.docId());
            ep.put("transcript", parseJsonOrRaw(d.content()));
            ep.put("transcriptRev", d.rev());
            ep.put("transcriptUpdatedAt", d.updatedAt());
            out.add(ep);
        }
        return out;
    }

    /** 将 podcasts_json 中的相对路径翻译为 OSS 绝对地址，逻辑与前端 podcastAsset.js 保持一致。 */
    static String resolvePodcastOssUrl(String rawPath, String ossBase) {
        if (rawPath == null || rawPath.isBlank()) return null;
        String trimmed = rawPath.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("//")) {
            return trimmed;
        }
        String base = (ossBase == null || ossBase.isBlank()) ? DEFAULT_PODCAST_OSS_BASE : ossBase.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);

        String noLead = trimmed.replaceFirst("^/+", "");
        Matcher m = PODCAST_REL_RE.matcher(noLead);
        if (!m.matches()) return null;
        String bid = encodeSegment(m.group(1));
        String[] parts = m.group(2).split("/");
        StringBuilder encodedRest = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) encodedRest.append('/');
            encodedRest.append(encodeSegment(parts[i]));
        }
        return base + "/bookData/" + bid + "/podcast/" + encodedRest;
    }

    /** 根据 catalog_json 反查某个 lessonId 所属的 unitId（供 unit-graph 按课时查询）。 */
    static String resolveUnitIdForLesson(Object catalogRaw, String lessonId) {
        if (catalogRaw == null || lessonId == null || lessonId.isBlank()) return null;
        Map<String, List<String>> unitToLessons =
                TextbookModuleService.parseCatalogUnitLessons(catalogRaw, new LinkedHashMap<>());
        for (Map.Entry<String, List<String>> entry : unitToLessons.entrySet()) {
            if (entry.getValue().contains(lessonId)) {
                return entry.getKey();
            }
        }
        return null;
    }

    static List<Map<String, Object>> filterGraphEntities(List<Map<String, Object>> entities,
                                                         String lessonId, String unitId) {
        if (lessonId == null && unitId == null) return entities;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> e : entities) {
            String eLesson = firstNonBlank(e.get("lesson_id"), e.get("lessonId"));
            String eUnit = firstNonBlank(e.get("unit_id"), e.get("unitId"));
            if (lessonId != null && !lessonId.equals(eLesson)) continue;
            if (unitId != null && !unitId.equals(eUnit)) continue;
            out.add(e);
        }
        return out;
    }

    static List<Map<String, Object>> filterGraphRelations(List<Map<String, Object>> relations,
                                                          List<Map<String, Object>> keptEntities) {
        Set<String> keptIds = new LinkedHashSet<>();
        for (Map<String, Object> e : keptEntities) {
            String id = firstNonBlank(e.get("id"));
            if (id != null) keptIds.add(id);
        }
        if (keptIds.isEmpty()) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : relations) {
            String src = firstNonBlank(r.get("source_id"));
            String dst = firstNonBlank(r.get("target_id"));
            if (src != null && dst != null && keptIds.contains(src) && keptIds.contains(dst)) {
                out.add(r);
            }
        }
        return out;
    }

    private TextbookModuleService.BookRow loadBookRow(Connection conn, String bookId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT book_id, title, enabled, meta_json::text, catalog_json::text, podcasts_json::text "
                        + "FROM public.textbook_books WHERE book_id = ?")) {
            ps.setString(1, bookId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new TextbookModuleService.BookRow(
                        rs.getString("book_id"),
                        rs.getString("title") == null ? "" : rs.getString("title"),
                        rs.getBoolean("enabled"),
                        TextbookModuleService.parseJsonMap(rs.getString("meta_json")),
                        parseJsonObject(rs.getString("catalog_json")),
                        parseJsonObject(rs.getString("podcasts_json"))
                );
            }
        }
    }

    private DocRecord readDoc(Connection conn, String bookId, String type, String docId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT doc_id, payload->>'text' AS content, rev, updated_at "
                        + "FROM public.content_documents "
                        + "WHERE book_id = ? AND type = ? AND doc_id = ? AND deleted_at IS NULL")) {
            ps.setString(1, bookId);
            ps.setString(2, type);
            ps.setString(3, docId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new DocRecord(
                        rs.getString("doc_id"),
                        rs.getString("content"),
                        rs.getLong("rev"),
                        formatTs(rs.getTimestamp("updated_at"))
                );
            }
        }
    }

    private List<DocRecord> readDocsByType(Connection conn, String bookId, String type) throws Exception {
        List<DocRecord> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT doc_id, payload->>'text' AS content, rev, updated_at "
                        + "FROM public.content_documents "
                        + "WHERE book_id = ? AND type = ? AND deleted_at IS NULL ORDER BY doc_id")) {
            ps.setString(1, bookId);
            ps.setString(2, type);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new DocRecord(
                            rs.getString("doc_id"),
                            rs.getString("content"),
                            rs.getLong("rev"),
                            formatTs(rs.getTimestamp("updated_at"))
                    ));
                }
            }
        }
        return list;
    }

    private static Map<String, Object> baseEnvelope(TextbookModuleService.BookRow row, String module, String format) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bookId", row.bookId());
        out.put("title", row.title());
        out.put("module", module);
        out.put("format", format);
        return out;
    }

    private static List<?> extractPodcastList(Object podcastsRaw) {
        if (podcastsRaw instanceof List<?> list) return list;
        if (podcastsRaw instanceof Map<?, ?> m && m.get("podcasts") instanceof List<?> list) return list;
        return Collections.emptyList();
    }

    private static Object parseJsonOrRaw(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return MAPPER.readValue(raw, new TypeReference<>() {
            });
        } catch (Exception e) {
            return raw;
        }
    }

    private static Object parseJsonObject(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return MAPPER.readValue(raw, Object.class);
        } catch (Exception e) {
            return null;
        }
    }

    private static String encodeSegment(String seg) {
        return URLEncoder.encode(seg, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String firstNonBlank(Object... vals) {
        for (Object v : vals) {
            if (v != null) {
                String s = String.valueOf(v).trim();
                if (!s.isEmpty()) return s;
            }
        }
        return null;
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String formatTs(Timestamp ts) {
        return ts == null ? null : ts.toInstant().toString();
    }
}
