package org.jeecg.modules.airag.textbook.content;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.config.shiro.IgnoreAuth;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 教材知识图谱行级读写、多人协同保存（ops + rev 乐观锁）、快照恢复与导入接口。
 */
@Slf4j
@Tag(name = "教材知识图谱", description = "教材知识图谱的行级读写、多人协同保存（ops + rev 乐观锁）、"
        + "快照恢复、graph.json 导入与变更审计。")
@RestController
@RequestMapping("/airag/textbook/graph")
public class TextbookGraphController {

    private static final Pattern BOOK_ID_RE = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private final ObjectMapper mapper = new ObjectMapper();

    @Autowired
    private TextbookPgClient pg;

    private static final class GraphConflictException extends RuntimeException {
        final List<Map<String, Object>> conflicts;
        GraphConflictException(List<Map<String, Object>> conflicts) {
            super("保存冲突：部分条目已被其他人修改，请刷新后重试");
            this.conflicts = conflicts;
        }
    }

    @IgnoreAuth
    @Operation(summary = "健康检查", description = "检查 PostgreSQL 连接是否可用。")
    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        return Result.OK(pg.health());
    }

    /** 列出有知识图谱数据的教材 */
    @Operation(summary = "图谱教材列表", description = "列出有知识图谱数据的教材，附带实体数、关系数与最后修改信息。")
    @GetMapping("/books")
    public Result<List<Map<String, Object>>> books() {
        try {
            List<Map<String, Object>> list = pg.withConnection(conn -> {
                List<Map<String, Object>> out = new ArrayList<>();
                String sql = "SELECT m.book_id, COALESCE(b.title, m.book_id) AS title, m.doc_version, m.updated_by, m.updated_at, "
                        + "(SELECT COUNT(*) FROM public.graph_entities e WHERE e.book_id = m.book_id AND e.deleted_at IS NULL) AS entity_count, "
                        + "(SELECT COUNT(*) FROM public.graph_relations r WHERE r.book_id = m.book_id AND r.deleted_at IS NULL) AS relation_count "
                        + "FROM public.graph_meta m LEFT JOIN public.textbook_books b ON b.book_id = m.book_id ORDER BY m.book_id";
                try (PreparedStatement ps = conn.prepareStatement(sql);
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("bookId", rs.getString("book_id"));
                        item.put("title", rs.getString("title"));
                        item.put("docVersion", rs.getLong("doc_version"));
                        item.put("entityCount", rs.getLong("entity_count"));
                        item.put("relationCount", rs.getLong("relation_count"));
                        item.put("updatedBy", rs.getString("updated_by"));
                        item.put("updatedAt", formatTs(rs.getTimestamp("updated_at")));
                        out.add(item);
                    }
                }
                return out;
            });
            return Result.OK(list);
        } catch (Exception e) {
            log.error("查询图谱书籍列表失败", e);
            return Result.error("查询图谱书籍列表失败：" + e.getMessage());
        }
    }

    /** 读取整本教材的图谱数据（entities + relations + metadata + docVersion） */
    @Operation(summary = "读取整书图谱", description = "返回整本教材的图谱数据：entities、relations、metadata 与 docVersion。")
    @GetMapping("/data")
    public Result<Map<String, Object>> data(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId) {
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        try {
            Map<String, Object> graph = pg.withConnection(conn -> loadGraph(conn, bookId));
            return Result.OK(graph);
        } catch (Exception e) {
            log.error("读取知识图谱失败", e);
            return Result.error("读取知识图谱失败：" + e.getMessage());
        }
    }

    /** 多人协同行级保存（ops + rev 乐观锁）或整图保存 */
    @Operation(summary = "保存图谱", description = "传 ops 时走多人协同行级保存（ops + rev 乐观锁），否则整图覆盖保存。"
            + "存在冲突时返回 code=409，result.code=GRAPH_EDIT_CONFLICT 并带 conflicts 明细。")
    @PostMapping("/save")
    @SuppressWarnings("unchecked")
    public Result<Map<String, Object>> save(@RequestBody Map<String, Object> body) {
        String bookId = str(body.get("bookId"));
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        TextbookPgClient.Actor actor = pg.currentActor();

        try {
            Map<String, Object> res = pg.inTransaction(conn -> {
                if (body.get("ops") instanceof List<?> opsList) {
                    return applyOps(conn, bookId, opsList, actor);
                }
                List<Map<String, Object>> entities = asMapList(body.get("entities"));
                List<Map<String, Object>> relations = asMapList(body.get("relations"));
                Map<String, Object> metadata = body.get("metadata") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m : new LinkedHashMap<>();
                return replaceGraph(conn, bookId, metadata, entities, relations, actor, "save");
            });
            return Result.OK("图谱已保存", res);
        } catch (GraphConflictException ce) {
            Result<Map<String, Object>> r = new Result<>();
            r.setSuccess(false);
            r.setCode(409);
            r.setMessage(ce.getMessage());
            r.setResult(Map.of("code", "GRAPH_EDIT_CONFLICT", "conflicts", ce.conflicts));
            return r;
        } catch (Exception e) {
            log.error("保存知识图谱失败", e);
            return Result.error("保存知识图谱失败：" + e.getMessage());
        }
    }

    /** 管理员导入 graph.json（自动保留 initial / pre-import 快照） */
    @Operation(summary = "导入整书图谱", description = "管理员导入 graph.json，导入前自动保留 pre-import 快照，"
            + "首次导入还会额外保留 initial 快照。仅管理员可调用。")
    @PostMapping("/import")
    @SuppressWarnings("unchecked")
    public Result<Map<String, Object>> importGraph(@RequestBody Map<String, Object> body) {
        TextbookPgClient.Actor actor = pg.currentActor();
        if (!actor.admin()) return Result.error(403, "仅管理员可导入全书知识图谱");
        String bookId = str(body.get("bookId"));
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        Object rawGraph = body.get("graph");
        Map<String, Object> graphMap;
        try {
            if (rawGraph instanceof String s) {
                graphMap = mapper.readValue(s, new TypeReference<>() {});
            } else if (rawGraph instanceof Map<?, ?> m) {
                graphMap = (Map<String, Object>) m;
            } else {
                return Result.error("缺少有效的 graph JSON 数据");
            }
        } catch (Exception e) {
            return Result.error("graph JSON 解析失败：" + e.getMessage());
        }

        List<Map<String, Object>> entities = asMapList(graphMap.get("entities"));
        List<Map<String, Object>> relations = asMapList(graphMap.get("relations"));
        Map<String, Object> metadata = graphMap.get("metadata") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : new LinkedHashMap<>();

        try {
            Map<String, Object> res = pg.inTransaction(conn -> {
                Map<String, Object> current = loadGraph(conn, bookId);
                List<?> curEntities = (List<?>) current.get("entities");
                if (curEntities != null && !curEntities.isEmpty()) {
                    saveSnapshotRow(conn, bookId, "pre-import", current, "导入前自动备份", actor);
                }
                Map<String, Object> saved = replaceGraph(conn, bookId, metadata, entities, relations, actor, "import");
                if (curEntities == null || curEntities.isEmpty()) {
                    saveSnapshotRow(conn, bookId, "initial", loadGraph(conn, bookId), "首次导入初始快照", actor);
                }
                return saved;
            });
            return Result.OK("图谱导入成功", res);
        } catch (Exception e) {
            log.error("导入知识图谱失败", e);
            return Result.error("导入知识图谱失败：" + e.getMessage());
        }
    }

    /** 查询整书快照列表 */
    @Operation(summary = "查询图谱快照列表", description = "按创建时间倒序返回整书快照，含实体数与关系数。")
    @GetMapping("/snapshots")
    public Result<List<Map<String, Object>>> snapshots(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId) {
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        try {
            List<Map<String, Object>> list = pg.withConnection(conn -> {
                List<Map<String, Object>> rows = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, label, note, created_by, created_at, "
                                + "jsonb_array_length(COALESCE(graph->'entities', '[]'::jsonb)) AS entity_count, "
                                + "jsonb_array_length(COALESCE(graph->'relations', '[]'::jsonb)) AS relation_count "
                                + "FROM public.graph_snapshots WHERE book_id = ? ORDER BY created_at DESC")) {
                    ps.setString(1, bookId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("id", rs.getLong("id"));
                            item.put("label", rs.getString("label"));
                            item.put("note", rs.getString("note"));
                            item.put("entityCount", rs.getLong("entity_count"));
                            item.put("relationCount", rs.getLong("relation_count"));
                            item.put("createdBy", rs.getString("created_by"));
                            item.put("createdAt", formatTs(rs.getTimestamp("created_at")));
                            rows.add(item);
                        }
                    }
                }
                return rows;
            });
            return Result.OK(list);
        } catch (Exception e) {
            log.error("查询图谱快照失败", e);
            return Result.error("查询图谱快照失败：" + e.getMessage());
        }
    }

    /** 恢复至指定快照（恢复前自动存 pre-restore 快照） */
    @Operation(summary = "恢复到图谱快照", description = "按 label 恢复至指定快照，恢复前自动保存 pre-restore 快照。仅管理员可调用。")
    @PostMapping("/restore")
    @SuppressWarnings("unchecked")
    public Result<Map<String, Object>> restore(@RequestBody Map<String, Object> body) {
        TextbookPgClient.Actor actor = pg.currentActor();
        if (!actor.admin()) return Result.error(403, "仅管理员可恢复图谱快照");
        String bookId = str(body.get("bookId"));
        String label = str(body.get("label"));
        if (label.isEmpty()) label = "initial";
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        String targetLabel = label;

        try {
            Map<String, Object> res = pg.inTransaction(conn -> {
                String snapshotJson = null;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT graph::text FROM public.graph_snapshots WHERE book_id = ? AND label = ?")) {
                    ps.setString(1, bookId);
                    ps.setString(2, targetLabel);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) snapshotJson = rs.getString(1);
                    }
                }
                if (snapshotJson == null) throw new IllegalArgumentException("未找到快照：" + targetLabel);

                Map<String, Object> current = loadGraph(conn, bookId);
                saveSnapshotRow(conn, bookId, "pre-restore", current, "恢复 " + targetLabel + " 前自动备份", actor);

                Map<String, Object> snap = mapper.readValue(snapshotJson, new TypeReference<>() {});
                List<Map<String, Object>> entities = asMapList(snap.get("entities"));
                List<Map<String, Object>> relations = asMapList(snap.get("relations"));
                Map<String, Object> metadata = snap.get("metadata") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m : new LinkedHashMap<>();
                return replaceGraph(conn, bookId, metadata, entities, relations, actor, "restore:" + targetLabel);
            });
            return Result.OK("已恢复到快照：" + targetLabel, res);
        } catch (IllegalArgumentException e) {
            return Result.error(e.getMessage());
        } catch (Exception e) {
            log.error("恢复图谱快照失败", e);
            return Result.error("恢复图谱快照失败：" + e.getMessage());
        }
    }

    /** 查询图谱变更审计日志 */
    @Operation(summary = "查询图谱变更审计", description = "按时间倒序返回图谱变更操作日志，最多返回 200 条。")
    @GetMapping("/ops")
    public Result<List<Map<String, Object>>> ops(
            @Parameter(description = "教材 ID", required = true) @RequestParam("bookId") String bookId,
            @Parameter(description = "返回条数上限，最大 200") @RequestParam(value = "limit", defaultValue = "50") int limit) {
        if (!BOOK_ID_RE.matcher(bookId).matches()) return Result.error("非法的教材 ID");
        int safeLimit = Math.max(1, Math.min(limit, 200));
        try {
            List<Map<String, Object>> list = pg.withConnection(conn -> {
                List<Map<String, Object>> rows = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT id, doc_version, op::text, actor_id, actor_name, created_at "
                                + "FROM public.graph_ops WHERE book_id = ? ORDER BY created_at DESC LIMIT ?")) {
                    ps.setString(1, bookId);
                    ps.setInt(2, safeLimit);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Map<String, Object> item = new LinkedHashMap<>();
                            item.put("id", rs.getLong("id"));
                            item.put("docVersion", rs.getLong("doc_version"));
                            item.put("op", mapper.readValue(rs.getString("op"), Object.class));
                            item.put("actorId", rs.getString("actor_id"));
                            item.put("actorName", rs.getString("actor_name"));
                            item.put("createdAt", formatTs(rs.getTimestamp("created_at")));
                            rows.add(item);
                        }
                    }
                }
                return rows;
            });
            return Result.OK(list);
        } catch (Exception e) {
            log.error("查询图谱审计日志失败", e);
            return Result.error("查询图谱审计日志失败：" + e.getMessage());
        }
    }

    private Map<String, Object> loadGraph(Connection conn, String bookId) throws Exception {
        Map<String, Object> metadata = new LinkedHashMap<>();
        long docVersion = 0;
        String updatedBy = null;
        String updatedAt = null;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT metadata::text, doc_version, updated_by, updated_at FROM public.graph_meta WHERE book_id = ?")) {
            ps.setString(1, bookId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    metadata = mapper.readValue(rs.getString("metadata"), new TypeReference<>() {});
                    docVersion = rs.getLong("doc_version");
                    updatedBy = rs.getString("updated_by");
                    updatedAt = formatTs(rs.getTimestamp("updated_at"));
                }
            }
        }

        List<Map<String, Object>> entities = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, payload::text, unit_id, lesson_id, seq, rev, updated_by, updated_at "
                        + "FROM public.graph_entities WHERE book_id = ? AND deleted_at IS NULL ORDER BY seq, id")) {
            ps.setString(1, bookId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> payload = mapper.readValue(rs.getString("payload"), new TypeReference<>() {});
                    payload.put("id", rs.getString("id"));
                    payload.put("_rev", rs.getLong("rev"));
                    payload.put("_seq", rs.getDouble("seq"));
                    if (rs.getString("unit_id") != null) payload.putIfAbsent("unit_id", rs.getString("unit_id"));
                    if (rs.getString("lesson_id") != null) payload.putIfAbsent("lesson_id", rs.getString("lesson_id"));
                    entities.add(payload);
                }
            }
        }

        List<Map<String, Object>> relations = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, payload::text, source_id, target_id, seq, rev, updated_by, updated_at "
                        + "FROM public.graph_relations WHERE book_id = ? AND deleted_at IS NULL ORDER BY seq, id")) {
            ps.setString(1, bookId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> payload = mapper.readValue(rs.getString("payload"), new TypeReference<>() {});
                    payload.put("id", rs.getString("id"));
                    payload.put("source_id", rs.getString("source_id"));
                    payload.put("target_id", rs.getString("target_id"));
                    payload.put("_rev", rs.getLong("rev"));
                    payload.put("_seq", rs.getDouble("seq"));
                    relations.add(payload);
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bookId", bookId);
        out.put("docVersion", docVersion);
        out.put("updatedBy", updatedBy);
        out.put("updatedAt", updatedAt);
        out.put("metadata", metadata);
        out.put("entities", entities);
        out.put("relations", relations);
        return out;
    }

    /**
     * 行级多人协同变更集（兼容 AIBOOK-CHAT editor.tpl 的 entity.upsert / entity.delete / relation.upsert / relation.delete）。
     * 每条带 rev 的修改/删除都按行做乐观锁校验，冲突则收集全部冲突 ID 并回滚整单事务。
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> applyOps(Connection conn, String bookId, List<?> opsList,
                                         TextbookPgClient.Actor actor) throws Exception {
        if (opsList.isEmpty()) {
            Map<String, Object> latest = loadGraph(conn, bookId);
            return Map.of("bookId", bookId, "docVersion", latest.get("docVersion"), "applied", 0, "graph", latest);
        }

        List<Map<String, Object>> conflicts = new ArrayList<>();
        double nextEntitySeq = maxSeq(conn, "public.graph_entities", bookId);
        double nextRelationSeq = maxSeq(conn, "public.graph_relations", bookId);
        long docVersion = bumpDocVersion(conn, bookId, null, actor);

        for (Object obj : opsList) {
            if (!(obj instanceof Map<?, ?> op)) continue;
            String kind = str(op.get("kind"));
            String target = str(op.get("target"));
            boolean isEntity = kind.startsWith("entity.") || "entity".equals(target);
            boolean isRelation = kind.startsWith("relation.") || "relation".equals(target);
            boolean isDelete = kind.endsWith(".delete") || "delete".equals(kind);
            Long expectedRev = op.get("rev") instanceof Number n ? n.longValue() : null;

            if (isEntity) {
                Map<String, Object> raw = extractPayload(op, "entity");
                String id = str(op.get("id"));
                if (id.isEmpty()) id = str(raw.get("id"));
                if (id.isEmpty()) continue;

                if (isDelete) {
                    int updated;
                    if (expectedRev != null) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE public.graph_entities SET deleted_at = now(), rev = rev + 1, updated_by = ?, updated_at = now() "
                                        + "WHERE book_id = ? AND id = ? AND rev = ? AND deleted_at IS NULL")) {
                            ps.setString(1, actor.id());
                            ps.setString(2, bookId);
                            ps.setString(3, id);
                            ps.setLong(4, expectedRev);
                            updated = ps.executeUpdate();
                        }
                    } else {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE public.graph_entities SET deleted_at = now(), rev = rev + 1, updated_by = ?, updated_at = now() "
                                        + "WHERE book_id = ? AND id = ? AND deleted_at IS NULL")) {
                            ps.setString(1, actor.id());
                            ps.setString(2, bookId);
                            ps.setString(3, id);
                            updated = ps.executeUpdate();
                        }
                    }
                    if (updated == 0) {
                        conflicts.add(Map.of("kind", "entity", "id", id));
                        continue;
                    }
                    // 级联墓碑关联关系
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE public.graph_relations SET deleted_at = now(), rev = rev + 1, updated_by = ?, updated_at = now() "
                                    + "WHERE book_id = ? AND (source_id = ? OR target_id = ?) AND deleted_at IS NULL")) {
                        ps.setString(1, actor.id());
                        ps.setString(2, bookId);
                        ps.setString(3, id);
                        ps.setString(4, id);
                        ps.executeUpdate();
                    }
                } else {
                    raw.remove("_rev");
                    raw.remove("_seq");
                    raw.put("id", id);
                    String[] loc = extractLocation(raw);
                    String json = mapper.writeValueAsString(raw);
                    if (expectedRev != null) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE public.graph_entities SET payload = ?::jsonb, unit_id = ?, lesson_id = ?, "
                                        + "rev = rev + 1, updated_by = ?, updated_at = now() "
                                        + "WHERE book_id = ? AND id = ? AND rev = ? AND deleted_at IS NULL")) {
                            ps.setString(1, json);
                            ps.setString(2, loc[0]);
                            ps.setString(3, loc[1]);
                            ps.setString(4, actor.id());
                            ps.setString(5, bookId);
                            ps.setString(6, id);
                            ps.setLong(7, expectedRev);
                            if (ps.executeUpdate() == 0) {
                                conflicts.add(Map.of("kind", "entity", "id", id));
                                continue;
                            }
                        }
                    } else {
                        nextEntitySeq += 1;
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO public.graph_entities (book_id, id, payload, unit_id, lesson_id, seq, rev, updated_by, updated_at, deleted_at) "
                                        + "VALUES (?, ?, ?::jsonb, ?, ?, ?, 1, ?, now(), NULL) "
                                        + "ON CONFLICT (book_id, id) DO UPDATE SET payload = EXCLUDED.payload, "
                                        + "unit_id = EXCLUDED.unit_id, lesson_id = EXCLUDED.lesson_id, "
                                        + "rev = public.graph_entities.rev + 1, updated_by = EXCLUDED.updated_by, "
                                        + "updated_at = now(), deleted_at = NULL")) {
                            ps.setString(1, bookId);
                            ps.setString(2, id);
                            ps.setString(3, json);
                            ps.setString(4, loc[0]);
                            ps.setString(5, loc[1]);
                            ps.setDouble(6, nextEntitySeq);
                            ps.setString(7, actor.id());
                            ps.executeUpdate();
                        }
                    }
                }
            } else if (isRelation) {
                Map<String, Object> raw = extractPayload(op, "relation");
                String id = str(op.get("id"));
                if (id.isEmpty()) id = str(raw.get("id"));
                if (id.isEmpty()) continue;

                if (isDelete) {
                    int updated;
                    if (expectedRev != null) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE public.graph_relations SET deleted_at = now(), rev = rev + 1, updated_by = ?, updated_at = now() "
                                        + "WHERE book_id = ? AND id = ? AND rev = ? AND deleted_at IS NULL")) {
                            ps.setString(1, actor.id());
                            ps.setString(2, bookId);
                            ps.setString(3, id);
                            ps.setLong(4, expectedRev);
                            updated = ps.executeUpdate();
                        }
                    } else {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE public.graph_relations SET deleted_at = now(), rev = rev + 1, updated_by = ?, updated_at = now() "
                                        + "WHERE book_id = ? AND id = ? AND deleted_at IS NULL")) {
                            ps.setString(1, actor.id());
                            ps.setString(2, bookId);
                            ps.setString(3, id);
                            updated = ps.executeUpdate();
                        }
                    }
                    if (updated == 0) {
                        conflicts.add(Map.of("kind", "relation", "id", id));
                        continue;
                    }
                } else {
                    raw.remove("_rev");
                    raw.remove("_seq");
                    raw.put("id", id);
                    String sourceId = str(raw.get("source_id"));
                    String targetId = str(raw.get("target_id"));
                    String json = mapper.writeValueAsString(raw);
                    if (expectedRev != null) {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "UPDATE public.graph_relations SET payload = ?::jsonb, source_id = ?, target_id = ?, "
                                        + "rev = rev + 1, updated_by = ?, updated_at = now() "
                                        + "WHERE book_id = ? AND id = ? AND rev = ? AND deleted_at IS NULL")) {
                            ps.setString(1, json);
                            ps.setString(2, sourceId);
                            ps.setString(3, targetId);
                            ps.setString(4, actor.id());
                            ps.setString(5, bookId);
                            ps.setString(6, id);
                            ps.setLong(7, expectedRev);
                            if (ps.executeUpdate() == 0) {
                                conflicts.add(Map.of("kind", "relation", "id", id));
                                continue;
                            }
                        }
                    } else {
                        nextRelationSeq += 1;
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO public.graph_relations (book_id, id, payload, source_id, target_id, seq, rev, updated_by, updated_at, deleted_at) "
                                        + "VALUES (?, ?, ?::jsonb, ?, ?, ?, 1, ?, now(), NULL) "
                                        + "ON CONFLICT (book_id, id) DO UPDATE SET payload = EXCLUDED.payload, "
                                        + "source_id = EXCLUDED.source_id, target_id = EXCLUDED.target_id, "
                                        + "rev = public.graph_relations.rev + 1, updated_by = EXCLUDED.updated_by, "
                                        + "updated_at = now(), deleted_at = NULL")) {
                            ps.setString(1, bookId);
                            ps.setString(2, id);
                            ps.setString(3, json);
                            ps.setString(4, sourceId);
                            ps.setString(5, targetId);
                            ps.setDouble(6, nextRelationSeq);
                            ps.setString(7, actor.id());
                            ps.executeUpdate();
                        }
                    }
                }
            }
            recordOp(conn, bookId, docVersion, op, actor);
        }

        if (!conflicts.isEmpty()) {
            throw new GraphConflictException(conflicts);
        }

        Map<String, Object> merged = loadGraph(conn, bookId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("bookId", bookId);
        out.put("docVersion", docVersion);
        out.put("applied", opsList.size());
        out.put("entityCount", ((List<?>) merged.get("entities")).size());
        out.put("relationCount", ((List<?>) merged.get("relations")).size());
        out.put("graph", merged);
        return out;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> extractPayload(Map<?, ?> op, String preferredKey) {
        Object body = op.get(preferredKey);
        if (!(body instanceof Map<?, ?>)) body = op.get("payload");
        if (!(body instanceof Map<?, ?>)) body = op.get("data");
        return body instanceof Map<?, ?> m ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();
    }

    private String[] extractLocation(Map<String, Object> entity) {
        String unitId = str(entity.get("unit_id"));
        String lessonId = str(entity.get("lesson_id"));
        if (entity.get("attributes") instanceof List<?> attrs) {
            for (Object a : attrs) {
                if (!(a instanceof Map<?, ?> m)) continue;
                String lbl = str(m.get("label"));
                String txt = str(m.get("text"));
                if ("unitId".equals(lbl) && unitId.isEmpty() && !txt.isEmpty()) unitId = txt;
                if ("lessonId".equals(lbl) && lessonId.isEmpty() && !txt.isEmpty()) lessonId = txt;
            }
        }
        return new String[]{ unitId.isEmpty() ? null : unitId, lessonId.isEmpty() ? null : lessonId };
    }

    private double maxSeq(Connection conn, String table, String bookId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement("SELECT COALESCE(MAX(seq), 0) FROM " + table + " WHERE book_id = ?")) {
            ps.setString(1, bookId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getDouble(1) : 0;
            }
        }
    }

    private Map<String, Object> replaceGraph(Connection conn, String bookId, Map<String, Object> metadata,
                                             List<Map<String, Object>> entities, List<Map<String, Object>> relations,
                                             TextbookPgClient.Actor actor, String reason) throws Exception {
        long docVersion = bumpDocVersion(conn, bookId, metadata, actor);
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE public.graph_entities SET deleted_at = now(), updated_by = ?, updated_at = now() WHERE book_id = ? AND deleted_at IS NULL")) {
            ps.setString(1, actor.id());
            ps.setString(2, bookId);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE public.graph_relations SET deleted_at = now(), updated_by = ?, updated_at = now() WHERE book_id = ? AND deleted_at IS NULL")) {
            ps.setString(1, actor.id());
            ps.setString(2, bookId);
            ps.executeUpdate();
        }

        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO public.graph_entities (book_id, id, payload, unit_id, lesson_id, seq, rev, updated_by, updated_at, deleted_at) "
                        + "VALUES (?, ?, ?::jsonb, ?, ?, ?, 1, ?, now(), NULL) "
                        + "ON CONFLICT (book_id, id) DO UPDATE SET payload = EXCLUDED.payload, "
                        + "unit_id = EXCLUDED.unit_id, lesson_id = EXCLUDED.lesson_id, seq = EXCLUDED.seq, "
                        + "rev = public.graph_entities.rev + 1, updated_by = EXCLUDED.updated_by, updated_at = now(), deleted_at = NULL")) {
            int idx = 0;
            for (Map<String, Object> e : entities) {
                Map<String, Object> clean = new LinkedHashMap<>(e);
                clean.remove("_rev");
                clean.remove("_seq");
                String id = str(clean.get("id"));
                if (id.isEmpty()) id = "ent_" + (++idx);
                clean.put("id", id);
                String[] loc = extractLocation(clean);
                ps.setString(1, bookId);
                ps.setString(2, id);
                ps.setString(3, mapper.writeValueAsString(clean));
                ps.setString(4, loc[0]);
                ps.setString(5, loc[1]);
                ps.setDouble(6, ++idx);
                ps.setString(7, actor.id());
                ps.addBatch();
            }
            ps.executeBatch();
        }

        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO public.graph_relations (book_id, id, payload, source_id, target_id, seq, rev, updated_by, updated_at, deleted_at) "
                        + "VALUES (?, ?, ?::jsonb, ?, ?, ?, 1, ?, now(), NULL) "
                        + "ON CONFLICT (book_id, id) DO UPDATE SET payload = EXCLUDED.payload, "
                        + "source_id = EXCLUDED.source_id, target_id = EXCLUDED.target_id, seq = EXCLUDED.seq, "
                        + "rev = public.graph_relations.rev + 1, updated_by = EXCLUDED.updated_by, updated_at = now(), deleted_at = NULL")) {
            int idx = 0;
            for (Map<String, Object> r : relations) {
                Map<String, Object> clean = new LinkedHashMap<>(r);
                clean.remove("_rev");
                clean.remove("_seq");
                String id = str(clean.get("id"));
                if (id.isEmpty()) id = "rel_" + (++idx);
                clean.put("id", id);
                ps.setString(1, bookId);
                ps.setString(2, id);
                ps.setString(3, mapper.writeValueAsString(clean));
                ps.setString(4, str(clean.get("source_id")));
                ps.setString(5, str(clean.get("target_id")));
                ps.setDouble(6, ++idx);
                ps.setString(7, actor.id());
                ps.addBatch();
            }
            ps.executeBatch();
        }

        recordOp(conn, bookId, docVersion, Map.of("kind", reason, "entityCount", entities.size(), "relationCount", relations.size()), actor);
        return Map.of("bookId", bookId, "docVersion", docVersion, "entityCount", entities.size(), "relationCount", relations.size());
    }

    private long bumpDocVersion(Connection conn, String bookId, Map<String, Object> metadata,
                                TextbookPgClient.Actor actor) throws Exception {
        String metaJson = metadata == null ? "{}" : mapper.writeValueAsString(metadata);
        String sql = metadata == null
                ? "INSERT INTO public.graph_meta (book_id, metadata, doc_version, updated_by, updated_at) "
                + "VALUES (?, '{}'::jsonb, 1, ?, now()) "
                + "ON CONFLICT (book_id) DO UPDATE SET doc_version = public.graph_meta.doc_version + 1, "
                + "updated_by = EXCLUDED.updated_by, updated_at = now() RETURNING doc_version"
                : "INSERT INTO public.graph_meta (book_id, metadata, doc_version, updated_by, updated_at) "
                + "VALUES (?, ?::jsonb, 1, ?, now()) "
                + "ON CONFLICT (book_id) DO UPDATE SET metadata = EXCLUDED.metadata, "
                + "doc_version = public.graph_meta.doc_version + 1, updated_by = EXCLUDED.updated_by, updated_at = now() RETURNING doc_version";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            int i = 1;
            ps.setString(i++, bookId);
            if (metadata != null) ps.setString(i++, metaJson);
            ps.setString(i, actor.id());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 1L;
            }
        }
    }

    private void recordOp(Connection conn, String bookId, long docVersion, Object op,
                          TextbookPgClient.Actor actor) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO public.graph_ops (book_id, doc_version, op, actor_id, actor_name) VALUES (?, ?, ?::jsonb, ?, ?)")) {
            ps.setString(1, bookId);
            ps.setLong(2, docVersion);
            ps.setString(3, mapper.writeValueAsString(op));
            ps.setString(4, actor.id());
            ps.setString(5, actor.name());
            ps.executeUpdate();
        }
    }

    private void saveSnapshotRow(Connection conn, String bookId, String label, Map<String, Object> graph,
                                 String note, TextbookPgClient.Actor actor) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO public.graph_snapshots (book_id, label, graph, note, created_by, created_at) "
                        + "VALUES (?, ?, ?::jsonb, ?, ?, now()) "
                        + "ON CONFLICT (book_id, label) DO UPDATE SET graph = EXCLUDED.graph, "
                        + "note = EXCLUDED.note, created_by = EXCLUDED.created_by, created_at = now()")) {
            ps.setString(1, bookId);
            ps.setString(2, label);
            ps.setString(3, mapper.writeValueAsString(graph));
            ps.setString(4, note);
            ps.setString(5, actor.id());
            ps.executeUpdate();
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> asMapList(Object obj) {
        if (!(obj instanceof List<?> list)) return Collections.emptyList();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static String formatTs(Timestamp ts) {
        return ts == null ? null : ts.toInstant().toString();
    }
}
