package org.jeecg.modules.airag.textbook.session;

import com.alibaba.fastjson.JSON;
import org.jeecg.modules.airag.textbook.TextbookAskParams;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService.HistoryPage;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService.SessionPage;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService.SessionView;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService.StartedTurn;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService.TurnView;
import org.jeecg.modules.airag.textbook.session.entity.AiragTextbookMessage;
import org.jeecg.modules.airag.textbook.session.entity.AiragTextbookSession;
import org.jeecg.modules.airag.textbook.session.mapper.AiragTextbookMessageMapper;
import org.jeecg.modules.airag.textbook.session.mapper.AiragTextbookSessionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 教材会话服务的行为测试。
 *
 * <p>不连数据库、不连 Redis：Mapper 用 Mockito 桩接到内存存储
 * {@link SessionStore} 模拟直接依赖返回值，不覆盖 MySQL 的真实事务与行锁行为。
 * Redis 用挂在 HashMap 上的 mock。重点是轮次状态机、幂等与迟到回调、上下文口径与缓存版本。</p>
 */
class TextbookSessionServiceTest {

    private static final String SESSION_ID = "session-a";
    private static final String USER_ID = "business-u";
    private static final String APP_ID = "101";
    private static final String KNOWLEDGE_ID = "202";
    private static final String CACHE_KEY_V0 = "ntextbook:session:ctx:session-a:0";
    private static final String CACHE_KEY_V1 = "ntextbook:session:ctx:session-a:1";

