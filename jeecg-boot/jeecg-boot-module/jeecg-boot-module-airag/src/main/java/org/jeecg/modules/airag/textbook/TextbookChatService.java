package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.serializer.SerializerFeature;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.output.FinishReason;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.tool.ToolExecution;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.airag.common.handler.AIChatParams;
import org.jeecg.modules.airag.common.handler.IAIChatHandler;
import org.jeecg.modules.airag.textbook.session.TextbookSessionException;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService;
import org.jeecg.modules.airag.textbook.session.TextbookSessionService.StartedTurn;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 教材问答编排：大模型语义分类作为提示 → 模型自主调用检索工具 → 流式返回回答。
 *
 * <p>与早期版本不同，这里不再按分类把问题硬路由到某条检索路径，
 * 而是把检索能力包装成工具交给模型，由模型决定检索什么、检索几次。
 * 分类结果只作为提示写进消息里，模型可以忽略它。</p>
 *
 * <p>独立于现有 AI 应用对话流程，使用教材专用会话存储，不复用 AiragChatService。</p>
 */
@Slf4j
@Service
public class TextbookChatService {
    /** SSE 超时：与现有对话接口保持同一量级。 */
    private static final long SSE_TIMEOUT_MS = TextbookSessionService.TURN_TIMEOUT_MS;
    /** 工具结果下发给调试面板时的截断长度，够看清失败原因即可。 */
    private static final int TOOL_PREVIEW_CHARS = 500;

    /** 回答进入重复退化时给用户的提示：内容已截断，重问一次通常就能拿到正常结果。 */
    static final String DEGENERATED_MESSAGE = "模型回答出现重复，已自动截断，请重新提问";

    /**
     * 应用未配置 maxTokens 时的默认上限。
     *
     * <p>教材回答几百字就够用；不设上限时，一旦模型掉进词链循环会一直吐到连接断开，
     * 这里给一个足够宽松但有限的止损线。</p>
     */
    static final int DEFAULT_MAX_TOKENS = 1200;

    /**
     * 检索与模型调用都是阻塞操作，放到独立线程池执行，避免占用请求线程。
     *
     * <p>与现有对话接口保持一致使用固定线程池；裸线程会绕过 Spring 的请求上下文传播，
     * 导致 SseEmitter 异步派发时 Shiro SecurityManager 已清理而报错。</p>
     */
    private static final ExecutorService SSE_THREAD_POOL = Executors.newFixedThreadPool(10);
    private Executor executor = SSE_THREAD_POOL;

    @Autowired
    private IAIChatHandler aiChatHandler;

    @Autowired
    private TextbookAgentResolver agentResolver;

    @Autowired
    private TextbookSemanticIntentClassifier intentClassifier;

    @Autowired
    private Environment environment;

    @Autowired
    private TextbookSessionService sessionService;

    /**
     * 执行教材问答并以 SSE 流式返回。
     *
     * @param params 问题、知识库、可选阅读位置
     */
    public SseEmitter ask(TextbookAskParams params) {
        return ask(params, null);
    }

    SseEmitter askAuthenticated(TextbookAskParams params, TextbookAgentResolver.ResolvedAgent agent) {
        return ask(params, java.util.Objects.requireNonNull(agent));
    }

