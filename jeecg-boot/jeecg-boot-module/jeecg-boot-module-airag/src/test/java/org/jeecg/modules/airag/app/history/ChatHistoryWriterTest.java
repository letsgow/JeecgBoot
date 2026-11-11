package org.jeecg.modules.airag.app.history;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 仅使用 JDBC/事务边界替身，不连接真实数据库。 */
class ChatHistoryWriterTest {
    private JdbcTemplate jdbc;
    private PlatformTransactionManager manager;
    private TransactionStatus transactionStatus;
    private ChatHistoryWriter writer;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        manager = mock(PlatformTransactionManager.class);
        transactionStatus = mock(TransactionStatus.class);
        when(manager.getTransaction(any())).thenReturn(transactionStatus);
        writer = new ChatHistoryWriter(jdbc, manager, new ChatHistoryProperties());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void commitsCompleteSnapshotAndBindsTenantAndOriginalTextsToChildren() throws Exception {
        ChatHistoryPayload payload = sample();
        payload.setQuestion("原始问题".repeat(2_000));
        payload.setAnswer("完整答案".repeat(3_000));
        List<Map<Integer, Object>> boundRows = new ArrayList<>();
        doAnswer(invocation -> {
            Collection rows = invocation.getArgument(1);
            ParameterizedPreparedStatementSetter setter = invocation.getArgument(3);
            for (Object row : rows) {
                Map<Integer, Object> bindings = new LinkedHashMap<>();
                PreparedStatement statement = mock(PreparedStatement.class);
                doAnswer(binding -> {
                    bindings.put(binding.getArgument(0), binding.getArgument(1));
                    return null;
                }).when(statement).setObject(anyInt(), any());
                setter.setValues(statement, row);
                boundRows.add(bindings);
            }
            return new int[][]{{1}};
        }).when(jdbc).batchUpdate(anyString(), anyCollection(), anyInt(), any(ParameterizedPreparedStatementSetter.class));
        doAnswer(invocation -> {
            Object[] values = (Object[]) invocation.getRawArguments()[1];
            assertEquals(payload.getQuestion(), values[9]);
            assertEquals(payload.getAnswer(), values[10]);
            assertEquals(new Timestamp(1_000), values[17]);
            assertEquals(new Timestamp(2_000), values[18]);
            return 1;
        }).when(jdbc).update(eq(ChatHistoryWriter.HISTORY_INSERT), any(Object[].class));

        writer.write(payload);

        var ordered = inOrder(jdbc, manager);
        ordered.verify(manager).getTransaction(any());
        ordered.verify(jdbc).update(eq(ChatHistoryWriter.HISTORY_INSERT), any(Object[].class));
        ordered.verify(jdbc).batchUpdate(eq(ChatHistoryWriter.RETRIEVAL_INSERT), anyCollection(), eq(100),
                any(ParameterizedPreparedStatementSetter.class));
        ordered.verify(jdbc).batchUpdate(eq(ChatHistoryWriter.CHUNK_INSERT), anyCollection(), eq(100),
                any(ParameterizedPreparedStatementSetter.class));
        ordered.verify(manager).commit(transactionStatus);
        assertEquals(2, boundRows.size());
        Map<Integer, Object> retrieval = boundRows.get(0);
        assertEquals("tenant-1", retrieval.get(2));
        assertEquals("history-1", retrieval.get(3));
        assertEquals("改写后的检索问题", retrieval.get(10));
        assertEquals(7, retrieval.get(13));
        assertEquals(0.31, retrieval.get(14));
        assertEquals(0.52, retrieval.get(15));
        assertEquals(1, retrieval.get(17));
        assertEquals(0.73, retrieval.get(18));
        Map<Integer, Object> chunk = boundRows.get(1);
        assertEquals("tenant-1", chunk.get(2));
        assertEquals("retrieval-1", chunk.get(3));
        assertEquals(1, chunk.get(4));
        assertEquals(4, chunk.get(9));
        assertEquals(0.73, chunk.get(10));
        assertEquals("原始分片正文", chunk.get(11));
        assertEquals(1, chunk.get(12));
        assertEquals("实际裁剪后的上下文", chunk.get(13));
        verify(manager, never()).rollback(any());
        verify(jdbc, never()).query(eq(ChatHistoryWriter.IDENTITY_SQL), any(RowMapper.class),
                anyString(), anyString(), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"history", "retrieval", "chunk"})
    @SuppressWarnings("unchecked")
    void rollsBackWholeTransactionWhenAnyInsertFails(String stage) {
        doAnswer(invocation -> {
            if (stage.equals("history")) {
                throw new DataAccessResourceFailureException("sensitive database message");
            }
            return 1;
        }).when(jdbc).update(eq(ChatHistoryWriter.HISTORY_INSERT), any(Object[].class));
        doAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            if (stage.equals("retrieval") && sql.equals(ChatHistoryWriter.RETRIEVAL_INSERT)
                    || stage.equals("chunk") && sql.equals(ChatHistoryWriter.CHUNK_INSERT)) {
                throw new DataAccessResourceFailureException("sensitive database message");
            }
            return new int[][]{{1}};
        }).when(jdbc).batchUpdate(anyString(), anyCollection(), anyInt(), any(ParameterizedPreparedStatementSetter.class));

        assertThrows(DataAccessResourceFailureException.class, () -> writer.write(sample()));

        verify(manager).rollback(transactionStatus);
        verify(manager, never()).commit(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"same", "id-conflict", "request-conflict", "tenant-conflict", "two-rows"})
    @SuppressWarnings("unchecked")
    void replaySkipsEntireSnapshotWithoutChangingHumanReviewAndRejectsIdentityCollision(String scenario) {
        org.mockito.Mockito.doThrow(new DuplicateKeyException("duplicate snapshot"))
                .when(jdbc).update(eq(ChatHistoryWriter.HISTORY_INSERT), any(Object[].class));
        var same = new ChatHistoryWriter.StoredIdentity("history-1", "tenant-1", "request-1");
        existing(switch (scenario) {
            case "id-conflict" -> List.of(new ChatHistoryWriter.StoredIdentity("another-id", "tenant-1", "request-1"));
            case "request-conflict" -> List.of(new ChatHistoryWriter.StoredIdentity("history-1", "tenant-1", "another-request"));
            case "tenant-conflict" -> List.of(new ChatHistoryWriter.StoredIdentity("history-1", "another-tenant", "request-1"));
            case "two-rows" -> List.of(same, new ChatHistoryWriter.StoredIdentity("another-id", "tenant-1", "request-1"));
            default -> List.of(same);
        });
        if (scenario.equals("same")) {
            assertDoesNotThrow(() -> writer.write(sample()));
        } else {
            assertThrows(IllegalArgumentException.class, () -> writer.write(sample()));
        }
        verify(manager).rollback(transactionStatus);
        verify(manager, never()).commit(any());
        // 重复 INSERT 的事务回滚后只读核对身份，不更新已有行或 review_* 字段。
        verify(jdbc).query(eq(ChatHistoryWriter.IDENTITY_SQL), any(RowMapper.class),
                eq("history-1"), eq("tenant-1"), eq("request-1"));
        verify(jdbc, never()).batchUpdate(anyString(), anyCollection(), anyInt(),
                any(ParameterizedPreparedStatementSetter.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"history-id", "retrieval-id", "duplicate-rank", "version", "running", "oversized-name", "nan-score"})
    void rejectsBrokenAssociationsBeforeOpeningTransaction(String scenario) {
        ChatHistoryPayload payload = sample();
        var retrieval = payload.getRetrievals().get(0);
        var chunk = retrieval.getChunks().get(0);
        switch (scenario) {
            case "history-id" -> retrieval.setHistoryId("unrelated-history");
            case "retrieval-id" -> chunk.setRetrievalId("unrelated-retrieval");
            case "duplicate-rank" -> {
                ChatHistoryPayload.Chunk duplicate = new ChatHistoryPayload.Chunk();
                duplicate.setId("another-chunk");
                duplicate.setRetrievalId(retrieval.getId());
                duplicate.setRankNo(chunk.getRankNo());
                retrieval.getChunks().add(duplicate);
            }
            case "version" -> payload.setPayloadVersion(2);
            case "running" -> payload.setStatus("RUNNING");
            case "oversized-name" -> payload.setAppName("字".repeat(101));
            case "nan-score" -> chunk.setScore(Double.NaN);
            default -> throw new AssertionError(scenario);
        }
        assertThrows(IllegalArgumentException.class, () -> writer.write(payload));
        verifyNoInteractions(jdbc, manager);
    }

    @SuppressWarnings("unchecked")
    private void existing(List<ChatHistoryWriter.StoredIdentity> identities) {
        when(jdbc.query(eq(ChatHistoryWriter.IDENTITY_SQL), any(RowMapper.class),
                eq("history-1"), eq("tenant-1"), eq("request-1"))).thenReturn(identities);
    }

    static ChatHistoryPayload sample() {
        ChatHistoryPayload payload = new ChatHistoryPayload();
        payload.setId("history-1");
        payload.setTenantId("tenant-1");
        payload.setRequestId("request-1");
        payload.setAppId("app-1");
        payload.setConversationId("conversation-1");
        payload.setResponseMode("STREAM");
        payload.setQuestion("原始问题");
        payload.setAnswer("完整答案");
        payload.setStatus("SUCCESS");
        payload.setRetrievalCaptureStatus("COMPLETE");
        payload.setIsGapCandidate(0);
        payload.setCreateTime(new Date(1_000));
        payload.setFinishTime(new Date(2_000));
        ChatHistoryPayload.Retrieval retrieval = new ChatHistoryPayload.Retrieval();
        retrieval.setId("retrieval-1");
        retrieval.setHistoryId(payload.getId());
        retrieval.setRetrievalKey("retrieval-call-1");
        retrieval.setKnowledgeId("knowledge-1");
        retrieval.setSourceType("KNOWLEDGE");
        retrieval.setQueryText("改写后的检索问题");
        retrieval.setScoreMetric("COSINE");
        retrieval.setTopK(7);
        retrieval.setMinScore(0.31);
        retrieval.setLowScoreThreshold(0.52);
        retrieval.setMaxScore(0.73);
        retrieval.setHitCount(1);
        retrieval.setRetrievalStatus("HIT");
        retrieval.setCreateTime(new Date(1_200));
        retrieval.setFinishTime(new Date(1_800));
        ChatHistoryPayload.Chunk chunk = new ChatHistoryPayload.Chunk();
        chunk.setId("chunk-1");
        chunk.setRetrievalId(retrieval.getId());
        chunk.setRankNo(1);
        chunk.setChunkIndex(4);
        chunk.setScore(0.73);
        chunk.setChunkText("原始分片正文");
        chunk.setContextText("实际裁剪后的上下文");
        chunk.setUsedInContext(1);
        chunk.setCreateTime(new Date(1_800));
        retrieval.getChunks().add(chunk);
        payload.getRetrievals().add(retrieval);
        return payload;
    }
}