    private final SessionStore store = new SessionStore();
    private final Map<String, String> redisStore = new HashMap<>();
    private final AiragTextbookSessionMapper sessionMapper = mock(AiragTextbookSessionMapper.class);
    private final AiragTextbookMessageMapper messageMapper = mock(AiragTextbookMessageMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> redisValues = mock(ValueOperations.class);

    private TextbookSessionService service;

    @BeforeEach
    void setUp() {
        store.reset();
        redisStore.clear();
        when(redis.opsForValue()).thenReturn(redisValues);
        when(redisValues.get(anyString())).thenAnswer(call -> redisStore.get(call.getArgument(0)));
        doAnswer(call -> {
            redisStore.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(redisValues).set(anyString(), anyString(), any(Duration.class));
        store.stub(sessionMapper, messageMapper);
        service = new TextbookSessionService(sessionMapper, messageMapper,
                new NoopTransactionManager(), Optional.of(redis));
    }

    // ------------------------------------------------------------------ 会话与范围

    @Test
    void openCreatesSessionAndRejectsForeignOwner() {
        SessionView created = service.open(null, USER_ID, APP_ID, KNOWLEDGE_ID);
        assertNotNull(created.sessionId());
        assertEquals(USER_ID, created.userId());
        assertEquals(0, created.turnCount());

        SessionView reopened = service.open(created.sessionId(), USER_ID, APP_ID, KNOWLEDGE_ID);
        assertEquals(created.sessionId(), reopened.sessionId());

        TextbookSessionException foreign = assertThrows(TextbookSessionException.class,
                () -> service.open(created.sessionId(), "other-user", APP_ID, KNOWLEDGE_ID));
        assertEquals(40401, foreign.getCode());
        // 归属不匹配时也不允许别人另起一轮
        assertEquals(40401, assertThrows(TextbookSessionException.class,
                () -> service.begin(created.sessionId(), "other-user", APP_ID, KNOWLEDGE_ID, "r-1", "q1")).getCode());
    }

    @Test
    void portalChecksOwnerBeforeReplayAndRejectsAnonymousSessions() {
        var params = new TextbookAskParams();
        params.setUserId("123");
        params.setAppId(APP_ID);
        params.setKnowledgeId(KNOWLEDGE_ID);
        params.setQuestion("教材问题");
        params.setRequestId("req");
        StartedTurn turn = service.beginAuthenticated(params);
        assertEquals("123", turn.session().userId());
        assertTrue(service.finish(turn, "回答", null, null));
        params.setSessionId(turn.session().sessionId());
        assertEquals("回答", service.beginAuthenticated(params).replay().answer());
        params.setUserId("456");
        assertEquals(40401, assertThrows(TextbookSessionException.class, () -> service.beginAuthenticated(params)).getCode());
        service.open(SESSION_ID, "", APP_ID, KNOWLEDGE_ID);
        params.setSessionId(SESSION_ID);
        assertEquals(40401, assertThrows(TextbookSessionException.class, () -> service.beginAuthenticated(params)).getCode());
        assertEquals(2, store.messageCount());
    }

    @Test
    void beginRejectsChangedKnowledgeBaseOrApplication() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);

        TextbookSessionException knowledge = assertThrows(TextbookSessionException.class,
                () -> service.begin(SESSION_ID, USER_ID, APP_ID, "203", "r-1", "q1"));
        assertEquals(40901, knowledge.getCode());
        assertEquals("知识库已变更，请使用新的会话 ID", knowledge.getMessage());

        TextbookSessionException application = assertThrows(TextbookSessionException.class,
                () -> service.begin(SESSION_ID, USER_ID, "999", KNOWLEDGE_ID, "r-1", "q1"));
        assertEquals(40902, application.getCode());
        assertEquals("教材应用已变更，请使用新的会话 ID", application.getMessage());
        assertEquals(0, store.messageCount(), "被拒绝的轮次不应落任何消息");
    }

    @Test
    void beginOnMissingSessionIsReportedAsNotFound() {
        assertEquals(40401, assertThrows(TextbookSessionException.class,
                () -> service.begin("unknown-session", USER_ID, APP_ID, KNOWLEDGE_ID, "r-1", "q1")).getCode());
        assertNull(store.session("unknown-session"));
        assertEquals(0, store.messageCount());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "   ")
    void beginWithoutSessionCreatesRecoverableFirstTurn(String sessionId) {
        StartedTurn first = service.begin(sessionId, USER_ID, APP_ID, KNOWLEDGE_ID, "r-1", "什么是导数");
        String generatedId = first.session().sessionId();
        assertNotNull(generatedId);
        assertFalse(generatedId.isBlank());
        assertEquals(USER_ID, first.session().userId());
        assertEquals(APP_ID, first.session().appId());
        assertEquals(KNOWLEDGE_ID, first.session().knowledgeId());
        assertEquals("什么是导数", first.session().title());
        assertEquals(1, first.session().turnCount());
        assertEquals(1, first.turnIndex());
        assertEquals("r-1", first.turnId());
        assertNull(first.replay());
        assertEquals("r-1", store.session(generatedId).getActiveTurnId());
        assertNotNull(store.session(generatedId).getLastActiveTime());
        assertTrue(service.context(first).isEmpty());
        assertTrue(service.finish(first, "导数是变化率", null, null));

        HistoryPage history = service.history(generatedId, USER_ID, null, 20);
        assertEquals(generatedId, history.session().sessionId());
        assertEquals(1, history.total());
        assertEquals("什么是导数", history.turns().get(0).question());
        assertEquals("导数是变化率", history.turns().get(0).answer());

        StartedTurn next = service.begin(generatedId, USER_ID, APP_ID, KNOWLEDGE_ID, "r-2", "举个例子");
        assertEquals(generatedId, next.session().sessionId());
        assertEquals(2, next.turnIndex());
        assertEquals(List.of("什么是导数", "导数是变化率"), contents(service.context(next)));
    }

    @Test
    void repeatingRequestWithoutSessionIdCreatesSeparateSessions() {
        StartedTurn first = service.begin(null, USER_ID, APP_ID, KNOWLEDGE_ID, "r-1", "q1");
        StartedTurn second = service.begin(null, USER_ID, APP_ID, KNOWLEDGE_ID, "r-1", "q1");
        assertNotEquals(first.session().sessionId(), second.session().sessionId());
        assertEquals(1, second.turnIndex());
        assertNull(second.replay());
        assertEquals(2, service.list(USER_ID, APP_ID, 1, 20).total());
    }

    // ------------------------------------------------------------------ 轮次写入与历史

    @Test
    void finishStoresAnswerWithMetadataAndHistoryPairsItWithQuestion() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        StartedTurn turn = beginTurn("r-1", "什么是导数");
        assertEquals(1, turn.turnIndex());
        assertEquals("r-1", turn.turnId());
        assertNull(turn.replay());
        assertTrue(turn.deadlineMillis() > System.currentTimeMillis());

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("intent", Map.of("category", "GENERAL"));
        metadata.put("tools", List.of(Map.of("toolName", "search")));
        metadata.put("textbookId", "8772098305053106177");
        metadata.put("platformType", null);
        metadata.put("totalTokens", 61);
        assertTrue(service.finish(turn, "导数是变化率", metadata, null));
        var stored = com.alibaba.fastjson.JSON.parseObject(store.messages.get(1).getMetadataJson());
        assertEquals("8772098305053106177", stored.get("textbookId"));
        assertTrue(stored.containsKey("platformType"));
        assertNull(stored.get("platformType"));
        assertEquals(61, stored.getIntValue("totalTokens"));

        HistoryPage page = service.history(SESSION_ID, USER_ID, null, 20);
        assertEquals(1, page.total());
        assertEquals(1, page.turns().size());
        TurnView view = page.turns().get(0);
        assertEquals("什么是导数", view.question());
        assertEquals("导数是变化率", view.answer());
        assertEquals("completed", view.status());
        assertEquals("GENERAL", view.intent().get("category"));
        assertEquals("search", view.tools().get(0).get("toolName"));
        assertEquals("什么是导数", page.session().title());
    }

