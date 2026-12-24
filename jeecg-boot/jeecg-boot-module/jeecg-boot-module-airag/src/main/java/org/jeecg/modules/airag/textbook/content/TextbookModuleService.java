package org.jeecg.modules.airag.textbook.content;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * 教材 AI 资源上线模块聚合与开关配置服务。
 *
 * <p>核心判定口径：<b>库里有数据 + 开关打开 = 已上线</b>（且整本书 {@code textbook_books.enabled = true}）。
 * 模块级开关持久化在 {@code textbook_books.meta_json.enabledModules}，无需变更表结构：</p>
 * <ul>
 *   <li>若 {@code meta_json} 未显式配置 {@code enabledModules} 键，视为默认全开（兼容已有历史教材）；</li>
 *   <li>一旦管理员保存过 {@code enabledModules}（含空数组 {@code []}），严格按配置生效。</li>
 * </ul>
 */
@Slf4j
@Service
public class TextbookModuleService {

    public static final String MODULE_SELF_LEARNING = "self-learning";
    public static final String MODULE_KNOWLEDGE_CARDS = "knowledge-cards";
    public static final String MODULE_KNOWLEDGE_POINTS = "knowledge-points";
    public static final String MODULE_IDEOLOGICAL = "ideological";
    public static final String MODULE_PODCAST = "podcast";
    public static final String MODULE_KNOWLEDGE_GRAPH = "knowledge-graph";
    public static final String MODULE_UNIT_GRAPH = "unit-graph";

    public record ModuleDef(String code, String name, String scope, String docType) {
    }

    public static final List<ModuleDef> MODULE_DEFS = List.of(
            new ModuleDef(MODULE_SELF_LEARNING, "AI伴学问答", "book", null),
            new ModuleDef(MODULE_KNOWLEDGE_CARDS, "知识卡片", "lesson", "card"),
            new ModuleDef(MODULE_KNOWLEDGE_POINTS, "核心知识点", "lesson", "kp"),
            new ModuleDef(MODULE_IDEOLOGICAL, "课程思政", "lesson", "ideology"),
            new ModuleDef(MODULE_PODCAST, "AI播客", "lesson", "podcast"),
            new ModuleDef(MODULE_KNOWLEDGE_GRAPH, "全书知识图谱", "lesson", null),
            new ModuleDef(MODULE_UNIT_GRAPH, "单元图谱", "lesson", "unitGraph")
    );

