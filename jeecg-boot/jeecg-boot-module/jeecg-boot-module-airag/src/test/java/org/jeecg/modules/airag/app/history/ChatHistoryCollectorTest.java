package org.jeecg.modules.airag.app.history;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.ContentMetadata;
import dev.langchain4j.rag.query.Query;
import org.jeecg.modules.airag.llm.entity.AiragKnowledge;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ChatHistoryCollectorTest {
    private AiragKnowledge knowledge(String type) {
        var knowledge = new AiragKnowledge();
        knowledge.setId("knowledge-1"); knowledge.setName("招生知识库");
        knowledge.setEmbedId("embedding-model-1"); knowledge.setType(type);
        return knowledge;
    }

    private Content content(double score) {
        return Content.from(TextSegment.from("报考需满足相应条件", Metadata.from(Map.of(
                "docId", "doc-1", "docName", "招生章程", "index", "2"))),
                Map.of(ContentMetadata.SCORE, score, ContentMetadata.EMBEDDING_ID, "vector-1"));
    }

    @ParameterizedTest
    @CsvSource({"0.68,knowledge,LOW_SCORE,1", "0.86,knowledge,HIT,0", "0.75,knowledge,HIT,0", "0.51,memory,LOW_SCORE,"})
    void shouldKeepScoreSourcesAndClassifyOnlyBusinessKnowledge(double score, String type, String status, Integer gap) {
        var collector = new ChatHistoryCollector(new ChatHistoryPayload(), 0.75, false);
        List<Content> result = List.of(content(score));
        var wrapped = collector.monitor(query -> result, "call-1", knowledge(type), "embedding-model-1", 5, 0.60);
        assertSame(result, wrapped.retrieve(Query.from("报考条件是什么？")));
        var payload = collector.seal("SUCCESS", "回答", null);
        assertEquals(gap, payload.getIsGapCandidate());
        assertEquals("COMPLETE", payload.getRetrievalCaptureStatus());
        var retrieval = payload.getRetrievals().get(0);
        assertEquals(status, retrieval.getRetrievalStatus());
        assertEquals(score, retrieval.getMaxScore());
        assertEquals(1, retrieval.getHitCount());
        assertEquals("embedding-model-1", retrieval.getEmbeddingModelId());
        var chunk = retrieval.getChunks().get(0);
        assertEquals("doc-1", chunk.getDocId());
        assertEquals("vector-1", chunk.getEmbeddingId());
        assertEquals(2, chunk.getChunkIndex());
        assertEquals("报考需满足相应条件", chunk.getChunkText());
        assertNull(chunk.getUsedInContext());
        assertNull(collector.seal("FAILED", "迟到内容", null));
    }

    @ParameterizedTest
    @CsvSource({"empty,NO_HIT,1", "error,ERROR,", "uncalibrated,UNASSESSED,"})
    void shouldDistinguishNoHitFailureAndUncalibratedScore(String scenario, String status, Integer gap) {
        var collector = new ChatHistoryCollector(new ChatHistoryPayload(), null, false);
        var error = new IllegalStateException("secret-token-must-not-appear");
        var wrapped = collector.monitor(query -> {
            if (scenario.equals("error")) throw error;
            return scenario.equals("empty") ? List.of() : List.of(content(0.68));
        }, "call-1", knowledge("knowledge"), "embedding-model-1", 3, 0.65);
        if (scenario.equals("error")) assertSame(error, assertThrows(IllegalStateException.class, () -> wrapped.retrieve(Query.from("问题"))));
        else wrapped.retrieve(Query.from("问题"));
        var payload = collector.seal("SUCCESS", "回答", null);
        var retrieval = payload.getRetrievals().get(0);
        assertEquals(status, retrieval.getRetrievalStatus());
        assertEquals(gap, payload.getIsGapCandidate());
        assertFalse(payload.toString().contains("secret-token-must-not-appear"));
        if (!scenario.equals("uncalibrated")) assertNull(retrieval.getMaxScore());
        if (scenario.equals("error")) assertNull(retrieval.getHitCount());
        if (scenario.equals("empty")) assertEquals(0, retrieval.getHitCount());
    }

    @Test
    void shouldKeepConcurrentRetrievalsAndFreezePartialAnswer() throws Exception {
        var collector = new ChatHistoryCollector(new ChatHistoryPayload(), 0.75, false);
        var executor = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Void>> tasks = IntStream.range(0, 20).mapToObj(index -> (Callable<Void>) () -> {
                collector.monitor(query -> List.of(content(0.82)), "call-" + index, knowledge("knowledge"), "embedding-model-1", 3, 0.6)
                        .retrieve(Query.from("问题" + index));
                return null;
            }).toList();
            for (var result : executor.invokeAll(tasks)) result.get();
            collector.append("已生成的部分回答");
            var payload = collector.seal("CANCELLED", null, null);
            collector.append("迟到片段");
            assertEquals(20, payload.getRetrievals().size());
            assertEquals("已生成的部分回答", payload.getAnswer());
            assertEquals(0, payload.getIsGapCandidate());
        } finally { executor.shutdownNow(); }
    }
}
