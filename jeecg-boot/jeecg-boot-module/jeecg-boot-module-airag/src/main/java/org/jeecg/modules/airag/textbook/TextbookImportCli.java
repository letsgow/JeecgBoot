package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 开发环境专用入口；不启动 Web、定时任务或修改普通文档。 */
public final class TextbookImportCli {
    public static void main(String[] args) {
        try {
            Map<String, String> options = options(args);
            if (options.containsKey("help")) {
                System.out.println("--config application-dev.yml --knowledge-id ID --blocks-dir DIR --graph FILE"
                + " [--apply | --query TEXT | --ask TEXT [--section SECTION_ID] | --verify | --coverage]"
                        + " [--chat TEXT --app-id ID [--section SECTION_ID]]"
                        + "；默认只解析和检查，不建表/写入/调用模型。"
                        + " --markdown-dir 已弃用，仅兼容为块 JSON 目录别名，不再解析 .md 文件。");
                return;
            }
            Path configPath = Path.of(required(options, "config")).toAbsolutePath();
            if (!configPath.getFileName().toString().equals("application-dev.yml")) {
                throw new IllegalArgumentException("工具只接受 application-dev.yml；禁止默认运行到其他环境");
            }
            Map<String, Object> config;
            try (InputStream input = Files.newInputStream(configPath)) {
                config = new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
            }
            String knowledgeId = required(options, "knowledge-id");
            if (!knowledgeId.matches("[0-9]{1,32}")) {
                throw new IllegalArgumentException("知识库 ID 必须是原始十进制字符串");
            }
            // --section 只在 --ask 下有意义，用来模拟当前阅读位置。
            if (options.containsKey("section") && !options.containsKey("ask") && !options.containsKey("chat")) {
                throw new IllegalArgumentException("--section 只能与 --ask 或 --chat 一起使用");
            }
            if (options.containsKey("app-id") && !options.containsKey("chat")) {
                throw new IllegalArgumentException("--app-id 只能与 --chat 一起使用");
            }
            try (TextbookImportService service = new TextbookImportService(config, knowledgeId)) {
                if (options.containsKey("query")) {
                    print(service.search(required(options, "query")));
                } else if (options.containsKey("chat")) {
                    runChat(service, required(options, "chat"), required(options, "app-id"), options.get("section"));
                } else if (options.containsKey("ask")) {
                    print(service.ask(required(options, "ask"), options.get("section")));
                } else if (options.containsKey("coverage")) {
                    print(service.graphCoverage());
                } else if (options.containsKey("verify")) {
                    print(service.verify());
                } else {
                    TextbookParser.Bundle bundle = new TextbookParser().parseBlockDirectory(
                            Path.of(required(options, "blocks-dir")), Path.of(required(options, "graph")));
                    Map<String, Object> preview = new LinkedHashMap<>();
                    preview.put("knowledgeId", knowledgeId);
                    preview.put("lessons", bundle.lessons().size());
                    preview.put("sections", bundle.sections().size());
                    preview.put("chunks", bundle.chunks().size());
                    JSONObject graph = JSON.parseObject(bundle.graphJson());
                    preview.put("entities", graph.getJSONArray("entities").size());
                    preview.put("relations", graph.getJSONArray("relations").size());
                    preview.put("graphLinks", bundle.graphLinks().size());
                    preview.put("fingerprint", bundle.fingerprint());
                    preview.put("warnings", bundle.warnings());
                    preview.put("target", service.targetSummary());
                    print(preview);
                    if (options.containsKey("apply")) {
                        print(service.importBundle(bundle));
                        print(service.verify());
                    } else {
                        System.out.println("预检查完成，未写入或调用远端模型；添加 --apply 才执行导入。");
                    }
                }
            }
        } catch (Exception e) {
            // JDBC/模型异常可能含连接信息或响应正文；不把凭证和正文写入命令行日志。
            if (e instanceof IllegalArgumentException || e instanceof IllegalStateException
                    || e instanceof java.io.IOException) {
                System.err.println("教材工具失败：" + e.getMessage());
            } else if (e instanceof SQLException sql) {
                System.err.println("数据库操作失败，SQLState=" + sql.getSQLState());
            } else {
                System.err.println("教材工具失败：" + e.getClass().getSimpleName()
                        + "；请检查开发环境连接、文件和模型配置。未完成导入不会成为可检索版本。");
            }
            System.exit(1);
        }
    }

    static Map<String, String> options(String[] args) {
        Set<String> flags = Set.of("apply", "verify", "help", "coverage");
        Set<String> values = Set.of("config", "knowledge-id", "blocks-dir", "markdown-dir", "graph", "query", "ask", "section",
                "chat", "app-id");
        Map<String, String> options = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) throw new IllegalArgumentException("参数须以 -- 开头");
            String key = args[i].substring(2);
            if (!flags.contains(key) && !values.contains(key)) throw new IllegalArgumentException("未知参数：" + key);
            if (options.containsKey(key)) throw new IllegalArgumentException("重复参数：" + key);
            if (flags.contains(key)) options.put(key, "true");
            else {
                if (++i >= args.length || args[i].startsWith("--")) throw new IllegalArgumentException("参数缺少值：" + key);
                options.put(key, args[i]);
            }
        }
        long modes = Set.of("apply", "verify", "query", "coverage", "ask", "chat").stream()
                .filter(options::containsKey).count();
        if (modes > 1) {
            throw new IllegalArgumentException("--apply、--verify、--query、--coverage、--ask、--chat 不能同时使用");
        }
        if (options.containsKey("markdown-dir")) {
            if (options.containsKey("blocks-dir")) {
                throw new IllegalArgumentException("--blocks-dir 与已弃用的 --markdown-dir 不能同时使用");
            }
            System.err.println("--markdown-dir 已弃用，请改用 --blocks-dir；目录内必须是课时块 JSON，不再接受 .md");
            options.put("blocks-dir", options.remove("markdown-dir"));
        }
        return options;
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("缺少参数：--" + name);
        return value;
    }

    private static void print(Object result) {
        System.out.println(JSON.toJSONString(result));
    }

    /**
     * 命令行端到端问答：把检索能力作为工具交给模型，直接打印回答。
     *
     * <p>与 Web 入口取用同一份应用配置：对话模型与提示词来自 {@code --app-id} 指定的 AI 应用，
     * 向量模型取知识库绑定的 embed 模型。规则分类只作为路由提示打印，不决定检索路径。</p>
     */
    private static void runChat(TextbookImportService service, String question, String appId,
                                String sectionId) throws Exception {
        TextbookAgentResolver.ResolvedAgent agent = service.resolveAgent(appId);
        System.out.println("应用：" + agent.appId() + "，模型记录：" + agent.modelId());
        if (sectionId != null && !sectionId.isBlank()) {
            // 工具模式下模型自己定位章节，--section 只作为提示打印出来便于对照
            System.out.println("当前阅读位置（提示）：" + sectionId);
        }
        Map<String, Object> intent = TextbookIntentClassifier.classify(question);
        System.out.println("路由提示（仅建议，模型可忽略）：" + JSON.toJSONString(intent));
        System.out.println("---- 回答 ----");
        String answer = TextbookChatClient.completeWithTools(service, agent, question, intent);
        System.out.println(answer);
    }
}
