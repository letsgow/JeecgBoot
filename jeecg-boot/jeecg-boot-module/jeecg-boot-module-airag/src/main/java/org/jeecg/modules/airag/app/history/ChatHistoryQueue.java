package org.jeecg.modules.airag.app.history;

import com.alibaba.fastjson.JSON;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.stream.ByteRecord;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.PendingMessages;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Redis 5.0 Streams 临时归档队列，不依赖也不删除原有聊天缓存。 */
@Slf4j
@Component
@Lazy(false)
public class ChatHistoryQueue implements SmartLifecycle {
    // 同一 hash tag 使双 key 死信 Lua 也能在 Redis Cluster 原子执行。
    static final String STREAM_KEY = "airag:{chat-history}:stream";
    static final String DEAD_LETTER_KEY = "airag:{chat-history}:dead-letter";
    static final String GROUP = "history-writer";
    static final DefaultRedisScript<Long> PUBLISH_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('XLEN', KEYS[1]) >= tonumber(ARGV[1]) then return 0 end
            redis.call('XADD', KEYS[1], '*', 'payloadVersion', ARGV[2], 'requestId', ARGV[3], 'payload', ARGV[4])
            return 1
            """, Long.class);
    static final DefaultRedisScript<Long> ACK_DELETE_SCRIPT = new DefaultRedisScript<>("""
            redis.call('XACK', KEYS[1], ARGV[1], ARGV[2])
            return redis.call('XDEL', KEYS[1], ARGV[2])
            """, Long.class);
    static final DefaultRedisScript<Long> DEAD_LETTER_SCRIPT = new DefaultRedisScript<>("""
            local pending = redis.call('XPENDING', KEYS[1], ARGV[2], ARGV[3], ARGV[3], 1)
            if #pending == 0 then return 1 end
            if redis.call('XLEN', KEYS[2]) >= tonumber(ARGV[1]) then return 0 end
            redis.call('XADD', KEYS[2], '*', 'payloadVersion', ARGV[4], 'requestId', ARGV[5],
                'payload', ARGV[6], 'sourceId', ARGV[3], 'errorClass', ARGV[7], 'deliveryCount', ARGV[8])
            redis.call('XACK', KEYS[1], ARGV[2], ARGV[3])
            redis.call('XDEL', KEYS[1], ARGV[3])
            return 1
            """, Long.class);

    private final ChatHistoryProperties properties;
    private final StreamStore store;
    private final ChatHistoryWriter writer;
    private final Object wakeup = new Object();
    private final String instanceId = UUID.randomUUID().toString();
    private volatile boolean running;
    private ThreadPoolExecutor executor;

    @Autowired
    public ChatHistoryQueue(ChatHistoryProperties properties, StringRedisTemplate redis, ChatHistoryWriter writer) {
        this(properties, new RedisStreamStore(redis), writer);
    }

    ChatHistoryQueue(ChatHistoryProperties properties, StreamStore store, ChatHistoryWriter writer) {
        this.properties = properties;
        this.store = store;
        this.writer = writer;
    }

    /** 请求线程只做一次序列化和入队；Redis/序列化失败不得改变回答或同步写库。 */
    public void publish(ChatHistoryPayload payload) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            if (payload == null || payload.getPayloadVersion() != 1 || payload.getRequestId() == null) {
                throw new IllegalArgumentException("Invalid history envelope");
            }
            String json = JSON.toJSONString(payload);
            if (json.getBytes(StandardCharsets.UTF_8).length > properties.getMaxPayloadBytes()) {
                warn(payload.getRequestId(), "PayloadCapacityExceeded");
                return;
            }
            boolean accepted = store.publish(Map.of("payloadVersion", Integer.toString(payload.getPayloadVersion()),
                    "requestId", payload.getRequestId(), "payload", json),
                    properties.getMaxQueueLength());
            if (!accepted) {
                warn(payload.getRequestId(), "QueueCapacityExceeded");
            }
        } catch (RuntimeException failure) {
            warn(payload == null ? null : payload.getRequestId(), failure.getClass().getSimpleName());
        }
    }

    @Override
    public synchronized void start() {
        if (running || !properties.isEnabled()) {
            return;
        }
        properties.validate();
        if (executor != null && !executor.isTerminated()) {
            throw new IllegalStateException("Previous history consumers are still stopping");
        }
        AtomicInteger threadIndex = new AtomicInteger();
        executor = new ThreadPoolExecutor(properties.getConsumerConcurrency(), properties.getConsumerConcurrency(),
                0L, TimeUnit.MILLISECONDS, new SynchronousQueue<>(), task -> {
                    Thread thread = new Thread(task, "airag-history-" + threadIndex.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                }, new ThreadPoolExecutor.AbortPolicy());
        running = true;
        for (int worker = 0; worker < properties.getConsumerConcurrency(); worker++) {
            int index = worker;
            // 只提交固定数量的常驻循环，不按消息提交任务，不存在本地积压队列。
            executor.execute(() -> consumeLoop(index));
        }
    }

    private void consumeLoop(int worker) {
        String consumer = instanceId + "-" + worker;
        boolean groupReady = false;
        long nextRecovery = System.nanoTime();
        String pendingCursor = "0-0";
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                if (!groupReady) {
                    store.ensureGroup();
                    groupReady = true;
                }
                long now = System.nanoTime();
                if (worker == 0 && now - nextRecovery >= 0) {
                    pendingCursor = recoverPage(consumer, pendingCursor);
                    nextRecovery = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(properties.getRecoveryIntervalMs());
                }
                List<StreamMessage> messages = store.read(consumer, properties.getReadBatchSize());
                for (StreamMessage message : messages) {
                    if (!running) {
                        break; // 已投递但未处理的记录仍在 PEL，下一实例可以恢复。
                    }
                    process(message, 1);
                }
                if (messages.isEmpty()) {
                    pause(properties.getPollIntervalMs());
                }
            } catch (RuntimeException failure) {
                if (hasRedisError(failure, "NOGROUP")) {
                    groupReady = false;
                }
                warn(null, failure.getClass().getSimpleName());
                pause(properties.getFailureBackoffMs());
            }
        }
    }

    /** Redis 5 不支持 XPENDING IDLE 或排他起点：分页后递增序号，避免首批永久挡住后续 pending。 */
    String recoverPage(String consumer, String cursor) {
        List<PendingEntry> pending = store.pending(cursor, properties.getPendingPageSize());
        for (PendingEntry entry : pending) {
            if (!running) {
                break;
            }
            if (entry.idleMs() < properties.getRetryMinIdleMs()) {
                continue;
            }
            for (StreamMessage message : store.claim(consumer, entry.id(), properties.getRetryMinIdleMs())) {
                process(message, entry.deliveries() + 1);
            }
        }
        return pending.size() < properties.getPendingPageSize() ? "0-0"
                : nextId(pending.get(pending.size() - 1).id());
    }

    void process(StreamMessage message, long deliveries) {
        String requestId = message.fields().get("requestId");
        if (deliveries > properties.getMaxDeliveryAttempts()) {
            deadLetter(message, deliveries, new RetryLimitExceededException());
            return;
        }
        ChatHistoryPayload payload;
        try {
            if (!"1".equals(message.fields().get("payloadVersion"))) {
                throw new IllegalArgumentException("Unsupported history payload version");
            }
            payload = JSON.parseObject(message.fields().get("payload"), ChatHistoryPayload.class);
            if (payload == null || payload.getPayloadVersion() != 1 || requestId == null
                    || !Objects.equals(requestId, payload.getRequestId())) {
                throw new IllegalArgumentException("Invalid history envelope");
            }
        } catch (RuntimeException invalid) {
            deadLetter(message, deliveries, invalid);
            return;
        }
        try {
            writer.write(payload); // 方法返回包含事务提交，绝不能提前 ACK。
        } catch (RuntimeException failure) {
            if (failure instanceof IllegalArgumentException || deliveries >= properties.getMaxDeliveryAttempts()) {
                deadLetter(message, deliveries, failure);
            } else {
                warn(requestId, failure.getClass().getSimpleName());
            }
            return;
        }
        try {
            store.acknowledgeAndDelete(message.id());
        } catch (RuntimeException failure) {
            // 数据已提交，ACK 失败只待重投；不要把已归档消息按 DB 失败移入死信。
            warn(requestId, failure.getClass().getSimpleName());
        }
    }

    private void deadLetter(StreamMessage message, long deliveries, RuntimeException failure) {
        try {
            if (!store.deadLetter(message, deliveries, failure.getClass().getSimpleName(),
                    properties.getMaxDeadLetterLength())) {
                warn(message.fields().get("requestId"), "DeadLetterCapacityExceeded");
            }
        } catch (RuntimeException queueFailure) {
            // 写死信失败或满时保留原 pending，由 min-idle 和扫描间隔限制重试频率。
            warn(message.fields().get("requestId"), queueFailure.getClass().getSimpleName());
        }
    }

    private void pause(long millis) {
        synchronized (wakeup) {
            if (running) {
                try {
                    wakeup.wait(millis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    @Override
    public synchronized void stop() {
        running = false;
        synchronized (wakeup) {
            wakeup.notifyAll();
        }
        if (executor != null) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(properties.getShutdownWaitMs(), TimeUnit.MILLISECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException interrupted) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    static String nextId(String id) {
        int separator = id.indexOf('-');
        BigInteger sequence = new BigInteger(id.substring(separator + 1));
        BigInteger max = BigInteger.ONE.shiftLeft(64).subtract(BigInteger.ONE);
        if (sequence.equals(max)) {
            return new BigInteger(id.substring(0, separator)).add(BigInteger.ONE) + "-0";
        }
        return id.substring(0, separator + 1) + sequence.add(BigInteger.ONE);
    }

    static boolean hasRedisError(Throwable failure, String code) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && (message.startsWith(code + " ") || message.equals(code))) {
                return true;
            }
        }
        return false;
    }

    private static void warn(String requestId, String errorClass) {
        String safeId = requestId != null && requestId.matches("[A-Za-z0-9_-]{1,36}") ? requestId : "unavailable";
        // 不传 Throwable、异常 message 或完整队列记录，避免正文和连接凭证进入日志。
        log.warn("Chat history requestId={} errorClass={}", safeId, errorClass);
    }

    record StreamMessage(String id, Map<String, String> fields) { }
    record PendingEntry(String id, long idleMs, long deliveries) { }
    private static class RetryLimitExceededException extends RuntimeException { }

    interface StreamStore {
        boolean publish(Map<String, String> fields, long capacity);
        void ensureGroup();
        List<StreamMessage> read(String consumer, int count);
        List<PendingEntry> pending(String start, int count);
        List<StreamMessage> claim(String consumer, String id, long minIdleMs);
        void acknowledgeAndDelete(String id);
        boolean deadLetter(StreamMessage message, long deliveries, String errorClass, long capacity);
    }

    static class RedisStreamStore implements StreamStore {
        private static final byte[] STREAM_BYTES = STREAM_KEY.getBytes(StandardCharsets.UTF_8);
        private final StringRedisTemplate redis;

        RedisStreamStore(StringRedisTemplate redis) {
            this.redis = redis;
        }

        @Override
        public boolean publish(Map<String, String> fields, long capacity) {
            return Long.valueOf(1).equals(redis.execute(PUBLISH_SCRIPT, List.of(STREAM_KEY),
                    Long.toString(capacity), fields.get("payloadVersion"), fields.get("requestId"), fields.get("payload")));
        }

        @Override
        public void ensureGroup() {
            try {
                redis.execute((RedisCallback<String>) connection -> connection.streamCommands()
                        .xGroupCreate(STREAM_BYTES, GROUP, ReadOffset.from("0-0"), true));
            } catch (RuntimeException failure) {
                if (!hasRedisError(failure, "BUSYGROUP")) {
                    throw failure;
                }
            }
        }

        @Override
        public List<StreamMessage> read(String consumer, int count) {
            return messages(redis.execute((RedisCallback<List<ByteRecord>>) connection -> connection.streamCommands()
                    .xReadGroup(Consumer.from(GROUP, consumer), StreamReadOptions.empty().count(count),
                            StreamOffset.create(STREAM_BYTES, ReadOffset.lastConsumed()))));
        }

        @Override
        public List<PendingEntry> pending(String start, int count) {
            PendingMessages pending = redis.execute((RedisCallback<PendingMessages>) connection -> connection.streamCommands()
                    .xPending(STREAM_BYTES, GROUP, Range.closed(start, "+"), (long) count));
            List<PendingEntry> result = new ArrayList<>();
            if (pending != null) {
                pending.forEach(entry -> result.add(new PendingEntry(entry.getIdAsString(),
                        entry.getElapsedTimeSinceLastDelivery().toMillis(), entry.getTotalDeliveryCount())));
            }
            return result;
        }

        @Override
        public List<StreamMessage> claim(String consumer, String id, long minIdleMs) {
            return messages(redis.execute((RedisCallback<List<ByteRecord>>) connection -> connection.streamCommands()
                    .xClaim(STREAM_BYTES, GROUP, consumer, Duration.ofMillis(minIdleMs), RecordId.of(id))));
        }

        @Override
        public void acknowledgeAndDelete(String id) {
            redis.execute(ACK_DELETE_SCRIPT, List.of(STREAM_KEY), GROUP, id);
        }

        @Override
        public boolean deadLetter(StreamMessage message, long deliveries, String errorClass, long capacity) {
            return Long.valueOf(1).equals(redis.execute(DEAD_LETTER_SCRIPT, List.of(STREAM_KEY, DEAD_LETTER_KEY),
                    Long.toString(capacity), GROUP, message.id(), message.fields().getOrDefault("payloadVersion", ""),
                    message.fields().getOrDefault("requestId", ""), message.fields().getOrDefault("payload", ""),
                    errorClass, Long.toString(deliveries)));
        }

        private static List<StreamMessage> messages(List<ByteRecord> records) {
            List<StreamMessage> result = new ArrayList<>();
            if (records != null) {
                for (ByteRecord record : records) {
                    Map<String, String> fields = new LinkedHashMap<>();
                    record.getValue().forEach((key, value) -> fields.put(new String(key, StandardCharsets.UTF_8),
                            new String(value, StandardCharsets.UTF_8)));
                    result.add(new StreamMessage(record.getId().getValue(), fields));
                }
            }
            return result;
        }
    }
}
