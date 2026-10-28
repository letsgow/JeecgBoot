package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import org.jeecg.ai.factory.AiModelFactory;
import org.jeecg.common.util.oConvertUtils;
import org.jeecg.modules.airag.llm.handler.EmbeddingHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 教材问答的模型调用与引用组装。
 *
 * <p>Web 入口与命令行入口共用这里的上下文组装和引用结构，
 * 保证两条链路看到同样的输入与输出。命令行使用阻塞式调用，
 * Web 入口使用流式调用。</p>
 */
public final class TextbookChatClient {

    /** 历史消息最多回传给模型的条数，超出只保留最近的。 */
    static final int MAX_HISTORY_MESSAGES = 10;
    /** 助手角色标识，其余一律按用户消息处理。 */
    private static final String ASSISTANT_ROLE = "assistant";

    private TextbookChatClient() {
    }

    /**
     * 组装与 Web 入口完全一致的对话消息。
     *
     * <p>提示词两段并存：应用的业务提示词在前，教材防编造约束在后。
     * 这样在页面上调整业务提示词不会破坏「只依据片段作答」等硬约束。</p>
     *
     * @param appPrompt 应用提示词，可为空；为空时只注入教材约束
     */
    public static List<ChatMessage> buildMessages(String question, Map<String, Object> retrieval,
                                                  String appPrompt) {
        return buildMessages(question, retrieval, appPrompt, null);
    }

    /**
     * 组装带历史对话的对话消息，用于多轮追问。
     *
     * <p>顺序为：应用提示词 → 教材约束 → 历史轮次 → 本轮问题（含检索片段）。
     * 历史只保留最近 {@link #MAX_HISTORY_MESSAGES} 条，避免上下文无限增长。</p>
     *
     * @param history 历史消息，可为空；role 为 assistant 的按模型回复处理
     */
    public static List<ChatMessage> buildMessages(String question, Map<String, Object> retrieval,
                                                  String appPrompt,
                                                  List<TextbookAskParams.HistoryMessage> history) {
        List<ChatMessage> messages = new ArrayList<>();
        // 纯空白提示词会让 SystemMessage 构造失败，因此按空白判断而非仅判空
        if (isNotBlank(appPrompt)) {
            messages.add(SystemMessage.from(appPrompt));
        }
        messages.add(SystemMessage.from(TextbookPromptBuilder.SYSTEM_PROMPT));
        messages.addAll(buildHistoryMessages(history));
        messages.add(UserMessage.from(TextbookPromptBuilder.buildUserMessage(question, retrieval)));
        return messages;
    }

    /** 只取最近若干条历史，且跳过空内容，避免污染上下文。 */
    static List<ChatMessage> buildHistoryMessages(List<TextbookAskParams.HistoryMessage> history) {
        if (history == null || history.isEmpty()) return List.of();
        List<TextbookAskParams.HistoryMessage> recent = history.size() > MAX_HISTORY_MESSAGES
                ? history.subList(history.size() - MAX_HISTORY_MESSAGES, history.size())
                : history;
        List<ChatMessage> messages = new ArrayList<>();
        for (TextbookAskParams.HistoryMessage item : recent) {
            if (item == null || !isNotBlank(item.content())) continue;
            if (ASSISTANT_ROLE.equalsIgnoreCase(item.role())) {
                messages.add(AiMessage.from(item.content()));
            } else {
                messages.add(UserMessage.from(item.content()));
            }
        }
        return messages;
    }

    /**
     * 工具模式下的消息组装：不预注入检索结果，由模型调用工具自行获取。
     *
     * <p>顺序为：应用提示词 → 工具模式教材约束 → 历史轮次 → 本轮问题（含路由提示）。
     * 与固定流程的区别在于最后一条消息只带问题与建议，不带检索片段。</p>
     *
     * @param intent   分类结果，类别作为路由提示；contextDependent 只传递，暂不使用，可为空
     * @param appPrompt 应用提示词，可为空
     * @param history  历史消息，可为空
     */
    public static List<ChatMessage> buildToolMessages(String question, Map<String, Object> intent,
                                                      String appPrompt,
                                                      List<TextbookAskParams.HistoryMessage> history) {
        List<ChatMessage> messages = new ArrayList<>();
        if (isNotBlank(appPrompt)) {
            messages.add(SystemMessage.from(appPrompt));
        }
        messages.add(SystemMessage.from(TextbookPromptBuilder.TOOL_SYSTEM_PROMPT));
        messages.addAll(buildHistoryMessages(history));
        messages.add(UserMessage.from(TextbookPromptBuilder.buildToolUserMessage(question, intent)));
        return messages;
    }

