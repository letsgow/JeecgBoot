package org.jeecg.modules.airag.textbook.content;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.config.shiro.IgnoreAuth;
import org.jeecg.modules.airag.textbook.PortalLoginVerifier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 教材五类衍生内容统一管理与查看/编辑接口。
 *
 * <p>覆盖：思政（ideology）、知识点（kp）、知识卡片（card）、播客台词（podcast）、单元图谱（unitGraph），
 * 以及教材目录与播客元数据（textbook_books）。</p>
 */
@Slf4j
@Tag(name = "教材衍生内容", description = "思政、知识点、知识卡片、播客台词、单元图谱五类教材衍生内容的查看与编辑，"
        + "以及教材元数据（textbook_books）、AI 模块开关、内容版本与回滚。")
@RestController
@RequestMapping("/airag/textbook/content")
public class TextbookContentController {

    private static final Set<String> ALLOWED_TYPES = Set.of("kp", "ideology", "card", "unitGraph", "podcast");
    private static final Set<String> JSON_TYPES = Set.of("card", "unitGraph", "podcast");
    private static final Pattern BOOK_ID_RE = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern DOC_ID_RE = Pattern.compile("^[A-Za-z0-9_.-]{1,80}$");
    private static final int MAX_BATCH_FILES = 2000;

    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    private TextbookPgClient pg;

    @Autowired
    private TextbookModuleService moduleService;

    @Autowired
    private TextbookResourceService resourceService;

    @Autowired
    private PortalLoginVerifier portalLoginVerifier;

