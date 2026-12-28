package org.jeecg.modules.airag.app.service.impl;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.TokenStream;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.exception.JeecgBootBizTipException;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.config.AiChatConfig;
import org.jeecg.modules.airag.app.consts.AiAppConsts;
import org.jeecg.modules.airag.app.controller.MianyangChatController;
import org.jeecg.modules.airag.app.history.ChatHistoryPayload;
import org.jeecg.modules.airag.app.history.ChatHistoryProperties;
import org.jeecg.modules.airag.app.history.ChatHistoryQueue;
import org.jeecg.modules.airag.app.history.ChatHistoryRecorder;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.jeecg.modules.airag.app.service.IAiragVariableService;
import org.jeecg.modules.airag.app.vo.AppDebugParams;
import org.jeecg.modules.airag.app.vo.ChatCompletionResult;
import org.jeecg.modules.airag.app.vo.ChatConversation;
import org.jeecg.modules.airag.app.vo.ChatSendParams;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.common.handler.IAIChatHandler;
import org.jeecg.modules.airag.common.handler.McpToolProviderWrapper;
import org.jeecg.modules.airag.common.vo.MessageHistory;
import org.jeecg.modules.airag.flow.consts.FlowConsts;
import org.jeecg.modules.airag.flow.service.IAiragFlowService;
import org.jeecg.modules.airag.flow.vo.api.FlowRunParams;
import org.jeecg.modules.airag.llm.mapper.AiragModelMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.BoundValueOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 以真实服务入口验证知识库参数、会话和非流式失败边界，不访问外部模型或 Redis。 */
@SuppressWarnings({"rawtypes", "unchecked"})
class AiragChatCompletionTest {
    private final IAIChatHandler ai = mock(IAIChatHandler.class);
    private final AiragAppMapper apps = mock(AiragAppMapper.class);
    private final RedisTemplate redis = mock(RedisTemplate.class);
    private final BoundValueOperations cache = mock(BoundValueOperations.class);
    private final IAiragFlowService flows = mock(IAiragFlowService.class);
    private AiragChatServiceImpl service;
    private AiragApp app;
    private ChatSendParams params;
    private final ChatHistoryQueue archiveQueue = mock(ChatHistoryQueue.class);

