package org.jeecg.modules.airag.textbook;

import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/**
 * 教材问答的模型输入追踪：把这轮实际发给模型的消息、工具定义、工具调用与最终回答按轮次落盘。
 *
 * <p>排查「模型为什么这样回答」时，只看调试面板的工具事件不够：面板不带系统提示词、历史消息与工具定义，
 * 也看不到模型在工具返回之后拿到的完整上下文。这里把可观测到的请求内容原样写出，便于逐层核对。</p>
 *
 * <p>工具返回后，框架会把「已有消息 + 模型发起的工具调用 + 工具结果」重新发送一遍。
 * 因此追踪里记录的消息列表是所有后续请求的共同前缀，新增部分按发生顺序记在工具调用段落里。</p>
 *
 * <p>开关：{@code jeecg.textbook.llm-trace}（{@code off} 关闭，默认 {@code file}）；
 * 目录：{@code jeecg.textbook.llm-trace-dir}（默认启动目录下的 {@code textbook-llm-trace}）。
 * 除文件外，每段内容还会以 {@code 教材模型输入：} 前缀实时打印到日志，便于直接在控制台查看。
 * 追踪内容含用户问题与教材正文，属敏感数据，排查完应写 off 关闭。</p>
 */
@Slf4j
final class TextbookLlmTrace {
    /** 单条内容写入上限，超长正文截断并标注，避免单个文件大到打不开。 */
    static final int MAX_CONTENT_CHARS = 20000;

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 累计的追踪内容，写入发生在轮次结束时。 */
    private final StringBuilder buffer = new StringBuilder();
    /** 已经打印到日志的缓冲长度，避免同一段内容在日志里重复出现。 */
    private int loggedLength;
    /** 追踪文件目录。 */
    private final Path directory;
    /** 文件名，在 {@link #begin} 时按会话与轮次确定。 */
    private String fileName;

    private TextbookLlmTrace(Path directory) {
        this.directory = directory;
    }

    /** 按配置创建追踪器；关闭时返回 null，调用方据此跳过记录。 */
    static TextbookLlmTrace create(Environment environment) {
        if (!isEnabled(environment.getProperty("jeecg.textbook.llm-trace", "file"))) {
            return null;
        }
        String configuredDirectory = environment.getProperty("jeecg.textbook.llm-trace-dir");
        return forDirectory(configuredDirectory == null || configuredDirectory.isBlank()
                ? Path.of(System.getProperty("user.dir", "."), "textbook-llm-trace")
                : Path.of(configuredDirectory));
    }

    /** 指定目录创建追踪器，供测试使用。 */
    static TextbookLlmTrace forDirectory(Path directory) {
        return new TextbookLlmTrace(directory);
    }

    /**
     * 开关取值。
     *
     * <p>只有明确写成 off / false / none 才关闭：排查手段不该因为一个拼错的配置项静默失效。</p>
     */
    static boolean isEnabled(String mode) {
        if (mode == null || mode.isBlank()) {
            return true;
        }
        String normalized = mode.trim();
        return !("off".equalsIgnoreCase(normalized) || "false".equalsIgnoreCase(normalized)
                || "none".equalsIgnoreCase(normalized));
    }

    /** 记录本轮头部：会话、模型、用户问题与分类结果。 */
    void begin(String sessionId, String turnId, int turnIndex, String modelId, String question, String intentJson) {
        fileName = sessionId + "-" + turnIndex + "-" + turnId + ".txt";
        buffer.append("=".repeat(78)).append('\n')
                .append("教材问答模型输入追踪\n")
                .append("时间：").append(LocalDateTime.now().format(TIME_FORMAT)).append('\n')
                .append("会话：").append(sessionId).append("    轮次：").append(turnIndex)
                .append("    turnId：").append(turnId).append('\n')
                .append("模型：").append(modelId).append('\n')
                .append("意图分类：").append(intentJson).append('\n');
        appendBlock("【用户问题】", question);
        flushToLog();
    }

    /** 记录第一次请求：发给模型的消息列表与随请求携带的工具定义。 */
    void request(List<ChatMessage> messages, Map<ToolSpecification, ToolExecutor> tools) {
        buffer.append("-".repeat(78)).append('\n')
                .append("【第 1 次请求：消息列表】共 ").append(messages.size()).append(" 条\n");
        for (int index = 0; index < messages.size(); index++) {
            ChatMessage message = messages.get(index);
            String content = renderContent(message);
            buffer.append('\n').append('[').append(index).append("] ").append(roleOf(message))
                    .append("（").append(content.length()).append(" 字符）\n");
            appendBlock("", content);
        }
        appendToolDefinitions(tools);
        flushToLog();
    }

