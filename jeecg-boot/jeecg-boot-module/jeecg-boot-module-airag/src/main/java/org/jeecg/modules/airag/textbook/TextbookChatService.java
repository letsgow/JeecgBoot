package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.TypeReference;
import com.alibaba.fastjson.serializer.SerializerFeature;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.service.tool.ToolExecution;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.common.handler.IAIChatHandler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 教材问答编排：大模型语义分类作为提示 → 模型自主调用检索工具 → 流式返回回答。
 *
 * <p>与早期版本不同，这里不再按分类把问题硬路由到某条检索路径，
 * 而是把检索能力包装成工具交给模型，由模型决定检索什么、检索几次。
 * 分类结果只作为提示写进消息里，模型可以忽略它。</p>
 *
 * <p>独立于现有 AI 应用对话流程，不读写会话表，不复用 AiragChatService。</p>
 */
@Slf4j
@Service
public class TextbookChatService {
    /** SSE 超时：与现有对话接口保持同一量级。 */
    private static final long SSE_TIMEOUT_MS = 5 * 30 * 1000L;
    /** 工具结果下发给调试面板时的截断长度，够看清失败原因即可。 */
    private static final int TOOL_PREVIEW_CHARS = 500;

    /**
     * 检索与模型调用都是阻塞操作，放到独立线程池执行，避免占用请求线程。
     *
     * <p>与现有对话接口保持一致使用固定线程池；裸线程会绕过 Spring 的请求上下文传播，
     * 导致 SseEmitter 异步派发时 Shiro SecurityManager 已清理而报错。</p>
     */
    private static final ExecutorService SSE_THREAD_POOL = Executors.newFixedThreadPool(10);

    @Autowired
    private IAIChatHandler aiChatHandler;

    @Autowired
    private TextbookAgentResolver agentResolver;

    @Autowired
    private TextbookSemanticIntentClassifier intentClassifier;

    @Autowired
    private Environment environment;

    /**
     * 执行教材问答并以 SSE 流式返回。
     *
     * @param params 问题、知识库、可选阅读位置
     */
    public SseEmitter ask(TextbookAskParams params) {
        // 参数或应用配置有误时直接返回错误流，不抛异常触发全局异常处理器二次序列化失败。
        try {
            validateParams(params);
        } catch (JeecgBootException e) {
            return buildErrorEmitter(e.getMessage());
        }
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        SSE_THREAD_POOL.execute(() -> runAsk(params, emitter));
        return emitter;
    }

    private void runAsk(TextbookAskParams params, SseEmitter emitter) {
        TextbookAgentResolver.ResolvedAgent agent;
        try {
            // 远端模型与提示词全部来自应用配置，与 AI 应用模块取用方式一致。
            agent = agentResolver.resolve(params.getAppId());
        } catch (Exception e) {
            log.error("教材应用配置解析失败", e);
            send(emitter, "error", e.getMessage() == null ? "教材应用配置有误" : e.getMessage());
            emitter.complete();
            return;
        }
        // 不能用 try-with-resources：start() 是异步的，方法返回时工具还没执行，
        // 提前关闭连接会让模型回调线程里的工具全部失败。改由流结束回调负责关闭。
        TextbookImportService service;
        try {
            service = new TextbookImportService(
                    TextbookConfigLoader.fromEnvironment(environment), params.getKnowledgeId());
        } catch (Exception e) {
            log.error("教材服务初始化失败", e);
            send(emitter, "error", e.getMessage() == null ? "教材服务初始化失败" : e.getMessage());
            emitter.complete();
            return;
        }
        try {
            // 1. 仅以本轮问题做语义分类；上下文依赖标记随 intent 传递，暂不用于控制任何行为。
            Map<String, Object> intent = intentClassifier.classify(agent.modelId(), params.getQuestion());
            // 失败时显式返回 null，区分未知与“不依赖上下文”。
            send(emitter, "intent", JSON.toJSONString(intent, SerializerFeature.WriteMapNullValue));

            // 2. 把检索能力作为工具交给模型，由模型自行决定检索什么、检索几次。
            Map<ToolSpecification, ToolExecutor> tools = TextbookToolBuilder.buildTools(service);
            List<ChatMessage> messages = TextbookChatClient.buildToolMessages(
                    params.getQuestion(), intent, agent.prompt(), params.getHistory());
            AIChatParams chatParams = new AIChatParams();
            chatParams.setTimeout(5 * 30 * 1000);
            chatParams.setTools(tools);
            applySamplingParams(chatParams, agent);

            // 传 modelId 才会用数据库里的真实模型名与凭证，避免回退到 yml 的默认模型。
            aiChatHandler.chat(agent.modelId(), messages, chatParams)
                    .onPartialResponse(token -> send(emitter, "message", token))
                    .onToolExecuted(execution -> reportToolExecution(emitter, execution))
                    .onCompleteResponse(response -> {
                        send(emitter, "done", Map.of("status", "ok"));
                        emitter.complete();
                        // 工具已全部执行完，此时才安全释放连接
                        closeQuietly(service);
                    })
                    .onError(error -> {
                        log.error("教材问答模型调用失败", error);
                        send(emitter, "error", "模型调用失败，请查看后台日志");
                        emitter.complete();
                        closeQuietly(service);
                    })
                    .start();
        } catch (Exception e) {
            log.error("教材问答失败", e);
            send(emitter, "error", e.getMessage() == null ? "教材问答失败" : e.getMessage());
            emitter.complete();
            closeQuietly(service);
        }
    }

