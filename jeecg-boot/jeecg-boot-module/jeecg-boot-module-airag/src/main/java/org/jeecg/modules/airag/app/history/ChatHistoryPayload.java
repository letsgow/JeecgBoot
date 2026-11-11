package org.jeecg.modules.airag.app.history;

import lombok.Data;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** 一次请求终态的完整归档快照；稳定 ID 和脱敏由采集方负责。 */
@Data
public class ChatHistoryPayload {
    private int payloadVersion = 1;
    private String id;
    private String tenantId;
    private String requestId;
    private String appId;
    private String appName;
    private String conversationId;
    private String topicId;
    private String userId;
    private String responseMode;
    private String question;
    private String answer;
    private String attachmentsJson;
    private String status;
    private String errorCode;
    private String errorMessage;
    private String retrievalCaptureStatus;
    private Integer isGapCandidate;
    private Date createTime;
    private Date finishTime;
    private List<Retrieval> retrievals = new ArrayList<>();

    @Data
    public static class Retrieval {
        private String id;
        private String historyId;
        private String retrievalKey;
        private String knowledgeId;
        private String knowledgeName;
        private String sourceType;
        private String flowId;
        private String nodeId;
        private String queryText;
        private String embeddingModelId;
        private String scoreMetric;
        private String retrievalStatus;
        private String errorCode;
        private String errorMessage;
        private Integer topK;
        private Integer hitCount;
        private Double minScore;
        private Double lowScoreThreshold;
        private Double maxScore;
        private Date createTime;
        private Date finishTime;
        private List<Chunk> chunks = new ArrayList<>();
    }

    @Data
    public static class Chunk {
        private String id;
        private String retrievalId;
        private String embeddingId;
        private String storeLocation;
        private String docId;
        private String docName;
        private String chunkText;
        private String contextText;
        private Integer rankNo;
        private Integer chunkIndex;
        private Integer usedInContext;
        private Double score;
        private Date createTime;
    }
}
