package org.jeecg.test;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.jeecg.common.api.dto.LogDTO;
import org.jeecg.common.exception.JeecgBootExceptionHandler;
import org.jeecg.modules.base.service.BaseCommonService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class JeecgBootExceptionHandlerTest {
    private final FailureController controller = new FailureController();
    private final BaseCommonService logs = mock(BaseCommonService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ThreadContext.bind(mock(Subject.class));
        var handler = new JeecgBootExceptionHandler();
        ReflectionTestUtils.setField(handler, "baseCommonService", logs);
        // MockHttpServletResponse 允许派发时清空已提交的响应头，Tomcat 会按 Servlet 契约忽略此操作。
        Filter committedHeaders = (request, response, chain) -> chain.doFilter(request,
                new HttpServletResponseWrapper((HttpServletResponse) response) {
                    @Override
                    public void setHeader(String name, String value) {
                        if (!isCommitted()) super.setHeader(name, value);
                    }
                });
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(handler)
                .addFilters(committedHeaders).build();
    }

    @AfterEach
    void cleanUp() {
        ThreadContext.unbindSubject();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"Android", "Java/17"})
    void committedEventStreamKeepsOnlyItsOriginalFrameOnAsyncError(String userAgent) throws Exception {
        var requestBuilder = post("/stream");
        if (userAgent != null) requestBuilder.header("User-Agent", userAgent);
        var initial = mvc.perform(requestBuilder).andExpect(request().asyncStarted()).andReturn();
        controller.stream.send("hello");
        assertTrue(initial.getResponse().isCommitted());
        assertEquals(MediaType.TEXT_EVENT_STREAM_VALUE, initial.getResponse().getContentType());
        var failure = new IllegalStateException("stream failed");
        controller.stream.completeWithError(failure);
        var result = mvc.perform(asyncDispatch(initial))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(content().string("data:hello\n\n")).andReturn();
        assertSame(failure, result.getResolvedException());
        verify(logs).addLog(argThat((LogDTO log) -> log.getLogContent().contains("stream failed")));
    }

    @Test
    void ordinaryFailureStillReturnsJson() throws Exception {
        mvc.perform(post("/json").accept(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("操作失败，json failed"));
        verify(logs).addLog(any(LogDTO.class));
    }

    @RestController
    static class FailureController {
        final SseEmitter stream = new SseEmitter();

        @PostMapping("/stream")
        SseEmitter stream() {
            return stream;
        }

        @PostMapping("/json")
        String json() {
            throw new IllegalStateException("json failed");
        }
    }
}