    public static final List<String> ALL_MODULE_CODES = MODULE_DEFS.stream().map(ModuleDef::code).toList();
    private static final Set<String> ALLOWED_MODULE_SET = new LinkedHashSet<>(ALL_MODULE_CODES);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public record ChatAppBinding(String appId, String appName, String knowledgeId, String importId) {
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("appId", appId);
            m.put("appName", appName);
            m.put("knowledgeId", knowledgeId);
            m.put("importId", importId);
            return m;
        }
    }

    public record SwitchConfig(boolean configured, List<String> enabledModules) {
        Set<String> enabledSet() {
            return new LinkedHashSet<>(enabledModules);
        }
    }

    /** 校验并规范化前端/接口传入的模块开关列表（按标准顺序去重；遇到未知编码抛 IllegalArgumentException）。 */
    public static List<String> normalizeModuleCodes(Object raw) {
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof Collection<?> col)) {
            throw new IllegalArgumentException("enabledModules 必须是模块编码数组");
        }
        Set<String> picked = new LinkedHashSet<>();
        for (Object item : col) {
            String code = item == null ? "" : String.valueOf(item).trim();
            if (code.isEmpty()) continue;
            if (!ALLOWED_MODULE_SET.contains(code)) {
                throw new IllegalArgumentException("不支持的 AI 模块编码：" + code);
            }
            picked.add(code);
        }
        List<String> ordered = new ArrayList<>();
        for (String code : ALL_MODULE_CODES) {
            if (picked.contains(code)) ordered.add(code);
        }
        return ordered;
    }

    /** 从 textbook_books.meta_json 解析开关配置；未含 enabledModules 键时默认全开以兼容历史数据。 */
    public static SwitchConfig parseSwitchConfig(Map<String, Object> meta) {
        if (meta == null || !meta.containsKey("enabledModules") || meta.get("enabledModules") == null) {
            return new SwitchConfig(false, new ArrayList<>(ALL_MODULE_CODES));
        }
        Object raw = meta.get("enabledModules");
        if (!(raw instanceof Collection<?> col)) {
            return new SwitchConfig(false, new ArrayList<>(ALL_MODULE_CODES));
        }
        Set<String> picked = new LinkedHashSet<>();
        for (Object item : col) {
            String code = item == null ? "" : String.valueOf(item).trim();
            if (ALLOWED_MODULE_SET.contains(code)) {
                picked.add(code);
            }
        }
        List<String> ordered = new ArrayList<>();
        for (String code : ALL_MODULE_CODES) {
            if (picked.contains(code)) ordered.add(code);
        }
        return new SwitchConfig(true, ordered);
    }

    /** 查询单本教材的 AI 模块上线详情（可选含课时级分布或指定 lessonId）。 */
    public Map<String, Object> resolveBookModules(Connection conn, String bookId,
                                                  boolean includeLessons, String lessonId) throws Exception {
        BookRow row = loadBookRow(conn, bookId);
        if (row == null) {
            return buildNotFoundResponse(bookId, includeLessons, lessonId);
        }

        Map<String, Long> docCounts = loadDocCounts(conn, List.of(bookId)).getOrDefault(bookId, Collections.emptyMap());
        long graphEntityCount = loadGraphEntityCounts(conn, List.of(bookId)).getOrDefault(bookId, 0L);
        ChatAppBinding chatApp = loadChatAppBindings(conn, List.of(bookId)).get(bookId);

        Map<String, Object> result = assembleBookSummary(row, docCounts, graphEntityCount, chatApp);
        boolean needLessons = includeLessons || (lessonId != null && !lessonId.isBlank());
        if (needLessons) {
            @SuppressWarnings("unchecked")
            List<String> onlineBookModules = (List<String>) result.get("onlineModules");
            Set<String> onlineSet = new LinkedHashSet<>(onlineBookModules);
            Map<String, List<String>> lessonMap = resolveLessonModules(conn, row, onlineSet);
            if (includeLessons) {
                result.put("lessons", lessonMap);
            }
            if (lessonId != null && !lessonId.isBlank()) {
                List<String> hitLessonModules = lessonMap.getOrDefault(lessonId, List.of());
                List<String> merged = new ArrayList<>();
                if (onlineSet.contains(MODULE_SELF_LEARNING)) {
                    merged.add(MODULE_SELF_LEARNING);
                }
                for (String code : hitLessonModules) {
                    if (!merged.contains(code)) merged.add(code);
                }
                Map<String, Object> lessonView = new LinkedHashMap<>();
                lessonView.put("lessonId", lessonId);
                lessonView.put("lessonModules", hitLessonModules);
                lessonView.put("onlineModules", merged);
                result.put("lesson", lessonView);
            }
        }
        return result;
    }

    /** 批量查询多本教材的书籍级 AI 模块上线摘要（书架页专用，避免 N+1 查询）。 */
    public Map<String, Map<String, Object>> resolveBatchModules(Connection conn, List<String> bookIds) throws Exception {
        List<String> uniqueIds = new ArrayList<>(new LinkedHashSet<>(bookIds));
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (uniqueIds.isEmpty()) {
            return out;
        }
        Map<String, BookRow> rows = loadBookRows(conn, uniqueIds);
        Map<String, Map<String, Long>> docCounts = loadDocCounts(conn, uniqueIds);
        Map<String, Long> graphCounts = loadGraphEntityCounts(conn, uniqueIds);
        Map<String, ChatAppBinding> chatApps = loadChatAppBindings(conn, uniqueIds);

        for (String id : uniqueIds) {
            BookRow row = rows.get(id);
            if (row == null) {
                out.put(id, buildNotFoundResponse(id, false, null));
            } else {
                out.put(id, assembleBookSummary(
                        row,
                        docCounts.getOrDefault(id, Collections.emptyMap()),
                        graphCounts.getOrDefault(id, 0L),
                        chatApps.get(id)
                ));
            }
        }
        return out;
    }

    /** 供管理端 /books 列表复用：一次性查询全部书籍对应的伴学应用绑定。 */
    public Map<String, ChatAppBinding> loadChatAppBindings(Connection conn, Collection<String> bookIds) {
        Map<String, ChatAppBinding> result = new LinkedHashMap<>();
        if (bookIds == null || bookIds.isEmpty()) {
            return result;
        }
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(bookIds));
        // 1. 查询 textbook_id -> 已构建完成 (COMPLETE) 的 binding
        Map<String, List<BindingEntry>> bindingsByBook = new LinkedHashMap<>();
        Set<String> allKnowledgeIds = new LinkedHashSet<>();
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        String bindingSql = "SELECT b.textbook_id, b.knowledge_id, b.active_import_id "
                + "FROM public.airag_textbook_binding b "
                + "JOIN public.airag_textbook_import i ON i.id = b.active_import_id "
                + "WHERE i.state = 'COMPLETE' AND b.textbook_id IN (" + placeholders + ")";
        try (PreparedStatement ps = conn.prepareStatement(bindingSql)) {
            for (int i = 0; i < ids.size(); i++) {
                ps.setString(i + 1, ids.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String tbId = rs.getString("textbook_id");
                    String kbId = rs.getString("knowledge_id");
                    String impId = rs.getString("active_import_id");
                    if (tbId != null && kbId != null && !kbId.isBlank()) {
                        bindingsByBook.computeIfAbsent(tbId, k -> new ArrayList<>())
                                .add(new BindingEntry(kbId.trim(), impId));
                        allKnowledgeIds.add(kbId.trim());
                    }
                }
            }
        } catch (SQLException e) {
            log.debug("查询 airag_textbook_binding 跳过或失败: {}", e.getMessage());
            return result;
        }
        if (allKnowledgeIds.isEmpty()) {
            return result;
        }

        // 2. 查询已启用的 chatTextbook 应用，按最近更新/创建时间倒序，精确匹配 knowledge_ids
        Map<String, AppRow> appByKnowledge = new LinkedHashMap<>();
        String appSql = "SELECT id, name, knowledge_ids FROM public.airag_app "
                + "WHERE type = 'chatTextbook' AND status = 'enable' AND knowledge_ids IS NOT NULL "
                + "ORDER BY update_time DESC NULLS LAST, create_time DESC NULLS LAST";
        try (PreparedStatement ps = conn.prepareStatement(appSql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String appId = rs.getString("id");
                String appName = rs.getString("name");
                String rawKbIds = rs.getString("knowledge_ids");
                for (String kb : splitCsv(rawKbIds)) {
                    if (allKnowledgeIds.contains(kb)) {
                        appByKnowledge.putIfAbsent(kb, new AppRow(appId, appName == null ? "" : appName));
                    }
                }
            }
        } catch (SQLException e) {
            log.debug("查询 airag_app 跳过或失败: {}", e.getMessage());
            return result;
        }

        // 3. 关联到每本教材
        for (Map.Entry<String, List<BindingEntry>> entry : bindingsByBook.entrySet()) {
            for (BindingEntry b : entry.getValue()) {
                AppRow app = appByKnowledge.get(b.knowledgeId());
                if (app != null) {
                    result.put(entry.getKey(), new ChatAppBinding(app.appId(), app.appName(), b.knowledgeId(), b.importId()));
                    break;
                }
            }
        }
        return result;
    }

    /** 组装单本书的完整 AI 模块计算结果（纯逻辑，便于单元测试直接覆盖）。 */
    public static Map<String, Object> assembleBookSummary(BookRow row,
                                                          Map<String, Long> docCounts,
                                                          long graphEntityCount,
                                                          ChatAppBinding chatApp) {
        SwitchConfig sw = parseSwitchConfig(row.meta());
        Set<String> enabledSet = sw.enabledSet();
        int podcastMetaCount = countPodcastEntries(row.podcastsRaw());

        List<Map<String, Object>> moduleStates = new ArrayList<>();
        List<String> onlineModules = new ArrayList<>();

        for (ModuleDef def : MODULE_DEFS) {
            long count = switch (def.code()) {
                case MODULE_SELF_LEARNING -> chatApp != null ? 1L : 0L;
                case MODULE_KNOWLEDGE_GRAPH -> graphEntityCount;
                case MODULE_PODCAST -> Math.max(docCounts.getOrDefault("podcast", 0L), podcastMetaCount);
                default -> docCounts.getOrDefault(def.docType(), 0L);
            };
            boolean hasData = count > 0;
            boolean switchEnabled = enabledSet.contains(def.code());
            boolean online = row.enabled() && hasData && switchEnabled;
            if (online) {
                onlineModules.add(def.code());
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", def.code());
            item.put("name", def.name());
            item.put("scope", def.scope());
            item.put("hasData", hasData);
            item.put("switchEnabled", switchEnabled);
            item.put("online", online);
            item.put("count", count);
            if (MODULE_SELF_LEARNING.equals(def.code()) && chatApp != null) {
                item.put("appId", chatApp.appId());
                item.put("appName", chatApp.appName());
                item.put("knowledgeId", chatApp.knowledgeId());
                item.put("importId", chatApp.importId());
            }
            moduleStates.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bookId", row.bookId());
        out.put("title", row.title());
        out.put("exists", true);
        out.put("bookEnabled", row.enabled());
        out.put("switchConfigured", sw.configured());
        out.put("enabledModules", sw.enabledModules());
        out.put("onlineModules", onlineModules);
        out.put("chatApp", (row.enabled() && onlineModules.contains(MODULE_SELF_LEARNING) && chatApp != null)
                ? chatApp.toMap() : null);
        out.put("boundChatApp", chatApp != null ? chatApp.toMap() : null);
        out.put("modules", moduleStates);
        return out;
    }

    /** 保存单本教材的 AI 模块开关配置（仅更新 meta_json.enabledModules，不丢失 meta_json 其他字段）。 */
    public Map<String, Object> saveBookModuleSwitches(Connection conn, String bookId,
                                                      List<String> enabledModules, String actorId) throws Exception {
        BookRow row = loadBookRow(conn, bookId);
        if (row == null) {
            throw new IllegalArgumentException("未找到教材：" + bookId);
        }
        Map<String, Object> mergedMeta = new LinkedHashMap<>(row.meta());
        mergedMeta.put("enabledModules", enabledModules);
        String metaJson = MAPPER.writeValueAsString(mergedMeta);

        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE public.textbook_books SET meta_json = ?::jsonb, updated_by = ?, updated_at = now() "
                        + "WHERE book_id = ?")) {
            ps.setString(1, metaJson);
            ps.setString(2, actorId);
            ps.setString(3, bookId);
            ps.executeUpdate();
        }
        return resolveBookModules(conn, bookId, false, null);
    }

    private Map<String, List<String>> resolveLessonModules(Connection conn, BookRow row,
                                                           Set<String> onlineBookModules) throws Exception {
        Map<String, Set<String>> hitsByLesson = new LinkedHashMap<>();
        if (!row.enabled() || onlineBookModules.isEmpty()) {
            return Collections.emptyMap();
        }

        // 先按目录顺序初始化课时 key，保证输出顺序与教材目录一致
        Map<String, List<String>> unitToLessons = parseCatalogUnitLessons(row.catalogRaw(), hitsByLesson);

        // 1. content_documents（card / kp / ideology / podcast / unitGraph）
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT type, doc_id FROM public.content_documents "
                        + "WHERE book_id = ? AND deleted_at IS NULL ORDER BY doc_id")) {
            ps.setString(1, row.bookId());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String type = rs.getString("type");
                    String docId = rs.getString("doc_id");
                    if (docId == null || docId.isBlank() || "global".equalsIgnoreCase(docId)) continue;
                    switch (type) {
                        case "card" -> addLessonHit(hitsByLesson, docId, MODULE_KNOWLEDGE_CARDS, onlineBookModules);
                        case "kp" -> addLessonHit(hitsByLesson, docId, MODULE_KNOWLEDGE_POINTS, onlineBookModules);
                        case "ideology" -> addLessonHit(hitsByLesson, docId, MODULE_IDEOLOGICAL, onlineBookModules);
                        case "unitGraph" -> {
                            List<String> expanded = unitToLessons.get(docId);
                            if (expanded != null && !expanded.isEmpty()) {
                                for (String lid : expanded) {
                                    addLessonHit(hitsByLesson, lid, MODULE_UNIT_GRAPH, onlineBookModules);
                                }
                            } else {
                                addLessonHit(hitsByLesson, docId, MODULE_UNIT_GRAPH, onlineBookModules);
                            }
                        }
                        case "podcast" -> {
                            // 仅当 docId 本身就是课时 ID（非 1/2/9 这类短序号）时直接映射；标准映射见下面 podcasts_json
                            if (docId.length() >= 10) {
                                addLessonHit(hitsByLesson, docId, MODULE_PODCAST, onlineBookModules);
                            }
                        }
                        default -> {
                        }
                    }
                }
            }
        }

        // 2. podcasts_json 里的 lessonid / lessonId 映射
        if (onlineBookModules.contains(MODULE_PODCAST)) {
            for (String lid : extractPodcastLessonIds(row.podcastsRaw())) {
                addLessonHit(hitsByLesson, lid, MODULE_PODCAST, onlineBookModules);
            }
        }

        // 3. graph_entities.lesson_id 映射
        if (onlineBookModules.contains(MODULE_KNOWLEDGE_GRAPH)) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT DISTINCT lesson_id FROM public.graph_entities "
                            + "WHERE book_id = ? AND deleted_at IS NULL AND lesson_id IS NOT NULL AND lesson_id <> ''")) {
                ps.setString(1, row.bookId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        addLessonHit(hitsByLesson, rs.getString("lesson_id"), MODULE_KNOWLEDGE_GRAPH, onlineBookModules);
                    }
                }
            }
        }

        Map<String, List<String>> ordered = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : hitsByLesson.entrySet()) {
            List<String> mods = new ArrayList<>();
            for (String code : ALL_MODULE_CODES) {
                if (e.getValue().contains(code)) mods.add(code);
            }
            if (!mods.isEmpty()) {
                ordered.put(e.getKey(), mods);
            }
        }
        return ordered;
    }

    private static void addLessonHit(Map<String, Set<String>> map, String lessonId,
                                     String moduleCode, Set<String> onlineBookModules) {
        if (lessonId == null || lessonId.isBlank() || !onlineBookModules.contains(moduleCode)) return;
        map.computeIfAbsent(lessonId.trim(), k -> new LinkedHashSet<>()).add(moduleCode);
    }

    static Map<String, List<String>> parseCatalogUnitLessons(Object catalogRaw,
                                                             Map<String, Set<String>> orderedLessons) {
        Map<String, List<String>> unitToLessons = new LinkedHashMap<>();
        if (catalogRaw == null) return unitToLessons;
        List<?> units = null;
        if (catalogRaw instanceof Map<?, ?> map && map.get("unitList") instanceof List<?> ul) {
            units = ul;
        } else if (catalogRaw instanceof List<?> list) {
            units = list;
        }
        if (units == null) return unitToLessons;
        for (Object uObj : units) {
            if (!(uObj instanceof Map<?, ?> u)) continue;
            String uid = u.get("id") == null ? "" : String.valueOf(u.get("id")).trim();
            List<String> lids = new ArrayList<>();
            if (u.get("lessonList") instanceof List<?> lessons) {
                for (Object lObj : lessons) {
                    if (!(lObj instanceof Map<?, ?> l)) continue;
                    String lid = l.get("id") == null ? "" : String.valueOf(l.get("id")).trim();
                    if (!lid.isEmpty()) {
                        lids.add(lid);
                        orderedLessons.computeIfAbsent(lid, k -> new LinkedHashSet<>());
                    }
                }
            }
            if (!uid.isEmpty()) {
                unitToLessons.put(uid, lids);
            }
        }
        return unitToLessons;
    }

    static Set<String> extractPodcastLessonIds(Object podcastsRaw) {
        Set<String> lids = new LinkedHashSet<>();
        List<?> list = podcastList(podcastsRaw);
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) continue;
            Object v = m.get("lessonid");
            if (v == null) v = m.get("lessonId");
            if (v == null) v = m.get("lesson_id");
            if (v != null && !String.valueOf(v).isBlank()) {
                lids.add(String.valueOf(v).trim());
            }
        }
        return lids;
    }

    static int countPodcastEntries(Object podcastsRaw) {
        return podcastList(podcastsRaw).size();
    }

    private static List<?> podcastList(Object podcastsRaw) {
        if (podcastsRaw instanceof List<?> list) return list;
        if (podcastsRaw instanceof Map<?, ?> m && m.get("podcasts") instanceof List<?> list) return list;
        return Collections.emptyList();
    }

    static List<String> splitCsv(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) out.add(trimmed);
        }
        return out;
    }

    private static Map<String, Object> buildNotFoundResponse(String bookId, boolean includeLessons, String lessonId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bookId", bookId);
        out.put("title", "");
        out.put("exists", false);
        out.put("bookEnabled", false);
        out.put("switchConfigured", false);
        out.put("enabledModules", List.of());
        out.put("onlineModules", List.of());
        out.put("chatApp", null);
        out.put("boundChatApp", null);
        out.put("modules", List.of());
        if (includeLessons) out.put("lessons", Collections.emptyMap());
        if (lessonId != null && !lessonId.isBlank()) {
            out.put("lesson", Map.of("lessonId", lessonId, "lessonModules", List.of(), "onlineModules", List.of()));
        }
        return out;
    }

    private BookRow loadBookRow(Connection conn, String bookId) throws Exception {
        return loadBookRows(conn, List.of(bookId)).get(bookId);
    }

    private Map<String, BookRow> loadBookRows(Connection conn, List<String> bookIds) throws Exception {
        Map<String, BookRow> out = new LinkedHashMap<>();
        if (bookIds.isEmpty()) return out;
        String placeholders = String.join(",", Collections.nCopies(bookIds.size(), "?"));
        String sql = "SELECT book_id, title, enabled, meta_json::text, catalog_json::text, podcasts_json::text "
                + "FROM public.textbook_books WHERE book_id IN (" + placeholders + ")";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < bookIds.size(); i++) {
                ps.setString(i + 1, bookIds.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String bid = rs.getString("book_id");
                    out.put(bid, new BookRow(
                            bid,
                            rs.getString("title") == null ? "" : rs.getString("title"),
                            rs.getBoolean("enabled"),
                            parseJsonMap(rs.getString("meta_json")),
                            parseJsonObject(rs.getString("catalog_json")),
                            parseJsonObject(rs.getString("podcasts_json"))
                    ));
                }
            }
        }
        return out;
    }

    private Map<String, Map<String, Long>> loadDocCounts(Connection conn, List<String> bookIds) throws SQLException {
        Map<String, Map<String, Long>> out = new LinkedHashMap<>();
        if (bookIds.isEmpty()) return out;
        String placeholders = String.join(",", Collections.nCopies(bookIds.size(), "?"));
        String sql = "SELECT book_id, type, COUNT(*) AS cnt FROM public.content_documents "
                + "WHERE deleted_at IS NULL AND book_id IN (" + placeholders + ") GROUP BY book_id, type";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < bookIds.size(); i++) {
                ps.setString(i + 1, bookIds.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.computeIfAbsent(rs.getString("book_id"), k -> new LinkedHashMap<>())
                            .put(rs.getString("type"), rs.getLong("cnt"));
                }
            }
        }
        return out;
    }

    private Map<String, Long> loadGraphEntityCounts(Connection conn, List<String> bookIds) throws SQLException {
        Map<String, Long> out = new LinkedHashMap<>();
        if (bookIds.isEmpty()) return out;
        String placeholders = String.join(",", Collections.nCopies(bookIds.size(), "?"));
        String sql = "SELECT book_id, COUNT(*) AS cnt FROM public.graph_entities "
                + "WHERE deleted_at IS NULL AND book_id IN (" + placeholders + ") GROUP BY book_id";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < bookIds.size(); i++) {
                ps.setString(i + 1, bookIds.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString("book_id"), rs.getLong("cnt"));
                }
            }
        }
        return out;
    }

    public static Map<String, Object> parseJsonMap(String raw) {
        if (raw == null || raw.isBlank()) return new LinkedHashMap<>();
        try {
            Map<String, Object> parsed = MAPPER.readValue(raw, new TypeReference<>() {
            });
            return parsed != null ? new LinkedHashMap<>(parsed) : new LinkedHashMap<>();
        } catch (Exception e) {
            return new LinkedHashMap<>();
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

    private record BindingEntry(String knowledgeId, String importId) {
    }

    private record AppRow(String appId, String appName) {
    }

    public record BookRow(String bookId, String title, boolean enabled,
                          Map<String, Object> meta, Object catalogRaw, Object podcastsRaw) {
    }
}
