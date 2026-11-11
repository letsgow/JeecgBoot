package org.jeecg.modules.airag.app.history;

import com.alibaba.fastjson.JSON;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 一个消息对应一个父子事务；重投仅跳过完整的已有记录，不更新人工核查字段。 */
@Component
public class ChatHistoryWriter {
    static final String IDENTITY_SQL = """
            SELECT id, tenant_id, request_id FROM airag_chat_history
            WHERE id = ? OR (tenant_id = ? AND request_id = ?)
            """;
    static final String HISTORY_INSERT = """
            INSERT INTO airag_chat_history
            (id, tenant_id, request_id, app_id, app_name, conversation_id, topic_id, user_id,
             response_mode, question, answer, attachments_json, status, error_code, error_message,
             retrieval_capture_status, is_gap_candidate, create_time, finish_time)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    static final String RETRIEVAL_INSERT = """
            INSERT INTO airag_chat_retrieval
            (id, tenant_id, history_id, retrieval_key, knowledge_id, knowledge_name, source_type,
             flow_id, node_id, query_text, embedding_model_id, score_metric, top_k, min_score,
             low_score_threshold, retrieval_status, hit_count, max_score, error_code, error_message,
             create_time, finish_time)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    static final String CHUNK_INSERT = """
            INSERT INTO airag_chat_retrieval_chunk
            (id, tenant_id, retrieval_id, rank_no, embedding_id, store_location, doc_id, doc_name,
             chunk_index, score, chunk_text, used_in_context, context_text, create_time)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final Set<String> HISTORY_STATUSES = Set.of(
            "SUCCESS", "FAILED", "CANCELLED", "TIMED_OUT", "INTERRUPTED");
    private static final Set<String> RETRIEVAL_STATUSES = Set.of(
            "NO_HIT", "LOW_SCORE", "HIT", "UNASSESSED", "ERROR", "INTERRUPTED");
    private static final int MEDIUMTEXT_MAX_BYTES = 16_777_215;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final int batchSize;

    public ChatHistoryWriter(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                             ChatHistoryProperties properties) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setTimeout(properties.getTransactionTimeoutSeconds());
        this.batchSize = properties.getInsertBatchSize();
    }

    /** 返回时事务已经提交；任何异常均由消费端保留 pending 重试。 */
    public void write(ChatHistoryPayload payload) {
        validate(payload);
        try {
            transaction.executeWithoutResult(status -> insertSnapshot(payload));
        } catch (DuplicateKeyException duplicate) {
            // 先插入而不是先锁定不存在的行，避免并发新请求产生间隙锁竞争。
            // 到达此处时本次父子事务已回滚；只接受同一稳定快照的重复投递。
            List<StoredIdentity> existing = jdbc.query(IDENTITY_SQL,
                    (rs, rowNum) -> new StoredIdentity(rs.getString("id"),
                            rs.getString("tenant_id"), rs.getString("request_id")),
                    payload.getId(), payload.getTenantId(), payload.getRequestId());
            if (existing.size() != 1 || !existing.get(0).matches(payload)) {
                throw new IllegalArgumentException("Conflicting chat history identity");
            }
        }
    }

    private void insertSnapshot(ChatHistoryPayload payload) {
        jdbc.update(HISTORY_INSERT, payload.getId(), payload.getTenantId(), payload.getRequestId(),
                payload.getAppId(), payload.getAppName(), payload.getConversationId(), payload.getTopicId(),
                payload.getUserId(), payload.getResponseMode(), payload.getQuestion(), payload.getAnswer(),
                payload.getAttachmentsJson(), payload.getStatus(), payload.getErrorCode(), payload.getErrorMessage(),
                payload.getRetrievalCaptureStatus(), payload.getIsGapCandidate(),
                timestamp(payload.getCreateTime()), timestamp(payload.getFinishTime()));
        if (!payload.getRetrievals().isEmpty()) {
            jdbc.batchUpdate(RETRIEVAL_INSERT, payload.getRetrievals(), batchSize, (ps, r) -> bind(ps,
                    r.getId(), payload.getTenantId(), r.getHistoryId(), r.getRetrievalKey(), r.getKnowledgeId(),
                    r.getKnowledgeName(), r.getSourceType(), r.getFlowId(), r.getNodeId(), r.getQueryText(),
                    r.getEmbeddingModelId(), r.getScoreMetric(), r.getTopK(), r.getMinScore(),
                    r.getLowScoreThreshold(), r.getRetrievalStatus(), r.getHitCount(), r.getMaxScore(),
                    r.getErrorCode(), r.getErrorMessage(), r.getCreateTime(), r.getFinishTime()));
        }
        for (ChatHistoryPayload.Retrieval retrieval : payload.getRetrievals()) {
            if (!retrieval.getChunks().isEmpty()) {
                jdbc.batchUpdate(CHUNK_INSERT, retrieval.getChunks(), batchSize, (ps, c) -> bind(ps,
                        c.getId(), payload.getTenantId(), c.getRetrievalId(), c.getRankNo(), c.getEmbeddingId(),
                        c.getStoreLocation(), c.getDocId(), c.getDocName(), c.getChunkIndex(), c.getScore(),
                        c.getChunkText(), c.getUsedInContext(), c.getContextText(), c.getCreateTime()));
            }
        }
    }

    private static void bind(PreparedStatement statement, Object... values) throws SQLException {
        for (int index = 0; index < values.length; index++) {
            Object value = values[index];
            statement.setObject(index + 1, value instanceof Date date ? timestamp(date) : value);
        }
    }

    private static Timestamp timestamp(Date value) {
        return value == null ? null : new Timestamp(value.getTime());
    }

    record StoredIdentity(String id, String tenantId, String requestId) {
        boolean matches(ChatHistoryPayload payload) {
            return Objects.equals(id, payload.getId()) && Objects.equals(tenantId, payload.getTenantId())
                    && Objects.equals(requestId, payload.getRequestId());
        }
    }

    /** 校验稳定关联和列边界，避免坏消息或非严格 SQL 模式静默截断。 */
    static void validate(ChatHistoryPayload p) {
        require(p != null && p.getPayloadVersion() == 1, "payloadVersion");
        required(p.getId(), 36, "id");
        require(p.getTenantId() != null, "tenantId");
        limited(p.getTenantId(), 32, "tenantId");
        required(p.getRequestId(), 36, "requestId");
        required(p.getAppId(), 36, "appId");
        limited(p.getAppName(), 100, "appName");
        required(p.getConversationId(), 36, "conversationId");
        limited(p.getTopicId(), 36, "topicId");
        limited(p.getUserId(), 36, "userId");
        require(Set.of("STREAM", "BLOCKING").contains(nullToEmpty(p.getResponseMode())), "responseMode");
        text(p.getQuestion(), true, "question");
        text(p.getAnswer(), false, "answer");
        require(p.getAttachmentsJson() == null || JSON.isValid(p.getAttachmentsJson()), "attachmentsJson");
        require(HISTORY_STATUSES.contains(nullToEmpty(p.getStatus())), "status");
        limited(p.getErrorCode(), 64, "errorCode");
        limited(p.getErrorMessage(), 1_000, "errorMessage");
        require(Set.of("COMPLETE", "INCOMPLETE").contains(nullToEmpty(p.getRetrievalCaptureStatus())),
                "retrievalCaptureStatus");
        flag(p.getIsGapCandidate(), "isGapCandidate");
        require(p.getCreateTime() != null && p.getFinishTime() != null && p.getRetrievals() != null, "history lifecycle");
        Set<String> retrievalIds = new HashSet<>();
        Set<String> chunkIds = new HashSet<>();
        Set<List<String>> retrievalKeys = new HashSet<>();
        for (ChatHistoryPayload.Retrieval r : p.getRetrievals()) {
            require(r != null, "retrieval");
            required(r.getId(), 36, "retrieval.id");
            require(retrievalIds.add(r.getId()) && p.getId().equals(r.getHistoryId()), "retrieval.historyId");
            required(r.getRetrievalKey(), 36, "retrievalKey");
            required(r.getKnowledgeId(), 36, "knowledgeId");
            require(retrievalKeys.add(List.of(r.getRetrievalKey(), r.getKnowledgeId())), "retrieval uniqueness");
            limited(r.getKnowledgeName(), 100, "knowledgeName");
            require(Set.of("KNOWLEDGE", "MEMORY").contains(nullToEmpty(r.getSourceType())), "sourceType");
            limited(r.getFlowId(), 36, "flowId");
            limited(r.getNodeId(), 64, "nodeId");
            text(r.getQueryText(), true, "queryText");
            limited(r.getEmbeddingModelId(), 36, "embeddingModelId");
            required(r.getScoreMetric(), 64, "scoreMetric");
            require(r.getTopK() != null && r.getTopK() >= 0, "topK");
            require(r.getHitCount() == null || r.getHitCount() >= 0, "hitCount");
            finite(r.getMinScore(), "minScore");
            finite(r.getLowScoreThreshold(), "lowScoreThreshold");
            finite(r.getMaxScore(), "maxScore");
            require(RETRIEVAL_STATUSES.contains(nullToEmpty(r.getRetrievalStatus())), "retrievalStatus");
            limited(r.getErrorCode(), 64, "retrieval.errorCode");
            limited(r.getErrorMessage(), 1_000, "retrieval.errorMessage");
            require(r.getCreateTime() != null && r.getChunks() != null, "retrieval lifecycle");
            Set<Integer> ranks = new HashSet<>();
            for (ChatHistoryPayload.Chunk c : r.getChunks()) {
                require(c != null, "chunk");
                required(c.getId(), 36, "chunk.id");
                require(chunkIds.add(c.getId()) && r.getId().equals(c.getRetrievalId()), "chunk.retrievalId");
                require(c.getRankNo() != null && c.getRankNo() > 0 && ranks.add(c.getRankNo()), "rankNo");
                limited(c.getEmbeddingId(), 128, "embeddingId");
                limited(c.getStoreLocation(), 255, "storeLocation");
                limited(c.getDocId(), 36, "docId");
                limited(c.getDocName(), 255, "docName");
                require(c.getScore() != null, "score");
                finite(c.getScore(), "score");
                text(c.getChunkText(), true, "chunkText");
                text(c.getContextText(), false, "contextText");
                flag(c.getUsedInContext(), "usedInContext");
                require(c.getCreateTime() != null, "chunk.createTime");
            }
        }
    }

    private static void required(String value, int length, String field) {
        require(value != null && !value.isBlank(), field);
        limited(value, length, field);
    }

    private static void limited(String value, int length, String field) {
        require(value == null || value.codePointCount(0, value.length()) <= length, field);
    }

    private static void text(String value, boolean required, String field) {
        require(!required || value != null, field);
        require(value == null || value.getBytes(StandardCharsets.UTF_8).length <= MEDIUMTEXT_MAX_BYTES, field);
    }

    private static void finite(Double value, String field) {
        require(value == null || Double.isFinite(value), field);
    }

    private static void flag(Integer value, String field) {
        require(value == null || value == 0 || value == 1, field);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static void require(boolean valid, String field) {
        if (!valid) {
            throw new IllegalArgumentException("Invalid chat history " + field);
        }
    }
}
