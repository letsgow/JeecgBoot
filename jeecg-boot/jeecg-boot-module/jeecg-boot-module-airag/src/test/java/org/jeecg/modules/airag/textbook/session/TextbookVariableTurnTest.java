package org.jeecg.modules.airag.textbook.session;

import org.jeecg.modules.airag.textbook.TextbookAskParams;
import org.jeecg.modules.airag.textbook.session.entity.AiragTextbookMessage;
import org.jeecg.modules.airag.textbook.session.entity.AiragTextbookSession;
import org.jeecg.modules.airag.textbook.session.mapper.AiragTextbookMessageMapper;
import org.jeecg.modules.airag.textbook.session.mapper.AiragTextbookSessionMapper;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TextbookVariableTurnTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void emptyQuestionRoundTripsWithoutSavingVariables(boolean portal) {
        var sessions = mock(AiragTextbookSessionMapper.class);
        var messages = mock(AiragTextbookMessageMapper.class);
        var service = new TextbookSessionService(sessions, messages, mock(PlatformTransactionManager.class), Optional.empty(), null);
        var session = new AiragTextbookSession().setId("s").setAppId("101").setKnowledgeId("202").setUserId("u").setDelFlag(0);
        when(sessions.selectForUpdate("s")).thenReturn(session);
        when(sessions.markTurnStarted(eq("s"), eq(1), eq("仅使用提示词变量"), eq("r"), anyInt(), anyString())).thenReturn(1);
        var params = new TextbookAskParams();
        params.setSessionId("s");
        params.setRequestId("r");
        params.setUserId("u");
        params.setAppId("101");
        params.setKnowledgeId("202");
        assertThrows(TextbookSessionException.class, () -> service.beginDebug(params));
        params.setInput(new TextbookAskParams.TextbookChatInput(Map.of("kp_list", "A320")));
        var turn = portal ? service.beginAuthenticated(params) : service.beginDebug(params);
        assertEquals("仅使用提示词变量", turn.session().title());
        var saved = ArgumentCaptor.forClass(AiragTextbookMessage.class);
        verify(messages).insert(saved.capture());
        var question = saved.getValue();
        assertEquals("", question.getContent());
        assertNull(question.getMetadataJson());
        session.setActiveTurnId(null);
        var answer = new AiragTextbookMessage().setTurnIndex(1).setRole("assistant").setContent("题目").setStatus("completed");
        when(messages.selectRecentTurns(eq("s"), eq("user"), anyInt(), anyInt())).thenReturn(List.of(question));
        when(messages.selectMessagesOfTurns("s", List.of(1))).thenReturn(List.of(question, answer));
        var history = service.history("s", "u", null, 20).turns().get(0);
        assertEquals("", history.question());
        assertEquals("题目", history.answer());
        when(messages.selectTurnMessage("s", "r", "user")).thenReturn(question);
        when(messages.selectTurnMessage("s", "r", "assistant")).thenReturn(answer);
        assertEquals(history, (portal ? service.beginAuthenticated(params) : service.beginDebug(params)).replay());
        session.setActiveTurnId("next");
        when(sessions.selectById("s")).thenReturn(session);
        when(messages.selectCompletedQuestions(eq("s"), eq(2), anyInt())).thenReturn(List.of(question));
        var next = new TextbookSessionService.StartedTurn(turn.session(), "next", 2, Long.MAX_VALUE, null);
        assertEquals(List.of(new TextbookAskParams.HistoryMessage("user", "仅使用提示词变量"),
                new TextbookAskParams.HistoryMessage("assistant", "题目")), service.context(next));
    }
}
