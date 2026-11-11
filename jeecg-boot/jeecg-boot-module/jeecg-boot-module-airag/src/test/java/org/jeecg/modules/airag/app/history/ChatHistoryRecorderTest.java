package org.jeecg.modules.airag.app.history;

import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.vo.ChatConversation;
import org.jeecg.modules.airag.app.vo.ChatSendParams;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChatHistoryRecorderTest {
    @ParameterizedTest
    @CsvSource({"memory-1,1,INCOMPLETE", "memory-1,,INCOMPLETE", "memory-1,0,COMPLETE", ",1,COMPLETE"})
    void shouldTreatBuiltInMemoryPluginAsUnobservedWithoutChangingNativeConversation(
            String memoryId, Integer memoryEnabled, String expectedCapture) {
        var request = new MockHttpServletRequest();
        request.setAttribute(ChatHistoryRecorder.FORMAL_ENTRY, true);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            var queue = mock(ChatHistoryQueue.class);
            var recorder = new ChatHistoryRecorder(queue, new ChatHistoryProperties());
            var conversation = new ChatConversation(); conversation.setId("conversation-1");
            var app = new AiragApp().setId("app-1").setPlugins("[]")
                    .setMemoryId(memoryId).setIzOpenMemory(memoryEnabled);
            conversation.setApp(app);
            var params = new ChatSendParams("问题", conversation.getId(), "topic-1", app.getId());
            params.setSaveHistory(1);
            recorder.begin(params, conversation, "request-1", "topic-1", "BLOCKING");
            recorder.finish("request-1", "SUCCESS", "回答", null);
            var archived = ArgumentCaptor.forClass(ChatHistoryPayload.class);
            verify(queue).publish(archived.capture());
            assertEquals(expectedCapture, archived.getValue().getRetrievalCaptureStatus());
            assertNull(archived.getValue().getIsGapCandidate());
            assertTrue(archived.getValue().getRetrievals().isEmpty());
            assertSame(app, conversation.getApp());
            assertNull(conversation.getIzSaveSession());
        } finally { RequestContextHolder.resetRequestAttributes(); }
    }
}
