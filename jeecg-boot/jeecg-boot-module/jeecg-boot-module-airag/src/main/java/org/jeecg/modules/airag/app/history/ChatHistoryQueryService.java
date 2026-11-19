package org.jeecg.modules.airag.app.history;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jeecg.common.exception.JeecgBootBizTipException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 只读查询 MySQL 问答及召回快照，不读取 Redis 或当前向量库内容。 */
@Service
public class ChatHistoryQueryService {
    public static final String DEFAULT_PAGE_NO = "1";
    public static final String DEFAULT_PAGE_SIZE = "20";
    public static final int MAX_PAGE_SIZE = 100;
    /** 与项目全局 jackson 日期格式保持一致，前端可直接复用现有格式化方法。 */
    private static final String DATE_TIME_FORMAT = "yyyy-MM-dd HH:mm:ss";
    private static final LocalDate MAX_MYSQL_DATE = LocalDate.of(9999, 12, 31);

    private final JdbcTemplate jdbc;

    public ChatHistoryQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<DailyCount> daily(String tenantId, String appId, String startDate, String endDate) {
        var sessions = sessions(tenantId, appId, parseDate(startDate, "startDate"), parseDate(endDate, "endDate"));
        return jdbc.query("""
                SELECT CAST(first_time AS DATE) AS session_date, COUNT(*) AS session_count
                FROM (%s) s GROUP BY session_date ORDER BY session_date DESC
                """.formatted(sessions.sql()), (rs, row) -> new DailyCount(
                rs.getObject("session_date", LocalDate.class), rs.getLong("session_count")), sessions.args().toArray());
    }