    private SseEmitter ask(TextbookAskParams params, TextbookAgentResolver.ResolvedAgent authorizedAgent) {
        boolean portal = authorizedAgent != null;
        // 参数或应用配置有误时直接返回错误流，不抛异常触发全局异常处理器二次序列化失败。
        StartedTurn turn;
        try {
            validateParams(params);
            turn = portal ? sessionService.beginAuthenticated(params) : sessionService.beginDebug(params);
        } catch (TextbookSessionException e) {
            return buildErrorEmitter(Map.of("code", e.getCode(), "message", e.getMessage()));
        } catch (JeecgBootException e) {
            return buildErrorEmitter(Map.of("code", 40001, "message", e.getMessage()));
        } catch (Exception e) {
            log.error("开启教材问答失败", e);
            return buildErrorEmitter("无法保存本轮问题，请稍后重试");
        }
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        TurnStream stream = new TurnStream(turn, emitter, !portal);
        if (turn.replay() != null) {
            stream.replay();
            return emitter;
        }
        emitter.onTimeout(() -> stream.finish(null, "本轮回答超时，请重新提问"));
        emitter.onError(error -> stream.finish(null, "连接已中断，本轮回答未完成"));
        emitter.onCompletion(() -> stream.finish(null, "连接已关闭，本轮回答未完成"));
        stream.emitSession();
        try {
            executor.execute(() -> runAsk(params, stream, authorizedAgent));
        } catch (RuntimeException e) {
            stream.finish(null, "服务繁忙，本轮未能开始生成");
        }
        return emitter;
    }

    private void runAsk(TextbookAskParams params, TurnStream stream, TextbookAgentResolver.ResolvedAgent authorizedAgent) {
        try {
            if (!stream.active()) return;
            // 远端模型与提示词全部来自应用配置，与 AI 应用模块取用方式一致。
            var agent = authorizedAgent != null ? authorizedAgent : agentResolver.resolve(params.getAppId());
            stream.bind(agent.textbookId());
            if (!stream.active()) return;
            // 回调是异步的，连接由终态统一关闭，不能在 start() 返回时关闭。
            TextbookImportService service = openImportService(params.getKnowledgeId());
            if (!stream.attach(service)) return;
            // 1. 仅以本轮问题做语义分类；上下文依赖标记随 intent 传递，暂不用于控制任何行为。
            Map<String, Object> intent = null;
            if (params.getQuestion().isEmpty()) {
                // 未调用分类模型，分类用量确认为零，而非统计缺失。
                stream.intentUsage(new TokenUsage(0, 0));
            } else {
                intent = intentClassifier.classify(agent.modelId(), params.getQuestion(), stream::intentUsage);
                if (!stream.active()) return;
                stream.intent(intent);
            }

            // 2. 把检索能力作为工具交给模型，由模型自行决定检索什么、检索几次。
            TextbookLlmTrace trace = TextbookLlmTrace.create(environment);
            // 原始命中通过上报通道交给调试面板：模型侧返回已精简，不能再靠反解文本拿 ID。
            AtomicReference<List<Map<String, Object>>> reportedHits = new AtomicReference<>();
            Map<ToolSpecification, ToolExecutor> tools = new LinkedHashMap<>();
            TextbookToolBuilder.buildTools(service, (toolName, hits) -> reportedHits.set(hits))
                    .forEach((spec, tool) -> tools.put(spec, (request, memoryId) -> {
                        if (!stream.active()) throw new IllegalStateException("本轮会话已结束");
                        String result = tool.execute(request, memoryId);
                        if (trace != null) trace.toolCall(request.name(), request.arguments(), result);
                        return result;
                    }));
            String appPrompt = TextbookPromptBuilder.renderAppPrompt(agent.prompt(), params.getInput());
            List<ChatMessage> messages = TextbookChatClient.buildToolMessages(
                    params.getQuestion(), intent, appPrompt, sessionService.context(stream.turn));
            if (trace != null) {
                trace.begin(stream.turn.session().sessionId(), stream.turn.turnId(), stream.turn.turnIndex(),
                        agent.modelId(), params.getQuestion(), JSON.toJSONString(intent));
                trace.request(messages, tools);
            }
            stream.attachTrace(trace);
            AIChatParams chatParams = new AIChatParams();
            chatParams.setTimeout((int) Math.max(1, stream.turn.deadlineMillis() - System.currentTimeMillis()));
            chatParams.setTools(tools);
            applySamplingParams(chatParams, agent);

            // 传 modelId 才会用数据库里的真实模型名与凭证，避免回退到 yml 的默认模型。
            if (!stream.active()) return;
            aiChatHandler.chat(agent.modelId(), messages, chatParams)
                    .onPartialResponse(stream::partial)
                    .onIntermediateResponse(response -> stream.intermediateUsage(response.tokenUsage()))
                    .onToolExecuted(execution -> stream.tool(execution, reportedHits.getAndSet(null)))
                    .onCompleteResponse(response -> {
                        String answer = response.aiMessage() == null ? null : response.aiMessage().text();
                        FinishReason reason = response.finishReason();
                        String error = reason == null || reason == FinishReason.STOP ? null
                                : reason == FinishReason.LENGTH ? "回答达到模型长度上限，未完整生成" : "模型未正常完成回答";
                        if (error == null && (answer == null || answer.isBlank())) error = "模型未返回有效回答";
                        stream.finish(answer, error, response.tokenUsage());
                    })
                    .onError(error -> {
                        log.error("教材问答模型调用失败", error);
                        stream.finish(null, "模型调用失败，请查看后台日志");
                    })
                    .start();
        } catch (Exception e) {
            log.error("教材问答失败", e);
            stream.finish(null, "教材问答失败，请查看后台日志");
        }
    }