    /** 释放教材服务；关闭失败只记录，不影响已经返回给用户的结果。 */
    private void closeQuietly(TextbookImportService service) {
        try {
            service.close();
        } catch (Exception e) {
            log.debug("教材服务关闭失败：{}", e.getMessage());
        }
    }

    /**
     * 把每次工具调用作为 SSE 事件下发，供调试面板观察模型的检索过程。
     *
     * <p>检索类工具成功时只回传分片标识（chunkId/titlePath/score 等），
     * 正文由按 id 查询详情的接口按需拉取，避免 SSE 事件过大；
     * 失败或空结果时回传提示文本，便于直接看到原因。</p>
     */
    private void reportToolExecution(SseEmitter emitter, ToolExecution execution) {
        try {
            JSONObject event = new JSONObject();
            event.put("toolName", execution.request().name());
            event.put("arguments", execution.request().arguments());
            String result = execution.result();
            event.put("resultLength", result == null ? 0 : result.length());
            List<Map<String, Object>> hits = extractHits(result);
            if (hits != null) {
                event.put("hitCount", hits.size());
                event.put("hits", hits);
            } else {
                // 检索失败或空结果时没有分片可给，直接回传提示文本
                event.put("resultPreview", preview(result));
            }
            send(emitter, "tool", event);
        } catch (Exception e) {
            log.debug("上报工具调用失败：{}", e.getMessage());
        }
    }

    /**
     * 从工具返回的 JSON 里提取分片标识。
     *
     * <p>只有检索类工具会返回分片数组；目录、图谱等返回结构不同，
     * 或返回的是纯文本提示（失败/空结果）时返回 null，由调用方回退到文本预览。</p>
     */
    private List<Map<String, Object>> extractHits(String result) {
        if (result == null || result.isBlank() || !result.startsWith("[")) return null;
        try {
            List<Map<String, Object>> parsed = JSON.parseObject(result,
                    new TypeReference<List<Map<String, Object>>>() { });
            if (parsed == null || parsed.isEmpty()) return null;
            // 只有带 chunkId 的才是分片；目录节点没有 chunkId，不属于分片
            boolean looksLikeHits = parsed.stream().allMatch(item -> item.containsKey("chunkId"));
            if (!looksLikeHits) return null;
            return parsed.stream().map(TextbookToolBuilder::identifyHit).toList();
        } catch (Exception e) {
            log.debug("解析工具返回的分片失败：{}", e.getMessage());
            return null;
        }
    }

    /** 工具结果摘要，超长时截断，避免 SSE 事件过大。 */
    private String preview(String result) {
        if (result == null) return "";
        return result.length() <= TOOL_PREVIEW_CHARS
                ? result : result.substring(0, TOOL_PREVIEW_CHARS) + "…";
    }

    private void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(
                    data instanceof String text ? text : JSONObject.toJSONString(data)));
        } catch (Exception e) {
            // 客户端断开时静默结束，不把异常抛回模型回调。
            log.debug("教材问答 SSE 发送失败，客户端可能已断开：{}", e.getMessage());
        }
    }

    /** 应用只在页面上配了部分采样参数时，未配置的项保持平台默认。 */
    private void applySamplingParams(AIChatParams chatParams, TextbookAgentResolver.ResolvedAgent agent) {
        if (agent.temperature() != null) chatParams.setTemperature(agent.temperature());
        if (agent.topP() != null) chatParams.setTopP(agent.topP());
        if (agent.maxTokens() != null) chatParams.setMaxTokens(agent.maxTokens());
    }

    /**
     * 参数或配置错误时返回一个只含 error 事件的流。
     *
     * <p>不能直接抛异常：全局异常处理器会试图以 {@code text/event-stream} 序列化 Result 而再次失败。</p>
     */
    private SseEmitter buildErrorEmitter(String errorMessage) {
        SseEmitter emitter = new SseEmitter(0L);
        try {
            emitter.send(SseEmitter.event().name("error").data(errorMessage));
            emitter.complete();
        } catch (Exception e) {
            log.debug("教材问答错误流发送失败：{}", e.getMessage());
        }
        return emitter;
    }

    private void validateParams(TextbookAskParams params) {
        if (params == null) throw new JeecgBootException("参数不能为空");
        if (params.getQuestion() == null || params.getQuestion().isBlank()) {
            throw new JeecgBootException("问题不能为空");
        }
        if (params.getKnowledgeId() == null || !params.getKnowledgeId().matches("[0-9]{1,32}")) {
            throw new JeecgBootException("知识库 ID 必须是原始十进制字符串");
        }
        if (params.getAppId() == null || !params.getAppId().matches("[0-9]{1,32}")) {
            throw new JeecgBootException("应用 ID 必须是原始十进制字符串");
        }
    }
}
