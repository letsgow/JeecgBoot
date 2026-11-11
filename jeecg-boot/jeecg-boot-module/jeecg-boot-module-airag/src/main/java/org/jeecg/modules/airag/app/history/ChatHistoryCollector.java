package org.jeecg.modules.airag.app.history;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import org.jeecg.modules.airag.llm.entity.AiragKnowledge;

import java.util.*;

/** 每个请求独有的采集器；锁内仅操作内存，封存后忽略迟到回调。 */
public final class ChatHistoryCollector {
    private final ChatHistoryPayload payload;
    private final Double lowScoreThreshold;
    private final StringBuilder partialAnswer = new StringBuilder();
    private boolean incomplete;
    private boolean sealed;

    ChatHistoryCollector(ChatHistoryPayload payload, Double lowScoreThreshold, boolean incomplete) {
        this.payload = payload;
        this.lowScoreThreshold = lowScoreThreshold;
        this.incomplete = incomplete;
    }

    public synchronized void append(String text) {
        if (!sealed && text != null) partialAnswer.append(text);
    }

    public synchronized void incomplete() {
        if (!sealed) incomplete = true;
    }

    public synchronized ChatHistoryPayload.Retrieval start(String key, AiragKnowledge knowledge,
                                                          String modelId, String query, int topK, Double minScore) {
        if (sealed) return null;
        var retrieval = new ChatHistoryPayload.Retrieval();
        retrieval.setId(UUID.randomUUID().toString());
        retrieval.setHistoryId(payload.getId());
        retrieval.setRetrievalKey(key);
        retrieval.setKnowledgeId(knowledge.getId());
        retrieval.setKnowledgeName(knowledge.getName());
        retrieval.setSourceType("memory".equalsIgnoreCase(knowledge.getType()) ? "MEMORY" : "KNOWLEDGE");
        retrieval.setEmbeddingModelId(modelId);
        retrieval.setQueryText(query);
        retrieval.setTopK(topK);
        retrieval.setMinScore(minScore);
        retrieval.setLowScoreThreshold(lowScoreThreshold);
        retrieval.setScoreMetric("LANGCHAIN4J_EMBEDDING_SCORE");
        retrieval.setRetrievalStatus("RUNNING");
        retrieval.setCreateTime(new Date());
        payload.getRetrievals().add(retrieval);
        return retrieval;
    }

    public synchronized void success(ChatHistoryPayload.Retrieval retrieval, List<Content> contents) {
        if (sealed || retrieval == null) return;
        int rank = 0;
        for (Content content : contents) {
            Object score = content.metadata().get(ContentMetadata.SCORE);
            if (!(score instanceof Number number) || !Double.isFinite(number.doubleValue())) {
                incomplete = true;
                continue;
            }
            var metadata = content.textSegment().metadata().toMap();
            var chunk = new ChatHistoryPayload.Chunk();
            chunk.setId(UUID.randomUUID().toString());
            chunk.setRetrievalId(retrieval.getId());
            chunk.setRankNo(++rank);
            chunk.setScore(number.doubleValue());
            chunk.setEmbeddingId(string(content.metadata().get(ContentMetadata.EMBEDDING_ID)));
            chunk.setDocId(string(metadata.get("docId")));
            chunk.setDocName(string(metadata.get("docName")));
            Object index = metadata.get("index");
            if (index != null) {
                try { chunk.setChunkIndex(Integer.valueOf(index.toString())); }
                catch (NumberFormatException ignored) { /* 历史元数据可能未写入合法编号。 */ }
            }
            chunk.setChunkText(content.textSegment().text());
            chunk.setCreateTime(new Date());
            // 检索返回不等于最终注入，未观测到注入内容时保留 NULL。
            retrieval.getChunks().add(chunk);
        }
        retrieval.setHitCount(contents.size());
        Double maximum = retrieval.getChunks().stream().map(ChatHistoryPayload.Chunk::getScore)
                .max(Double::compareTo).orElse(null);
        retrieval.setMaxScore(maximum);
        retrieval.setRetrievalStatus(contents.isEmpty() ? "NO_HIT"
                : maximum == null || lowScoreThreshold == null ? "UNASSESSED"
                : maximum < lowScoreThreshold ? "LOW_SCORE" : "HIT");
        retrieval.setFinishTime(new Date());
    }

    public synchronized void failure(ChatHistoryPayload.Retrieval retrieval, Throwable error) {
        if (sealed || retrieval == null) return;
        retrieval.setRetrievalStatus("ERROR");
        retrieval.setErrorCode(error.getClass().getSimpleName());
        retrieval.setErrorMessage("知识库检索失败，详情按请求ID查询服务端日志");
        retrieval.setFinishTime(new Date());
    }

    public ContentRetriever monitor(ContentRetriever delegate, String key, AiragKnowledge knowledge,
                                    String modelId, int topK, Double minScore) {
        return query -> {
            var retrieval = start(key, knowledge, modelId, query.text(), topK, minScore);
            try {
                List<Content> contents = delegate.retrieve(query);
                try { success(retrieval, contents); }
                catch (RuntimeException captureError) { incomplete(); }
                return contents;
            } catch (RuntimeException error) {
                failure(retrieval, error);
                throw error;
            }
        };
    }

    public synchronized ChatHistoryPayload seal(String status, String answer, Throwable error) {
        if (sealed) return null;
        sealed = true;
        for (var retrieval : payload.getRetrievals()) {
            if ("RUNNING".equals(retrieval.getRetrievalStatus())) {
                retrieval.setRetrievalStatus("INTERRUPTED");
                retrieval.setFinishTime(new Date());
                incomplete = true;
            }
        }
        payload.setStatus(status);
        payload.setAnswer(answer != null ? answer : partialAnswer.toString());
        payload.setFinishTime(new Date());
        if (error != null) {
            payload.setErrorCode(error.getClass().getSimpleName());
            payload.setErrorMessage("任务未正常完成，详情按请求ID查询服务端日志");
        }
        payload.setRetrievalCaptureStatus(incomplete ? "INCOMPLETE" : "COMPLETE");
        var business = payload.getRetrievals().stream().filter(r -> "KNOWLEDGE".equals(r.getSourceType())).toList();
        if (business.stream().anyMatch(r -> Set.of("NO_HIT", "LOW_SCORE").contains(r.getRetrievalStatus()))) {
            payload.setIsGapCandidate(1);
        } else if (!incomplete && !business.isEmpty()
                && business.stream().allMatch(r -> "HIT".equals(r.getRetrievalStatus()))) {
            payload.setIsGapCandidate(0);
        }
        return payload;
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }
}