    TextbookImportService openImportService(String knowledgeId) throws Exception {
        return new TextbookImportService(TextbookConfigLoader.fromEnvironment(environment), knowledgeId);
    }

    /** 一个流只有一个终态；断线、超时和模型回调竞争时不能重复保存或关闭资源。 */
    final class TurnStream {
        private final StartedTurn turn;
        private final SseEmitter emitter;
        private final boolean includeDebugEvents;
        private final StringBuilder partial = new StringBuilder();
        private final Map<String, Object> metadata = new LinkedHashMap<>();
        private final List<Map<String, Object>> tools = new ArrayList<>();
        private final Map<String, Map<String, Object>> citationHits = new LinkedHashMap<>();
        private boolean ended;
        private TokenUsage classification;
        private TokenUsage intermediate;
        private boolean missingIntermediate;
        private TextbookImportService resource;
        /** 模型输入追踪；为 null 表示本次关闭了追踪。 */
        private TextbookLlmTrace trace;

        TurnStream(StartedTurn turn, SseEmitter emitter) {
            this(turn, emitter, true);
        }

        TurnStream(StartedTurn turn, SseEmitter emitter, boolean includeDebugEvents) {
            this.turn = turn;
            this.emitter = emitter;
            this.includeDebugEvents = includeDebugEvents;
            metadata.put("tools", tools);
            metadata.put("platformType", null);
            metadata.put("textbookId", null);
        }

        synchronized void bind(String textbookId) {
            if (!ended) metadata.put("textbookId", textbookId);
        }

        synchronized void intentUsage(TokenUsage usage) {
            if (!ended) classification = usage;
        }

        synchronized void intermediateUsage(TokenUsage usage) {
            if (ended) return;
            missingIntermediate |= !completeUsage(usage);
            intermediate = TokenUsage.sum(intermediate, usage);
        }

        private boolean completeUsage(TokenUsage usage) {
            return usage != null && usage.inputTokenCount() != null && usage.outputTokenCount() != null
                    && usage.totalTokenCount() != null;
        }

        // 仅控制 SSE 输出，实时生成和重放仍需完整轨迹以保存元数据、汇总引用。
        private void sendDebug(String event, Object data) {
            if (includeDebugEvents) send(emitter, event, data);
        }

        synchronized boolean active() {
            if (!ended && System.currentTimeMillis() >= turn.deadlineMillis()) {
                finish(null, "本轮回答超时，请重新提问");
            }
            return !ended;
        }

        synchronized boolean attach(TextbookImportService service) {
            if (!active()) {
                closeQuietly(service);
                return false;
            }
            resource = service;
            return true;
        }

        /** 挂上模型输入追踪，由终态统一落盘。 */
        synchronized void attachTrace(TextbookLlmTrace value) {
            trace = value;
        }

