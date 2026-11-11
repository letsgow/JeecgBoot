package org.jeecg.modules.airag.app.history;

import com.alibaba.fastjson.JSON;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStreamCommands;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 消费状态与 Redis 适配边界测试，不连接真实 Redis、不启动服务。 */
class ChatHistoryQueueTest {
    private ChatHistoryProperties properties;
    private ChatHistoryQueue.StreamStore store;
    private ChatHistoryWriter writer;
    private ChatHistoryQueue queue;

    @BeforeEach
    void setUp() {
        properties = new ChatHistoryProperties();
        store = mock(ChatHistoryQueue.StreamStore.class);
        writer = mock(ChatHistoryWriter.class);
        queue = new ChatHistoryQueue(properties, store, writer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"redis-unavailable", "full", "serialization", "oversized"})
    void publishingFailureDoesNotEscapeOrFallBackToDatabase(String failure) {
        ChatHistoryPayload payload = ChatHistoryWriterTest.sample();
        if (failure.equals("redis-unavailable")) {
            when(store.publish(any(), anyLong())).thenThrow(new RedisConnectionFailureException("secret-credential"));
        } else if (failure.equals("oversized")) {
            properties.setMaxPayloadBytes(1);
        } else if (!failure.equals("serialization")) {
            when(store.publish(any(), anyLong())).thenReturn(false);
        }
        ChatHistoryPayload input = payload;
        if (failure.equals("serialization")) {
            try (var serializer = mockStatic(JSON.class)) {
                serializer.when(() -> JSON.toJSONString(input)).thenThrow(new IllegalStateException("secret-answer"));
                assertDoesNotThrow(() -> queue.publish(input));
            }
        } else assertDoesNotThrow(() -> queue.publish(input));
        verifyNoInteractions(writer);
        if (failure.equals("serialization") || failure.equals("oversized")) {
            verifyNoInteractions(store);
        } else {
            verify(store).publish(any(), eq(10_000L));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void publishesVersionedCompleteSnapshotAndHonorsGlobalDisable() {
        ChatHistoryPayload payload = ChatHistoryWriterTest.sample();
        payload.setAnswer("完整原文".repeat(5_000));
        when(store.publish(any(), anyLong())).thenReturn(true);
        queue.publish(payload);
        ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
        verify(store).publish(captor.capture(), eq(10_000L));
        assertEquals("1", captor.getValue().get("payloadVersion"));
        assertEquals(payload.getRequestId(), captor.getValue().get("requestId"));
        assertEquals(payload, JSON.parseObject(captor.getValue().get("payload"), ChatHistoryPayload.class));
        properties.setEnabled(false);
        var disabledStore = mock(ChatHistoryQueue.StreamStore.class);
        new ChatHistoryQueue(properties, disabledStore, writer).publish(payload);
        verifyNoInteractions(disabledStore, writer);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void acknowledgesAndDeletesOnlyAfterWriterReturnsFromCommit(boolean committed) {
        ChatHistoryQueue.StreamMessage message = message();
        if (!committed) {
            doThrow(new DataAccessResourceFailureException("sensitive-sql")).when(writer).write(any());
        }
        queue.process(message, 1);
        if (committed) {
            var ordered = inOrder(writer, store);
            ordered.verify(writer).write(ChatHistoryWriterTest.sample());
            ordered.verify(store).acknowledgeAndDelete(message.id());
        } else {
            verify(store, never()).acknowledgeAndDelete(any());
        }
        verify(store, never()).deadLetter(any(), anyLong(), any(), anyLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"success", "full", "redis-failure"})
    void exhaustedRetryMovesToDeadLetterWithoutAcknowledgingOnFailure(String outcome) {
        ChatHistoryQueue.StreamMessage message = message();
        doThrow(new DataAccessResourceFailureException("sensitive-sql")).when(writer).write(any());
        if (outcome.equals("redis-failure")) {
            when(store.deadLetter(any(), anyLong(), anyString(), anyLong()))
                    .thenThrow(new RedisConnectionFailureException("secret-credential"));
        } else {
            when(store.deadLetter(any(), anyLong(), anyString(), anyLong())).thenReturn(outcome.equals("success"));
        }
        assertDoesNotThrow(() -> queue.process(message, 5));
        verify(store).deadLetter(message, 5, "DataAccessResourceFailureException", 1_000);
        // ACK/DEL 由写死信 Lua 内部执行，失败分支不能单独确认源消息。
        verify(store, never()).acknowledgeAndDelete(any());
    }

    @ParameterizedTest
    @ValueSource(longs = {6, 20})
    void aFullDeadLetterDoesNotCauseUnlimitedDatabaseRetries(long deliveries) {
        queue.process(message(), deliveries);
        verifyNoInteractions(writer);
        verify(store).deadLetter(any(), eq(deliveries), eq("RetryLimitExceededException"), eq(1_000L));
        verify(store, never()).acknowledgeAndDelete(any());
    }

    @Test
    void failedAcknowledgementKeepsCommittedMessagePendingWithoutDeadLettering() {
        doThrow(new RedisConnectionFailureException("secret-credential"))
                .when(store).acknowledgeAndDelete(any());
        assertDoesNotThrow(() -> queue.process(message(), 5));
        verify(writer).write(ChatHistoryWriterTest.sample());
        verify(store, never()).deadLetter(any(), anyLong(), any(), anyLong());
    }

    @ParameterizedTest
    @ValueSource(strings = {"envelope-version", "payload-version", "request-mismatch", "bad-json", "empty-json"})
    void malformedEnvelopeCannotWriteDatabaseOrRetryForever(String scenario) {
        Map<String, String> fields = new LinkedHashMap<>(message().fields());
        switch (scenario) {
            case "envelope-version" -> fields.put("payloadVersion", "2");
            case "payload-version" -> {
                ChatHistoryPayload payload = ChatHistoryWriterTest.sample();
                payload.setPayloadVersion(2);
                fields.put("payload", JSON.toJSONString(payload));
            }
            case "request-mismatch" -> fields.put("requestId", "unrelated-request");
            case "bad-json" -> fields.put("payload", "{malformed");
            case "empty-json" -> fields.put("payload", "null");
            default -> throw new AssertionError(scenario);
        }
        queue.process(new ChatHistoryQueue.StreamMessage("1-0", fields), 1);
        verifyNoInteractions(writer);
        verify(store).deadLetter(any(), eq(1L), anyString(), eq(1_000L));
        verify(store, never()).acknowledgeAndDelete(any());
    }

    @Test
    void pendingRecoveryAdvancesPastActiveFirstPageAndClaimsOnlyIdleMessages() {
        properties.setPendingPageSize(2);
        ReflectionTestUtils.setField(queue, "running", true);
        when(store.pending("0-0", 2)).thenReturn(List.of(
                new ChatHistoryQueue.PendingEntry("1-0", 1, 1),
                new ChatHistoryQueue.PendingEntry("2-0", 61_000, 2)));
        when(store.claim("consumer", "2-0", 60_000)).thenReturn(List.of(
                new ChatHistoryQueue.StreamMessage("2-0", message().fields())));
        when(store.pending("2-1", 2)).thenReturn(List.of());

        String next = queue.recoverPage("consumer", "0-0");

        assertEquals("2-1", next);
        assertEquals("0-0", queue.recoverPage("consumer", next));
        verify(store, never()).claim(eq("consumer"), eq("1-0"), anyLong());
        verify(writer).write(ChatHistoryWriterTest.sample());
        verify(store).acknowledgeAndDelete("2-0");
    }

    @Test
    void lifecycleStartsOnlyTwoDedicatedWorkersAndStopsWithoutClosingSharedResources() throws Exception {
        CountDownLatch workersRead = new CountDownLatch(2);
        Set<String> consumers = ConcurrentHashMap.newKeySet();
        when(store.pending(anyString(), anyInt())).thenReturn(List.of());
        when(store.read(anyString(), anyInt())).thenAnswer(invocation -> {
            if (consumers.add(invocation.getArgument(0))) {
                workersRead.countDown();
            }
            return List.of();
        });
        try {
            queue.start();
            queue.start();
            assertTrue(workersRead.await(3, TimeUnit.SECONDS));
            assertEquals(2, consumers.size());
            assertTrue(queue.isRunning());
        } finally {
            queue.stop();
        }
        verify(store, times(2)).ensureGroup();
        verifyNoInteractions(writer);
        assertFalse(queue.isRunning());
        ThreadPoolExecutor executor = (ThreadPoolExecutor) ReflectionTestUtils.getField(queue, "executor");
        assertTrue(executor.isTerminated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"BUSYGROUP Consumer Group name already exists", "WRONGTYPE incompatible", "NOGROUP missing"})
    @SuppressWarnings("unchecked")
    void groupInitializationStartsAtZeroAndOnlyIgnoresBusyGroup(String error) {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        RedisConnection connection = mock(RedisConnection.class);
        RedisStreamCommands commands = mock(RedisStreamCommands.class);
        when(connection.streamCommands()).thenReturn(commands);
        when(redis.execute(any(RedisCallback.class))).thenAnswer(invocation ->
                ((RedisCallback<?>) invocation.getArgument(0)).doInRedis(connection));
        when(commands.xGroupCreate(any(), eq(ChatHistoryQueue.GROUP), eq(ReadOffset.from("0-0")), eq(true)))
                .thenThrow(new RedisSystemException("Error in execution", new IllegalStateException(error)));
        var adapter = new ChatHistoryQueue.RedisStreamStore(redis);
        if (error.startsWith("BUSYGROUP")) {
            assertDoesNotThrow(adapter::ensureGroup);
        } else {
            assertThrows(RedisSystemException.class, adapter::ensureGroup);
        }
        verify(commands).xGroupCreate(any(), eq(ChatHistoryQueue.GROUP), eq(ReadOffset.from("0-0")), eq(true));
        verify(connection, never()).close();
    }

    @Test
    void scriptsBoundQueuesWithoutTrimmingAndWriteDeadLetterBeforeAcknowledgingSource() {
        String publish = ChatHistoryQueue.PUBLISH_SCRIPT.getScriptAsString();
        String deadLetter = ChatHistoryQueue.DEAD_LETTER_SCRIPT.getScriptAsString();
        assertTrue(publish.indexOf("XLEN") < publish.indexOf("XADD"));
        assertFalse(publish.contains("MAXLEN"));
        assertTrue(deadLetter.indexOf("XPENDING") < deadLetter.indexOf("XADD"));
        assertTrue(deadLetter.indexOf("XLEN") < deadLetter.indexOf("XADD"));
        assertTrue(deadLetter.indexOf("XADD") < deadLetter.indexOf("XACK"));
        assertTrue(deadLetter.indexOf("XACK") < deadLetter.indexOf("XDEL"));
        String ack = ChatHistoryQueue.ACK_DELETE_SCRIPT.getScriptAsString();
        assertTrue(ack.indexOf("XACK") < ack.indexOf("XDEL"));
    }

    private static ChatHistoryQueue.StreamMessage message() {
        return new ChatHistoryQueue.StreamMessage("1-0", Map.of("payloadVersion", "1", "requestId", "request-1",
                "payload", JSON.toJSONString(ChatHistoryWriterTest.sample())));
    }
}