    /** 记录一次工具调用：模型下一轮看到的就是这段结果。 */
    void toolCall(String toolName, String arguments, String result) {
        buffer.append("-".repeat(78)).append('\n')
                .append("【工具调用】").append(toolName).append('\n')
                .append("参数：").append(arguments == null ? "（无）" : arguments).append('\n');
        appendBlock("返回（" + (result == null ? 0 : result.length()) + " 字符）：", result);
        flushToLog();
    }

    /** 记录最终回答：它同时是后续追问会被回放的历史内容。 */
    void response(String answer) {
        appendBlock("【最终回答】", answer);
        flushToLog();
    }

    /** 写入文件并返回路径；本轮没有开始过记录时不写文件。 */
    Path persist(String status) {
        if (fileName == null) {
            return null;
        }
        buffer.append("=".repeat(78)).append('\n').append("状态：").append(status).append('\n');
        flushToLog();
        Path file = directory.resolve(fileName).toAbsolutePath();
        try {
            Files.createDirectories(directory);
            Files.writeString(file, buffer.toString(), StandardCharsets.UTF_8);
            log.info("教材模型输入追踪已写入：{}", file);
            return file;
        } catch (IOException e) {
            log.warn("写教材模型输入追踪失败：{}", e.getMessage());
            return null;
        }
    }

    private void appendToolDefinitions(Map<ToolSpecification, ToolExecutor> tools) {
        if (tools == null || tools.isEmpty()) {
            return;
        }
        buffer.append("-".repeat(78)).append('\n')
                .append("【随请求携带的工具定义】共 ").append(tools.size()).append(" 个\n");
        for (ToolSpecification specification : tools.keySet()) {
            JsonObjectSchema parameters = specification.parameters();
            buffer.append('\n').append("工具：").append(specification.name()).append('\n')
                    .append("必填参数：").append(parameters == null ? "（无）" : parameters.required()).append('\n')
                    .append("参数：").append(parameters == null ? "（无）" : parameters.properties().keySet()).append('\n');
            appendBlock("说明：", specification.description());
        }
    }

    /** 超长内容截断并标注原始长度，避免「看到开头就以为那是全部」。 */
    private void appendBlock(String title, String content) {
        if (content == null || content.isEmpty()) {
            return;
        }
        if (!title.isEmpty()) {
            buffer.append(title).append('\n');
        }
        if (content.length() > MAX_CONTENT_CHARS) {
            buffer.append(content, 0, MAX_CONTENT_CHARS)
                    .append("\n…（已截断，原始长度 ").append(content.length()).append(" 字符）");
        } else {
            buffer.append(content);
        }
        buffer.append('\n');
    }

    /**
     * 把新增的追踪内容同步打印到日志。
     *
     * <p>文件要等本轮结束才落盘，而排查时希望一边提问一边在控制台看到实际发送的内容，
     * 因此每记录一段就立即打印一次增量，且只打印新增部分，避免日志里出现重复内容。</p>
     */
    private void flushToLog() {
        if (buffer.length() <= loggedLength) {
            return;
        }
        log.info("教材模型输入：\n{}", buffer.substring(loggedLength));
        loggedLength = buffer.length();
    }

    /** 消息角色，与调试面板口径一致：system / user / assistant / tool。 */
    private static String roleOf(ChatMessage message) {
        if (message instanceof SystemMessage) {
            return "system";
        }
        if (message instanceof UserMessage) {
            return "user";
        }
        if (message instanceof AiMessage) {
            return "assistant";
        }
        if (message instanceof ToolExecutionResultMessage) {
            return "tool";
        }
        return String.valueOf(message.type());
    }

    /** 消息正文；助手消息若带工具调用请求，一并写出，便于确认模型到底请求了什么。 */
    private static String renderContent(ChatMessage message) {
        if (message instanceof SystemMessage system) {
            return system.text();
        }
        if (message instanceof UserMessage user) {
            return user.singleText();
        }
        if (message instanceof ToolExecutionResultMessage tool) {
            return "（工具 " + tool.toolName() + " 的结果）\n" + tool.text();
        }
        if (message instanceof AiMessage assistant) {
            StringBuilder text = new StringBuilder(assistant.text() == null ? "" : assistant.text());
            if (assistant.toolExecutionRequests() != null) {
                assistant.toolExecutionRequests().forEach(call -> text.append("\n（模型请求调用工具 ")
                        .append(call.name()).append("：").append(call.arguments()).append("）"));
            }
            return text.toString();
        }
        return message.toString();
    }
}
