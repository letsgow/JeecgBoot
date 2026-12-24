package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.TokenStream;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.common.handler.IAIChatHandler;
import org.jeecg.modules.airag.textbook.session.TextbookSessionException;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.security.interfaces.RSAPrivateKey;
import java.util.Base64;
import java.time.Instant;
import java.util.UUID;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 不启动数据库或模型，验证真实聊天入口的存储与 SSE 契约。 */
class TextbookChatPersistenceTest {
    private static final long BOOK = 8772098305053106177L;
    private static Algorithm signer;
    private static String publicJwk;
    private final AiragAppMapper apps = mock(AiragAppMapper.class);
    private final AiragApp app = new AiragApp();

    @org.junit.jupiter.api.BeforeAll
    static void generateStudyKeys() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        var key = (RSAPublicKey) pair.getPublic();
        signer = Algorithm.RSA256(key, (RSAPrivateKey) pair.getPrivate());
        var encoder = Base64.getUrlEncoder().withoutPadding();
        var modulus = key.getModulus().toByteArray();
        publicJwk = JSON.toJSONString(Map.of("kty", "RSA", "kid", "test",
                "n", encoder.encodeToString(java.util.Arrays.copyOfRange(modulus, 1, modulus.length)),
                "e", encoder.encodeToString(key.getPublicExponent().toByteArray())));
    }
    private final TextbookChatController controller = new TextbookChatController();
    private final TextbookSessionService sessions = mock(TextbookSessionService.class);
    private final IAIChatHandler ai = mock(IAIChatHandler.class);
    private final TextbookAgentResolver resolver = mock(TextbookAgentResolver.class);
    private final TextbookSemanticIntentClassifier classifier = mock(TextbookSemanticIntentClassifier.class);
    private final TextbookImportService resources = mock(TextbookImportService.class);
    private TextbookChatService service;
    private MockMvc mvc;
    private TextbookSessionService.StartedTurn turn;

    @BeforeEach
    void setup() {
        service = spy(new TextbookChatService());
        ReflectionTestUtils.setField(service, "sessionService", sessions);
        ReflectionTestUtils.setField(service, "aiChatHandler", ai);
        ReflectionTestUtils.setField(service, "agentResolver", resolver);
        ReflectionTestUtils.setField(service, "intentClassifier", classifier);
        ReflectionTestUtils.setField(service, "executor", (Executor) Runnable::run);
        ReflectionTestUtils.setField(service, "environment",
                new MockEnvironment().withProperty("jeecg.textbook.llm-trace", "off"));
        ReflectionTestUtils.setField(controller, "textbookChatService", service);
        ReflectionTestUtils.setField(controller, "portalLoginVerifier", new PortalLoginVerifier(publicJwk));
        var studyResolver = new TextbookAgentResolver();
        ReflectionTestUtils.setField(studyResolver, "airagAppMapper", apps);
        ReflectionTestUtils.setField(controller, "agentResolver", studyResolver);
        app.setId("101");
        app.setType("chatTextbook");
        app.setKnowledgeIds("201,202");
        app.setMetadata("{\"textbookId\":\"8772098305053106177\"}");
        app.setModelId("model");
        when(apps.getByIdIgnoreTenant("101")).thenReturn(app);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new StringHttpMessageConverter(StandardCharsets.UTF_8),
                        new MappingJackson2HttpMessageConverter()).build();
        var session = new TextbookSessionService.SessionView("session-a", "business-u", "101", "202", "标题", 2, new Date());
        turn = new TextbookSessionService.StartedTurn(session, "request-a", 2, System.currentTimeMillis() + 150000, null);
    }

    private void startWithModel() throws Exception {
        when(sessions.begin(nullable(String.class), anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(turn);
        when(resolver.resolve("101")).thenReturn(new TextbookAgentResolver.ResolvedAgent("101", "model", "", null, null, null, "8772098305053106177"));
        when(classifier.classify(anyString(), anyString(), any())).thenAnswer(call -> {
            call.<Consumer<TokenUsage>>getArgument(2).accept(new TokenUsage(11, 3));
            return Map.of("category", "GENERAL");
        });
        doReturn(resources).when(service).openImportService(anyString());
        TokenStream tokenStream = mock(TokenStream.class, RETURNS_SELF);
        when(ai.chat(eq("model"), anyList(), any(AIChatParams.class))).thenReturn(tokenStream);
        @SuppressWarnings("unchecked") Consumer<ChatResponse>[] completion = new Consumer[1];
        doAnswer(call -> {
            completion[0] = call.getArgument(0);
            return tokenStream;
        }).when(tokenStream).onCompleteResponse(any());
        doAnswer(call -> {
            completion[0].accept(ChatResponse.builder().aiMessage(AiMessage.from("最终答案")).tokenUsage(new TokenUsage(40, 7)).build());
            return null;
        }).when(tokenStream).start();
    }

    private String ask() throws Exception {
        return ask("/airag/textbook/chat/complete");
    }

    private String ask(String path) throws Exception {
        var request = post(path);
        if (path.endsWith("/chat")) {
            request.header("Authorization", "Bearer " + study().sign(signer));
        }
        MvcResult initial = mvc.perform(request
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sessionId":"session-a","userId":"business-u","requestId":"request-a",
                         "appId":"101","knowledgeId":"202","question":"继续解释",
                         "history":[{"role":"user","content":"伪造历史"}]}
                        """)).andReturn();
        return mvc.perform(asyncDispatch(initial)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void persistsBoundBookAndCombinedUsageOnce() throws Exception {
        startWithModel();
        ask();
        verify(sessions).finish(eq(turn), eq("最终答案"), argThat(data ->
                "8772098305053106177".equals(data.get("textbookId")) && data.containsKey("platformType")
                && data.get("platformType") == null && Integer.valueOf(51).equals(data.get("inputTokens"))
                && Integer.valueOf(10).equals(data.get("outputTokens")) && Integer.valueOf(61).equals(data.get("totalTokens"))
                && Boolean.TRUE.equals(data.get("usageComplete"))), isNull());
    }

    @Test
    void interruptedTurnOnlyCountsReportedTokens() {
        var stream = service.new TurnStream(turn, new org.springframework.web.servlet.mvc.method.annotation.SseEmitter());
        stream.intermediateUsage(new TokenUsage(12, 5));
        stream.finish(null, "中断");
        verify(sessions).finish(eq(turn), eq(""), argThat(data -> data.get("textbookId") == null
                && Integer.valueOf(17).equals(data.get("totalTokens")) && Boolean.FALSE.equals(data.get("usageComplete"))), eq("中断"));
    }

    @Test
    void absentLoginNeverOpensSession() throws Exception {
        var result = mvc.perform(post("/airag/textbook/chat").contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"123\"}")).andReturn();
        assertEquals(401, result.getResponse().getStatus());
        verifyNoInteractions(sessions, ai, classifier, resolver);
    }

    private com.auth0.jwt.JWTCreator.Builder study() {
        var now = Instant.now();
        return JWT.create().withKeyId("test").withIssuer("EDU-100").withAudience("100").withSubject("8200000000000000001")
                .withClaim("type", "study").withClaim("textbookId", BOOK).withClaim("purchased", true).withClaim("freeTrial", false)
                .withIssuedAt(now).withNotBefore(now).withExpiresAt(now.plusSeconds(600));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "short"})
    void missingConfigurationNeverOpensSession(String key) throws Exception {
        ReflectionTestUtils.setField(controller, "portalLoginVerifier", new PortalLoginVerifier(key));
        var result = mvc.perform(post("/airag/textbook/chat").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", study().sign(signer)).content("{}")).andReturn();
        assertEquals(503, result.getResponse().getStatus());
        verifyNoInteractions(sessions, ai, classifier, resolver);
    }

    @ParameterizedTest
    @ValueSource(strings = {"signature", "algorithm", "issuer", "expired", "future", "login", "kid", "book", "subject", "overflow", "missingExp", "missingNbf", "malformed"})
    void invalidLoginNeverOpensSession(String reason) throws Exception {
        String jwt = switch (reason) {
            case "signature" -> study().sign(Algorithm.RSA256(null, (RSAPrivateKey) KeyPairGenerator.getInstance("RSA").generateKeyPair().getPrivate()));
            case "algorithm" -> study().sign(Algorithm.HMAC256(UUID.randomUUID().toString()));
            case "issuer" -> study().withIssuer("OTHER-100").sign(signer);
            case "expired" -> study().withExpiresAt(Instant.now().minusSeconds(1)).sign(signer);
            case "future" -> study().withNotBefore(Instant.now().plusSeconds(60)).sign(signer);
            case "login" -> study().withClaim("type", "login").sign(signer);
            case "kid" -> study().withKeyId("other").sign(signer);
            case "book" -> study().withClaim("textbookId", 0L).sign(signer);
            case "subject" -> study().withSubject("abc").sign(signer);
            case "overflow" -> study().withSubject("9223372036854775808").sign(signer);
            case "missingExp" -> study().withExpiresAt((Instant) null).sign(signer);
            case "missingNbf" -> study().withNotBefore((Instant) null).sign(signer);
            default -> "bad.jwt.value";
        };
        var result = mvc.perform(post("/airag/textbook/chat").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", jwt).content("{}")).andReturn();
        assertEquals(401, result.getResponse().getStatus());
        verifyNoInteractions(sessions, apps, ai, classifier, resolver);
    }

    @ParameterizedTest
    @ValueSource(strings = {"unpaid", "otherBook", "mismatchedBook", "unbound", "otherKnowledge"})
    void refusesUnauthorizedStudyBeforeReplay(String reason) throws Exception {
        var token = study();
        switch (reason) {
            case "unpaid" -> token.withClaim("purchased", false);
            case "otherBook" -> token.withClaim("textbookId", BOOK + 1);
            case "mismatchedBook" -> app.setMetadata("{\"textbookId\":\"999\"}");
            case "unbound" -> app.setKnowledgeIds("");
            case "otherKnowledge" -> app.setKnowledgeIds("1202");
        }
        var result = mvc.perform(post("/airag/textbook/chat").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", token.sign(signer))
                .content("{\"appId\":\"101\",\"knowledgeId\":\"202\",\"sessionId\":\"session-a\",\"question\":\"继续\"}")).andReturn();
        assertEquals(403, result.getResponse().getStatus());
        verifyNoInteractions(sessions, ai, classifier, resolver);
    }

    @Test
    void appBoundKnowledgeWithoutTextbookMetadataUsesTokenBook() throws Exception {
        app.setType("chat");
        app.setKnowledgeIds("201, 202");
        app.setMetadata("{}");
        startWithModel();
        when(sessions.beginAuthenticated(any())).thenReturn(turn);
        var result = mvc.perform(post("/airag/textbook/chat").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", study().sign(signer))
                .content("{\"appId\":\"101\",\"question\":\"概括\"}")).andReturn();
        assertEquals(200, mvc.perform(asyncDispatch(result)).andReturn().getResponse().getStatus());
        verify(sessions).beginAuthenticated(argThat(p -> "201".equals(p.getKnowledgeId())));
        verify(sessions).finish(eq(turn), eq("最终答案"), argThat(data -> Long.toString(BOOK).equals(data.get("textbookId"))), isNull());
        verifyNoInteractions(resolver);
    }

    @Test
    void allowsTrialWithRawStudyToken() throws Exception {
        startWithModel();
        when(sessions.beginAuthenticated(any())).thenReturn(turn);
        var result = mvc.perform(post("/airag/textbook/chat").contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", study().withClaim("purchased", false).withClaim("freeTrial", true).sign(signer))
                .content("{\"appId\":\"101\",\"knowledgeId\":\"202\",\"question\":\"试读\"}")).andReturn();
        assertEquals(200, mvc.perform(asyncDispatch(result)).andReturn().getResponse().getStatus());
        verify(sessions).finish(eq(turn), eq("最终答案"), argThat(data -> Long.toString(BOOK).equals(data.get("textbookId"))), isNull());
        verifyNoInteractions(resolver);
    }

    @Test
    void simpleChatStillClassifiesAndPersistsIntent() throws Exception {
        startWithModel();
        when(sessions.beginAuthenticated(any())).thenReturn(turn);
        String body = ask("/airag/textbook/chat");
        verify(sessions).beginAuthenticated(argThat(p -> "8200000000000000001".equals(p.getUserId())));
        assertEquals(List.of("event:session", "event:done"), body.lines().filter(s -> s.startsWith("event:")).toList());
        assertTrue(body.contains("最终答案"));
        verify(sessions).finish(eq(turn), eq("最终答案"),
                argThat(data -> Map.of("category", "GENERAL").equals(data.get("intent"))), isNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"completed", "failed"})
    void simpleReplayOnlyOmitsDebugEvents(String status) throws Exception {
        var replay = new TextbookSessionService.TurnView("request-a", 2, "继续解释", "已保存的答案", status,
                "failed".equals(status) ? "生成失败" : null, Map.of("category", "GENERAL"),
                List.of(Map.of("toolName", "searchContent", "hits", List.of(Map.of("importId", "i", "chunkId", "c")))), new Date());
        var repeated = new TextbookSessionService.StartedTurn(turn.session(), turn.turnId(), 2, turn.deadlineMillis(), replay);
        when(sessions.begin(anyString(), anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(repeated);
        when(sessions.beginAuthenticated(any())).thenReturn(repeated);
        String full = ask();
        String simple = ask("/airag/textbook/chat");
        assertTrue(full.contains("event:intent"));
        assertTrue(full.contains("event:tool"));
        assertEquals(full.replaceAll("event:(intent|tool)\\Rdata:[^\\r\\n]*\\R\\R", ""), simple);
        assertTrue(simple.contains("event:message"));
        assertTrue(simple.contains("completed".equals(status) ? "event:done" : "event:error"));
        assertTrue(simple.contains("\"chunkId\":\"c\""));
        verifyNoInteractions(ai, resolver, classifier);
    }

    @Test
    void persistsCanonicalAnswerUsingOnlyServerSideHistory() throws Exception {
        startWithModel();
        when(sessions.context(turn)).thenReturn(List.of(
                new TextbookAskParams.HistoryMessage("user", "前一轮问题"),
                new TextbookAskParams.HistoryMessage("assistant", "前一轮回答")));
        when(sessions.finish(eq(turn), eq("最终答案"), anyMap(), isNull())).thenReturn(true);
        String body = ask();
        assertTrue(body.contains("event:session"));
        assertTrue(body.contains("event:done"));
        assertTrue(body.contains("\"persist\":\"saved\""));
        @SuppressWarnings("unchecked") ArgumentCaptor<List<ChatMessage>> messages = ArgumentCaptor.forClass(List.class);
        verify(ai).chat(eq("model"), messages.capture(), any(AIChatParams.class));
        assertEquals(4, messages.getValue().size());
        assertEquals("前一轮问题", ((dev.langchain4j.data.message.UserMessage) messages.getValue().get(1)).singleText());
        assertEquals("前一轮回答", ((AiMessage) messages.getValue().get(2)).text());
        assertTrue(((dev.langchain4j.data.message.UserMessage) messages.getValue().get(3)).singleText().contains("继续解释"));
        assertFalse(messages.getValue().toString().contains("伪造历史"));
        verify(sessions, times(1)).context(turn);
        assertTrue(body.contains("最终答案"), "模型不发 token 时终态仍携带最终正文");
        verify(sessions).finish(eq(turn), eq("最终答案"), anyMap(), isNull());
        verify(resources).close();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void missingOrBlankSessionIdReturnsGeneratedIdInFirstEvent(String sessionId) throws Exception {
        var created = new TextbookSessionService.SessionView("generated-session", "business-u", "101", "202",
                "首次提问", 1, new Date());
        turn = new TextbookSessionService.StartedTurn(created, "request-a", 1, System.currentTimeMillis() + 150000, null);
        startWithModel();
        when(sessions.finish(eq(turn), eq("最终答案"), anyMap(), isNull())).thenReturn(true);
        Map<String, Object> request = new LinkedHashMap<>(Map.of("userId", "business-u", "requestId", "request-a",
                "appId", "101", "knowledgeId", "202", "question", "首次提问"));
        if (sessionId != null) request.put("sessionId", sessionId);
        MvcResult initial = mvc.perform(post("/airag/textbook/chat/complete")
                .contentType(MediaType.APPLICATION_JSON).content(JSON.toJSONString(request))).andReturn();
        String body = mvc.perform(asyncDispatch(initial)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String firstEvent = body.replace("\r\n", "\n").split("\n\n")[0];
        assertTrue(firstEvent.startsWith("event:session\n"), "生成前首先返回新会话标识");
        JSONObject event = JSON.parseObject(firstEvent.substring(firstEvent.indexOf("data:") + 5));
        assertEquals("generated-session", event.getString("sessionId"));
        assertEquals("request-a", event.getString("turnId"));
        assertEquals(1, event.getIntValue("turnIndex"));
        assertTrue(body.contains("event:done"));
        assertTrue(body.contains("\"persist\":\"saved\""));
        verify(sessions).begin(eq(sessionId), eq("business-u"), eq("101"), eq("202"), eq("request-a"), eq("首次提问"));
        verify(sessions).finish(eq(turn), eq("最终答案"), anyMap(), isNull());
    }

    @Test
    void databaseFailureIsReportedAsUnsavedInsteadOfSaved() throws Exception {
        startWithModel();
        when(sessions.finish(eq(turn), anyString(), anyMap(), isNull())).thenThrow(new IllegalStateException("database unavailable"));
        String body = ask();
        assertTrue(body.contains("\"persist\":\"failed\""));
        assertFalse(body.contains("\"persist\":\"saved\""));
        verify(resources).close();
        verify(sessions, times(1)).finish(eq(turn), anyString(), anyMap(), isNull());
    }

    @Test
    void knowledgeChangeReturnsActionableErrorWithoutModelInvocation() throws Exception {
        when(sessions.begin(anyString(), anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new TextbookSessionException(40901, "知识库已变更，请使用新的会话 ID"));
        String body = ask();
        assertTrue(body.contains("40901"));
        assertTrue(body.contains("知识库已变更，请使用新的会话 ID"));
        verifyNoInteractions(ai, resolver, classifier);
    }

    @Test
    void repeatedCompletedRequestReplaysWithoutCallingModel() throws Exception {
        var replay = new TextbookSessionService.TurnView("request-a", 2, "继续解释", "已保存的答案", "completed", null, null, List.of(), new Date());
        var repeated = new TextbookSessionService.StartedTurn(turn.session(), turn.turnId(), 2, turn.deadlineMillis(), replay);
        when(sessions.begin(anyString(), anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(repeated);
        String body = ask();
        assertTrue(body.contains("已保存的答案"));
        assertTrue(body.contains("\"replayed\":true"));
        verifyNoInteractions(ai, resolver, classifier);
        verify(sessions, never()).finish(any(), anyString(), anyMap(), any());
        verify(sessions, never()).context(any());
    }

    @Test
    void disconnectWinsOverLateCompletionAndClosesResourceExactlyOnce() throws Exception {
        SseEmitter emitter = mock(SseEmitter.class);
        var stream = service.new TurnStream(turn, emitter);
        stream.attach(resources);
        stream.partial("部分回答");
        when(sessions.finish(eq(turn), anyString(), anyMap(), anyString())).thenReturn(true);
        stream.finish(null, "连接已中断");
        stream.finish("迟到的完整回答", null);
        verify(sessions).finish(eq(turn), eq("部分回答"), anyMap(), eq("连接已中断"));
        verify(sessions, times(1)).finish(any(), anyString(), anyMap(), any());
        verify(resources).close();
        verify(emitter).complete();
        assertFalse(stream.active());
    }

    @Test
    void timeoutBeforeResourcesAreAttachedClosesLateResource() throws Exception {
        var expired = new TextbookSessionService.StartedTurn(turn.session(), turn.turnId(), 2, 1, null);
        var stream = service.new TurnStream(expired, mock(SseEmitter.class));
        assertFalse(stream.attach(resources));
        verify(resources).close();
        verify(sessions).finish(eq(expired), eq(""), anyMap(), contains("超时"));
    }
}
