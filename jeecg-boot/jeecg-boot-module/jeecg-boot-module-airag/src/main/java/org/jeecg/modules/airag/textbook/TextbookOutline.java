package org.jeecg.modules.airag.textbook;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 同一份目录数据用于 Markdown 展示及标题定位，不从图谱或 Markdown 级别猜测父子关系。 */
final class TextbookOutline {
    private static final Set<String> COLUMNS = Set.of(
            "任务目标", "心理训练", "项目描述", "心书悦读", "心随影动");
    private static final Pattern NUMBER_PREFIX = Pattern.compile(
            "^(?:第[零〇一二两三四五六七八九十百千万\\d]+(?:单元|章|节|课|讲|篇)\\s*"
                    + "|\\(?[零〇一二两三四五六七八九十百千万\\d]+\\)?[、.:)\\s]+)");

    record Entry(String sectionId, String parentId, String title, String titlePath,
                 String lessonId, int level) { }

    private TextbookOutline() { }

    /** 只输出标题和缩进；过滤栏目标题时提升子节点，正文不受影响，不额外生成章号。 */
    static String render(List<Entry> entries) {
        Map<String, Entry> index = index(entries);
        StringBuilder markdown = new StringBuilder();
        for (Entry entry : entries) {
            if (hidden(entry)) continue;
            List<Entry> path = visiblePath(entry, index);
            markdown.append("  ".repeat(path.size() - 1)).append("- ")
                    .append(escapeTitle(entry.title())).append('\n');
        }
        return markdown.toString();
    }

    /** confidence 是匹配规则分数，不是模型给出的概率；所有候选排序后才截取，避免截断掩盖歧义。 */
    static Map<String, Object> resolve(List<Entry> entries, String keyword, int limit) {
        if (keyword == null || keyword.isBlank()) throw new IllegalArgumentException("请提供章节标题或完整路径");
        if (keyword.length() > 2000) throw new IllegalArgumentException("章节引用不能超过2000字符");
        String query = normalizePath(keyword);
        if (query.isEmpty()) throw new IllegalArgumentException("章节引用不能只有标点");
        Map<String, Entry> index = index(entries);
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (Entry entry : entries) {
            String title = normalizeTitle(entry.title());
            String path = normalizePath(entry.titlePath());
            String visible = normalizePath(String.join(" / ", visiblePath(entry, index).stream()
                    .map(Entry::title).toList()));
            double score;
            String method;
            if (query.equals(path) || (!hidden(entry) && !visible.isEmpty() && query.equals(visible))) {
                score = 1.0;
                method = "path";
            } else if (query.equals(title)) {
                score = 0.96;
                method = "exact";
            } else if (!query.contains("/") && query.length() >= 2 && title.contains(query)) {
                score = 0.8 + 0.1 * query.length() / title.length();
                method = "contains";
            } else {
                double similarity = similarity(query, query.contains("/") ? path : title);
                if (query.length() < 3 || similarity < 0.65) continue;
                score = 0.8 * similarity;
                method = "fuzzy";
            }
            Map<String, Object> candidate = new LinkedHashMap<>();
            candidate.put("sectionId", entry.sectionId());
            candidate.put("title", entry.title());
            candidate.put("titlePath", entry.titlePath());
            candidate.put("lessonId", entry.lessonId());
            candidate.put("confidence", score);
            candidate.put("resolvedBy", method);
            candidates.add(candidate);
        }
        candidates.sort(Comparator.comparingDouble(c -> -(double) c.get("confidence")));
        double best = candidates.isEmpty() ? 0 : (double) candidates.get(0).get("confidence");
        boolean clearLead = candidates.size() < 2
                || best - (double) candidates.get(1).get("confidence") >= 0.08;
        boolean matched = best >= 0.85 && clearLead;
        int returned = Math.min(Math.max(1, limit), candidates.size());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("candidates", List.copyOf(candidates.subList(0, returned)));
        result.put("matched", matched);
        result.put("ambiguous", !candidates.isEmpty() && !matched);
        result.put("total", candidates.size());
        result.put("truncated", returned < candidates.size());
        return result;
    }

    private static Map<String, Entry> index(List<Entry> entries) {
        Map<String, Entry> index = new HashMap<>();
        for (Entry entry : entries) index.put(entry.sectionId(), entry);
        return index;
    }

    private static List<Entry> visiblePath(Entry entry, Map<String, Entry> index) {
        List<Entry> path = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Entry current = entry;
        while (current != null) {
            if (!visited.add(current.sectionId())) throw new IllegalStateException("目录父子关系存在循环");
            if (!hidden(current)) path.add(current);
            String parentId = current.parentId();
            current = parentId == null ? null : index.get(parentId);
            if (parentId != null && current == null) throw new IllegalStateException("目录缺失父节点");
        }
        Collections.reverse(path);
        return path;
    }

    private static boolean hidden(Entry entry) {
        return (entry.level() == 0 && "导言".equals(entry.title()))
                || COLUMNS.contains(normalizeTitle(entry.title()));
    }

    private static String normalizePath(String value) {
        return String.join("/", Pattern.compile("\\s*(?:/|>|→)\\s*")
                .splitAsStream(Normalizer.normalize(value, Normalizer.Form.NFKC))
                .map(TextbookOutline::normalizeTitle).toList());
    }

    private static String normalizeTitle(String value) {
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).strip().toLowerCase(java.util.Locale.ROOT);
        String withoutNumber = NUMBER_PREFIX.matcher(normalized).replaceFirst("");
        // 只有「第三章」这类编号时保留原文，不能把所有纯编号都归一化成空串。
        if (!withoutNumber.isBlank()) normalized = withoutNumber;
        return normalized.replaceAll("[\\p{P}\\p{S}\\s]+", "");
    }

    private static String escapeTitle(String title) {
        String escaped = title.replaceAll("[\\r\\n\\t]+", " ");
        for (String character : List.of("\\", "`", "*", "_", "[", "]", "<", ">")) {
            escaped = escaped.replace(character, "\\" + character);
        }
        return escaped;
    }

    private static double similarity(String left, String right) {
        if (right.isEmpty()) return 0;
        int[] previous = new int[right.length() + 1];
        for (int j = 0; j < previous.length; j++) previous[j] = j;
        for (int i = 1; i <= left.length(); i++) {
            int[] current = new int[right.length() + 1];
            current[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1),
                        previous[j - 1] + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1));
            }
            previous = current;
        }
        return 1.0 - (double) previous[right.length()] / Math.max(left.length(), right.length());
    }
}
