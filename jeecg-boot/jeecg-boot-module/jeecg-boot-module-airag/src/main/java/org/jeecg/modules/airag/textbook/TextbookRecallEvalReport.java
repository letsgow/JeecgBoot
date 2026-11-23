package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class TextbookRecallEvalReport {
    private TextbookRecallEvalReport() { }

    static void write(Path output, Map<String, Object> metadata, List<TextbookRecallEval.Case> selected,
                      List<TextbookRecallEval.Result> results, List<TextbookRecallEval.Summary> summaries) throws Exception {
        Files.createDirectories(output);
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        metadata.put("generatedAt", LocalDateTime.now().toString());
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("metadata", metadata);
        report.put("summaries", summaries);
        report.put("cases", selected);
        report.put("results", results);
        report.put("reviewFirst", reviewFirst(results));
        Path json = output.resolve("report-" + timestamp + ".json");
        Path markdown = output.resolve("report-" + timestamp + ".md");
        Files.writeString(json, JSON.toJSONString(report, JSONWriter.Feature.PrettyFormat, JSONWriter.Feature.WriteNulls));
        String table = summaryTable(summaries, metadata.get("topK"));
        StringBuilder text = new StringBuilder("# 教材离线召回评测\n\n");
        text.append("状态：**").append(metadata.get("status")).append("**；知识库：")
                .append(metadata.get("knowledgeId")).append("；教材：").append(metadata.get("textbookId")).append("。\n\n")
                .append("选中题数：").append(selected.size()).append("；未确认题数：").append(metadata.get("unconfirmedCases"))
                .append("；完成策略调用数：").append(results.size()).append("。\n\n")
                .append("候选生成状态：").append(escape(metadata.get("generationStatus"))).append("。\n\n");
        if (metadata.containsKey("failure")) text.append("执行失败阶段：").append(metadata.get("failureStage"))
                .append("；原因：").append(escape(metadata.get("failure"))).append("。未完成的题不计作未命中。\n\n");
        text.append("A：").append(metadata.get("strategyA")).append("。\n\nB：").append(metadata.get("strategyB"))
                .append("。\n\nC：").append(metadata.get("strategyC")).append("。\n\n")
                .append(metadata.get("metricPolicy")).append("\n\n## 汇总\n\n").append(table);
        text.append("\n## 域外题分数与误召回率\n\n");
        if (results.isEmpty()) text.append("未运行成功，无可报告分数或误召回率。\n");
        for (TextbookRecallEval.Summary summary : summaries) {
            if (!summary.type().equals("overall")) continue;
            var outside = summary.outOfScope();
            text.append("- ").append(summary.strategy()).append("：题数 ").append(outside.count())
                    .append("，空结果 ").append(outside.noHitCount()).append("，min/median/p90/max/mean = ")
                    .append(number(outside.min())).append(" / ").append(number(outside.median())).append(" / ")
                    .append(number(outside.p90())).append(" / ").append(number(outside.max())).append(" / ")
                    .append(number(outside.mean())).append("；阈值误召回率：").append(outside.falseRecallRates()).append("。\n");
        }
        text.append("\n## 未命中清单\n\n");
        if (results.isEmpty()) text.append("无可评估结果，未命中数量未知。\n");
        for (TextbookRecallEval.Summary summary : summaries) {
            if (!summary.type().equals("overall")) continue;
            text.append("- ").append(summary.strategy()).append(" block-level：")
                    .append(summary.missedBlockIds().size()).append(" 题 ").append(summary.missedBlockIds())
                    .append("；section-level：").append(summary.missedSectionIds().size()).append(" 题 ")
                    .append(summary.missedSectionIds()).append("。\n");
        }
        text.append("\n## 优先人工复核（最多 5 题）\n\n");
        List<String> review = reviewFirst(results);
        if (review.isEmpty()) text.append("没有实际召回结果，无法选出复核前五题。\n");
        for (String id : review) {
            TextbookRecallEval.Case item = selected.stream().filter(value -> value.id().equals(id)).findFirst().orElseThrow();
            text.append("- ").append(id).append("：").append(escape(item.question()))
                    .append("（优先关注块/章节口径差异、策略差异、域外高分、跨节及列表完整性）。\n");
        }
        text.append("\n## 每题明细\n\n");
        for (TextbookRecallEval.Case item : selected) {
            text.append("### ").append(item.id()).append(" · ").append(item.type()).append(item.confirmed() ? " · 已确认" : " · 候选未确认")
                    .append("\n\n").append(escape(item.question())).append("\n\n")
                    .append("期望章节：").append(item.expectedSectionIds()).append("\n\n期望块：").append(item.expectedBlockIds())
                    .append("\n\n期望路径：").append(escape(item.expectedTitlePaths())).append("\n\n备注：")
                    .append(escape(item.note())).append("\n\n");
            for (String strategy : List.of("A", "B")) {
                var result = results.stream().filter(value -> value.item().id().equals(item.id()) && value.strategy().equals(strategy))
                        .findFirst().orElse(null);
                text.append("**").append(strategy).append("**：");
                if (result == null) { text.append("未执行成功。\n\n"); continue; }
                text.append(result.mode()).append("；block-level=").append(result.measurement().blockLevel())
                        .append("；section-level=").append(result.measurement().sectionLevel()).append("\n\n")
                        .append("| rank | titlePath | score | chunkId / sectionId | blockIds | 块命中 | 章节命中 | 任一命中 |\n")
                        .append("| --- | --- | --- | --- | --- | --- | --- | --- |\n");
                for (var hit : result.hits()) text.append("| ").append(hit.rank()).append(" | ").append(escape(hit.titlePath()))
                        .append(" | ").append(number(hit.score())).append(" | ").append(hit.chunkId()).append(" / ").append(hit.sectionId())
                        .append(" | ").append(escape(hit.blockIds())).append(" | ").append(hit.blockHit()).append(" | ")
                        .append(hit.sectionHit()).append(" | ").append(hit.hit()).append(" |\n");
                if (result.hits().isEmpty()) text.append("\n返回空结果。\n");
                text.append("\n");
            }
        }
        Files.writeString(markdown, text);
        System.out.println("评测状态：" + metadata.get("status"));
        System.out.println(table);
        if (metadata.containsKey("failure")) System.err.println(metadata.get("failure"));
        System.out.println("报告：" + json + "\n报告：" + markdown);
    }

    static List<String> reviewFirst(List<TextbookRecallEval.Result> results) {
        Map<String, Double> priority = new LinkedHashMap<>();
        for (var result : results) {
            var measurement = result.measurement();
            double score = 0;
            if (measurement.blockLevel() != null) score += (1 - measurement.blockLevel().recallAtK()) * 3;
            if (measurement.sectionLevel() != null) score += 1 - measurement.sectionLevel().hitAtK();
            if (measurement.blockLevel() != null && measurement.sectionLevel() != null
                    && measurement.blockLevel().hitAtK() != measurement.sectionLevel().hitAtK()) score += 4;
            if (result.item().type().equals("out_of_scope") && result.topScore() != null) score += result.topScore() * 6;
            if (SetHolder.COMPLEX.contains(result.item().type())) score += 1;
            priority.merge(result.item().id(), score, Double::sum);
        }
        return priority.entrySet().stream().sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey())).limit(5).map(Map.Entry::getKey).toList();
    }

    private static final class SetHolder {
        private static final java.util.Set<String> COMPLEX = java.util.Set.of("cross_section", "list");
    }

    static String summaryTable(List<TextbookRecallEval.Summary> summaries, Object topK) {
        StringBuilder table = new StringBuilder("| 策略 | 类型 | 口径 | N | Hit@1 | Hit@3 | Hit@" + topK + " | Recall@" + topK + " | MRR |\n")
                .append("| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
        if (summaries.isEmpty()) return table.append("| A/B | overall/各类型 | block-level/section-level | 0 | N/A | N/A | N/A | N/A | N/A |\n").toString();
        for (var summary : summaries) {
            for (String level : List.of("block-level", "section-level")) {
                TextbookRecallEval.Average average = level.equals("block-level") ? summary.blockLevel() : summary.sectionLevel();
                table.append("| ").append(summary.strategy()).append(" | ").append(summary.type()).append(" | ").append(level).append(" | ");
                if (average == null) table.append("0 | N/A | N/A | N/A | N/A | N/A |\n");
                else table.append(average.count()).append(" | ").append(number(average.hitAt1())).append(" | ")
                        .append(number(average.hitAt3())).append(" | ").append(number(average.hitAtK())).append(" | ")
                        .append(number(average.recallAtK())).append(" | ").append(number(average.mrr())).append(" |\n");
            }
        }
        return table.toString();
    }

    private static String number(Double value) {
        return value == null ? "N/A" : String.format(Locale.ROOT, "%.4f", value);
    }

    private static String escape(Object value) {
        return String.valueOf(value).replace("|", "\\|").replace("\r", " ").replace("\n", "<br>");
    }
}
