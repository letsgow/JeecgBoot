package org.jeecg.modules.airag.app.history;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.store.embedding.*;
import dev.langchain4j.store.embedding.pgvector.PgVectorEmbeddingStore;
import org.jeecg.ai.factory.AiModelFactory;
import org.jeecg.ai.factory.AiModelOptions;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.vo.ChatConversation;
import org.jeecg.modules.airag.app.vo.ChatSendParams;
import org.jeecg.modules.airag.llm.config.EmbedStoreConfigBean;
import org.jeecg.modules.airag.llm.entity.AiragKnowledge;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.llm.handler.EmbeddingHandler;
import org.jeecg.modules.airag.llm.mapper.AiragKnowledgeMapper;
import org.jeecg.modules.airag.llm.mapper.AiragModelMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 只替换外部向量模型与存储，实际运行检索路由及归档接入。 */
@SuppressWarnings("unchecked")
class EmbeddingHistoryCaptureTest {
    @ParameterizedTest
    @ValueSource(strings = {"router", "direct"})
    void shouldCaptureActualChatRetrievalWithoutChangingItsQueryContract(String path) {
        var request = new MockHttpServletRequest();
        request.setAttribute(ChatHistoryRecorder.FORMAL_ENTRY, true);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var queue = mock(ChatHistoryQueue.class);
        var properties = new ChatHistoryProperties(); properties.setLowScoreThreshold(0.80);
        var recorder = new ChatHistoryRecorder(queue, properties);
        var params = new ChatSendParams("报考条件", "conversation", "topic", "app"); params.setSaveHistory(1);
        var conversation = new ChatConversation(); conversation.setId("conversation");
        conversation.setApp(new AiragApp().setId("app").setTenantId("tenant-1"));
        recorder.begin(params, conversation, "request", "topic", "STREAM");
        var handler = new EmbeddingHandler();
        var models = mock(AiragModelMapper.class);
        var knowledgeMapper = mock(AiragKnowledgeMapper.class);
        var config = mock(EmbedStoreConfigBean.class);
        ReflectionTestUtils.setField(handler, "airagModelMapper", models);
        ReflectionTestUtils.setField(handler, "airagKnowledgeMapper", knowledgeMapper);
        ReflectionTestUtils.setField(handler, "embedStoreConfigBean", config);
        var knowledge = new AiragKnowledge(); knowledge.setId("knowledge"); knowledge.setName("招生章程");
        knowledge.setEmbedId("history-test-model"); knowledge.setType("knowledge");
        when(knowledgeMapper.getByIdIgnoreTenant("knowledge")).thenReturn(knowledge);
        var model = new AiragModel(); model.setId("history-test-model"); model.setModelType("EMBED"); model.setActivateFlag(1);
        when(models.getByIdIgnoreTenant("history-test-model")).thenReturn(model);
        var embedding = mock(EmbeddingModel.class);
        when(embedding.dimension()).thenReturn(1024);
        when(config.getTable()).thenReturn("embeddings");
        when(embedding.embed(anyString())).thenReturn(Response.from(Embedding.from(new float[]{1, 0, 0})));
        var store = mock(PgVectorEmbeddingStore.class);
        var segment = TextSegment.from("报考条件正文", Metadata.from(Map.of("docId", "doc", "docName", "章程", "index", "4")));
        when(store.search(any())).thenReturn(new EmbeddingSearchResult<>(List.of(new EmbeddingMatch<>(0.72, "vector", null, segment))));
        Map<String, EmbeddingStore<TextSegment>> cache = (Map<String, EmbeddingStore<TextSegment>>) ReflectionTestUtils.getField(EmbeddingHandler.class, "EMBED_STORE_CACHE");
        String cacheKey = model.getId() + config.getHost() + config.getPort() + config.getDatabase();
        assertFalse(cache.containsKey(cacheKey));
        try (var factory = mockStatic(AiModelFactory.class); var pg = mockStatic(PgVectorEmbeddingStore.class)) {
            var builder = mock(PgVectorEmbeddingStore.PgVectorEmbeddingStoreBuilder.class, RETURNS_SELF);
            pg.when(PgVectorEmbeddingStore::builder).thenReturn(builder);
            when(builder.build()).thenReturn(store);
            factory.when(() -> AiModelFactory.createEmbeddingModel(any(AiModelOptions.class))).thenReturn(embedding);
            if (path.equals("router")) {
                var router = handler.getQueryRouter(List.of("knowledge"), 4, 0.65);
                // 模型异步回调时没有请求线程上下文，路由仍持有本次采集器。
                RequestContextHolder.resetRequestAttributes();
                var result = router.route(Query.from("改写后报考条件")).iterator().next().retrieve(Query.from("改写后报考条件"));
                assertEquals("报考条件正文", result.get(0).textSegment().text());
            } else {
                var result = handler.searchEmbedding("knowledge", "改写后报考条件", 4, 0.65);
                assertEquals(0.72, result.get(0).get("score"));
            }
            verify(builder).table("embeddings_1024");
            verify(builder).useIndex(false);
            verify(builder).build();
            recorder.finish("request", "SUCCESS", "回答", null);
            var recorded = ArgumentCaptor.forClass(ChatHistoryPayload.class); verify(queue).publish(recorded.capture());
            var retrieval = recorded.getValue().getRetrievals().get(0);
            assertEquals("knowledge", retrieval.getKnowledgeId());
            assertEquals("history-test-model", retrieval.getEmbeddingModelId());
            assertEquals("改写后报考条件", retrieval.getQueryText());
            assertEquals("LOW_SCORE", retrieval.getRetrievalStatus());
            assertEquals("doc", retrieval.getChunks().get(0).getDocId());
            assertEquals(1, recorded.getValue().getIsGapCandidate());
            var search = ArgumentCaptor.forClass(EmbeddingSearchRequest.class); verify(store).search(search.capture());
            assertEquals(4, search.getValue().maxResults()); assertEquals(0.65, search.getValue().minScore());
        } finally {
            cache.remove(cacheKey); RequestContextHolder.resetRequestAttributes();
        }
    }
}
