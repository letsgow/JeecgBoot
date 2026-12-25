package org.jeecg.modules.airag.textbook.content;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.config.shiro.IgnoreAuth;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.*;

/**
 * 教材内容审核流接口（审核记录、复审通知、审核分工）。
 *
 * <p>对齐 AIBOOK-CHAT 的 review_records / review_notices / book_review_assignments 表语义：
 * 审核记录与复审通知均只追加（append-only），历史即审计日志。</p>
 */
@Slf4j
@Tag(name = "教材内容审核", description = "教材内容审核流：审核记录、复审通知与审核分工。"
        + " 审核记录与复审通知均只追加（append-only），历史即审计日志。")
@RestController
@RequestMapping("/airag/textbook/review")
public class TextbookReviewController {

    private static final Set<String> CONTENT_TYPES = Set.of("card", "podcast", "ideology", "kp");
    private static final Set<String> REVIEW_LEVELS = Set.of("lesson", "global");
    private static final Set<String> REVIEW_STATUS = Set.of("approved", "revision_required");
    private static final Set<String> SCOPE_TYPES = Set.of("book", "unit", "lesson");
    private static final Set<String> ASSIGN_ROLES = Set.of("reviewer", "graph_editor");

    @Autowired
    private TextbookPgClient pg;

    @IgnoreAuth
    @Operation(summary = "健康检查", description = "检查 PostgreSQL 连接是否可用。")
    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        return Result.OK(pg.health());
    }

    /** 某条内容的最新一条审核结论 */
    @Operation(summary = "查询最新审核结论", description = "返回某条内容在当前审核层级下的最新一条审核结论，无记录时 record 为 null。")
    @GetMapping("/latest")
    public Result<Map<String, Object>> latest(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型：card / podcast / ideology / kp", required = true)
            @RequestParam("contentType") String contentType,
            @Parameter(description = "审核层级：lesson / global") @RequestParam(value = "reviewLevel", defaultValue = "lesson") String reviewLevel,
            @Parameter(description = "内容 ID", required = true) @RequestParam("contentId") String contentId) {
        if (!CONTENT_TYPES.contains(contentType)) return Result.error("不支持的审核类型");
        try {
            Map<String, Object> record = pg.withConnection(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, book_id, content_type, review_level, unit_id, lesson_id, content_id, "
                                + "content_title, content_version, status, comment, suggestion, "
                                + "reviewer_id, reviewer_name, reviewer_tag, created_at "
                                + "FROM public.review_latest "
                                + "WHERE book_id = ? AND content_type = ? AND review_level = ? AND content_id = ?")) {
                    ps.setString(1, bookId);
                    ps.setString(2, contentType);
                    ps.setString(3, reviewLevel);
                    ps.setString(4, contentId);
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next() ? mapRecord(rs) : null;
                    }
                }
            });
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("record", record);
            return Result.OK(out);
        } catch (Exception e) {
            log.error("查询最新审核记录失败", e);
            return Result.error("查询最新审核记录失败：" + e.getMessage());
        }
    }

    /** 某条内容的审核历史（时间倒序） */
    @Operation(summary = "查询内容审核历史", description = "按时间倒序分页返回某条内容的审核记录，pageSize 上限 100。")
    @GetMapping("/history")
    public Result<Map<String, Object>> history(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型：card / podcast / ideology / kp", required = true)
            @RequestParam("contentType") String contentType,
            @Parameter(description = "审核层级：lesson / global") @RequestParam(value = "reviewLevel", defaultValue = "lesson") String reviewLevel,
            @Parameter(description = "内容 ID", required = true) @RequestParam("contentId") String contentId,
            @Parameter(description = "页码，从 1 开始") @RequestParam(value = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，上限 100") @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        if (!CONTENT_TYPES.contains(contentType)) return Result.error("不支持的审核类型");
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(pageSize, 100));
        int offset = (safePage - 1) * safeSize;
        try {
            Map<String, Object> res = pg.withConnection(conn -> {
                long total = 0;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT COUNT(*) FROM public.review_records "
                                + "WHERE book_id = ? AND content_type = ? AND review_level = ? AND content_id = ?")) {
                    ps.setString(1, bookId);
                    ps.setString(2, contentType);
                    ps.setString(3, reviewLevel);
                    ps.setString(4, contentId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) total = rs.getLong(1);
                    }
                }
                List<Map<String, Object>> items = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, book_id, content_type, review_level, unit_id, lesson_id, content_id, "
                                + "content_title, content_version, status, comment, suggestion, "
                                + "reviewer_id, reviewer_name, reviewer_tag, created_at "
                                + "FROM public.review_records "
                                + "WHERE book_id = ? AND content_type = ? AND review_level = ? AND content_id = ? "
                                + "ORDER BY created_at DESC LIMIT ? OFFSET ?")) {
                    ps.setString(1, bookId);
                    ps.setString(2, contentType);
                    ps.setString(3, reviewLevel);
                    ps.setString(4, contentId);
                    ps.setInt(5, safeSize);
                    ps.setInt(6, offset);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) items.add(mapRecord(rs));
                    }
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("items", items);
                out.put("total", total);
                out.put("page", safePage);
                out.put("pageSize", safeSize);
                return out;
            });
            return Result.OK(res);
        } catch (Exception e) {
            log.error("查询审核历史失败", e);
            return Result.error("查询审核历史失败：" + e.getMessage());
        }
    }

    /** 一本书 + 一种内容类型的全部最新结论（课时角标与汇总条） */
    @Operation(summary = "查询审核汇总", description = "返回一本书（可限定内容类型）的全部最新审核结论，供课时角标与汇总条使用。")
    @GetMapping("/summary")
    public Result<Map<String, Object>> summary(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型，可选；留空返回全部类型")
            @RequestParam(value = "contentType", required = false) String contentType) {
        try {
            Map<String, Object> res = pg.withConnection(conn -> {
                String sql = (contentType != null && CONTENT_TYPES.contains(contentType))
                        ? "SELECT id, book_id, content_type, review_level, unit_id, lesson_id, content_id, "
                        + "content_title, content_version, status, comment, suggestion, "
                        + "reviewer_id, reviewer_name, reviewer_tag, created_at "
                        + "FROM public.review_latest WHERE book_id = ? AND content_type = ?"
                        : "SELECT id, book_id, content_type, review_level, unit_id, lesson_id, content_id, "
                        + "content_title, content_version, status, comment, suggestion, "
                        + "reviewer_id, reviewer_name, reviewer_tag, created_at "
                        + "FROM public.review_latest WHERE book_id = ?";
                List<Map<String, Object>> items = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setString(1, bookId);
                    if (contentType != null && CONTENT_TYPES.contains(contentType)) {
                        ps.setString(2, contentType);
                    }
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) items.add(mapRecord(rs));
                    }
                }
                return Map.of("bookId", bookId, "items", items);
            });
            return Result.OK(res);
        } catch (Exception e) {
            log.error("查询审核汇总失败", e);
            return Result.error("查询审核汇总失败：" + e.getMessage());
        }
    }

    /** 审核记录总表（支持多条件筛选 + 分页） */
    @Operation(summary = "查询审核记录总表", description = "支持按教材、内容类型、审核状态、审核人筛选并分页，pageSize 上限 100。")
    @GetMapping("/records")
    public Result<Map<String, Object>> records(
            @Parameter(description = "教材 ID，可选") @RequestParam(value = "bookId", required = false) String bookId,
            @Parameter(description = "内容类型，可选：card / podcast / ideology / kp")
            @RequestParam(value = "contentType", required = false) String contentType,
            @Parameter(description = "审核状态，可选：approved / revision_required")
            @RequestParam(value = "status", required = false) String status,
            @Parameter(description = "审核人 ID，可选") @RequestParam(value = "reviewerId", required = false) String reviewerId,
            @Parameter(description = "页码，从 1 开始") @RequestParam(value = "page", defaultValue = "1") int page,
            @Parameter(description = "每页条数，上限 100") @RequestParam(value = "pageSize", defaultValue = "20") int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(pageSize, 100));
        int offset = (safePage - 1) * safeSize;

        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (bookId != null && !bookId.isBlank()) { where.append(" AND book_id = ?"); params.add(bookId.trim()); }
        if (contentType != null && CONTENT_TYPES.contains(contentType)) { where.append(" AND content_type = ?"); params.add(contentType); }
        if (status != null && REVIEW_STATUS.contains(status)) { where.append(" AND status = ?"); params.add(status); }
        if (reviewerId != null && !reviewerId.isBlank()) { where.append(" AND reviewer_id = ?"); params.add(reviewerId.trim()); }

        try {
            Map<String, Object> res = pg.withConnection(conn -> {
                long total = 0;
                try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM public.review_records" + where)) {
                    for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) total = rs.getLong(1);
                    }
                }
                List<Map<String, Object>> items = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, book_id, content_type, review_level, unit_id, lesson_id, content_id, "
                                + "content_title, content_version, status, comment, suggestion, "
                                + "reviewer_id, reviewer_name, reviewer_tag, created_at "
                                + "FROM public.review_records" + where + " ORDER BY created_at DESC LIMIT ? OFFSET ?")) {
                    int idx = 1;
                    for (Object p : params) ps.setObject(idx++, p);
                    ps.setInt(idx++, safeSize);
                    ps.setInt(idx, offset);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) items.add(mapRecord(rs));
                    }
                }
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("items", items);
                out.put("total", total);
                out.put("page", safePage);
                out.put("pageSize", safeSize);
                return out;
            });
            return Result.OK(res);
        } catch (Exception e) {
            log.error("查询审核记录列表失败", e);
            return Result.error("查询审核记录列表失败：" + e.getMessage());
        }
    }

    /** 追加一条审核记录 */
    @Operation(summary = "提交审核记录", description = "追加一条审核记录（append-only）。退回修改（revision_required）时必须填 suggestion。")
    @PostMapping("/records")
    public Result<Map<String, Object>> createRecord(@RequestBody Map<String, Object> body) {
        String bookId = str(body.get("bookId"));
        String contentType = str(body.get("contentType"));
        String reviewLevel = str(body.get("reviewLevel"));
        if (reviewLevel.isEmpty()) reviewLevel = "lesson";
        String unitId = str(body.get("unitId"));
        String lessonId = str(body.get("lessonId"));
        String contentId = str(body.get("contentId"));
        String contentTitle = str(body.get("contentTitle"));
        String contentVersion = str(body.get("contentVersion"));
        String status = str(body.get("status"));
        String comment = str(body.get("comment"));
        String suggestion = str(body.get("suggestion"));

        if (bookId.isEmpty() || contentId.isEmpty() || contentTitle.isEmpty()) {
            return Result.error("缺少必填字段（bookId / contentId / contentTitle）");
        }
        if (!CONTENT_TYPES.contains(contentType)) return Result.error("不支持的审核类型");
        if (!REVIEW_LEVELS.contains(reviewLevel)) return Result.error("不支持的审核层级");
        if (!REVIEW_STATUS.contains(status)) return Result.error("审核状态必须是 approved 或 revision_required");
        if ("revision_required".equals(status) && suggestion.isEmpty()) {
            return Result.error("退回修改时必须填写修改建议");
        }
        if ("lesson".equals(reviewLevel) && (unitId.isEmpty() || lessonId.isEmpty())) {
            unitId = unitId.isEmpty() ? "default" : unitId;
            lessonId = lessonId.isEmpty() ? contentId : lessonId;
        }
        if ("global".equals(reviewLevel)) {
            unitId = "";
            lessonId = "";
        }

        TextbookPgClient.Actor actor = pg.currentActor();
        final String fLevel = reviewLevel;
        final String fUnit = unitId;
        final String fLesson = lessonId;
        try {
            Map<String, Object> inserted = pg.inTransaction(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO public.review_records "
                                + "(book_id, content_type, review_level, unit_id, lesson_id, content_id, content_title, "
                                + "content_version, status, comment, suggestion, reviewer_id, reviewer_name, reviewer_tag) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                                + "RETURNING id, book_id, content_type, review_level, unit_id, lesson_id, content_id, "
                                + "content_title, content_version, status, comment, suggestion, reviewer_id, reviewer_name, reviewer_tag, created_at")) {
                    ps.setString(1, bookId);
                    ps.setString(2, contentType);
                    ps.setString(3, fLevel);
                    ps.setString(4, fUnit);
                    ps.setString(5, fLesson);
                    ps.setString(6, contentId);
                    ps.setString(7, contentTitle);
                    ps.setString(8, contentVersion);
                    ps.setString(9, status);
                    ps.setString(10, comment);
                    ps.setString(11, suggestion);
                    ps.setString(12, actor.id());
                    ps.setString(13, actor.name());
                    ps.setString(14, actor.id());
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next() ? mapRecord(rs) : null;
                    }
                }
            });
            return Result.OK("审核记录已提交", inserted);
        } catch (Exception e) {
            log.error("提交审核记录失败", e);
            return Result.error("提交审核记录失败：" + e.getMessage());
        }
    }

    /** 查询复审通知 */
    @Operation(summary = "查询复审通知", description = "按教材（可筛内容类型与内容 ID）查询复审通知，按时间倒序最多返回 100 条。")
    @GetMapping("/notices")
    public Result<List<Map<String, Object>>> notices(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "内容类型，可选") @RequestParam(value = "contentType", required = false) String contentType,
            @Parameter(description = "内容 ID，可选") @RequestParam(value = "contentId", required = false) String contentId) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, book_id, content_type, content_id, unit_id, lesson_id, kind, message, "
                        + "actor_id, actor_name, resolved_record_id, created_at FROM public.review_notices WHERE book_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(bookId);
        if (contentType != null && CONTENT_TYPES.contains(contentType)) { sql.append(" AND content_type = ?"); params.add(contentType); }
        if (contentId != null && !contentId.isBlank()) { sql.append(" AND content_id = ?"); params.add(contentId.trim()); }
        sql.append(" ORDER BY created_at DESC LIMIT 100");
        try {
            List<Map<String, Object>> list = pg.withConnection(conn -> {
                List<Map<String, Object>> rows = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
                    for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("id", rs.getString("id"));
                            item.put("bookId", rs.getString("book_id"));
                            item.put("contentType", rs.getString("content_type"));
                            item.put("contentId", rs.getString("content_id"));
                            item.put("unitId", rs.getString("unit_id"));
                            item.put("lessonId", rs.getString("lesson_id"));
                            item.put("kind", rs.getString("kind"));
                            item.put("message", rs.getString("message"));
                            item.put("actorId", rs.getString("actor_id"));
                            item.put("actorName", rs.getString("actor_name"));
                            item.put("resolvedRecordId", rs.getString("resolved_record_id"));
                            item.put("createdAt", formatTs(rs.getTimestamp("created_at")));
                            rows.add(item);
                        }
                    }
                }
                return rows;
            });
            return Result.OK(list);
        } catch (Exception e) {
            log.error("查询复审通知失败", e);
            return Result.error("查询复审通知失败：" + e.getMessage());
        }
    }

    /** 管理员发布复审通知 */
    @Operation(summary = "发布复审通知", description = "管理员发布复审通知（append-only）。仅管理员可调用。")
    @PostMapping("/notices")
    public Result<Map<String, Object>> createNotice(@RequestBody Map<String, Object> body) {
        TextbookPgClient.Actor actor = pg.currentActor();
        if (!actor.admin()) return Result.error(403, "仅管理员可发布复审通知");
        String bookId = str(body.get("bookId"));
        String contentType = str(body.get("contentType"));
        String contentId = str(body.get("contentId"));
        String unitId = str(body.get("unitId"));
        String lessonId = str(body.get("lessonId"));
        String message = str(body.get("message"));
        if (bookId.isEmpty() || contentId.isEmpty() || !CONTENT_TYPES.contains(contentType)) {
            return Result.error("缺少必填参数");
        }
        if (message.isEmpty() || message.length() > 500) {
            return Result.error("处理说明不能为空且不超过 500 字");
        }
        try {
            Map<String, Object> saved = pg.inTransaction(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO public.review_notices (book_id, content_type, content_id, unit_id, lesson_id, kind, message, actor_id, actor_name) "
                                + "VALUES (?, ?, ?, ?, ?, 'revised', ?, ?, ?) RETURNING id, created_at")) {
                    ps.setString(1, bookId);
                    ps.setString(2, contentType);
                    ps.setString(3, contentId);
                    ps.setString(4, unitId.isEmpty() ? null : unitId);
                    ps.setString(5, lessonId.isEmpty() ? null : lessonId);
                    ps.setString(6, message);
                    ps.setString(7, actor.id());
                    ps.setString(8, actor.name());
                    try (ResultSet rs = ps.executeQuery()) {
                        Map<String, Object> out = new LinkedHashMap<>();
                        if (rs.next()) {
                            out.put("id", rs.getString("id"));
                            out.put("createdAt", formatTs(rs.getTimestamp("created_at")));
                        }
                        out.put("bookId", bookId);
                        out.put("contentType", contentType);
                        out.put("contentId", contentId);
                        out.put("message", message);
                        out.put("actorName", actor.name());
                        return out;
                    }
                }
            });
            return Result.OK("复审通知已发布", saved);
        } catch (Exception e) {
            log.error("发布复审通知失败", e);
            return Result.error("发布复审通知失败：" + e.getMessage());
        }
    }

    /** 查询审核分工 */
    @Operation(summary = "查询审核分工", description = "查询一本书的审核分工记录，可按 tag 筛选。")
    @GetMapping("/assignments")
    public Result<List<Map<String, Object>>> assignments(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "分工标签，可选") @RequestParam(value = "tag", required = false) String tag) {
        try {
            List<Map<String, Object>> list = pg.withConnection(conn -> {
                String sql = (tag != null && !tag.isBlank())
                        ? "SELECT id, book_id, tag, scope_type, scope_id, role, created_at FROM public.book_review_assignments WHERE book_id = ? AND tag = ? ORDER BY tag, role, scope_type, scope_id"
                        : "SELECT id, book_id, tag, scope_type, scope_id, role, created_at FROM public.book_review_assignments WHERE book_id = ? ORDER BY tag, role, scope_type, scope_id";
                List<Map<String, Object>> rows = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setString(1, bookId);
                    if (tag != null && !tag.isBlank()) ps.setString(2, tag.trim());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("id", rs.getLong("id"));
                            item.put("bookId", rs.getString("book_id"));
                            item.put("tag", rs.getString("tag"));
                            item.put("scopeType", rs.getString("scope_type"));
                            item.put("scopeId", rs.getString("scope_id"));
                            item.put("role", rs.getString("role"));
                            item.put("createdAt", formatTs(rs.getTimestamp("created_at")));
                            rows.add(item);
                        }
                    }
                }
                return rows;
            });
            return Result.OK(list);
        } catch (Exception e) {
            log.error("查询审核分工失败", e);
            return Result.error("查询审核分工失败：" + e.getMessage());
        }
    }

    /** 保存审核分工（按 bookId + tag 全量覆盖） */
    @Operation(summary = "保存审核分工", description = "按 bookId + tag 全量覆盖保存审核分工；role 仅支持 reviewer / graph_editor，"
            + "scopeType 仅支持 book / unit / lesson。")
    @PutMapping("/assignments")
    public Result<Map<String, Object>> saveAssignments(@RequestBody Map<String, Object> body) {
        String bookId = str(body.get("bookId"));
        String tag = str(body.get("tag"));
        if (bookId.isEmpty() || tag.isEmpty()) return Result.error("bookId 与 tag 不能为空");
        List<?> scopes = body.get("scopes") instanceof List<?> l ? l : Collections.emptyList();

        try {
            int inserted = pg.inTransaction(conn -> {
                try (PreparedStatement del = conn.prepareStatement(
                        "DELETE FROM public.book_review_assignments WHERE book_id = ? AND tag = ?")) {
                    del.setString(1, bookId);
                    del.setString(2, tag);
                    del.executeUpdate();
                }
                int count = 0;
                try (PreparedStatement ins = conn.prepareStatement(
                        "INSERT INTO public.book_review_assignments (book_id, tag, scope_type, scope_id, role) "
                                + "VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING")) {
                    for (Object obj : scopes) {
                        if (!(obj instanceof Map<?, ?> s)) continue;
                        String scopeType = str(s.get("scopeType"));
                        if (!SCOPE_TYPES.contains(scopeType)) scopeType = "book";
                        String scopeId = "book".equals(scopeType) ? "" : str(s.get("scopeId"));
                        String role = str(s.get("role"));
                        if (!ASSIGN_ROLES.contains(role)) role = "reviewer";
                        ins.setString(1, bookId);
                        ins.setString(2, tag);
                        ins.setString(3, scopeType);
                        ins.setString(4, scopeId);
                        ins.setString(5, role);
                        ins.addBatch();
                        count++;
                    }
                    ins.executeBatch();
                }
                return count;
            });
            return Result.OK("审核分工已保存", Map.of("bookId", bookId, "tag", tag, "count", inserted));
        } catch (Exception e) {
            log.error("保存审核分工失败", e);
            return Result.error("保存审核分工失败：" + e.getMessage());
        }
    }

    private static Map<String, Object> mapRecord(ResultSet rs) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getString("id"));
        m.put("bookId", rs.getString("book_id"));
        m.put("contentType", rs.getString("content_type"));
        m.put("reviewLevel", rs.getString("review_level"));
        m.put("unitId", rs.getString("unit_id"));
        m.put("lessonId", rs.getString("lesson_id"));
        m.put("contentId", rs.getString("content_id"));
        m.put("contentTitle", rs.getString("content_title"));
        m.put("contentVersion", rs.getString("content_version"));
        m.put("status", rs.getString("status"));
        m.put("comment", rs.getString("comment"));
        m.put("suggestion", rs.getString("suggestion"));
        m.put("reviewerId", rs.getString("reviewer_id"));
        m.put("reviewerName", rs.getString("reviewer_name"));
        m.put("reviewerTag", rs.getString("reviewer_tag"));
        m.put("createdAt", formatTs(rs.getTimestamp("created_at")));
        return m;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static String formatTs(Timestamp ts) {
        return ts == null ? null : ts.toInstant().toString();
    }
}
