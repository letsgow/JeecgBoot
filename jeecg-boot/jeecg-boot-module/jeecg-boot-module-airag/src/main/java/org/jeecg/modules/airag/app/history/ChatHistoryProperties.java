package org.jeecg.modules.airag.app.history;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 仅控制新增的异步归档，不改变原有会话缓存。 */
@Data
@Component
@ConfigurationProperties("jeecg.airag.history")
public class ChatHistoryProperties {
    private boolean enabled = true;
    /** 分数口径未校准时不作弱命中判断。 */
    private Double lowScoreThreshold;
    private int consumerConcurrency = 2;
    private int readBatchSize = 1;
    private int pendingPageSize = 100;
    private int maxDeliveryAttempts = 5;
    private long maxQueueLength = 10_000;
    private long maxDeadLetterLength = 1_000;
    /** 单条归档超过容量时拒绝归档并告警，不截断问答或阻塞聊天。 */
    private int maxPayloadBytes = 2 * 1024 * 1024;
    /** 非阻塞读取，空闲时由专用线程等待，不占用阻塞 Redis 连接。 */
    private long pollIntervalMs = 1_000;
    private long recoveryIntervalMs = 5_000;
    private long retryMinIdleMs = 60_000;
    private long failureBackoffMs = 5_000;
    private int transactionTimeoutSeconds = 30;
    private int insertBatchSize = 100;
    private long shutdownWaitMs = 35_000;

    void validate() {
        if (consumerConcurrency < 1 || readBatchSize < 1 || pendingPageSize < 1
                || maxDeliveryAttempts < 1 || maxQueueLength < 1 || maxDeadLetterLength < 1 || maxPayloadBytes < 1
                || pollIntervalMs < 1 || recoveryIntervalMs < 1 || failureBackoffMs < 1
                || transactionTimeoutSeconds < 1 || insertBatchSize < 1 || shutdownWaitMs < 1
                || retryMinIdleMs <= transactionTimeoutSeconds * 1_000L * readBatchSize) {
            throw new IllegalArgumentException("Invalid chat history configuration");
        }
        if (lowScoreThreshold != null && !Double.isFinite(lowScoreThreshold)) {
            throw new IllegalArgumentException("Chat history score threshold must be finite");
        }
    }
}
