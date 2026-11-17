package org.jeecg.modules.airag.app.controller;

import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.config.shiro.ignore.IgnoreAuthPostProcessor;
import org.jeecg.config.shiro.ignore.InMemoryIgnoreAuth;
import org.jeecg.modules.airag.app.service.IAiragChatService;
import org.jeecg.modules.airag.app.history.ChatHistoryRecorder;
import org.jeecg.modules.airag.app.service.impl.AiragChatRateLimitService;
import org.jeecg.modules.airag.app.vo.ChatCompletionResult;
import org.jeecg.modules.airag.app.vo.ChatSendParams;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.filter.CharacterEncodingFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * AI聊天接口错误协议测试。
 *
 * @author scott
 * @since 2026-07-21 【issues/9787】无效分享链接错误提示
 */
@ExtendWith(MockitoExtension.class)
class AiragChatControllerTest {

    @Mock
    private IAiragChatService chatService;

    @Mock
    private AiragChatRateLimitService rateLimitService;

    @InjectMocks
    private AiragChatController controller;

    private MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"1", "0", "2", "true", "null", "\"1\"", "1.0", "[]", "{}"})
    void shouldOptInOnlyForStrictJsonIntegerOne(String rawValue) throws Exception {
        when(chatService.completions(any())).thenReturn(new ChatCompletionResult("r", "c", "t", "回答"));
        var result = mockMvc.perform(post("/airag/chat/completions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"问题\",\"appId\":\"app\",\"saveHistory\":" + rawValue + "}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true)).andReturn();
        var params = ArgumentCaptor.forClass(ChatSendParams.class);
        verify(chatService).completions(params.capture());
        assertEquals(rawValue.equals("1"), params.getValue().requestsHistoryArchive());
        assertEquals(Boolean.TRUE, result.getRequest().getAttribute(ChatHistoryRecorder.FORMAL_ENTRY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "0", "2", "true", "null", "\"1\"", "1.0", "[]", "{}"})
    void shouldDefaultMianyangCompletionArchiveAndHonorExplicitValues(String rawValue) throws Exception {
        when(chatService.completions(any())).thenReturn(new ChatCompletionResult("r", "c", "t", "回答"));
        var result = mockMvc.perform(post("/airag/chat/mianyang/completions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"问题\",\"saveHistory\":" + rawValue + "}"))
                .andExpect(jsonPath("$.success").value(true)).andReturn();
        var params = ArgumentCaptor.forClass(ChatSendParams.class);
        verify(chatService).completions(params.capture());
        assertEquals(rawValue.equals("1") || rawValue.equals("null"), params.getValue().requestsHistoryArchive());
        assertEquals(Boolean.TRUE, result.getRequest().getAttribute(ChatHistoryRecorder.FORMAL_ENTRY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "0", "2", "true", "null", "\"1\"", "1.0", "[]", "{}"})
    void shouldDefaultMianyangStreamArchiveAndHonorExplicitValues(String rawValue) throws Exception {
        var emitter = new SseEmitter(0L);
        when(chatService.send(any())).thenReturn(emitter);
        var result = mockMvc.perform(post("/airag/chat/mianyang/send").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"问题\",\"saveHistory\":" + rawValue + "}"))
                .andExpect(request().asyncStarted()).andReturn();
        var params = ArgumentCaptor.forClass(ChatSendParams.class);
        verify(chatService).send(params.capture());
        assertEquals(rawValue.equals("1") || rawValue.equals("null"), params.getValue().requestsHistoryArchive());
        assertEquals(Boolean.TRUE, result.getRequest().getAttribute(ChatHistoryRecorder.FORMAL_ENTRY));
        emitter.complete();
    }

    @Test
    void shouldArchiveMianyangCompletionByDefaultWhenSaveHistoryIsMissing() throws Exception {
        when(chatService.completions(any())).thenReturn(new ChatCompletionResult("r", "c", "t", "回答"));
        mockMvc.perform(post("/airag/chat/mianyang/completions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"问题\"}"))
                .andExpect(jsonPath("$.success").value(true));
        var params = ArgumentCaptor.forClass(ChatSendParams.class);
        verify(chatService).completions(params.capture());
        assertTrue(params.getValue().requestsHistoryArchive());
    }

    @Test
    void shouldArchiveMianyangStreamByDefaultWhenSaveHistoryIsMissing() throws Exception {
        var emitter = new SseEmitter(0L);
        when(chatService.send(any())).thenReturn(emitter);
        mockMvc.perform(post("/airag/chat/mianyang/send").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"问题\"}"))
                .andExpect(request().asyncStarted());
        var params = ArgumentCaptor.forClass(ChatSendParams.class);
        verify(chatService).send(params.capture());
        assertTrue(params.getValue().requestsHistoryArchive());
        emitter.complete();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "true", "01", "0"})
    void shouldSupportExplicitGetArchiveParameter(String value) throws Exception {
        var emitter = new SseEmitter(0L);
        when(chatService.send(any())).thenReturn(emitter);
        var result = mockMvc.perform(get("/airag/chat/send").param("content", "问题").param("saveHistory", value))
                .andExpect(request().asyncStarted()).andReturn();
        var params = ArgumentCaptor.forClass(ChatSendParams.class);
        verify(chatService).send(params.capture());
        assertEquals(value.equals("1"), params.getValue().requestsHistoryArchive());
        assertEquals(Boolean.TRUE, result.getRequest().getAttribute(ChatHistoryRecorder.FORMAL_ENTRY));
        emitter.complete();
    }

    @BeforeEach
    void setUp() {
        AiragAppController appController = new AiragAppController();
        ReflectionTestUtils.setField(appController, "airagChatService", chatService);
        ReflectionTestUtils.setField(appController, "rateLimitService", rateLimitService);
        MianyangChatController mianyangController = new MianyangChatController(chatService, rateLimitService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller, appController, mianyangController)
                .addFilters(new CharacterEncodingFilter(StandardCharsets.UTF_8.name(), true))
                .build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/airag/chat/send", "/airag/chat/mianyang/send"})
    void shouldReturnSseErrorWhenShareAccessValidationFails(String endpoint) throws Exception {
        when(chatService.send(any())).thenThrow(new JeecgBootException("分享链接无效或已取消发布"));

        MvcResult result = mockMvc.perform(post(endpoint)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"hello\",\"appId\":\"invalid-app\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"event\":\"ERROR\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("分享链接无效或已取消发布")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/airag/chat/completions", "/airag/chat/mianyang/completions", "/airag/app/debug/completions"})
    void shouldReturnCompleteJsonWithoutStartingSse(String endpoint) throws Exception {
        var completion = new ChatCompletionResult("request-1", "conversation-1", "topic-1", "{\"questions\":[]}");
        if (endpoint.contains("/debug/")) {
            when(chatService.debugAppCompletions(any())).thenReturn(completion);
        } else {
            when(chatService.completions(any())).thenReturn(completion);
        }
        MvcResult result = mockMvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"推荐问题\",\"appId\":\"app-1\"}"))
                .andExpect(status().isOk())
                .andExpect(request().asyncNotStarted())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.result.content").value("{\"questions\":[]}"))
                .andExpect(jsonPath("$.result.conversationId").value("conversation-1"))
                .andExpect(jsonPath("$.result.topicId").value("topic-1"))
                .andReturn();
        Class<?> expectedController = endpoint.contains("/debug/") ? AiragAppController.class
                : endpoint.contains("/mianyang/") ? MianyangChatController.class : AiragChatController.class;
        assertEquals(expectedController, ((HandlerMethod) result.getHandler()).getBeanType());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/airag/chat/completions", "/airag/chat/mianyang/completions"})
    void shouldReturnJsonErrorForInvalidCompletionShare(String endpoint) throws Exception {
        when(chatService.completions(any())).thenThrow(new JeecgBootException("分享链接无效或已取消发布"));
        mockMvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"hello\",\"appId\":\"invalid-app\"}"))
                .andExpect(request().asyncNotStarted())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("分享链接无效或已取消发布"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/airag/chat/completions", "/airag/chat/mianyang/completions"})
    void shouldApplySendRateLimitBeforeCallingCompletion(String endpoint) throws Exception {
        doThrow(new JeecgBootException("发送消息过于频繁，请稍后再试")).when(rateLimitService).checkSendLimit(any());
        mockMvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"hello\"}"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("发送消息过于频繁，请稍后再试"));
        verifyNoInteractions(chatService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/airag/chat/send", "/airag/chat/mianyang/send"})
    void shouldStreamAnswerWithoutLoginAndPreserveShareParameters(String endpoint) throws Exception {
        SseEmitter emitter = new SseEmitter(0L);
        emitter.send(SseEmitter.event().data("{\"event\":\"MESSAGE\",\"data\":{\"message\":\"正文片段\"}}"));
        emitter.send(SseEmitter.event().data("{\"event\":\"MESSAGE_END\",\"conversationId\":\"conversation-1\",\"topicId\":\"topic-1\"}"));
        emitter.complete();
        when(chatService.send(any())).thenReturn(emitter);
        MvcResult result = mockMvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"学校怎么样？\",\"appId\":\"body-app\",\"shareToken\":\"body-share\"}"))
                .andExpect(request().asyncStarted()).andReturn();
        Class<?> expectedController = endpoint.contains("/mianyang/") ? MianyangChatController.class : AiragChatController.class;
        assertEquals(expectedController, ((HandlerMethod) result.getHandler()).getBeanType());
        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("正文片段")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("MESSAGE_END")));
        var params = ArgumentCaptor.forClass(ChatSendParams.class);
        verify(chatService).send(params.capture());
        assertEquals("body-app", params.getValue().getAppId());
        assertEquals("body-share", params.getValue().getShareToken());
        verify(rateLimitService).checkSendLimit(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/airag/chat/send", "/airag/chat/mianyang/send"})
    void shouldReturnSseRateLimitErrorBeforeInvokingService(String endpoint) throws Exception {
        doThrow(new JeecgBootException("发送消息过于频繁，请稍后再试")).when(rateLimitService).checkSendLimit(any());
        MvcResult result = mockMvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"hello\"}"))
                .andExpect(request().asyncStarted()).andReturn();
        mockMvc.perform(asyncDispatch(result))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"event\":\"ERROR\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("发送消息过于频繁")));
        verifyNoInteractions(chatService);
    }

    @Test
    void shouldRegisterSeparateMianyangEndpointsForAnonymousAccessWithoutOpeningDebug() throws Exception {
        var original = new ArrayList<>(InMemoryIgnoreAuth.get());
        try {
            InMemoryIgnoreAuth.clear();
            var mapping = mockMvc.getDispatcherServlet().getWebApplicationContext()
                    .getBean(RequestMappingHandlerMapping.class);
            new IgnoreAuthPostProcessor(mapping).afterPropertiesSet();
            assertTrue(InMemoryIgnoreAuth.contains("/airag/chat/send"));
            assertTrue(InMemoryIgnoreAuth.contains("/airag/chat/completions"));
            assertTrue(InMemoryIgnoreAuth.contains("/airag/chat/mianyang/send"));
            assertTrue(InMemoryIgnoreAuth.contains("/airag/chat/mianyang/completions"));
            assertFalse(InMemoryIgnoreAuth.contains("/airag/app/debug"));
            assertFalse(InMemoryIgnoreAuth.contains("/airag/app/debug/completions"));
        } finally {
            InMemoryIgnoreAuth.clear();
            InMemoryIgnoreAuth.set(original);
        }
    }
}