        void emitSession() {
            send(emitter, "session", ids());
        }

        private Map<String, Object> ids() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("sessionId", turn.session().sessionId());
            result.put("turnId", turn.turnId());
            result.put("turnIndex", turn.turnIndex());
            return result;
        }

        synchronized void intent(Map<String, Object> intent) {
            if (!active()) return;
            metadata.put("intent", intent);
            sendDebug("intent", JSON.toJSONString(intent, SerializerFeature.WriteMapNullValue));
        }

        synchronized void partial(String token) {
            if (!active() || token == null) return;
            partial.append(token);
            int degenerateOffset = TextbookRepetitionGuard.degenerateOffset(partial);
            if (degenerateOffset >= 0) {
                // 模型已经进入词链循环，再往下只会继续堆废话：截到最后一句并结束本轮
                String kept = partial.substring(0, degenerateOffset).stripTrailing();
                metadata.put("degenerated", "重复退化，已在 " + degenerateOffset + " 字符处截断");
                log.warn("教材回答出现重复退化，已截断：sessionId={}, turnId={}, 截断位置={}",
                        turn.session().sessionId(), turn.turnId(), degenerateOffset);
                finish(kept, DEGENERATED_MESSAGE);
                return;
            }
            send(emitter, "message", token);
        }

        synchronized void tool(ToolExecution execution, List<Map<String, Object>> hits) {
            if (!active()) return;
            collectCitations(hits);
            Map<String, Object> event = toolEvent(execution, hits);
            if (event == null) return;
            tools.add(event);
            sendDebug("tool", event);
        }

        private void collectCitations(Object hits) {
            for (Map<?, ?> hit : toolItems(hits)) {
                if (!(hit.get("importId") instanceof String importId) || importId.isBlank()
                        || !(hit.get("chunkId") instanceof String chunkId) || chunkId.isBlank()) continue;
                Map<String, Object> copy = new LinkedHashMap<>();
                hit.forEach((key, value) -> copy.put(String.valueOf(key), value));
                citationHits.merge(importId + ":" + chunkId, copy,
                        (previous, current) -> citationScore(current) > citationScore(previous) ? current : previous);
            }
        }

        private List<Map<String, Object>> citations() {
            return citationHits.values().stream()
                    .sorted(Comparator.comparingDouble(TextbookChatService::citationScore).reversed())
                    .limit(8).map(TextbookToolBuilder::identifyHit).toList();
        }

        void finish(String answer, String error) {
            finish(answer, error, null);
        }

        synchronized void finish(String answer, String error, TokenUsage answerUsage) {
            if (ended) return;
            ended = true;
            // LangChain4j 的最终响应已累计工具轮次，仅中断时使用已返回的中间用量。
            TokenUsage usage = TokenUsage.sum(classification, answerUsage == null ? intermediate : answerUsage);
            metadata.put("inputTokens", usage == null ? null : usage.inputTokenCount());
            metadata.put("outputTokens", usage == null ? null : usage.outputTokenCount());
            metadata.put("totalTokens", usage == null ? null : usage.totalTokenCount());
            metadata.put("usageComplete", !missingIntermediate && completeUsage(classification) && completeUsage(answerUsage));
            String body = answer == null ? partial.toString() : answer;
            if (error == null && System.currentTimeMillis() >= turn.deadlineMillis()) error = "本轮回答超时，请重新提问";
            Path traceFile = null;
            if (trace != null) {
                trace.response(body);
                traceFile = trace.persist(error == null ? "ok" : error);
            }
            boolean saved = false;
            try {
                try {
                    saved = sessionService.finish(turn, body, metadata, error);
                } catch (TransientDataAccessException e) {
                    // 只重试可恢复的数据库异常；固定 turnId 使提交结果未知时也不会重复插入。
                    saved = sessionService.finish(turn, body, metadata, error);
                }
            } catch (Exception e) {
                log.error("保存教材回答失败，sessionId={}, turnId={}", turn.session().sessionId(), turn.turnId(), e);
            } finally {
                Map<String, Object> event = ids();
                event.put("persist", saved ? "saved" : "failed");
                event.put("answer", body);
                event.put("citations", citations());
                if (traceFile != null) event.put("traceFile", String.valueOf(traceFile));
                if (error == null) {
                    event.put("status", "ok");
                    send(emitter, "done", event);
                } else {
                    event.put("code", 50001);
                    event.put("message", error);
                    send(emitter, "error", event);
                }
                try {
                    emitter.complete();
                } finally {
                    if (resource != null) closeQuietly(resource);
                }
            }
        }