    /** 同时排除 null、空串与纯空白，避免下游消息构造抛异常。 */
    private static boolean isNotBlank(String text) {
        return oConvertUtils.isNotEmpty(text) && !text.isBlank();
    }

    /**
     * 命令行阻塞式调用：模型与提示词都来自 {@code appId} 指定的应用。
     *
     * <p>与 Web 入口取用同一份数据库配置，因此不会出现 yml 默认模型名与
     * 真实模型名不一致的问题。</p>
     */
    public static String complete(TextbookImportService service,
                                  TextbookAgentResolver.ResolvedAgent agent,
                                  String question, Map<String, Object> retrieval) throws Exception {
        ChatModel chatModel = AiModelFactory.createChatModel(
                EmbeddingHandler.buildModelOptions(service.loadChatModel(agent.modelId())));
        return chatModel.chat(buildMessages(question, retrieval, agent.prompt())).aiMessage().text();
    }

    /**
     * 命令行工具模式调用：与 Web 入口一致，把检索能力交给模型自行调用。
     *
     * <p>{@code ChatModel.chat()} 本身不支持工具调用，必须通过 {@link AiServices}
     * 绑定 {@link ToolProvider}，模型才会在需要时自动发起工具调用并读取结果。
     * 这样命令行与 Web 两条链路看到同样的检索行为。</p>
     *
     * @param intent 分类结果，作为路由提示传入，可为空
     */
    public static String completeWithTools(TextbookImportService service,
                                           TextbookAgentResolver.ResolvedAgent agent,
                                           String question, Map<String, Object> intent) throws Exception {
        ChatModel chatModel = AiModelFactory.createChatModel(
                EmbeddingHandler.buildModelOptions(service.loadChatModel(agent.modelId())));
        Map<ToolSpecification, ToolExecutor> tools = TextbookToolBuilder.buildTools(service);
        // 把工具集包装成 ToolProvider，供 AiServices 在每轮对话中提供给模型
        ToolProvider toolProvider = (ToolProviderRequest request) -> {
            ToolProviderResult.Builder resultBuilder = ToolProviderResult.builder();
            tools.forEach(resultBuilder::add);
            return resultBuilder.build();
        };
        String systemMessage = buildToolSystemMessage(agent.prompt());
        TextbookAssistant assistant = AiServices.builder(TextbookAssistant.class)
                .chatModel(chatModel)
                .systemMessage(systemMessage)
                .toolProvider(toolProvider)
                .build();
        return assistant.chat(TextbookPromptBuilder.buildToolUserMessage(question, intent));
    }

    /** 命令行用的一次性助手接口，只暴露一个方法供 AiServices 代理。 */
    interface TextbookAssistant {
        String chat(String userMessage);
    }

    /** 工具模式下的 system 消息：应用提示词与教材约束两段并存。 */
    private static String buildToolSystemMessage(String appPrompt) {
        if (!isNotBlank(appPrompt)) {
            return TextbookPromptBuilder.TOOL_SYSTEM_PROMPT;
        }
        return appPrompt + "\n\n" + TextbookPromptBuilder.TOOL_SYSTEM_PROMPT;
    }

    /** 引用来源：标题路径 + 三个业务 ID，便于定位回原文。 */
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> citations(Map<String, Object> retrieval) {
        Object hitsValue = retrieval.get("hits");
        if (!(hitsValue instanceof List<?> hits)) return List.of();
        return hits.stream()
                .filter(Map.class::isInstance)
                .map(hit -> (Map<String, Object>) hit)
                .map(hit -> {
                    JSONObject citation = new JSONObject();
                    citation.put("titlePath", hit.get("titlePath"));
                    citation.put("sectionId", hit.get("sectionId"));
                    citation.put("dataHash", hit.get("dataHash"));
                    citation.put("textbookId", hit.get("textbookId"));
                    citation.put("unitId", hit.get("unitId"));
                    citation.put("lessonId", hit.get("lessonId"));
                    citation.put("score", hit.get("score"));
                    // 调试面板需要看到实际召回的片段正文与位置，才能判断检索是否准确
                    citation.put("content", hit.get("content"));
                    citation.put("startOffset", hit.get("startOffset"));
                    citation.put("endOffset", hit.get("endOffset"));
                    return (Map<String, Object>) citation;
                })
                .toList();
    }
}
