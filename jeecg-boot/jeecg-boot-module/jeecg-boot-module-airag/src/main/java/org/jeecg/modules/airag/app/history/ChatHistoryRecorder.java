package org.jeecg.modules.airag.app.history;

import com.alibaba.fastjson.JSON;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.SecurityUtils;
import org.jeecg.common.system.vo.LoginUser;
import org.jeecg.common.util.SpringContextUtils;
import org.jeecg.config.mybatis.MybatisPlusSaasConfig;
import org.jeecg.modules.airag.app.consts.AiAppConsts;
import org.jeecg.modules.airag.app.vo.ChatConversation;
import org.jeecg.modules.airag.app.vo.ChatSendParams;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 归档是旁路，不读取、修改或删除原生 Redis 会话。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatHistoryRecorder {
    public static final String FORMAL_ENTRY = ChatHistoryRecorder.class.getName() + ".formal";
    private static final String COLLECTOR = ChatHistoryRecorder.class.getName() + ".collector";
    private final ChatHistoryQueue queue;
    private final ChatHistoryProperties properties;
    private final Map<String, ChatHistoryCollector> active = new ConcurrentHashMap<>();

    public void begin(ChatSendParams params, ChatConversation conversation, String requestId,
                      String topicId, String responseMode) {
        try {
            HttpServletRequest request = SpringContextUtils.getHttpServletRequest();
            if (!properties.isEnabled() || !Boolean.TRUE.equals(request.getAttribute(FORMAL_ENTRY))
                    || !params.requestsHistoryArchive() || Boolean.FALSE.equals(params.getIzSaveSession())
                    || Boolean.FALSE.equals(conversation.getIzSaveSession())) return;
            var app = conversation.getApp();
            var payload = new ChatHistoryPayload();
            payload.setId(UUID.randomUUID().toString());
            // 租户隔离走全局 SaaS 开关；关闭时应用没有租户，归档统一写空串，避免与查询口径错位。
            payload.setTenantId(MybatisPlusSaasConfig.OPEN_SYSTEM_TENANT_CONTROL && app.getTenantId() != null
                    ? app.getTenantId() : "");
            payload.setRequestId(requestId);
            payload.setAppId(app.getId());
            payload.setAppName(app.getName());
            payload.setConversationId(conversation.getId());
            payload.setTopicId(topicId);
            payload.setResponseMode(responseMode);
            payload.setQuestion(params.getContent());
            payload.setCreateTime(new Date());
            payload.setAttachmentsJson(JSON.toJSONString(Map.of("images", resources(params.getImages()),
                    "files", resources(params.getFiles()))));
            try {
                if (SecurityUtils.getSubject().getPrincipal() instanceof LoginUser user) payload.setUserId(user.getId());
            } catch (RuntimeException ignored) { /* 分享访问没有登录主体。 */ }
            // 外部工作流/插件的全部检索路径无法在本模块观测，不能声称轨迹完整。
            boolean incomplete = (app.getFlowId() != null && !app.getFlowId().isBlank())
                    || (app.getPlugins() != null && !app.getPlugins().isBlank() && !"[]".equals(app.getPlugins()))
                    || (app.getMemoryId() != null && !app.getMemoryId().isBlank()
                        && (app.getIzOpenMemory() == null || AiAppConsts.IZ_OPEN_MEMORY.equals(app.getIzOpenMemory())));
            var collector = new ChatHistoryCollector(payload, properties.getLowScoreThreshold(), incomplete);
            active.put(requestId, collector);
            request.setAttribute(COLLECTOR, collector);
        } catch (RuntimeException error) {
            log.warn("聊天归档初始化失败 requestId={}, errorType={}", requestId, error.getClass().getSimpleName());
        }
    }

    public ChatHistoryCollector get(String requestId) { return active.get(requestId); }

    public static ChatHistoryCollector current() {
        try {
            return (ChatHistoryCollector) SpringContextUtils.getHttpServletRequest().getAttribute(COLLECTOR);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public void finish(String requestId, String status, String answer, Throwable error) {
        ChatHistoryCollector collector = active.remove(requestId);
        if (collector == null) return;
        try {
            var payload = collector.seal(status, answer, error);
            if (payload != null) queue.publish(payload);
        } catch (RuntimeException archiveError) {
            log.warn("聊天归档发布失败 requestId={}, errorType={}", requestId, archiveError.getClass().getSimpleName());
        }
    }

    public void append(String requestId, String text) {
        ChatHistoryCollector collector = active.get(requestId);
        if (collector != null) collector.append(text);
    }

    public static String failureStatus(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.util.concurrent.TimeoutException
                    || cause instanceof java.net.SocketTimeoutException
                    || cause.getClass().getSimpleName().contains("Timeout")) return "TIMED_OUT";
        }
        return "FAILED";
    }

    private static List<String> resources(List<String> resources) {
        if (resources == null) return List.of();
        List<String> result = new ArrayList<>();
        for (String value : resources) {
            if (value == null || value.startsWith("data:")) continue;
            try {
                URI uri = URI.create(value);
                if (uri.getUserInfo() != null) continue;
                String clean = new URI(uri.getScheme(), uri.getAuthority(), uri.getPath(), null, null).toString();
                result.add(clean);
            } catch (Exception ignored) { /* 无效资源标识不进入归档。 */ }
        }
        return result;
    }
}