    @Test
    void finishStoresFailedTurnWithPartialAnswerAndError() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        StartedTurn turn = beginTurn("r-1", "q1");
        assertTrue(service.finish(turn, "只写了一半", null, "模型未正常完成回答"));

        TurnView view = service.history(SESSION_ID, USER_ID, null, 20).turns().get(0);
        assertEquals("failed", view.status());
        assertEquals("只写了一半", view.answer());
        assertEquals("模型未正常完成回答", view.error());
    }

    @Test
    void historyPagesBackwardsByTurnAndReportsNextCursor() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        for (int i = 1; i <= 5; i++) {
            completeTurn("r-" + i, "q" + i, "a" + i);
        }

        HistoryPage newest = service.history(SESSION_ID, USER_ID, null, 2);
        assertEquals(List.of("q4", "q5"), questions(newest.turns()), "轮次按时间升序返回");
        assertTrue(newest.hasMore());
        assertEquals(4, newest.nextBeforeTurnIndex());
        assertEquals(5, newest.total());

        HistoryPage older = service.history(SESSION_ID, USER_ID, newest.nextBeforeTurnIndex(), 2);
        assertEquals(List.of("q2", "q3"), questions(older.turns()));
        assertTrue(older.hasMore());

        HistoryPage oldest = service.history(SESSION_ID, USER_ID, older.nextBeforeTurnIndex(), 2);
        assertEquals(List.of("q1"), questions(oldest.turns()));
        assertFalse(oldest.hasMore());
        assertNull(oldest.nextBeforeTurnIndex());
    }

    @Test
    void historyShowsQuestionAndGeneratingStatusWhileRunning() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "q1", "a1");
        beginTurn("r-2", "q2");

        HistoryPage page = service.history(SESSION_ID, USER_ID, null, 20);
        assertEquals(2, page.total());
        assertEquals(List.of("completed", "generating"),
                page.turns().stream().map(TurnView::status).toList());
        assertEquals("q2", page.turns().get(1).question());
        assertNull(page.turns().get(1).answer());
    }

    // ------------------------------------------------------------------ 上下文口径

    @Test
    void restoredSessionKeepsItsContextWhileNewSessionStartsEmpty() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "原会话问题", "原会话回答");
        service.open("separate-session", USER_ID, APP_ID, KNOWLEDGE_ID);
        StartedTurn separate = service.begin("separate-session", USER_ID, APP_ID, KNOWLEDGE_ID, "r-1", "新会话问题");
        assertTrue(service.context(separate).isEmpty());
        service.finish(separate, "新会话回答", Map.of(), null);
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        StartedTurn resumed = beginTurn("r-2", "继续");
        assertEquals(List.of("原会话问题", "原会话回答"), contents(service.context(resumed)));
        StartedTurn separateNext = service.begin("separate-session", USER_ID, APP_ID, KNOWLEDGE_ID, "r-2", "继续");
        assertEquals(List.of("新会话问题", "新会话回答"), contents(service.context(separateNext)));
    }

    @Test
    void contextKeepsLatestFiveCompletedTurnsSkippingFailedAndCurrentTurn() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "q1", "a1");
        failTurn("r-2", "q2");
        completeTurn("r-3", "q3", "a3");
        completeTurn("r-4", "q4", "a4");
        failTurn("r-5", "q5");
        completeTurn("r-6", "q6", "a6");
        completeTurn("r-7", "q7", "a7");
        completeTurn("r-8", "q8", "a8");

        StartedTurn current = beginTurn("r-9", "q9");
        List<String> contents = contents(service.context(current));

        // 只取最近 5 个完整成功轮次（3、4、6、7、8），失败轮次 2、5 与第 1 轮、本轮 9 都不在
        assertEquals(List.of("q3", "a3", "q4", "a4", "q6", "a6", "q7", "a7", "q8", "a8"), contents);
    }

    @Test
    void contextServesVersionedSnapshotAndIgnoresOlderVersions() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "q1", "a1");
        String snapshot = redisStore.get(CACHE_KEY_V1);
        assertNotNull(snapshot, "收尾后应写入新版本的上下文快照");
        // 只断言顺序与取值，不断言 JSON 字段顺序
        assertEquals("user", JSON.parseArray(snapshot).getJSONObject(0).getString("role"));
        assertEquals("q1", JSON.parseArray(snapshot).getJSONObject(0).getString("content"));
        assertEquals("assistant", JSON.parseArray(snapshot).getJSONObject(1).getString("role"));
        assertEquals("a1", JSON.parseArray(snapshot).getJSONObject(1).getString("content"));
        redisStore.put(CACHE_KEY_V0, "[{\"role\":\"user\",\"content\":\"上一版本的历史\"}]");

        StartedTurn second = beginTurn("r-2", "q2");
        clearInvocations(messageMapper);
        assertEquals(List.of("q1", "a1"), contents(service.context(second)));

        verify(redisValues).get(CACHE_KEY_V1);
        verify(redisValues, never()).get(CACHE_KEY_V0);
        verify(messageMapper, never()).selectCompletedQuestions(anyString(), anyInt(), anyInt());
    }

    @Test
    void contextRebuildsFromDatabaseWhenCacheIsUnavailable() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "q1", "a1");
        when(redisValues.get(anyString())).thenThrow(new IllegalStateException("redis 不可用"));

        StartedTurn second = beginTurn("r-2", "q2");
        clearInvocations(messageMapper);
        assertEquals(List.of("q1", "a1"), contents(service.context(second)));
        verify(messageMapper).selectCompletedQuestions(SESSION_ID, 2, 5);
    }

    @Test
    void serviceWorksWithoutRedisAtAll() {
        service = new TextbookSessionService(sessionMapper, messageMapper,
                new NoopTransactionManager(), Optional.empty());
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "q1", "a1");
        StartedTurn second = beginTurn("r-2", "q2");
        assertEquals(List.of("q1", "a1"), contents(service.context(second)));
        verifyNoInteractions(redis, redisValues);
    }

    // ------------------------------------------------------------------ 并发、幂等与删除

    @Test
    void concurrentTurnIsRejectedUntilItExpiresThenLateCallbackCannotOverwrite() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        StartedTurn first = beginTurn("r-1", "q1");

        TextbookSessionException busy = assertThrows(TextbookSessionException.class,
                () -> beginTurn("r-2", "q2"));
        assertEquals(40903, busy.getCode());

        store.advanceSeconds(151);
        StartedTurn second = beginTurn("r-2", "q2");
        assertEquals(2, second.turnIndex());
        // 迟到的回调改不动已被系统按超时收尾的轮次
        assertFalse(service.finish(first, "迟到的回答", null, null));

        HistoryPage page = service.history(SESSION_ID, USER_ID, null, 20);
        TurnView abortedTurn = page.turns().get(0);
        assertEquals("failed", abortedTurn.status());
        assertEquals("", abortedTurn.answer());
        assertNotNull(abortedTurn.error());
        // 超时轮次不进上下文
        assertEquals(List.of(), contents(service.context(second)));
    }

    @Test
    void repeatedRequestIdReplaysCompletedTurnAndRejectsChangedQuestion() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "q1", "a1");

        StartedTurn repeated = beginTurn("r-1", "q1");
        assertNotNull(repeated.replay(), "同一 requestId 已收尾时应重放历史，而不是再调模型");
        assertEquals("a1", repeated.replay().answer());
        assertEquals(1, repeated.turnIndex());
        assertEquals(1, store.turnCount(SESSION_ID), "重放不应新增轮次");

        TextbookSessionException conflict = assertThrows(TextbookSessionException.class,
                () -> beginTurn("r-1", "改过的问题"));
        assertEquals(40904, conflict.getCode());
    }

    @Test
    void historyFinalizesExpiredTurnWithoutNeedingAnotherQuestion() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        StartedTurn first = beginTurn("r-1", "q1");
        store.advanceSeconds(151);
        TurnView failed = service.history(SESSION_ID, USER_ID, null, 20).turns().get(0);
        assertEquals("failed", failed.status());
        assertTrue(failed.error().contains("未完成"));
        assertFalse(service.finish(first, "迟到回答", null, null));
        assertEquals("", service.history(SESSION_ID, USER_ID, null, 20).turns().get(0).answer());
    }

    @Test
    void retryOfExpiredRequestReplaysFailureRatherThanRemainingBusy() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        beginTurn("r-1", "q1");
        store.advanceSeconds(151);
        StartedTurn retry = beginTurn("r-1", "q1");
        assertEquals("failed", retry.replay().status());
        assertEquals(1, store.turnCount(SESSION_ID));
    }

    @Test
    void successfulCallbackAfterDatabaseDeadlineCannotBecomeCompleted() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        StartedTurn first = beginTurn("r-1", "q1");
        store.advanceSeconds(151);
        assertFalse(service.finish(first, "超时后回答", null, null));
        assertEquals("failed", service.history(SESSION_ID, USER_ID, null, 20).turns().get(0).status());
    }

    @Test
    void consecutiveFailuresDoNotDiscardEarlierFiveSuccessfulTurns() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        for (int i = 1; i <= 6; i++) completeTurn("r-" + i, "q" + i, "a" + i);
        for (int i = 7; i <= 19; i++) failTurn("r-" + i, "q" + i);
        redisStore.clear();
        assertEquals(List.of("q2", "a2", "q3", "a3", "q4", "a4", "q5", "a5", "q6", "a6"),
                contents(service.context(beginTurn("r-20", "q20"))));
    }

    @Test
    void failedCacheWriteCannotMakeNextTurnUseOldContext() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "q1", "a1");
        doAnswer(call -> { throw new IllegalStateException("cache unavailable"); })
                .when(redisValues).set(anyString(), anyString(), any(Duration.class));
        completeTurn("r-2", "q2", "a2");
        assertEquals(List.of("q1", "a1", "q2", "a2"), contents(service.context(beginTurn("r-3", "q3"))));
        verify(redisValues).get("ntextbook:session:ctx:session-a:2");
    }

    @Test
    void malformedCacheRebuildsCompletePairsAndObsoleteTurnCannotReadContext() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        completeTurn("r-1", "q1", "a1");
        redisStore.put(CACHE_KEY_V1, "[{\"role\":\"system\",\"content\":\"bad\"}]");
        StartedTurn second = beginTurn("r-2", "q2");
        assertEquals(List.of("q1", "a1"), contents(service.context(second)));
        service.finish(second, "a2", null, null);
        beginTurn("r-3", "q3");
        assertEquals(40903, assertThrows(TextbookSessionException.class, () -> service.context(second)).getCode());
    }

    @Test
    void finishIsIdempotentWhileDeleteBlocksEveryAccessAndKeepsMessages() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        StartedTurn first = beginTurn("r-1", "q1");
        assertTrue(service.finish(first, "a1", null, null));
        assertTrue(service.finish(first, "改写后的回答", null, null), "重复收尾按幂等成功");
        assertEquals("a1", service.history(SESSION_ID, USER_ID, null, 20).turns().get(0).answer(),
                "幂等收尾不应覆盖已保存的回答");

        service.delete(SESSION_ID, USER_ID);
        assertFalse(service.finish(first, "迟到的回答", null, null));
        assertEquals(40401, assertThrows(TextbookSessionException.class,
                () -> service.history(SESSION_ID, USER_ID, null, 20)).getCode());
        assertEquals(40401, assertThrows(TextbookSessionException.class,
                () -> beginTurn("r-2", "q2")).getCode());
        assertEquals(40401, assertThrows(TextbookSessionException.class,
                () -> service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID)).getCode(),
                "逻辑删除后会话 ID 不能复用");
        assertEquals(2, store.messageCount(), "删除只标记会话，消息保留");
    }

    @Test
    void deleteRejectsForeignOwnerAndKeepsSessionReadableForOwnerAfterwards() {
        service.open(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID);
        TextbookSessionException foreign = assertThrows(TextbookSessionException.class,
                () -> service.delete(SESSION_ID, "other-user"));
        assertEquals(40401, foreign.getCode());
        assertNotNull(store.session(SESSION_ID), "归属不符时不能删除别人的会话");
        assertEquals(0, store.delFlagOf(SESSION_ID));
    }

    // ------------------------------------------------------------------ 列表与参数

    @Test
    void listReturnsOnlyOwnedSessionsAndFiltersByApplication() {
        service.open("session-a", USER_ID, APP_ID, KNOWLEDGE_ID);
        service.open("session-b", USER_ID, "999", KNOWLEDGE_ID);
        service.open("session-c", "other-user", APP_ID, KNOWLEDGE_ID);

        SessionPage all = service.list(USER_ID, null, 1, 20);
        assertEquals(2, all.total());
        assertEquals(2, all.records().size());

        SessionPage byApplication = service.list(USER_ID, APP_ID, 1, 20);
        assertEquals(1, byApplication.total());
        assertEquals("session-a", byApplication.records().get(0).sessionId());
    }

    @Test
    void invalidIdentifiersAreRejectedBeforeTouchingTheDatabase() {
        assertEquals(40001, assertThrows(TextbookSessionException.class,
                () -> service.open(" session", USER_ID, APP_ID, KNOWLEDGE_ID)).getCode(), "首尾空格要拒绝");
        assertEquals(40001, assertThrows(TextbookSessionException.class,
                () -> service.open(SESSION_ID, USER_ID, "12a", KNOWLEDGE_ID)).getCode(), "应用 ID 必须是十进制串");
        assertEquals(40001, assertThrows(TextbookSessionException.class,
                () -> service.open(SESSION_ID, USER_ID, APP_ID, "1".repeat(33))).getCode(), "知识库 ID 超长要拒绝");
        assertEquals(40001, assertThrows(TextbookSessionException.class,
                () -> service.open("s".repeat(65), USER_ID, APP_ID, KNOWLEDGE_ID)).getCode(), "会话 ID 超长要拒绝");
        assertEquals(40001, assertThrows(TextbookSessionException.class,
                () -> service.begin(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID, "r-1", "  ")).getCode(),
                "空白问题要拒绝");
        assertEquals(40001, assertThrows(TextbookSessionException.class,
                () -> service.begin(null, USER_ID, APP_ID, KNOWLEDGE_ID, "r-1", "  ")).getCode(),
                "问题不合法时不应创建空会话");
        verifyNoInteractions(sessionMapper, messageMapper);
    }

    @Test
    void userIdIsOptionalAndOwnershipIsNotEnforcedYet() {
        // 校验策略后续由接入层统一实现，这里先固定临时口径：userId 可空、不再比对归属。
        // 一律使用显式 ID，避免依赖 IdWorker（该环境里雪花 ID 初始化会失败）。
        SessionView anonymous = service.open(SESSION_ID, null, APP_ID, KNOWLEDGE_ID);
        assertEquals("", anonymous.userId(), "空 userId 统一落成空串，满足 user_id 非空约束");

        SessionView openedByOther = service.open(SESSION_ID, "someone-else", APP_ID, KNOWLEDGE_ID);
        assertEquals(SESSION_ID, openedByOther.sessionId(), "会话建时没记 userId，任何调用方都能打开");

        assertEquals(0, service.history(SESSION_ID, null, null, 20).total(), "不传 userId 也能读历史");
        assertEquals(1, service.list(null, APP_ID, 1, 20).total(), "不传 userId 时列表不按用户过滤");
        assertTrue(service.list(USER_ID, APP_ID, 1, 20).records().stream()
                .noneMatch(row -> SESSION_ID.equals(row.sessionId())), "传了别的 userId 仍然只按它过滤");

        StartedTurn anonymousTurn = service.begin(SESSION_ID, " ", APP_ID, KNOWLEDGE_ID, "r-anon", "q1");
        assertEquals("", anonymousTurn.session().userId(), "续聊同样接受空 userId");
        assertTrue(service.finish(anonymousTurn, "a1", null, null));
        assertEquals(1, service.history(SESSION_ID, null, null, 20).total());
    }

    @Test
    void sessionIdsStayCaseSensitiveStrings() {
        service.open("Session-A", USER_ID, APP_ID, KNOWLEDGE_ID);
        assertNotNull(store.session("Session-A"));
        assertNull(store.session("session-a"));
        assertEquals(40401, assertThrows(TextbookSessionException.class,
                () -> service.begin("session-a", USER_ID, APP_ID, KNOWLEDGE_ID, "r-1", "q1")).getCode());
    }

    // ------------------------------------------------------------------ 工具方法

    private StartedTurn beginTurn(String requestId, String question) {
        return service.begin(SESSION_ID, USER_ID, APP_ID, KNOWLEDGE_ID, requestId, question);
    }

    private void completeTurn(String requestId, String question, String answer) {
        assertTrue(service.finish(beginTurn(requestId, question), answer, null, null));
    }

    private void failTurn(String requestId, String question) {
        assertTrue(service.finish(beginTurn(requestId, question), "中断的半截回答", null, "模型未正常完成回答"));
    }

    private static List<String> questions(List<TurnView> turns) {
        return turns.stream().map(TurnView::question).toList();
    }

    private static List<String> contents(List<TextbookAskParams.HistoryMessage> messages) {
        return messages.stream().map(TextbookAskParams.HistoryMessage::content).toList();
    }

    /** 测试环境不做真实事务，直接执行回调。 */
    private static final class NoopTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }

    /**
     * 内存版会话存储：每个方法都对应 {@link AiragTextbookSessionMapper} /
     * {@link AiragTextbookMessageMapper} 里显式 SQL 的语义，包括行锁快照（返回副本）、
     * 带条件的更新、逻辑删除过滤与 INSERT IGNORE。
     */
    private static final class SessionStore {
        private final Map<String, AiragTextbookSession> sessions = new HashMap<>();
        private final List<AiragTextbookMessage> messages = new ArrayList<>();
        private Date now = new Date(1_700_000_000_000L);

        void reset() {
            sessions.clear();
            messages.clear();
            now = new Date(1_700_000_000_000L);
        }

        void advanceSeconds(long seconds) {
            now = new Date(now.getTime() + seconds * 1000L);
        }

        int messageCount() {
            return messages.size();
        }

        AiragTextbookSession session(String sessionId) {
            return sessions.get(sessionId);
        }

        int delFlagOf(String sessionId) {
            AiragTextbookSession row = sessions.get(sessionId);
            return row == null || row.getDelFlag() == null ? 0 : row.getDelFlag();
        }

        int turnCount(String sessionId) {
            AiragTextbookSession row = sessions.get(sessionId);
            return row == null || row.getTurnCount() == null ? 0 : row.getTurnCount();
        }

        // ---- 会话 SQL ----

        AiragTextbookSession selectForUpdate(String sessionId) {
            return copy(sessions.get(sessionId));
        }

        AiragTextbookSession selectById(String sessionId) {
            AiragTextbookSession row = sessions.get(sessionId);
            // 模拟 @TableLogic：已删除的会话查不出来
            return row == null || deleted(row) ? null : copy(row);
        }

        int insertSession(AiragTextbookSession row) {
            sessions.put(row.getId(), copy(row));
            return 1;
        }

        int markTurnStarted(String sessionId, int turnCount, String title, String turnId,
                            int timeoutSeconds, String status) {
            AiragTextbookSession row = sessions.get(sessionId);
            if (row == null || deleted(row)) {
                return 0;
            }
            row.setStatus(status).setTurnCount(turnCount).setTitle(title)
                    .setActiveTurnId(turnId)
                    .setActiveUntil(new Date(now.getTime() + timeoutSeconds * 1000L))
                    .setLastActiveTime(now);
            return 1;
        }

        int clearExpiredActiveTurn(String sessionId, String turnId) {
            AiragTextbookSession row = sessions.get(sessionId);
            if (row == null || deleted(row) || !turnId.equals(row.getActiveTurnId())) {
                return 0;
            }
            if (row.getActiveUntil() != null && row.getActiveUntil().after(now)) {
                return 0;
            }
            row.setActiveTurnId(null).setActiveUntil(null).setContextVersion(versionOf(row) + 1);
            return 1;
        }

        int markTurnFinished(String sessionId, String turnId) {
            AiragTextbookSession row = sessions.get(sessionId);
            if (row == null || deleted(row) || !turnId.equals(row.getActiveTurnId())) {
                return 0;
            }
            row.setActiveTurnId(null).setActiveUntil(null).setLastActiveTime(now)
                    .setContextVersion(versionOf(row) + 1);
            return 1;
        }

        int markDeleted(String sessionId) {
            AiragTextbookSession row = sessions.get(sessionId);
            if (row == null || deleted(row)) {
                return 0;
            }
            row.setDelFlag(1).setActiveTurnId(null).setActiveUntil(null)
                    .setContextVersion(versionOf(row) + 1);
            return 1;
        }

        List<AiragTextbookSession> selectPageByUser(String userId, String appId, int limit, int offset) {
            return ownedBy(userId, appId)
                    .sorted(Comparator.comparingLong(
                            (AiragTextbookSession row) -> row.getLastActiveTime() == null ? 0L : row.getLastActiveTime().getTime())
                            .reversed()
                            .thenComparing(AiragTextbookSession::getId))
                    .skip(offset)
                    .limit(limit)
                    .map(SessionStore::copy)
                    .toList();
        }

        long countByUser(String userId, String appId) {
            return ownedBy(userId, appId).count();
        }

        // ---- 消息 SQL ----

        AiragTextbookMessage selectTurnMessage(String sessionId, String turnId, String role) {
            return messages.stream()
                    .filter(row -> sessionId.equals(row.getSessionId()) && turnId.equals(row.getTurnId())
                            && role.equals(row.getRole()))
                    .min(Comparator.comparingInt(SessionStore::index))
                    .map(SessionStore::copy)
                    .orElse(null);
        }

        List<AiragTextbookMessage> selectRecentTurns(String sessionId, String role, int beforeTurnIndex, int limit) {
            return messages.stream()
                    .filter(row -> sessionId.equals(row.getSessionId()) && role.equals(row.getRole())
                            && index(row) < beforeTurnIndex)
                    .sorted(Comparator.comparingInt(SessionStore::index).reversed())
                    .limit(limit)
                    .map(SessionStore::copy)
                    .toList();
        }

        List<AiragTextbookMessage> selectMessagesOfTurns(String sessionId, List<Integer> turnIndexes) {
            return messages.stream()
                    .filter(row -> sessionId.equals(row.getSessionId()) && turnIndexes.contains(index(row)))
                    .sorted(Comparator.comparingInt(SessionStore::index)
                            .thenComparingInt(row -> row.getSeq() == null ? 0 : row.getSeq()))
                    .map(SessionStore::copy)
                    .toList();
        }

        long countTurns(String sessionId, String role) {
            return messages.stream()
                    .filter(row -> sessionId.equals(row.getSessionId()) && role.equals(row.getRole()))
                    .count();
        }

        int insertMessage(AiragTextbookMessage row) {
            if (row.getId() == null) {
                row.setId("msg-" + (messages.size() + 1));
            }
            messages.add(copy(row));
            return 1;
        }

        // ---- 桩接 ----

        void stub(AiragTextbookSessionMapper sessionMapper, AiragTextbookMessageMapper messageMapper) {
            when(sessionMapper.selectForUpdate(anyString()))
                    .thenAnswer(call -> selectForUpdate(call.getArgument(0)));
            when(sessionMapper.selectById(anyString()))
                    .thenAnswer(call -> selectById(call.getArgument(0)));
            when(sessionMapper.insert(any(AiragTextbookSession.class)))
                    .thenAnswer(call -> insertSession(call.getArgument(0)));
            when(sessionMapper.markTurnStarted(anyString(), anyInt(), any(), anyString(), anyInt(), anyString()))
                    .thenAnswer(call -> markTurnStarted(call.getArgument(0), call.getArgument(1), call.getArgument(2),
                            call.getArgument(3), call.getArgument(4), call.getArgument(5)));
            when(sessionMapper.clearExpiredActiveTurn(anyString(), anyString()))
                    .thenAnswer(call -> clearExpiredActiveTurn(call.getArgument(0), call.getArgument(1)));
            when(sessionMapper.markTurnFinished(anyString(), anyString()))
                    .thenAnswer(call -> markTurnFinished(call.getArgument(0), call.getArgument(1)));
            when(sessionMapper.markDeleted(anyString()))
                    .thenAnswer(call -> markDeleted(call.getArgument(0)));
            when(sessionMapper.selectPageByUser(anyString(), any(), anyInt(), anyInt()))
                    .thenAnswer(call -> selectPageByUser(call.getArgument(0), call.getArgument(1),
                            call.getArgument(2), call.getArgument(3)));
            when(sessionMapper.countByUser(anyString(), any()))
                    .thenAnswer(call -> countByUser(call.getArgument(0), call.getArgument(1)));

            when(messageMapper.selectTurnMessage(anyString(), anyString(), anyString()))
                    .thenAnswer(call -> selectTurnMessage(call.getArgument(0), call.getArgument(1), call.getArgument(2)));
            when(messageMapper.selectRecentTurns(anyString(), anyString(), anyInt(), anyInt()))
                    .thenAnswer(call -> selectRecentTurns(call.getArgument(0), call.getArgument(1),
                            call.getArgument(2), call.getArgument(3)));
            when(messageMapper.selectCompletedQuestions(anyString(), anyInt(), anyInt())).thenAnswer(call -> {
                String sessionId = call.getArgument(0);
                int before = call.getArgument(1);
                int limit = call.getArgument(2);
                return selectRecentTurns(sessionId, "user", before, Integer.MAX_VALUE).stream()
                        .filter(q -> {
                            AiragTextbookMessage a = selectTurnMessage(sessionId, q.getTurnId(), "assistant");
                            return "completed".equals(q.getStatus()) && a != null && "completed".equals(a.getStatus())
                                    && a.getContent() != null && !a.getContent().isEmpty();
                        }).limit(limit).toList();
            });
            when(messageMapper.selectMessagesOfTurns(anyString(), any()))
                    .thenAnswer(call -> selectMessagesOfTurns(call.getArgument(0), call.getArgument(1)));
            when(messageMapper.countTurns(anyString(), anyString()))
                    .thenAnswer(call -> countTurns(call.getArgument(0), call.getArgument(1)));
            when(messageMapper.insert(any(AiragTextbookMessage.class)))
                    .thenAnswer(call -> insertMessage(call.getArgument(0)));
        }

        // ---- 内部 ----

        private java.util.stream.Stream<AiragTextbookSession> ownedBy(String userId, String appId) {
            return sessions.values().stream()
                    // 与 Mapper 里的临时口径保持一致：userId 为空或空串时不按用户过滤
                    .filter(row -> !deleted(row)
                            && (userId == null || userId.isBlank() || userId.equals(row.getUserId())))
                    .filter(row -> appId == null || appId.equals(row.getAppId()));
        }

        private static boolean deleted(AiragTextbookSession row) {
            return row.getDelFlag() != null && row.getDelFlag() != 0;
        }

        private static int index(AiragTextbookMessage row) {
            return row.getTurnIndex() == null ? 0 : row.getTurnIndex();
        }

        private static int versionOf(AiragTextbookSession row) {
            return row.getContextVersion() == null ? 0 : row.getContextVersion();
        }

        /**
         * 返回字段副本，模拟「Mapper 返回的是一行快照」：服务层对返回值做的本地修改
         * 必须再通过显式 UPDATE 才会落库，否则测试应当失败。
         */
        private static <T> T copy(T row) {
            if (row == null) {
                return null;
            }
            @SuppressWarnings("unchecked")
            Class<T> type = (Class<T>) row.getClass();
            return JSON.parseObject(JSON.toJSONString(row), type);
        }
    }
}
