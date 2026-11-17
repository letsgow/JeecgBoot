package org.jeecg.modules.airag.app.controller;

import com.alibaba.fastjson.JSONObject;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.api.vo.Result;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.config.shiro.IgnoreAuth;
import org.jeecg.modules.airag.app.history.ChatHistoryRecorder;
import org.jeecg.modules.airag.app.service.IAiragChatService;
import org.jeecg.modules.airag.app.service.impl.AiragChatRateLimitService;
import org.jeecg.modules.airag.app.vo.ChatCompletionResult;
import org.jeecg.modules.airag.app.vo.ChatSendParams;
import org.jeecg.modules.airag.common.vo.event.EventData;
import org.jeecg.modules.airag.common.vo.event.EventFlowData;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;

/** mianyang 专用聊天入口，独立承载接入方逻辑，模型和会话处理复用通用聊天服务。 */
@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/airag/chat/mianyang")
public class MianyangChatController {

    private final IAiragChatService chatService;
    private final AiragChatRateLimitService rateLimitService;

    /** 流式正文；免平台登录，匿名应用访问仍由聊天服务校验分享令牌和发布状态。 */
    @IgnoreAuth
    @PostMapping("/send")
    public SseEmitter send(@RequestBody ChatSendParams params, HttpServletRequest request) {
        try {
            rateLimitService.checkSendLimit(request);
        } catch (Exception e) {
            log.warn("mianyang聊天发送接口限流: {}", e.getMessage());
            return buildErrorEmitter(e.getMessage());
        }
        try {
            prepareHistoryArchive(params, request);
            return chatService.send(params);
        } catch (JeecgBootException e) {
            log.warn("mianyang聊天发送接口访问校验失败: {}", e.getMessage());
            return buildErrorEmitter(e.getMessage());
        }
    }

    /** 非流式完整回答，可用于推荐问题应用。 */
    @IgnoreAuth
    @PostMapping(value = "/completions", produces = "application/json")
    public Result<ChatCompletionResult> completions(@RequestBody ChatSendParams params, HttpServletRequest request) {
        try {
            rateLimitService.checkSendLimit(request);
        } catch (Exception e) {
            return Result.error(e.getMessage());
        }
        try {
            prepareHistoryArchive(params, request);
            return Result.OK(chatService.completions(params));
        } catch (JeecgBootException e) {
            return Result.error(e.getMessage());
        }
    }

    /** mianyang 默认归档；显式传非 1 的 saveHistory 可关闭，izSaveSession=false 仍不归档。 */
    private void prepareHistoryArchive(ChatSendParams params, HttpServletRequest request) {
        if (params.getSaveHistory() == null) {
            params.setSaveHistory(1);
        }
        request.setAttribute(ChatHistoryRecorder.FORMAL_ENTRY, Boolean.TRUE);
    }

    private SseEmitter buildErrorEmitter(String message) {
        SseEmitter emitter = new SseEmitter(0L);
        EventData event = new EventData(UUID.randomUUID().toString(), null, EventData.EVENT_FLOW_ERROR);
        event.setData(EventFlowData.builder().success(false).message(message).build());
        try {
            emitter.send(SseEmitter.event().data(JSONObject.toJSONString(event)));
        } catch (Exception e) {
            log.error("发送mianyang聊天错误SSE事件失败", e);
        }
        emitter.complete();
        return emitter;
    }
}