        synchronized void replay() {
            ended = true;
            var replay = turn.replay();
            emitSession();
            if (replay.intent() != null) sendDebug("intent", replay.intent());
            if (replay.tools() != null) replay.tools().forEach(event -> {
                collectCitations(event.get("hits"));
                sendDebug("tool", event);
            });
            if (replay.answer() != null) send(emitter, "message", replay.answer());
            Map<String, Object> event = ids();
            event.put("persist", "saved");
            event.put("replayed", true);
            event.put("answer", replay.answer() == null ? "" : replay.answer());
            event.put("citations", citations());
            if ("completed".equals(replay.status())) {
                event.put("status", "ok");
                send(emitter, "done", event);
            } else {
                event.put("code", 50001);
                event.put("message", replay.error() == null ? "本轮未完成，请重新提问" : replay.error());
                send(emitter, "error", event);
            }
            emitter.complete();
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
     * <p>检索类工具成功时只回传分片标识（chunkId/titlePath/score 等），正文由按 id 查询详情的
     * 接口按需拉取，避免 SSE 事件过大；失败或空结果时回传提示文本，便于直接看到原因。</p>
     *
     * <p>标识来自 {@link TextbookToolBuilder.HitReporter} 上报的原始命中，而不是解析工具返回文本。
     * 模型侧的返回只保留 titlePath/sectionId/content，若仍靠反解文本取 chunkId，
     * 就等于强迫这些 ID 回到模型上下文里。</p>
     *
     * @param hits 本次工具调用上报的原始命中，没有则为 null
     */
    private Map<String, Object> toolEvent(ToolExecution execution, List<Map<String, Object>> hits) {
        try {
            JSONObject event = new JSONObject();
            event.put("toolName", execution.request().name());
            event.put("arguments", execution.request().arguments());
            String result = execution.result();
            event.put("resultLength", result == null ? 0 : result.length());
            event.put("step", summarizeToolStep(execution.request().name(), execution.request().arguments(), result, hits));
            if (hits != null && !hits.isEmpty()) {
                event.put("hitCount", hits.size());
                event.put("hits", hits.stream().map(TextbookToolBuilder::identifyHit).toList());
            } else {
                // 检索失败或空结果时没有分片可给，直接回传提示文本
                event.put("resultPreview", preview(result));
            }
            return event;
        } catch (Exception e) {
            log.debug("上报工具调用失败：{}", e.getMessage());
            return null;
        }
    }

    /** 工具结果摘要，超长时截断，避免 SSE 事件过大。 */
    private static String preview(String result) {
        if (result == null) return "";
        return result.length() <= TOOL_PREVIEW_CHARS
                ? result : result.substring(0, TOOL_PREVIEW_CHARS) + "…";
    }

    static Map<String, Object> summarizeToolStep(String toolName, String arguments, String result,
                                                 List<Map<String, Object>> hits) {
        Object parsed = parseToolJson(result);
        Map<?, ?> payload = parsed instanceof Map<?, ?> object ? object : Map.of();
        Map<?, ?> args = parseToolJson(arguments) instanceof Map<?, ?> object ? object : Map.of();
        String mode = toolText(payload.get("mode"));
        if ("getChapterContent".equals(toolName) && !List.of("search", "sequential").contains(mode)) {
            mode = toolText(args.get("query")).isBlank() ? "sequential" : "search";
        }
        String action = switch (toolName == null ? "" : toolName) {
            case "searchByGraph" -> "图谱过筛 + 章节子树向量召回";
            case "searchContent" -> "全库向量语义检索";
            case "findSectionByTitle" -> "按标题定位章节";
            case "getChapterContent" -> "search".equals(mode) ? "章节子树向量召回" : "顺序通读章节正文";
            case "getBookOutline" -> "读取全书目录树";
            case "getChapterEntities" -> "读取章节图谱实体";
            default -> "执行工具调用";
        };
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("action", action);
        if (!mode.isBlank()) step.put("mode", mode);
        String summary = result == null || result.isBlank() ? "工具未返回结果"
                : parsed == null && (result.stripLeading().startsWith("{") || result.stripLeading().startsWith("["))
                ? "工具结果无法解析" : preview(result.strip());
        List<Map<?, ?>> resultHits = toolItems(parsed instanceof List<?> ? parsed : payload.get("hits"));
        int hitCount = hits == null ? resultHits.size() : hits.size();
        switch (toolName == null ? "" : toolName) {
            case "searchByGraph" -> {
                if (parsed instanceof Map<?, ?>) {
                    List<Map<?, ?>> entities = toolItems(payload.get("entities"));
                    List<Map<?, ?>> relations = toolItems(payload.get("relations"));
                    String description = switch (mode) {
                        case "graph_guided" -> "图谱引导";
                        case "graph_plus_global" -> "图谱+全库补查";
                        case "global_fallback" -> "全库兜底";
                        default -> "图谱检索";
                    };
                    summary = "命中 " + entities.size() + " 个图谱实体、" + relations.size()
                            + " 条关系（" + description + "），召回 " + hitCount + " 条分片";
                    putStepDetails(step, "entities", entities.stream().map(entity -> toolText(entity.get("name"))).toList(), 8);
                    List<String> descriptions = new ArrayList<>();
                    for (Map<?, ?> relation : relations) {
                        String source = toolText(relation.get("source"));
                        String verb = toolText(relation.get("relation"));
                        String target = toolText(relation.get("target"));
                        if (!source.isBlank() && !verb.isBlank() && !target.isBlank()) {
                            descriptions.add(source + " —" + verb + "→ " + target);
                        }
                    }
                    putStepDetails(step, "relations", descriptions, 8);
                }
            }
            case "searchContent" -> {
                if (parsed instanceof List<?> || hits != null) summary = "召回 " + hitCount + " 条分片";
            }
            case "findSectionByTitle" -> {
                if (payload.get("candidates") instanceof List<?>) {
                    summary = "定位到 " + toolItems(payload.get("candidates")).size() + " 个候选章节";
                }
            }
            case "getChapterContent" -> {
                if ("search".equals(mode) && (payload.get("hits") instanceof List<?> || hits != null)) {
                    summary = "召回 " + hitCount + " 条分片";
                } else if ("sequential".equals(mode) && payload.get("returnedChars") instanceof Number returned
                        && payload.get("totalChars") instanceof Number total) {
                    summary = "顺序读取 " + returned.intValue() + "/" + total.intValue() + " 字符";
                }
            }
            case "getBookOutline" -> {
                long titles = result == null ? 0 : result.lines().filter(line -> line.stripLeading().startsWith("- ")).count();
                if (titles > 0) summary = "读取到 " + titles + " 个目录标题";
            }
            case "getChapterEntities" -> {
                if (parsed instanceof List<?>) {
                    List<Map<?, ?>> entities = toolItems(parsed);
                    summary = "读取到 " + entities.size() + " 个图谱实体";
                    putStepDetails(step, "entities", entities.stream().map(entity -> toolText(entity.get("text"))).toList(), 8);
                }
            }
            default -> { }
        }
        List<String> sections = new ArrayList<>();
        for (Object values : List.of(hits == null ? List.of() : hits, resultHits,
                toolItems(payload.get("candidates")), toolItems(payload.get("sources")))) {
            for (Map<?, ?> item : toolItems(values)) sections.add(toolText(item.get("titlePath")));
        }
        putStepDetails(step, "sections", sections, 6);
        step.put("summary", summary);
        return step;
    }

    private static Object parseToolJson(String value) {
        if (value == null || value.isBlank()) return null;
        String text = value.stripLeading();
        if (!text.startsWith("{") && !text.startsWith("[")) return null;
        try {
            return JSON.parse(text);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static List<Map<?, ?>> toolItems(Object value) {
        List<Map<?, ?>> items = new ArrayList<>();
        if (value instanceof List<?> values) {
            for (Object item : values) if (item instanceof Map<?, ?> object) items.add(object);
        }
        return items;
    }

    private static String toolText(Object value) {
        return value instanceof String text ? text.strip() : "";
    }

    private static void putStepDetails(Map<String, Object> step, String key, List<String> values, int limit) {
        Set<String> unique = new LinkedHashSet<>();
        for (String value : values) {
            if (!value.isBlank()) unique.add(value);
            if (unique.size() == limit) break;
        }
        if (!unique.isEmpty()) step.put(key, new ArrayList<>(unique));
    }

    private static double citationScore(Map<String, Object> hit) {
        Object score = hit.get("score");
        try {
            double value = score instanceof Number number ? number.doubleValue() : Double.parseDouble(String.valueOf(score));
            return Double.isFinite(value) ? value : Double.NEGATIVE_INFINITY;
        } catch (NumberFormatException ignored) {
            return Double.NEGATIVE_INFINITY;
        }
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

    /**
     * 应用只在页面上配了部分采样参数时，温度与 topP 保持平台默认。
     *
     * <p>输出上限例外：没配置也要给默认值，否则重复退化一旦发生就没有尽头。</p>
     */
    static void applySamplingParams(AIChatParams chatParams, TextbookAgentResolver.ResolvedAgent agent) {
        if (agent.temperature() != null) chatParams.setTemperature(agent.temperature());
        if (agent.topP() != null) chatParams.setTopP(agent.topP());
        chatParams.setMaxTokens(agent.maxTokens() == null ? DEFAULT_MAX_TOKENS : agent.maxTokens());
    }

    /**
     * 参数或配置错误时返回一个只含 error 事件的流。
     *
     * <p>不能直接抛异常：全局异常处理器会试图以 {@code text/event-stream} 序列化 Result 而再次失败。</p>
     */
    private SseEmitter buildErrorEmitter(Object errorMessage) {
        SseEmitter emitter = new SseEmitter(0L);
        Map<String, Object> event = new LinkedHashMap<>();
        if (errorMessage instanceof Map<?, ?> payload) {
            payload.forEach((key, value) -> event.put(String.valueOf(key), value));
        } else {
            event.put("code", 50001);
            event.put("message", String.valueOf(errorMessage));
        }
        event.put("answer", "");
        send(emitter, "error", event);
        emitter.complete();
        return emitter;
    }

    private void validateParams(TextbookAskParams params) {
        if (params == null) throw new JeecgBootException("参数不能为空");
        if (params.getQuestion() == null || params.getQuestion().isBlank()) {
            if (!params.hasVariables()) throw new JeecgBootException("请输入问题或提供至少一个提示词变量");
            params.setQuestion("");
        }
        if (params.getKnowledgeId() == null || !params.getKnowledgeId().matches("[0-9]{1,32}")) {
            throw new JeecgBootException("知识库 ID 必须是原始十进制字符串");
        }
        if (params.getAppId() == null || !params.getAppId().matches("[0-9]{1,32}")) {
            throw new JeecgBootException("应用 ID 必须是原始十进制字符串");
        }
    }
}
