package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TextbookRecallEvalCli {
    private TextbookRecallEvalCli() { }

    public static void main(String[] args) {
        try {
            System.exit(run(options(args)));
        } catch (Exception error) {
            System.err.println("离线召回评测未执行：" + TextbookRecallEvalSupport.failure(error));
            System.exit(1);
        }
    }

    static Map<String, String> options(String[] args) {
        Set<String> flags = Set.of("help", "only-confirmed", "include-unconfirmed", "overwrite");
        Set<String> values = Set.of("config", "knowledge-id", "textbook-id", "eval", "top-k", "out", "thresholds");
        Map<String, String> options = new LinkedHashMap<>();
        for (int index = 0; index < args.length; index++) {
            String argument = args[index];
            if (!argument.startsWith("--")) throw new IllegalArgumentException("参数须以 -- 开头");
            String key = argument.substring(2);
            if (!flags.contains(key) && !values.contains(key)) throw new IllegalArgumentException("未知参数：" + key);
            if (options.containsKey(key)) throw new IllegalArgumentException("重复参数：" + key);
            if (flags.contains(key)) options.put(key, "true");
            else {
                if (++index >= args.length || args[index].startsWith("--")) throw new IllegalArgumentException("参数缺少值：" + key);
                options.put(key, args[index]);
            }
        }
        if (options.containsKey("only-confirmed") && options.containsKey("include-unconfirmed")) {
            throw new IllegalArgumentException("--only-confirmed 与 --include-unconfirmed 不能同时使用");
        }
        int topK = Integer.parseInt(options.getOrDefault("top-k", "8"));
        if (topK < 1 || topK > 50) throw new IllegalArgumentException("--top-k 必须为 1 至 50");
        thresholds(options);
        return options;
    }

    private static List<Double> thresholds(Map<String, String> options) {
        List<Double> thresholds = Arrays.stream(options.getOrDefault("thresholds", "0.6,0.7,0.8").split(",", -1))
                .map(Double::parseDouble).distinct().sorted().toList();
        if (thresholds.isEmpty() || thresholds.stream().anyMatch(value -> !Double.isFinite(value) || value < 0 || value > 1)) {
            throw new IllegalArgumentException("--thresholds 必须是 0 至 1 的逗号分隔数值");
        }
        return thresholds;
    }

    static TextbookRecallEval.Dataset loadDataset(Path path, String knowledgeId) throws Exception {
        JSONObject json = JSON.parseObject(Files.readString(path));
        if (!(json.get("knowledgeId") instanceof String) || !(json.get("textbookId") instanceof String)) {
            throw new IllegalArgumentException("knowledgeId / textbookId 必须为原始字符串");
        }
        TextbookRecallEval.Dataset dataset = json.toJavaObject(TextbookRecallEval.Dataset.class);
        if (!knowledgeId.equals(dataset.knowledgeId())) throw new IllegalArgumentException("评测集知识库与 --knowledge-id 不一致");
        TextbookRecallEvalSupport.identifier(dataset.textbookId());
        if (dataset.cases() == null || dataset.cases().isEmpty()) throw new IllegalArgumentException("评测集没有题目");
        if (dataset.cases().stream().map(TextbookRecallEval.Case::id).distinct().count() != dataset.cases().size()) {
            throw new IllegalArgumentException("评测题 ID 重复");
        }
        return dataset;
    }

    @SuppressWarnings("unchecked")
    static int run(Map<String, String> options) throws Exception {
        if (options.containsKey("help")) {
            System.out.println("--config application-local.yml --knowledge-id ID --eval 评测集.json [--top-k 8]"
                    + " [--only-confirmed | --include-unconfirmed] [--out 报告目录] [--thresholds 0.6,0.7,0.8]");
            return 0;
        }
        String knowledgeId = TextbookRecallEvalSupport.identifier(TextbookRecallEvalSupport.required(options, "knowledge-id"));
        Path evalPath = Path.of(TextbookRecallEvalSupport.required(options, "eval")).toAbsolutePath();
        Path output = options.containsKey("out") ? Path.of(options.get("out")) : evalPath.getParent();
        Path configPath = Path.of(TextbookRecallEvalSupport.required(options, "config"));
        Map<String, Object> config = TextbookRecallEvalSupport.loadConfig(configPath);
        TextbookRecallEval.Dataset dataset = loadDataset(evalPath, knowledgeId);
        boolean include = options.containsKey("include-unconfirmed");
        int topK = Integer.parseInt(options.getOrDefault("top-k", "8"));
        List<TextbookRecallEval.Case> selected = dataset.cases().stream().filter(item -> include || item.confirmed()).toList();
        List<TextbookRecallEval.Result> results = new ArrayList<>();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("knowledgeId", knowledgeId);
        metadata.put("textbookId", dataset.textbookId());
        metadata.put("dataset", evalPath.toString());
        metadata.put("generationStatus", dataset.generationStatus());
        metadata.put("topK", topK);
        metadata.put("includeUnconfirmed", include);
        metadata.put("selectedCases", selected.size());
        metadata.put("unconfirmedCases", selected.stream().filter(item -> !item.confirmed()).count());
        metadata.put("thresholds", thresholds(options));
        metadata.put("strategyA", "search(query, null, topK)；纯向量，保留线上过滤与去重");
        metadata.put("strategyB", "searchByGraphForTool 等价路径；无 reporter；含图谱优先与必要的全局补召回");
        metadata.put("strategyC", "省略：现有合并属于 B 内部，无独立合并策略");
        metadata.put("metricPolicy", "block-level 与 section-level 独立计分；缺少某级期望时该级为 N/A；"
                + "总体是范围内题的宏平均；MRR 为截断到 K 的倒数排名；Recall@K 对去重后的期望 ID 计覆盖比例；"
                + "out_of_scope 不进入正例指标，误召回条件为前 K 条最高分 >= 阈值，空结果不误召回。"
                + "B 优先保留图谱结果，首条分数可能并非最高，topScore 取返回列表最大值；"
                + "分数已受现有 0.5 下限和正文长度/去重过滤，无命中时分数为 null。"
                + "blockId 按题目格式直接匹配，其作用域仅限课时，复用 ID 须人工复核。");
        metadata.put("status", selected.isEmpty() ? "NO_CONFIRMED_CASES" : "RUNNING");
        String stage = "database_preflight";
        try {
            if (!selected.isEmpty()) {
                Map<String, Object> active;
                try (Connection connection = TextbookRecallEvalSupport.open(config)) {
                    active = TextbookRecallEvalSupport.active(connection, knowledgeId, dataset.textbookId());
                }
                String importId = (String) active.get("active_import_id");
                metadata.put("activeImport", active);
                if (dataset.importId() != null && !dataset.importId().equals(importId)) {
                    throw new IllegalStateException("评测集 importId 与当前生效版本不一致，请重新生成并复核");
                }
                stage = "retrieval";
                try (TextbookImportService service = TextbookImportService.forRecallEvaluation(config, knowledgeId)) {
                    metadata.put("embedding", service.targetSummary());
                    for (TextbookRecallEval.Case item : selected) {
                        metadata.put("currentCase", item.id());
                        metadata.put("currentStrategy", "A");
                        results.add(TextbookRecallEval.result(item, "A", "vector", service.search(item.question(), null, topK), topK));
                        metadata.put("currentStrategy", "B");
                        Map<String, Object> graph = service.searchByGraphForEvaluation(item.question(), topK);
                        results.add(TextbookRecallEval.result(item, "B", (String) graph.get("mode"),
                                (List<Map<String, Object>>) graph.get("hits"), topK));
                        System.out.println("已评测 " + item.id() + "（" + results.size() / 2 + "/" + selected.size() + "）");
                    }
                }
                stage = "version_check";
                try (Connection connection = TextbookRecallEvalSupport.open(config)) {
                    Map<String, Object> current = TextbookRecallEvalSupport.active(connection, knowledgeId, dataset.textbookId());
                    if (!importId.equals(current.get("active_import_id"))) {
                        throw new IllegalStateException("评测期间生效版本发生变化，本次结果无效，请重跑");
                    }
                }
                metadata.put("status", "COMPLETE");
                metadata.remove("currentCase");
                metadata.remove("currentStrategy");
            }
        } catch (Exception error) {
            metadata.put("status", results.isEmpty() ? "BLOCKED" : "INCOMPLETE");
            if (stage.equals("version_check")) metadata.put("status", "INVALIDATED");
            metadata.put("failureStage", stage);
            metadata.put("failure", TextbookRecallEvalSupport.failure(error));
        }
        metadata.put("completedStrategyRuns", results.size());
        List<TextbookRecallEval.Summary> summaries = metadata.get("status").equals("INVALIDATED") ? List.of()
                : TextbookRecallEval.summarize(results, thresholds(options));
        TextbookRecallEvalReport.write(output, metadata, selected, results, summaries);
        return Set.of("COMPLETE", "NO_CONFIRMED_CASES").contains(metadata.get("status")) ? 0 : 1;
    }
}