    public Page<SessionSummary> page(String tenantId, String appId, String date, int pageNo, int pageSize,
                                     String sortField, String sortOrder) {
        if (pageNo < 1 || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw invalid("pageNo 必须大于等于 1，pageSize 必须在 1 到 " + MAX_PAGE_SIZE + " 之间");
        }
        SessionSort sort = SessionSort.parse(sortField);
        boolean descending = parseDescending(sortOrder);
        LocalDate day = parseDate(date, "date");
        var sessions = sessions(tenantId, appId, day, day);
        long offset = (long) (pageNo - 1) * pageSize;

        // 先按会话分页，再读取本页首轮完整问答，避免正文参与全量排序或聚合。
        String sql = """
                WITH sessions AS (%s),
                selected_sessions AS (
                    SELECT * FROM sessions
                    %s LIMIT ? OFFSET ?
                )
                SELECT totals.total, s.conversation_id, s.first_time, s.last_time, s.turn_count,
                       h.app_id, h.app_name, h.question AS first_question, h.answer AS first_answer
                FROM (SELECT COUNT(*) AS total FROM sessions) totals
                LEFT JOIN selected_sessions s ON 1 = 1
                LEFT JOIN airag_chat_history h ON h.id = (
                    SELECT first_turn.id FROM airag_chat_history first_turn
                    WHERE first_turn.tenant_id = ? AND first_turn.conversation_id = s.conversation_id
                      AND first_turn.create_time = s.first_time
                    ORDER BY first_turn.id ASC LIMIT 1
                )
                %s
                """.formatted(sessions.sql(), sort.orderBy("", descending), sort.orderBy("s.", descending));
        var args = new ArrayList<>(sessions.args());
        args.add(pageSize);
        args.add(offset);
        args.add(tenantId);
        return jdbc.query(sql, rs -> {
            rs.next(); // COUNT 聚合配合 LEFT JOIN 至少返回一行。
            var page = new Page<SessionSummary>(pageNo, pageSize, rs.getLong("total"));
            var records = new ArrayList<SessionSummary>();
            do {
                String id = rs.getString("app_id");
                if (id != null) {
                    records.add(new SessionSummary(id, rs.getString("app_name"), rs.getString("conversation_id"),
                            rs.getString("first_question"), rs.getString("first_answer"), rs.getObject("first_time", LocalDateTime.class),
                            rs.getObject("last_time", LocalDateTime.class), rs.getLong("turn_count")));
                }
            } while (rs.next());
            return page.setRecords(records);
        }, args.toArray());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SessionDetail detail(String tenantId, String appId, String conversationId) {
        if (conversationId == null || conversationId.isBlank()) {
            throw invalid("conversationId 不能为空");
        }
        var args = new ArrayList<Object>(List.of(tenantId, conversationId));
        String appFilter = "";
        if (appId != null && !appId.isBlank()) {
            // 应用仅筛选会话资格，不裁掉同一会话在其他应用下的轮次。
            appFilter = """
                    AND EXISTS (SELECT 1 FROM airag_chat_history member
                        WHERE member.tenant_id = h.tenant_id AND member.conversation_id = h.conversation_id
                          AND member.app_id = ?)
                    """;
            args.add(appId);
        }
        var records = jdbc.query("""
                SELECT h.id, h.app_id, h.app_name, h.request_id, h.topic_id, h.question, h.answer, h.status,
                       h.error_code, h.retrieval_capture_status, h.create_time, h.finish_time
                FROM airag_chat_history h WHERE h.tenant_id = ? AND h.conversation_id = ?
                %s ORDER BY h.create_time ASC, h.id ASC
                """.formatted(appFilter), (rs, row) -> new DetailRow(rs.getString("app_id"), rs.getString("app_name"), new Turn(
                rs.getString("id"), rs.getString("app_id"), rs.getString("app_name"),
                rs.getString("request_id"), rs.getString("topic_id"), rs.getString("question"), rs.getString("answer"),
                rs.getString("status"), rs.getString("error_code"), rs.getString("retrieval_capture_status"),
                rs.getObject("create_time", LocalDateTime.class), rs.getObject("finish_time", LocalDateTime.class),
                new ArrayList<>())), args.toArray());
        if (records.isEmpty()) {
            throw new JeecgBootBizTipException("会话不存在", 404);
        }
        Map<String, List<RecallChunk>> chunksByHistory = new HashMap<>();
        records.forEach(record -> chunksByHistory.put(record.turn().historyId(), record.turn().chunks()));
        // 整个会话一次加载分片，不逐轮查库；每条关联均校验租户，避免跨租户串入。
        jdbc.query("""
                SELECT r.history_id, r.id AS retrieval_id, r.retrieval_key, r.knowledge_id, r.knowledge_name,
                       r.source_type, r.query_text, r.score_metric, r.retrieval_status,
                       c.id, c.rank_no, c.embedding_id, c.doc_id, c.doc_name, c.chunk_index, c.score,
                       c.chunk_text, c.used_in_context, c.context_text
                FROM airag_chat_history h
                JOIN airag_chat_retrieval r ON r.history_id = h.id AND r.tenant_id = h.tenant_id
                JOIN airag_chat_retrieval_chunk c ON c.retrieval_id = r.id AND c.tenant_id = r.tenant_id
                WHERE h.tenant_id = ? AND h.conversation_id = ?
                ORDER BY h.create_time ASC, h.id ASC, r.create_time ASC, r.id ASC, c.rank_no ASC, c.id ASC
                """, (RowCallbackHandler) rs -> chunksByHistory.get(rs.getString("history_id")).add(new RecallChunk(
                rs.getString("id"), rs.getString("retrieval_id"), rs.getString("retrieval_key"),
                rs.getString("knowledge_id"), rs.getString("knowledge_name"), rs.getString("source_type"),
                rs.getString("query_text"), rs.getString("score_metric"), rs.getString("retrieval_status"),
                rs.getInt("rank_no"), rs.getString("embedding_id"), rs.getString("doc_id"), rs.getString("doc_name"),
                rs.getObject("chunk_index", Integer.class), rs.getDouble("score"), rs.getString("chunk_text"),
                rs.getObject("used_in_context", Integer.class), rs.getString("context_text"))), tenantId, conversationId);
        return new SessionDetail(records.get(0).appId(), records.get(0).appName(), conversationId,
                records.stream().map(DetailRow::turn).toList());
    }

    private static SqlQuery sessions(String tenantId, String appId, LocalDate start, LocalDate end) {
        if (start != null && end != null && start.isAfter(end)) {
            throw invalid("startDate 不能晚于 endDate");
        }
        var sql = new StringBuilder("""
                SELECT conversation_id, MIN(create_time) AS first_time,
                       MAX(create_time) AS last_time, COUNT(*) AS turn_count
                FROM airag_chat_history WHERE tenant_id = ?
                """);
        var args = new ArrayList<>();
        args.add(tenantId);
        sql.append(" GROUP BY conversation_id HAVING 1 = 1");
        if (appId != null && !appId.isBlank()) {
            sql.append(" AND SUM(CASE WHEN app_id = ? THEN 1 ELSE 0 END) > 0");
            args.add(appId);
        }
        // 日期必须在聚合后过滤，否则跨天会话会被误认为是在后续问答当天开始。
        if (start != null) {
            sql.append(" AND MIN(create_time) >= ?");
            args.add(start.atStartOfDay());
        }
        if (end != null && !end.equals(MAX_MYSQL_DATE)) {
            sql.append(" AND MIN(create_time) < ?");
            args.add(end.plusDays(1).atStartOfDay());
        }
        return new SqlQuery(sql.toString(), args);
    }

    private static LocalDate parseDate(String value, String name) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            if (value.length() == 10) {
                LocalDate date = LocalDate.parse(value);
                if (date.getYear() >= 1000) {
                    return date;
                }
            }
        } catch (DateTimeParseException ignored) {
            // 统一返回参数格式错误，不回显外部输入。
        }
        throw invalid(name + " 必须是 yyyy-MM-dd 格式的有效日期");
    }

    private static boolean parseDescending(String sortOrder) {
        if (sortOrder == null || sortOrder.isBlank()) {
            return true;
        }
        return switch (sortOrder.trim().toLowerCase(Locale.ROOT)) {
            case "desc" -> true;
            case "asc" -> false;
            default -> throw invalid("sortOrder 只能是 asc 或 desc");
        };
    }

    private static JeecgBootBizTipException invalid(String message) {
        return new JeecgBootBizTipException(message, 400);
    }

    /** 排序字段白名单，仅允许会话聚合列，避免排序参数拼接进 SQL。 */
    private enum SessionSort {
        FIRST_TIME("firstTime", "first_time"),
        LAST_TIME("lastTime", "last_time"),
        TURN_COUNT("turnCount", "turn_count");

        private final String requestName;
        private final String column;

        SessionSort(String requestName, String column) {
            this.requestName = requestName;
            this.column = column;
        }

        static SessionSort parse(String value) {
            if (value == null || value.isBlank()) {
                return FIRST_TIME;
            }
            for (SessionSort sort : values()) {
                if (sort.requestName.equals(value.trim())) {
                    return sort;
                }
            }
            throw invalid("sortField 只能是 firstTime、lastTime 或 turnCount");
        }

        /** 同值按会话 ID 排序，保证静态数据下分页顺序确定。 */
        String orderBy(String prefix, boolean descending) {
            return "ORDER BY " + prefix + column + (descending ? " DESC" : " ASC")
                    + ", " + prefix + "conversation_id ASC";
        }
    }

    private record SqlQuery(String sql, List<Object> args) { }
    private record DetailRow(String appId, String appName, Turn turn) { }

    @Schema(description = "以当前租户内不同 conversationId 计数，归入首条已归档问答的日期")
    public record DailyCount(@Schema(example = "2026-11-18") @JsonFormat(pattern = "yyyy-MM-dd") LocalDate date,
                             @Schema(example = "12") long sessionCount) { }

    public record SessionSummary(@Schema(description = "会话首轮所属应用 ID") String appId,
                                 @Schema(description = "首轮应用名称快照") String appName, String conversationId,
                                 @Schema(description = "首轮完整问题，不截断") String firstQuestion,
                                 @Schema(description = "与 firstQuestion 同一轮的完整回答，未生成时可为 null") String firstAnswer,
                                 @JsonFormat(pattern = DATE_TIME_FORMAT) LocalDateTime firstTime,
                                 @JsonFormat(pattern = DATE_TIME_FORMAT) LocalDateTime lastTime,
                                 @Schema(description = "会话累计归档轮数，含跨天、跨应用轮次") long turnCount) { }

    public record SessionDetail(@Schema(description = "会话首轮所属应用 ID") String appId, String appName, String conversationId,
                                @Schema(description = "完整归档问答，含跨应用、跨天轮次；按请求创建时间、历史 ID 正序") List<Turn> turns) { }

    public record Turn(String historyId, String appId, String appName, String requestId, String topicId, String question, String answer,
                       @Schema(description = "归档状态：SUCCESS/FAILED/CANCELLED/TIMED_OUT/INTERRUPTED") String status,
                       String errorCode,
                       @Schema(description = "召回轨迹采集状态：PENDING/COMPLETE/INCOMPLETE，空分片数组不代表采集完整") String retrievalCaptureStatus,
                       @JsonFormat(pattern = DATE_TIME_FORMAT) LocalDateTime createTime,
                       @JsonFormat(pattern = DATE_TIME_FORMAT) LocalDateTime finishTime,
                       @Schema(description = "本轮已归档召回分片；无分片为 []。按检索创建时间、检索 ID、检索内排名排序，保留重复召回")
                       List<RecallChunk> chunks) { }

    @Schema(description = "本轮单个召回分片快照，平铺携带所属检索和知识库信息，不额外嵌套检索层")
    public record RecallChunk(String id, String retrievalId, String retrievalKey, String knowledgeId, String knowledgeName,
                              String sourceType, String queryText,
                              @Schema(description = "分数口径，不同口径的分数不可直接比较") String scoreMetric,
                              String retrievalStatus,
                              @Schema(description = "该次检索内的相关性排名，从 1 开始") int rankNo,
                              String embeddingId, String docId, String docName,
                              @Schema(description = "原始分片编号，从 0 开始；旧数据可为 null") Integer chunkIndex,
                              double score, String chunkText,
                              @Schema(description = "1 实际送入模型上下文、0 未送入、null 未知") Integer usedInContext,
                              @Schema(description = "实际送入模型的裁剪后文本，未知或未送入时可为 null") String contextText) { }
}
