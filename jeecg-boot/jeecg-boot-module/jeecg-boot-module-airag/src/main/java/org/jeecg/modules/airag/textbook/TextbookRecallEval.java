package org.jeecg.modules.airag.textbook;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TextbookRecallEval {
    static final Set<String> TYPES = Set.of("definition", "relation", "cross_section", "list", "out_of_scope");

    private TextbookRecallEval() { }

    public record Case(String id, String type, String question, List<String> expectedSectionIds,
                       List<String> expectedBlockIds, List<String> expectedTitlePaths, String note, boolean confirmed) {
        public Case {
            if (id == null || id.isBlank() || !TYPES.contains(type) || question == null || question.isBlank()
                    || question.length() > 2000) throw new IllegalArgumentException("评测题 ID、类型或问题不合法");
            expectedSectionIds = clean(expectedSectionIds);
            expectedBlockIds = clean(expectedBlockIds);
            expectedTitlePaths = clean(expectedTitlePaths);
            note = note == null ? "" : note;
            if (type.equals("out_of_scope")) {
                if (!expectedSectionIds.isEmpty() || !expectedBlockIds.isEmpty() || !expectedTitlePaths.isEmpty()) {
                    throw new IllegalArgumentException("out_of_scope 的 expected* 必须为空：" + id);
                }
            } else if (expectedSectionIds.isEmpty() && expectedBlockIds.isEmpty()) {
                throw new IllegalArgumentException("范围内问题缺少期望章节或正文块：" + id);
            }
        }
    }

    public record Dataset(String knowledgeId, String textbookId, String importId, String generationStatus,
                          List<Case> cases) { }
    public record Metrics(double hitAt1, double hitAt3, double hitAtK, double recallAtK, double mrr) { }
    public record Measurement(Metrics blockLevel, Metrics sectionLevel) { }
    public record Hit(int rank, String chunkId, String sectionId, String titlePath, Double score,
                      List<String> blockIds, boolean blockHit, boolean sectionHit, boolean hit) { }
    public record Result(Case item, String strategy, String mode, Measurement measurement, Double topScore,
                         List<Hit> hits) { }
    public record Average(int count, double hitAt1, double hitAt3, double hitAtK, double recallAtK, double mrr) { }
    public record OutOfScope(int count, int noHitCount, List<Double> topScores, Double min, Double median,
                             Double p90, Double max, Double mean, Map<String, Double> falseRecallRates) { }
    public record Summary(String strategy, String type, Average blockLevel, Average sectionLevel,
                          OutOfScope outOfScope, List<String> missedBlockIds, List<String> missedSectionIds) { }

    static List<String> clean(List<String> values) {
        if (values == null) return List.of();
        if (values.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException("期望 ID/路径不能包含空值");
        }
        return List.copyOf(new LinkedHashSet<>(values));
    }

    static List<String> blockIds(Map<String, Object> hit) {
        Set<String> result = new LinkedHashSet<>();
        if (hit.get("sourceRefs") instanceof List<?> refs) {
            for (Object ref : refs) {
                if (ref instanceof Map<?, ?> source && source.get("blockId") instanceof String block) result.add(block);
            }
        }
        return List.copyOf(result);
    }

    public static Measurement measure(Case item, List<Map<String, Object>> hits, int topK) {
        if (topK < 1) throw new IllegalArgumentException("topK 必须为正数");
        if (item.type().equals("out_of_scope")) return new Measurement(null, null);
        List<Map<String, Object>> limited = hits.stream().limit(topK).toList();
        return new Measurement(metrics(item.expectedBlockIds(), limited, true),
                metrics(item.expectedSectionIds(), limited, false));
    }

    private static Metrics metrics(List<String> expected, List<Map<String, Object>> hits, boolean blocks) {
        if (expected.isEmpty()) return null;
        Set<String> covered = new LinkedHashSet<>();
        int firstRank = 0;
        for (int index = 0; index < hits.size(); index++) {
            List<String> actual = blocks ? blockIds(hits.get(index))
                    : List.of(String.valueOf(hits.get(index).get("sectionId")));
            for (String value : actual) {
                if (expected.contains(value)) {
                    covered.add(value);
                    if (firstRank == 0) firstRank = index + 1;
                }
            }
        }
        return new Metrics(firstRank == 1 ? 1 : 0, firstRank > 0 && firstRank <= 3 ? 1 : 0,
                firstRank > 0 ? 1 : 0, (double) covered.size() / expected.size(), firstRank == 0 ? 0 : 1.0 / firstRank);
    }

    public static Result result(Case item, String strategy, String mode, List<Map<String, Object>> hits, int topK) {
        List<Hit> details = new ArrayList<>();
        for (Map<String, Object> raw : hits.stream().limit(topK).toList()) {
            List<String> blocks = blockIds(raw);
            boolean blockHit = blocks.stream().anyMatch(item.expectedBlockIds()::contains);
            boolean sectionHit = item.expectedSectionIds().contains(String.valueOf(raw.get("sectionId")));
            Double score = raw.get("score") instanceof Number number ? number.doubleValue() : null;
            if (score != null && !Double.isFinite(score)) throw new IllegalArgumentException("召回分数不是有限数值");
            details.add(new Hit(details.size() + 1, (String) raw.get("chunkId"), (String) raw.get("sectionId"),
                    (String) raw.get("titlePath"), score, blocks, blockHit, sectionHit, blockHit || sectionHit));
        }
        Double maximum = details.stream().map(Hit::score).filter(java.util.Objects::nonNull)
                .max(Double::compare).orElse(null);
        return new Result(item, strategy, mode, measure(item, hits, topK), maximum, details);
    }

    public static List<Summary> summarize(List<Result> results, List<Double> thresholds) {
        List<Summary> summaries = new ArrayList<>();
        List<String> types = List.of("overall", "definition", "relation", "cross_section", "list", "out_of_scope");
        for (String strategy : results.stream().map(Result::strategy).distinct().toList()) {
            for (String type : types) {
                List<Result> group = results.stream().filter(result -> result.strategy().equals(strategy))
                        .filter(result -> type.equals("overall") || result.item().type().equals(type)).toList();
                List<Result> outside = group.stream().filter(result -> result.item().type().equals("out_of_scope")).toList();
                summaries.add(new Summary(strategy, type,
                        average(group.stream().map(result -> result.measurement().blockLevel()).toList()),
                        average(group.stream().map(result -> result.measurement().sectionLevel()).toList()),
                        outOfScope(outside.stream().map(Result::topScore).filter(java.util.Objects::nonNull).toList(),
                                outside.size(), thresholds),
                        group.stream().filter(result -> result.measurement().blockLevel() != null
                                        && result.measurement().blockLevel().hitAtK() == 0).map(result -> result.item().id()).toList(),
                        group.stream().filter(result -> result.measurement().sectionLevel() != null
                                        && result.measurement().sectionLevel().hitAtK() == 0).map(result -> result.item().id()).toList()));
            }
        }
        return summaries;
    }

    private static Average average(List<Metrics> values) {
        List<Metrics> available = values.stream().filter(java.util.Objects::nonNull).toList();
        int count = available.size();
        if (count == 0) return null;
        return new Average(count, available.stream().mapToDouble(Metrics::hitAt1).average().orElseThrow(),
                available.stream().mapToDouble(Metrics::hitAt3).average().orElseThrow(),
                available.stream().mapToDouble(Metrics::hitAtK).average().orElseThrow(),
                available.stream().mapToDouble(Metrics::recallAtK).average().orElseThrow(),
                available.stream().mapToDouble(Metrics::mrr).average().orElseThrow());
    }

    public static OutOfScope outOfScope(List<Double> scores, int total, List<Double> thresholds) {
        List<Double> sorted = scores.stream().sorted(Comparator.naturalOrder()).toList();
        Map<String, Double> rates = new LinkedHashMap<>();
        for (double threshold : thresholds) {
            rates.put(String.valueOf(threshold), total == 0 ? null
                    : (double) sorted.stream().filter(score -> score >= threshold).count() / total);
        }
        return new OutOfScope(total, total - sorted.size(), sorted, percentile(sorted, 0), percentile(sorted, .5),
                percentile(sorted, .9), percentile(sorted, 1),
                sorted.isEmpty() ? null : sorted.stream().mapToDouble(Double::doubleValue).average().orElseThrow(), rates);
    }

    private static Double percentile(List<Double> scores, double fraction) {
        if (scores.isEmpty()) return null;
        double position = fraction * (scores.size() - 1);
        int lower = (int) position;
        int upper = (int) Math.ceil(position);
        return scores.get(lower) + (scores.get(upper) - scores.get(lower)) * (position - lower);
    }
}