    @IgnoreAuth
    @Operation(summary = "健康检查", description = "检查 PostgreSQL 连接是否可用。")
    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        return Result.OK(pg.health());
    }

    /** 获取全部教材及每本书各类型内容统计 */
    @Operation(summary = "教材列表与内容统计", description = "返回全部教材，并附带每本书五类内容与知识图谱的数量统计、"
            + "AI 模块上线摘要与绑定问答应用。")
    @GetMapping("/books")
    public Result<List<Map<String, Object>>> books() {
        try {
            List<Map<String, Object>> list = pg.withConnection(conn -> {
                Map<String, Map<String, Long>> counts = new LinkedHashMap<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT book_id, type, COUNT(*) AS cnt FROM public.content_documents "
                                + "WHERE deleted_at IS NULL GROUP BY book_id, type");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        counts.computeIfAbsent(rs.getString("book_id"), k -> new LinkedHashMap<>())
                                .put(rs.getString("type"), rs.getLong("cnt"));
                    }
                }
                Map<String, Long> graphCounts = new LinkedHashMap<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT book_id, COUNT(*) AS cnt FROM public.graph_entities "
                                + "WHERE deleted_at IS NULL GROUP BY book_id");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        graphCounts.put(rs.getString("book_id"), rs.getLong("cnt"));
                    }
                }

                List<Map<String, Object>> books = new ArrayList<>();
                List<String> allBookIds = new ArrayList<>();
                Map<String, TextbookModuleService.BookRow> rowById = new LinkedHashMap<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT book_id, title, subtitle, description, cover, author, category, "
                                + "meta_json::text, podcasts_json::text, enabled, updated_at "
                                + "FROM public.textbook_books ORDER BY book_id");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String bookId = rs.getString("book_id");
                        allBookIds.add(bookId);
                        Map<String, Object> meta = TextbookModuleService.parseJsonMap(rs.getString("meta_json"));
                        Object podcasts = parseJson(rs.getString("podcasts_json"), Object.class);
                        boolean bookEnabled = rs.getBoolean("enabled");
                        String title = rs.getString("title");
                        rowById.put(bookId, new TextbookModuleService.BookRow(
                                bookId, title == null ? "" : title, bookEnabled, meta, null, podcasts));

                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("id", bookId);
                        item.put("bookId", bookId);
                        item.put("title", title);
                        item.put("subtitle", rs.getString("subtitle"));
                        item.put("description", rs.getString("description"));
                        item.put("cover", rs.getString("cover"));
                        item.put("author", rs.getString("author"));
                        item.put("category", rs.getString("category"));
                        item.put("enabled", bookEnabled);
                        item.put("updatedAt", formatTs(rs.getTimestamp("updated_at")));
                        Map<String, Long> typeCounts = new LinkedHashMap<>();
                        Map<String, Long> raw = counts.getOrDefault(bookId, Collections.emptyMap());
                        for (String t : List.of("kp", "ideology", "card", "podcast", "unitGraph")) {
                            typeCounts.put(t, raw.getOrDefault(t, 0L));
                        }
                        typeCounts.put("graph", graphCounts.getOrDefault(bookId, 0L) > 0 ? 1L : 0L);
                        item.put("counts", typeCounts);
                        item.put("graphEntityCount", graphCounts.getOrDefault(bookId, 0L));
                        books.add(item);
                    }
                }
                Map<String, TextbookModuleService.ChatAppBinding> chatApps =
                        moduleService.loadChatAppBindings(conn, allBookIds);
                for (Map<String, Object> item : books) {
                    String bid = String.valueOf(item.get("bookId"));
                    TextbookModuleService.BookRow row = rowById.get(bid);
                    Map<String, Object> summary = TextbookModuleService.assembleBookSummary(
                            row,
                            counts.getOrDefault(bid, Collections.emptyMap()),
                            graphCounts.getOrDefault(bid, 0L),
                            chatApps.get(bid)
                    );
                    item.put("switchConfigured", summary.get("switchConfigured"));
                    item.put("enabledModules", summary.get("enabledModules"));
                    item.put("onlineModules", summary.get("onlineModules"));
                    item.put("chatApp", summary.get("chatApp"));
                    item.put("boundChatApp", summary.get("boundChatApp"));
                    item.put("modules", summary.get("modules"));
                }
                return books;
            });
            return Result.OK(list);
        } catch (Exception e) {
            log.error("查询教材列表失败", e);
            return Result.error("查询教材列表失败：" + e.getMessage());
        }
    }

    /** 获取单本教材的目录与播客元数据 */
    @Operation(summary = "单本教材详情", description = "返回教材元数据、目录 catalog、播客元数据与 AI 模块上线摘要。")
    @GetMapping("/book")
    public Result<Map<String, Object>> book(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId) {
        if (!BOOK_ID_RE.matcher(bookId).matches()) {
            return Result.error("非法的教材 ID");
        }
        try {
            Map<String, Object> detail = pg.withConnection(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT book_id, title, subtitle, description, cover, author, category, "
                                + "meta_json::text, catalog_json::text, podcasts_json::text, enabled, updated_at "
                                + "FROM public.textbook_books WHERE book_id = ?")) {
                    ps.setString(1, bookId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) return null;
                        Map<String, Object> out = new LinkedHashMap<>();
                        out.put("id", rs.getString("book_id"));
                        out.put("bookId", rs.getString("book_id"));
                        out.put("title", rs.getString("title"));
                        out.put("subtitle", rs.getString("subtitle"));
                        out.put("description", rs.getString("description"));
                        out.put("cover", rs.getString("cover"));
                        out.put("author", rs.getString("author"));
                        out.put("category", rs.getString("category"));
                        out.put("enabled", rs.getBoolean("enabled"));
                        out.put("meta", parseJson(rs.getString("meta_json"), Map.class));
                        out.put("catalog", parseJson(rs.getString("catalog_json"), Object.class));
                        out.put("podcasts", parseJson(rs.getString("podcasts_json"), Object.class));
                        out.put("updatedAt", formatTs(rs.getTimestamp("updated_at")));
                        Map<String, Object> modSummary = moduleService.resolveBookModules(conn, bookId, false, null);
                        out.put("switchConfigured", modSummary.get("switchConfigured"));
                        out.put("enabledModules", modSummary.get("enabledModules"));
                        out.put("onlineModules", modSummary.get("onlineModules"));
                        out.put("chatApp", modSummary.get("chatApp"));
                        out.put("boundChatApp", modSummary.get("boundChatApp"));
                        out.put("modules", modSummary.get("modules"));
                        return out;
                    }
                }
            });
            if (detail == null) return Result.error("未找到教材：" + bookId);
            return Result.OK(detail);
        } catch (Exception e) {
            log.error("查询教材详情失败", e);
            return Result.error("查询教材详情失败：" + e.getMessage());
        }
    }

    /** 管理员新增或更新教材元数据（含可选 catalog / podcasts JSON） */
    @Operation(summary = "保存教材元数据", description = "管理员新增或更新教材元数据，可同时提交 catalog 与 podcasts JSON；"
            + "仅管理员可调用。")
    @PutMapping("/book")
    public Result<Map<String, Object>> saveBook(@RequestBody Map<String, Object> body) {
        TextbookPgClient.Actor actor = pg.currentActor();
        if (!actor.admin()) return Result.error(403, "仅管理员可维护教材信息");
        String bookId = str(body.get("bookId"));
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        String title = str(body.get("title"));
        if (title.isEmpty()) return Result.error("教材标题不能为空");
        String subtitle = str(body.get("subtitle"));
        String description = str(body.get("description"));
        String cover = str(body.get("cover"));
        String author = str(body.get("author"));
        String category = str(body.get("category"));
        boolean enabled = body.get("enabled") == null || Boolean.TRUE.equals(body.get("enabled"));

        boolean hasEnabledModules = body.containsKey("enabledModules") && body.get("enabledModules") != null;
        List<String> enabledModules = hasEnabledModules
                ? TextbookModuleService.normalizeModuleCodes(body.get("enabledModules"))
                : null;

        try {
            String catalogJson = normalizeOptionalJson(body.get("catalog"), "[]");
            String podcastsJson = normalizeOptionalJson(body.get("podcasts"), "[]");
            pg.inTransaction(conn -> {
                Map<String, Object> mergedMeta = new LinkedHashMap<>();
                try (PreparedStatement existingPs = conn.prepareStatement(
                        "SELECT meta_json::text FROM public.textbook_books WHERE book_id = ?")) {
                    existingPs.setString(1, bookId);
                    try (ResultSet rs = existingPs.executeQuery()) {
                        if (rs.next()) {
                            mergedMeta.putAll(TextbookModuleService.parseJsonMap(rs.getString(1)));
                        }
                    }
                }
                mergedMeta.put("id", bookId);
                mergedMeta.put("title", title);
                mergedMeta.put("subtitle", subtitle);
                mergedMeta.put("description", description);
                if (!cover.isEmpty() || !mergedMeta.containsKey("cover")) {
                    mergedMeta.put("cover", cover);
                }
                mergedMeta.put("author", author);
                mergedMeta.put("category", category);
                mergedMeta.put("enabled", enabled);
                if (hasEnabledModules) {
                    mergedMeta.put("enabledModules", enabledModules);
                }
                String metaJson = mapper.writeValueAsString(mergedMeta);

                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO public.textbook_books (book_id, title, subtitle, description, cover, author, category, meta_json, catalog_json, podcasts_json, enabled, updated_by, updated_at) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?, now()) "
                                + "ON CONFLICT (book_id) DO UPDATE SET "
                                + "title = EXCLUDED.title, subtitle = EXCLUDED.subtitle, description = EXCLUDED.description, "
                                + "cover = CASE WHEN EXCLUDED.cover <> '' THEN EXCLUDED.cover ELSE public.textbook_books.cover END, "
                                + "author = EXCLUDED.author, category = EXCLUDED.category, meta_json = EXCLUDED.meta_json, "
                                + "catalog_json = CASE WHEN ? THEN EXCLUDED.catalog_json ELSE public.textbook_books.catalog_json END, "
                                + "podcasts_json = CASE WHEN ? THEN EXCLUDED.podcasts_json ELSE public.textbook_books.podcasts_json END, "
                                + "enabled = EXCLUDED.enabled, updated_by = EXCLUDED.updated_by, updated_at = now()")) {
                    ps.setString(1, bookId);
                    ps.setString(2, title);
                    ps.setString(3, subtitle);
                    ps.setString(4, description);
                    ps.setString(5, cover);
                    ps.setString(6, author);
                    ps.setString(7, category);
                    ps.setString(8, metaJson);
                    ps.setString(9, catalogJson);
                    ps.setString(10, podcastsJson);
                    ps.setBoolean(11, enabled);
                    ps.setString(12, actor.id());
                    ps.setBoolean(13, body.get("catalog") != null);
                    ps.setBoolean(14, body.get("podcasts") != null);
                    ps.executeUpdate();
                }
                return null;
            });
            return Result.OK("教材信息已保存", Map.of("bookId", bookId, "title", title));
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("保存教材元数据失败", e);
            return Result.error("保存教材失败：" + e.getMessage());
        }
    }

    /**
     * 消费端查询单本教材已上线的 AI 资源模块（供外部电子书平台与用户端调用）。
     *
     * <p>判定口径：库里有数据 + 开关打开（且教材 enabled=true）即上线。
     * 仅返回元信息与伴学接入标识（appId/knowledgeId），不返回教材正文或用户隐私。</p>
     */
    @IgnoreAuth
    @Operation(summary = "查询教材 AI 模块上线状态", description = "仅返回元信息与伴学接入标识（appId/knowledgeId），"
            + "不返回教材正文或用户隐私；可选返回课时列表与指定课时。")
    @GetMapping("/modules/check")
    public Result<Map<String, Object>> modules(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "是否返回课时列表") @RequestParam(value = "includeLessons", defaultValue = "false") boolean includeLessons,
            @Parameter(description = "指定课时 ID，可选") @RequestParam(value = "lessonId", required = false) String lessonId) {
        if (!BOOK_ID_RE.matcher(bookId).matches()) {
            return Result.error("非法的教材 ID");
        }
        if (lessonId != null && !lessonId.isBlank() && !DOC_ID_RE.matcher(lessonId.trim()).matches()) {
            return Result.error("非法的课时 ID");
        }
        try {
            Map<String, Object> data = pg.withConnection(conn ->
                    moduleService.resolveBookModules(conn, bookId, includeLessons,
                            lessonId == null ? null : lessonId.trim()));
            return Result.OK(data);
        } catch (Exception e) {
            log.error("查询教材 AI 模块上线状态失败, bookId={}", bookId, e);
            return Result.error("查询教材 AI 模块失败：" + e.getMessage());
        }
    }

    /**
     * 消费端批量查询多本教材的书籍级 AI 模块上线摘要（书架页批量检查用，上限 100 本）。
     */
    @IgnoreAuth
    @Operation(summary = "批量查询教材 AI 模块摘要", description = "消费端书架页批量检查用，单次最多 100 本，bookIds 为逗号分隔。")
    @GetMapping("/modules/batch")
    public Result<Map<String, Map<String, Object>>> modulesBatch(
            @Parameter(description = "逗号分隔的教材 ID，单次最多 100 个", required = true)
            @RequestParam("bookIds") String bookIds) {
        if (bookIds == null || bookIds.isBlank()) {
            return Result.error("bookIds 不能为空");
        }
        List<String> ids = Arrays.stream(bookIds.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Result.error("bookIds 不能为空");
        }
        if (ids.size() > 100) {
            return Result.error("单次最多批量查询 100 本教材");
        }
        for (String id : ids) {
            if (!BOOK_ID_RE.matcher(id).matches()) {
                return Result.error("包含非法的教材 ID：" + id);
            }
        }
        try {
            Map<String, Map<String, Object>> data = pg.withConnection(conn ->
                    moduleService.resolveBatchModules(conn, ids));
            return Result.OK(data);
        } catch (Exception e) {
            log.error("批量查询教材 AI 模块失败", e);
            return Result.error("批量查询教材 AI 模块失败：" + e.getMessage());
        }
    }

    /**
     * 消费端统一只读资源获取接口（供外部电子书平台调用，校验学习凭证 JWT）。
     *
     * <p>鉴权规则与 {@code POST /airag/textbook/chat} 保持一致：
     * 跳过 Jeecg 后台登录态，独立校验请求头 {@code Authorization: Bearer <study_jwt>} 中的
     * RS256 学习凭证（含教材归属与 purchased/freeTrial 权限），并严格校验教材启用与模块上线开关。</p>
     */
    @IgnoreAuth
    @GetMapping("/resource")
    public Result<Map<String, Object>> resource(
            @RequestParam("module") String module,
            @RequestParam(value = "bookId", required = false) String bookId,
            @RequestParam(value = "lessonId", required = false) String lessonId,
            @RequestParam(value = "unitId", required = false) String unitId,
            @RequestParam(value = "podcastId", required = false) String podcastId,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (!portalLoginVerifier.configured()) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            return Result.error(HttpServletResponse.SC_SERVICE_UNAVAILABLE, "学习凭证验签公钥未配置");
        }
        var verified = portalLoginVerifier.verify(request);
        if (verified.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return Result.error(HttpServletResponse.SC_UNAUTHORIZED, "未提供有效的学习凭证");
        }
        var study = verified.get();
        if (!study.allowed()) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return Result.error(HttpServletResponse.SC_FORBIDDEN, "当前账号无该教材学习权限");
        }
        String requestedBookId = bookId == null ? "" : bookId.trim();
        String targetBookId = requestedBookId.isEmpty() ? study.textbookId() : requestedBookId;
        if (!BOOK_ID_RE.matcher(targetBookId).matches()) {
            return Result.error(400, "非法的教材 ID");
        }
        if (!targetBookId.equals(study.textbookId())) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return Result.error(HttpServletResponse.SC_FORBIDDEN, "学习凭证与请求的教材不匹配");
        }
        if (lessonId != null && !lessonId.isBlank() && !DOC_ID_RE.matcher(lessonId.trim()).matches()) {
            return Result.error(400, "非法的课时 ID");
        }
        if (unitId != null && !unitId.isBlank() && !DOC_ID_RE.matcher(unitId.trim()).matches()) {
            return Result.error(400, "非法的单元 ID");
        }
        if (podcastId != null && !podcastId.isBlank() && !DOC_ID_RE.matcher(podcastId.trim()).matches()) {
            return Result.error(400, "非法的播客 ID");
        }
        try {
            Map<String, Object> data = pg.withConnection(conn ->
                    resourceService.loadResource(conn, targetBookId, module, lessonId, unitId, podcastId));
            return Result.OK(data);
        } catch (TextbookResourceService.ResourceException e) {
            return Result.error(e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.error("消费端读取教材 AI 资源失败, bookId={}, module={}", targetBookId, module, e);
            return Result.error("读取教材 AI 资源失败：" + e.getMessage());
        }
    }

    /** 管理员单独更新某本教材的 AI 资源模块上线开关 */
    @Operation(summary = "保存教材 AI 模块开关", description = "管理员单独更新某本教材的 AI 资源模块上线开关；仅管理员可调用。")
    @PutMapping("/modules")
    public Result<Map<String, Object>> saveModules(@RequestBody Map<String, Object> body) {
        TextbookPgClient.Actor actor = pg.currentActor();
        if (!actor.admin()) return Result.error(403, "仅管理员可配置教材 AI 模块开关");
        String bookId = str(body.get("bookId"));
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        if (!body.containsKey("enabledModules") || body.get("enabledModules") == null) {
            return Result.error("enabledModules 不能为空");
        }
        try {
            List<String> enabledModules = TextbookModuleService.normalizeModuleCodes(body.get("enabledModules"));
            Map<String, Object> updated = pg.inTransaction(conn ->
                    moduleService.saveBookModuleSwitches(conn, bookId, enabledModules, actor.id()));
            return Result.OK("教材 AI 模块开关已保存", updated);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("保存教材 AI 模块开关失败, bookId={}", bookId, e);
            return Result.error("保存教材 AI 模块开关失败：" + e.getMessage());
        }
    }

    private String normalizeOptionalJson(Object raw, String fallback) throws Exception {
        if (raw == null) return fallback;
        if (raw instanceof String s) {
            if (s.isBlank()) return fallback;
            Object parsed = mapper.readValue(s, Object.class);
            return mapper.writeValueAsString(parsed);
        }
        return mapper.writeValueAsString(raw);
    }

    /** 获取某本书各类型已存在的文档 ID 列表 */
    @Operation(summary = "查询内容清单", description = "返回某本教材五类衍生内容已存在的文档 ID 列表。")
    @GetMapping("/manifest")
    public Result<Map<String, List<String>>> manifest(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId) {
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        try {
            Map<String, List<String>> out = pg.withConnection(conn -> {
                Map<String, List<String>> res = new LinkedHashMap<>();
                for (String t : List.of("kp", "ideology", "card", "podcast", "unitGraph")) {
                    res.put(t, new ArrayList<>());
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT type, doc_id FROM public.content_documents "
                                + "WHERE book_id = ? AND deleted_at IS NULL ORDER BY doc_id")) {
                    ps.setString(1, bookId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String type = rs.getString("type");
                            if (res.containsKey(type)) {
                                res.get(type).add(rs.getString("doc_id"));
                            }
                        }
                    }
                }
                return res;
            });
            return Result.OK(out);
        } catch (Exception e) {
            log.error("查询教材内容清单失败", e);
            return Result.error("查询清单失败：" + e.getMessage());
        }
    }

    /** 列出某本书某类型的全部文档 */
    @Operation(summary = "查询内容文档列表", description = "列出某本教材某类型下的全部文档，只返回元信息与正文长度，不含正文。")
    @GetMapping("/files")
    public Result<List<Map<String, Object>>> files(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型：kp / ideology / card / unitGraph / podcast", required = true)
            @RequestParam("type") String type) {
        String err = validateBookAndType(bookId, type);
        if (err != null) return Result.error(err);
        try {
            List<Map<String, Object>> list = pg.withConnection(conn -> {
                List<Map<String, Object>> rows = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT doc_id, rev, status, updated_by, updated_at, "
                                + "char_length(COALESCE(payload->>'text', '')) AS content_len "
                                + "FROM public.content_documents "
                                + "WHERE book_id = ? AND type = ? AND deleted_at IS NULL ORDER BY doc_id")) {
                    ps.setString(1, bookId);
                    ps.setString(2, type);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("id", rs.getString("doc_id"));
                            item.put("rev", rs.getLong("rev"));
                            item.put("status", rs.getString("status"));
                            item.put("source", "database");
                            item.put("updatedBy", rs.getString("updated_by"));
                            item.put("updatedAt", formatTs(rs.getTimestamp("updated_at")));
                            item.put("size", rs.getLong("content_len"));
                            rows.add(item);
                        }
                    }
                }
                return rows;
            });
            return Result.OK(list);
        } catch (Exception e) {
            log.error("查询内容文件列表失败", e);
            return Result.error("查询文件列表失败：" + e.getMessage());
        }
    }

    /** 读取单份文档正文 */
    @Operation(summary = "读取内容文档正文", description = "按 bookId + type + id 读取单份文档正文与当前版本号 rev。")
    @GetMapping("/file")
    public Result<Map<String, Object>> file(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型：kp / ideology / card / unitGraph / podcast", required = true)
            @RequestParam("type") String type,
            @Parameter(description = "文档 ID", required = true) @RequestParam("id") String id) {
        String err = validateBookTypeId(bookId, type, id);
        if (err != null) return Result.error(err);
        try {
            Map<String, Object> doc = pg.withConnection(conn -> readDoc(conn, bookId, type, id));
            if (doc == null) return Result.error("未找到内容：" + id);
            return Result.OK(doc);
        } catch (Exception e) {
            log.error("读取内容文件失败", e);
            return Result.error("读取内容失败：" + e.getMessage());
        }
    }

    /** 保存单份文档（乐观锁 rev 校验 + 自动归档历史版本） */
    @Operation(summary = "保存内容文档", description = "保存单份文档，按 rev 做乐观锁校验并自动归档历史版本；"
            + "rev 不一致且未 force 时返回 409 与当前内容，供前端对比。")
    @PutMapping("/file")
    public Result<Map<String, Object>> saveFile(@RequestBody Map<String, Object> body) {
        String bookId = str(body.get("bookId"));
        String type = str(body.get("type"));
        String id = str(body.get("id"));
        String content = body.get("content") == null ? null : String.valueOf(body.get("content"));
        Long expectedRev = body.get("rev") instanceof Number n ? n.longValue() : null;
        boolean force = Boolean.TRUE.equals(body.get("force"));

        String err = validateBookTypeId(bookId, type, id);
        if (err != null) return Result.error(err);
        if (content == null) return Result.error("content 不能为空");
        String normalized = normalizeContent(type, content);
        if (normalized == null) return Result.error("JSON 格式不合法，无法保存");

        TextbookPgClient.Actor actor = pg.currentActor();
        try {
            Map<String, Object> result = pg.inTransaction(conn ->
                    upsertDocument(conn, bookId, type, id, normalized, expectedRev, force, actor));
            if (Boolean.TRUE.equals(result.get("conflict"))) {
                Result<Map<String, Object>> r = new Result<>();
                r.setSuccess(false);
                r.setCode(409);
                r.setMessage("内容已被其他人修改，请刷新对比或选择强制覆盖");
                r.setResult(result);
                return r;
            }
            return Result.OK("保存成功", result);
        } catch (Exception e) {
            log.error("保存内容失败", e);
            return Result.error("保存失败：" + e.getMessage());
        }
    }

    /** 管理员批量导入（支持前端解压 zip 后批量提交） */
    @Operation(summary = "批量导入内容文档", description = "管理员批量导入，支持前端解压 zip 后批量提交，单次最多 2000 个文件；"
            + "逐条返回成功与失败明细。仅管理员可调用。")
    @PostMapping("/batch")
    @SuppressWarnings("unchecked")
    public Result<Map<String, Object>> batch(@RequestBody Map<String, Object> body) {
        TextbookPgClient.Actor actor = pg.currentActor();
        if (!actor.admin()) return Result.error(403, "仅管理员可执行批量导入");
        String bookId = str(body.get("bookId"));
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        Object rawFiles = body.get("files");
        if (!(rawFiles instanceof List<?> list) || list.isEmpty()) {
            return Result.error("导入文件列表不能为空");
        }
        if (list.size() > MAX_BATCH_FILES) {
            return Result.error("单次最多导入 " + MAX_BATCH_FILES + " 个文件");
        }
        try {
            Map<String, Object> summary = pg.inTransaction(conn -> {
                int saved = 0;
                List<Map<String, Object>> errors = new ArrayList<>();
                for (Object itemObj : list) {
                    if (!(itemObj instanceof Map<?, ?> item)) continue;
                    String type = str(item.get("type"));
                    String id = str(item.get("id"));
                    String content = item.get("content") == null ? null : String.valueOf(item.get("content"));
                    String vErr = validateBookTypeId(bookId, type, id);
                    if (vErr != null || content == null) {
                        errors.add(Map.of("type", type, "id", id, "error", vErr != null ? vErr : "内容为空"));
                        continue;
                    }
                    String normalized = normalizeContent(type, content);
                    if (normalized == null) {
                        errors.add(Map.of("type", type, "id", id, "error", "JSON 格式错误"));
                        continue;
                    }
                    upsertDocument(conn, bookId, type, id, normalized, null, true, actor);
                    saved++;
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("bookId", bookId);
                out.put("saved", saved);
                out.put("failed", errors.size());
                out.put("errors", errors);
                return out;
            });
            return Result.OK("批量导入完成", summary);
        } catch (Exception e) {
            log.error("批量导入失败", e);
            return Result.error("批量导入失败：" + e.getMessage());
        }
    }

    /** 逻辑删除单份文档 */
    @Operation(summary = "删除内容文档", description = "逻辑删除单份文档，删除前自动归档当前版本；仅管理员可调用。")
    @DeleteMapping("/file")
    public Result<Map<String, Object>> deleteFile(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型：kp / ideology / card / unitGraph / podcast", required = true)
            @RequestParam("type") String type,
            @Parameter(description = "文档 ID", required = true) @RequestParam("id") String id) {
        TextbookPgClient.Actor actor = pg.currentActor();
        if (!actor.admin()) return Result.error(403, "仅管理员可删除文档");
        String err = validateBookTypeId(bookId, type, id);
        if (err != null) return Result.error(err);
        try {
            pg.inTransaction(conn -> {
                Map<String, Object> existing = readDoc(conn, bookId, type, id);
                if (existing != null) {
                    archiveVersion(conn, bookId, type, id, ((Number) existing.get("rev")).longValue(),
                            String.valueOf(existing.get("content")), actor);
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE public.content_documents SET deleted_at = now(), updated_by = ?, updated_at = now() "
                                + "WHERE book_id = ? AND type = ? AND doc_id = ?")) {
                    ps.setString(1, actor.id());
                    ps.setString(2, bookId);
                    ps.setString(3, type);
                    ps.setString(4, id);
                    ps.executeUpdate();
                }
                return null;
            });
            return Result.OK("已删除", Map.of("bookId", bookId, "type", type, "id", id));
        } catch (Exception e) {
            log.error("删除内容失败", e);
            return Result.error("删除失败：" + e.getMessage());
        }
    }

    /** 查询历史版本列表 */
    @Operation(summary = "查询历史版本列表", description = "按版本号倒序返回最近 100 个历史版本，只含元信息与正文长度。")
    @GetMapping("/versions")
    public Result<List<Map<String, Object>>> versions(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型：kp / ideology / card / unitGraph / podcast", required = true)
            @RequestParam("type") String type,
            @Parameter(description = "文档 ID", required = true) @RequestParam("id") String id) {
        String err = validateBookTypeId(bookId, type, id);
        if (err != null) return Result.error(err);
        try {
            List<Map<String, Object>> list = pg.withConnection(conn -> {
                List<Map<String, Object>> rows = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT rev, actor_id, actor_name, created_at, "
                                + "char_length(COALESCE(payload->>'text', '')) AS content_len "
                                + "FROM public.content_document_versions "
                                + "WHERE book_id = ? AND type = ? AND doc_id = ? ORDER BY rev DESC LIMIT 100")) {
                    ps.setString(1, bookId);
                    ps.setString(2, type);
                    ps.setString(3, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Map<String, Object> item = new LinkedHashMap<>();
                            long rev = rs.getLong("rev");
                            item.put("rev", rev);
                            item.put("file", "v" + rev);
                            item.put("actorId", rs.getString("actor_id"));
                            item.put("actorName", rs.getString("actor_name"));
                            item.put("createdAt", formatTs(rs.getTimestamp("created_at")));
                            item.put("size", rs.getLong("content_len"));
                            rows.add(item);
                        }
                    }
                }
                return rows;
            });
            return Result.OK(list);
        } catch (Exception e) {
            log.error("查询历史版本失败", e);
            return Result.error("查询历史版本失败：" + e.getMessage());
        }
    }

    /** 读取指定历史版本正文 */
    @Operation(summary = "读取历史版本正文", description = "读取指定 rev 的历史版本正文与修改人信息。")
    @GetMapping("/version")
    public Result<Map<String, Object>> version(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型：kp / ideology / card / unitGraph / podcast", required = true)
            @RequestParam("type") String type,
            @Parameter(description = "文档 ID", required = true) @RequestParam("id") String id,
            @Parameter(description = "目标版本号", required = true) @RequestParam("rev") long rev) {
        String err = validateBookTypeId(bookId, type, id);
        if (err != null) return Result.error(err);
        try {
            Map<String, Object> row = pg.withConnection(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT rev, payload->>'text' AS content, actor_id, actor_name, created_at "
                                + "FROM public.content_document_versions "
                                + "WHERE book_id = ? AND type = ? AND doc_id = ? AND rev = ?")) {
                    ps.setString(1, bookId);
                    ps.setString(2, type);
                    ps.setString(3, id);
                    ps.setLong(4, rev);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) return null;
                        Map<String, Object> out = new LinkedHashMap<>();
                        out.put("rev", rs.getLong("rev"));
                        out.put("content", rs.getString("content"));
                        out.put("actorId", rs.getString("actor_id"));
                        out.put("actorName", rs.getString("actor_name"));
                        out.put("createdAt", formatTs(rs.getTimestamp("created_at")));
                        return out;
                    }
                }
            });
            if (row == null) return Result.error("未找到版本 v" + rev);
            return Result.OK(row);
        } catch (Exception e) {
            log.error("读取历史版本失败", e);
            return Result.error("读取历史版本失败：" + e.getMessage());
        }
    }

    /** 回滚到指定历史版本（作为新版本写入，回滚本身也可再撤销） */
    @Operation(summary = "回滚到历史版本", description = "回滚到指定历史版本，回滚结果作为新版本写入，因此回滚本身也可再撤销。")
    @PostMapping("/rollback")
    public Result<Map<String, Object>> rollback(@RequestBody Map<String, Object> body) {
        String bookId = str(body.get("bookId"));
        String type = str(body.get("type"));
        String id = str(body.get("id"));
        Long rev = body.get("rev") instanceof Number n ? n.longValue() : null;
        if (rev == null && body.get("file") != null) {
            String f = String.valueOf(body.get("file")).replaceFirst("^v", "");
            try { rev = Long.parseLong(f); } catch (NumberFormatException ignored) {}
        }
        String err = validateBookTypeId(bookId, type, id);
        if (err != null) return Result.error(err);
        if (rev == null) return Result.error("缺少目标版本号 rev");

        long targetRev = rev;
        TextbookPgClient.Actor actor = pg.currentActor();
        try {
            Map<String, Object> saved = pg.inTransaction(conn -> {
                String oldContent = null;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT payload->>'text' AS content FROM public.content_document_versions "
                                + "WHERE book_id = ? AND type = ? AND doc_id = ? AND rev = ?")) {
                    ps.setString(1, bookId);
                    ps.setString(2, type);
                    ps.setString(3, id);
                    ps.setLong(4, targetRev);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) oldContent = rs.getString("content");
                    }
                }
                if (oldContent == null) throw new IllegalArgumentException("未找到历史版本 v" + targetRev);
                return upsertDocument(conn, bookId, type, id, oldContent, null, true, actor);
            });
            return Result.OK("已回滚到 v" + targetRev, saved);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("回滚失败", e);
            return Result.error("回滚失败：" + e.getMessage());
        }
    }

    private Map<String, Object> readDoc(Connection conn, String bookId, String type, String id) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT doc_id, payload->>'text' AS content, rev, status, updated_by, updated_at, deleted_at "
                        + "FROM public.content_documents WHERE book_id = ? AND type = ? AND doc_id = ?")) {
            ps.setString(1, bookId);
            ps.setString(2, type);
            ps.setString(3, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || rs.getTimestamp("deleted_at") != null) return null;
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("bookId", bookId);
                out.put("type", type);
                out.put("id", rs.getString("doc_id"));
                out.put("content", rs.getString("content"));
                out.put("rev", rs.getLong("rev"));
                out.put("status", rs.getString("status"));
                out.put("source", "database");
                out.put("updatedBy", rs.getString("updated_by"));
                out.put("updatedAt", formatTs(rs.getTimestamp("updated_at")));
                return out;
            }
        }
    }

    private Map<String, Object> upsertDocument(Connection conn, String bookId, String type, String id,
                                               String content, Long expectedRev, boolean force,
                                               TextbookPgClient.Actor actor) throws Exception {
        Long currentRev = null;
        String currentText = null;
        boolean deleted = false;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT rev, payload->>'text' AS content, deleted_at FROM public.content_documents "
                        + "WHERE book_id = ? AND type = ? AND doc_id = ? FOR UPDATE")) {
            ps.setString(1, bookId);
            ps.setString(2, type);
            ps.setString(3, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    currentRev = rs.getLong("rev");
                    currentText = rs.getString("content");
                    deleted = rs.getTimestamp("deleted_at") != null;
                }
            }
        }

        if (!force && expectedRev != null && currentRev != null && !deleted && !expectedRev.equals(currentRev)) {
            Map<String, Object> conflict = new LinkedHashMap<>();
            conflict.put("conflict", true);
            conflict.put("code", "CONFLICT");
            conflict.put("currentRev", currentRev);
            conflict.put("currentContent", currentText);
            return conflict;
        }

        if (currentRev != null && currentText != null) {
            archiveVersion(conn, bookId, type, id, currentRev, currentText, actor);
        }

        long nextRev = currentRev == null ? 1L : currentRev + 1L;
        String payloadJson = mapper.writeValueAsString(Map.of("text", content));

        if (currentRev == null) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO public.content_documents (book_id, type, doc_id, payload, rev, updated_by, updated_at, deleted_at) "
                            + "VALUES (?, ?, ?, ?::jsonb, ?, ?, now(), NULL)")) {
                ps.setString(1, bookId);
                ps.setString(2, type);
                ps.setString(3, id);
                ps.setString(4, payloadJson);
                ps.setLong(5, nextRev);
                ps.setString(6, actor.id());
                ps.executeUpdate();
            }
        } else {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE public.content_documents SET payload = ?::jsonb, rev = ?, updated_by = ?, "
                            + "updated_at = now(), deleted_at = NULL WHERE book_id = ? AND type = ? AND doc_id = ?")) {
                ps.setString(1, payloadJson);
                ps.setLong(2, nextRev);
                ps.setString(3, actor.id());
                ps.setString(4, bookId);
                ps.setString(5, type);
                ps.setString(6, id);
                ps.executeUpdate();
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bookId", bookId);
        out.put("type", type);
        out.put("id", id);
        out.put("rev", nextRev);
        out.put("updatedBy", actor.id());
        out.put("content", content);
        return out;
    }

    private void archiveVersion(Connection conn, String bookId, String type, String id,
                                long rev, String text, TextbookPgClient.Actor actor) throws Exception {
        String payloadJson = mapper.writeValueAsString(Map.of("text", text));
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO public.content_document_versions (book_id, type, doc_id, rev, payload, actor_id, actor_name) "
                        + "VALUES (?, ?, ?, ?, ?::jsonb, ?, ?) ON CONFLICT (book_id, type, doc_id, rev) DO NOTHING")) {
            ps.setString(1, bookId);
            ps.setString(2, type);
            ps.setString(3, id);
            ps.setLong(4, rev);
            ps.setString(5, payloadJson);
            ps.setString(6, actor.id());
            ps.setString(7, actor.name());
            ps.executeUpdate();
        }
    }

    private String normalizeContent(String type, String content) {
        if (!JSON_TYPES.contains(type)) return content;
        try {
            Object parsed = mapper.readValue(content, Object.class);
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(parsed);
        } catch (Exception e) {
            return null;
        }
    }

    private <T> T parseJson(String raw, Class<T> clazz) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return mapper.readValue(raw, clazz);
        } catch (Exception e) {
            return null;
        }
    }

    private String validateBookAndType(String bookId, String type) {
        if (bookId == null || !BOOK_ID_RE.matcher(bookId).matches()) return "非法的教材 ID";
        if (type == null || !ALLOWED_TYPES.contains(type)) return "不支持的内容类型：" + type;
        return null;
    }

    private String validateBookTypeId(String bookId, String type, String id) {
        String err = validateBookAndType(bookId, type);
        if (err != null) return err;
        if (id == null || !DOC_ID_RE.matcher(id).matches()) return "非法的内容 ID：" + id;
        return null;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static String formatTs(Timestamp ts) {
        return ts == null ? null : ts.toInstant().toString();
    }
}