    @BeforeEach
    void setup() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        service = new AiragChatServiceImpl(mock(ImageGenerationToolBuilder.class), new ImageGenerationContentAssembler());
        ReflectionTestUtils.setField(service, "aiChatHandler", ai);
        ReflectionTestUtils.setField(service, "airagAppMapper", apps);
        ReflectionTestUtils.setField(service, "airagModelMapper", mock(AiragModelMapper.class));
        ReflectionTestUtils.setField(service, "redisTemplate", redis);
        ReflectionTestUtils.setField(service, "airagFlowService", flows);
        ReflectionTestUtils.setField(service, "aiChatConfig", new AiChatConfig());
        ReflectionTestUtils.setField(service, "airagVariableService", mock(IAiragVariableService.class));
        ReflectionTestUtils.setField(service, "historyRecorder", new ChatHistoryRecorder(archiveQueue, new ChatHistoryProperties()));
        when(redis.boundValueOps(anyString())).thenReturn(cache);
        when(ai.buildUserMessage(anyString(), any())).thenAnswer(call -> UserMessage.from((String) call.getArgument(0)));
        app = new AiragApp().setId("app-1").setType(AiAppConsts.APP_TYPE_CHAT_SIMPLE)
                .setModelId("model-1").setPrompt("根据知识库推荐两个问题")
                .setKnowledgeIds("knowledge-1,knowledge-2").setMsgNum(7).setIzOpenMemory(0)
                .setStatus(AiAppConsts.STATUS_RELEASE).setShareToken("share-1")
                .setMetadata("{\"responseMode\":\"blocking\",\"temperature\":0.3,\"topNumber\":4,\"similarity\":0.65}");
        when(apps.getByIdIgnoreTenant("app-1")).thenReturn(app);
        params = new ChatSendParams("请推荐后续问题", "conversation-1", "topic-1", "app-1");
        params.setShareToken("share-1");
    }

    @AfterEach
    void cleanup() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldCloseStreamOnceWhenRetrievalInitializationFails() throws Exception {
        when(ai.chat(eq("model-1"), anyList(), any())).thenThrow(new RuntimeException("must be owner of table embeddings_1024"));
        try (var streams = org.mockito.Mockito.mockConstruction(SseEmitter.class)) {
            var emitter = service.send(params);
            verify(ai).chat(eq("model-1"), anyList(), any());
            verify(emitter).send(any(SseEmitter.SseEventBuilder.class));
            verify(emitter).complete();
            verify(emitter, never()).completeWithError(any());
        }
    }

    @Test
    void shouldUseApplicationPromptRagAndHistoryThenPersistCompleteAnswer() {
        var previous = new ChatConversation();
        previous.setId("conversation-1");
        previous.setApp(app);
        previous.setMessages(new ArrayList<>(List.of(
                MessageHistory.builder().role("user").topicId("topic-1").content("宿舍怎么样？").build(),
                MessageHistory.builder().role("ai").topicId("topic-1").content("宿舍有独立卫浴").build())));
        when(cache.get()).thenReturn(previous);
        String answer = "{\"questions\":[{\"key\":1,\"descr\":\"住宿费是多少？\"},{\"key\":2,\"descr\":\"如何预约参观？\"}]}";
        when(ai.completions(eq("model-1"), anyList(), any())).thenReturn(answer);

        ChatCompletionResult result = service.completions(params);

        assertEquals(answer, result.getContent());
        assertEquals("conversation-1", result.getConversationId());
        assertEquals("topic-1", result.getTopicId());
        var messages = ArgumentCaptor.forClass(List.class);
        var options = ArgumentCaptor.forClass(AIChatParams.class);
        verify(ai).completions(eq("model-1"), messages.capture(), options.capture());
        List<ChatMessage> sent = messages.getValue();
        assertEquals("根据知识库推荐两个问题", ((SystemMessage) sent.get(0)).text());
        assertEquals("宿舍怎么样？", ((UserMessage) sent.get(1)).singleText());
        assertEquals("宿舍有独立卫浴", ((AiMessage) sent.get(2)).text());
        assertEquals(List.of("knowledge-1", "knowledge-2"), options.getValue().getKnowIds());
        assertEquals(4, options.getValue().getTopNumber());
        assertEquals(0.65, options.getValue().getSimilarity());
        assertEquals(0.3, options.getValue().getTemperature());
        assertEquals(7, options.getValue().getMaxMsgNumber());
        var saved = ArgumentCaptor.forClass(ChatConversation.class);
        verify(cache).set(saved.capture());
        assertEquals(answer, saved.getValue().getMessages().get(3).getContent());
        verify(ai, never()).chat(anyString(), anyList(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"success", "empty", "error"})
    void shouldCloseMcpConnectionsOnEveryCompletionOutcome(String outcome) {
        var connection = mock(McpToolProviderWrapper.class);
        when(ai.completions(eq("model-1"), anyList(), any())).thenAnswer(call -> {
            AIChatParams options = call.getArgument(2);
            options.setMcpToolProviderWrappers(new ArrayList<>(List.of(connection)));
            if (outcome.equals("error")) {
                throw new JeecgBootBizTipException("模型调用超时");
            }
            return outcome.equals("empty") ? "" : "完整回答";
        });
        if (outcome.equals("success")) {
            assertEquals("完整回答", service.completions(params).getContent());
        } else {
            var error = assertThrows(JeecgBootBizTipException.class, () -> service.completions(params));
            assertTrue(error.getMessage().contains(outcome.equals("empty") ? "未返回有效回答" : "模型调用超时"));
            verify(cache, never()).set(any());
        }
        verify(connection).close();
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrong-token", "missing-app", "unpublished"})
    void shouldRejectInvalidAnonymousAccessBeforeInvokingModel(String scenario) {
        if (scenario.equals("wrong-token")) params.setShareToken("wrong");
        if (scenario.equals("missing-app")) params.setAppId(null);
        if (scenario.equals("unpublished")) app.setStatus(AiAppConsts.STATUS_ENABLE);
        assertThrows(JeecgBootException.class, () -> service.completions(params));
        verify(ai, never()).completions(anyString(), anyList(), any());
        verifyNoInteractions(flows);
        verify(cache, never()).set(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldExecuteWorkflowInBlockingModeAndPropagateFailures(boolean success) {
        app.setType(AiAppConsts.APP_TYPE_CHAT_FLOW).setFlowId("flow-1");
        params.setFlowInputs(Map.of("studentType", "新生"));
        when(flows.runFlow(any(FlowRunParams.class))).thenReturn(success ? Result.OK(Map.of("answer", "流程回答")) : Result.error("流程失败"));
        if (success) {
            assertEquals("流程回答", JSONObject.parseObject(service.completions(params).getContent()).getString("answer"));
        } else {
            assertEquals("流程失败", assertThrows(JeecgBootBizTipException.class, () -> service.completions(params)).getMessage());
            verify(cache, never()).set(any());
        }
        var call = ArgumentCaptor.forClass(FlowRunParams.class);
        verify(flows).runFlow(call.capture());
        assertEquals(FlowConsts.FLOW_RESPONSE_MODE_BLOCKING, call.getValue().getResponseMode());
        assertEquals("app-1", call.getValue().getAppId());
        assertEquals("topic-1", call.getValue().getTopicId());
        assertEquals("新生", call.getValue().getInputParams().get("studentType"));
        assertEquals("请推荐后续问题", call.getValue().getInputParams().get(FlowConsts.FLOW_INPUT_PARAM_QUESTION));
        verify(ai, never()).completions(anyString(), anyList(), any());
    }

    @Test
    void shouldKeepDebugApplicationIdentityAndExpireItsSession() {
        var debug = new AppDebugParams();
        debug.setApp(app);
        debug.setContent("测试推荐问题");
        debug.setTopicId("debug-topic");
        when(ai.completions(eq("model-1"), anyList(), any())).thenReturn("{\"questions\":[]}");
        var result = service.debugAppCompletions(debug);
        assertEquals("app-1", debug.getApp().getId());
        assertEquals("debug-topic", result.getConversationId());
        verify(cache).expire(3, TimeUnit.HOURS);
    }

    @Test
    void shouldRespectDisabledSessionPersistence() {
        params.setIzSaveSession(false);
        when(ai.completions(eq("model-1"), anyList(), any())).thenReturn("完整回答");
        assertEquals("完整回答", service.completions(params).getContent());
        verify(cache, never()).set(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"success", "failure", "no-opt-in", "no-session", "non-formal"})
    void shouldArchiveOnlyExplicitFormalRequestsWithoutChangingNativeSession(String scenario) {
        var request = ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes()).getRequest();
        if (!scenario.equals("non-formal")) request.setAttribute(ChatHistoryRecorder.FORMAL_ENTRY, true);
        if (!scenario.equals("no-opt-in")) params.setSaveHistory(1);
        if (scenario.equals("no-session")) params.setIzSaveSession(false);
        when(ai.completions(eq("model-1"), anyList(), any())).thenAnswer(call -> {
            if (scenario.equals("failure")) throw new JeecgBootBizTipException("模型失败");
            return "完整回答";
        });
        if (scenario.equals("failure")) assertThrows(JeecgBootBizTipException.class, () -> service.completions(params));
        else assertEquals("完整回答", service.completions(params).getContent());
        if (scenario.equals("success") || scenario.equals("failure")) {
            var recorded = ArgumentCaptor.forClass(ChatHistoryPayload.class);
            verify(archiveQueue).publish(recorded.capture());
            assertEquals("BLOCKING", recorded.getValue().getResponseMode());
            assertEquals(scenario.equals("success") ? "SUCCESS" : "FAILED", recorded.getValue().getStatus());
            assertEquals("请推荐后续问题", recorded.getValue().getQuestion());
            assertFalse(recorded.getValue().toString().contains("share-1"));
        } else verifyNoInteractions(archiveQueue);
        if (!scenario.equals("no-session") && !scenario.equals("failure")) verify(cache).set(any(ChatConversation.class));
        else verify(cache, never()).set(any());
    }

    @ParameterizedTest
    @CsvSource({"true,default", "false,default", "true,explicit-on", "false,explicit-on",
            "true,explicit-off", "false,explicit-off", "true,no-session", "false,no-session"})
    void shouldRespectMianyangArchiveDefaultsAndOptionsThroughControllerWithoutChangingNativeSession(
            boolean streaming, String scenario) {
        var request = ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes()).getRequest();
        var controller = new MianyangChatController(service, mock(AiragChatRateLimitService.class));
        if (scenario.equals("explicit-on")) params.setSaveHistory(1);
        if (scenario.equals("explicit-off")) params.setSaveHistory(0);
        if (scenario.equals("no-session")) params.setIzSaveSession(false);
        String answer = "绵阳应用完整回答";
        if (streaming) {
            TokenStream stream = mock(TokenStream.class, RETURNS_SELF);
            when(ai.chat(eq("model-1"), anyList(), any())).thenReturn(stream);
            AtomicReference<Consumer<ChatResponse>> completed = new AtomicReference<>();
            when(stream.onCompleteResponse(any())).thenAnswer(call -> { completed.set(call.getArgument(0)); return stream; });
            controller.send(params, request);
            completed.get().accept(ChatResponse.builder().aiMessage(AiMessage.from(answer)).build());
        } else {
            when(ai.completions(eq("model-1"), anyList(), any())).thenReturn(answer);
            var result = controller.completions(params, request);
            assertTrue(result.isSuccess());
            assertEquals(answer, result.getResult().getContent());
        }
        if (scenario.equals("default") || scenario.equals("explicit-on")) {
            var archived = ArgumentCaptor.forClass(ChatHistoryPayload.class);
            verify(archiveQueue).publish(archived.capture());
            assertEquals(streaming ? "STREAM" : "BLOCKING", archived.getValue().getResponseMode());
            assertEquals("SUCCESS", archived.getValue().getStatus());
            assertEquals(params.getContent(), archived.getValue().getQuestion());
            assertEquals(answer, archived.getValue().getAnswer());
            assertEquals("app-1", archived.getValue().getAppId());
            assertEquals("conversation-1", archived.getValue().getConversationId());
            assertFalse(archived.getValue().toString().contains("share-1"));
        } else verifyNoInteractions(archiveQueue);
        if (scenario.equals("no-session")) {
            verify(cache, never()).set(any());
        } else {
            var saved = ArgumentCaptor.forClass(ChatConversation.class);
            verify(cache).set(saved.capture());
            assertEquals(params.getContent(), saved.getValue().getMessages().get(0).getContent());
            assertEquals(answer, saved.getValue().getMessages().get(1).getContent());
        }
    }

    @Test
    void shouldArchiveStreamOnlyOnceAcrossDuplicateTerminalCallbacks() {
        var request = ((ServletRequestAttributes) RequestContextHolder.getRequestAttributes()).getRequest();
        request.setAttribute(ChatHistoryRecorder.FORMAL_ENTRY, true);
        params.setSaveHistory(1);
        TokenStream stream = mock(TokenStream.class, RETURNS_SELF);
        when(ai.chat(eq("model-1"), anyList(), any())).thenReturn(stream);
        AtomicReference<Consumer<ChatResponse>> completed = new AtomicReference<>();
        when(stream.onCompleteResponse(any())).thenAnswer(call -> { completed.set(call.getArgument(0)); return stream; });
        service.send(params);
        var response = ChatResponse.builder().aiMessage(AiMessage.from("流式完整回答")).build();
        completed.get().accept(response);
        completed.get().accept(response);
        var recorded = ArgumentCaptor.forClass(ChatHistoryPayload.class);
        verify(archiveQueue, times(1)).publish(recorded.capture());
        assertEquals("STREAM", recorded.getValue().getResponseMode());
        assertEquals("流式完整回答", recorded.getValue().getAnswer());
        assertEquals("SUCCESS", recorded.getValue().getStatus());
    }

    @Test
    void shouldKeepOriginalSendStreamingEvenForBlockingConfiguredApp() {
        TokenStream stream = mock(TokenStream.class, RETURNS_SELF);
        when(ai.chat(eq("model-1"), anyList(), any())).thenReturn(stream);
        AtomicReference<Consumer<ChatResponse>> completed = new AtomicReference<>();
        when(stream.onCompleteResponse(any())).thenAnswer(call -> {
            completed.set(call.getArgument(0));
            return stream;
        });
        service.send(params);
        completed.get().accept(ChatResponse.builder().aiMessage(AiMessage.from("流式完整回答")).build());
        var saved = ArgumentCaptor.forClass(ChatConversation.class);
        verify(cache).set(saved.capture());
        assertEquals("流式完整回答", saved.getValue().getMessages().get(1).getContent());
        verify(ai, never()).completions(anyString(), anyList(), any());
    }

    @Test
    void shouldExposeOnlySafeMetadataIncludingResponseMode() {
        app.setMetadata("{\"responseMode\":\"blocking\",\"apiKey\":\"not-for-sharing\",\"temperature\":0.3}");
        var shared = service.initChat("app-1", "share-1").getResult();
        assertEquals("blocking", JSONObject.parseObject(shared.getMetadata()).getString("responseMode"));
        assertFalse(shared.getMetadata().contains("not-for-sharing"));
        assertFalse(shared.getMetadata().contains("temperature"));
    }
}
