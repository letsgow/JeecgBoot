package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TextbookRecallEvalGenerator {
    private TextbookRecallEvalGenerator() { }

    public static void main(String[] args) {
        Map<String, String> options = TextbookRecallEvalCli.options(args);
        if (options.containsKey("help")) {
            System.out.println("--config application-local.yml --knowledge-id ID --textbook-id ID --out 评测集.json");
            return;
        }
        Path output = Path.of(TextbookRecallEvalSupport.required(options, "out"));
        String knowledgeId = TextbookRecallEvalSupport.identifier(TextbookRecallEvalSupport.required(options, "knowledge-id"));
        String textbookId = TextbookRecallEvalSupport.identifier(TextbookRecallEvalSupport.required(options, "textbook-id"));
        try {
            Map<String, Object> config = TextbookRecallEvalSupport.loadConfig(
                    Path.of(TextbookRecallEvalSupport.required(options, "config")));
            try (Connection connection = TextbookRecallEvalSupport.open(config)) {
                Map<String, Object> active = TextbookRecallEvalSupport.active(connection, knowledgeId, textbookId);
                String importId = (String) active.get("active_import_id");
                List<Map<String, Object>> sections = TextbookRecallEvalSupport.rows(connection,
                        "SELECT s.id,s.parent_id,s.title_path,s.source_ref,l.blocks_json FROM airag_textbook_section s"
                                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                                + " WHERE s.import_id=? ORDER BY l.unit_id,l.lesson_id,s.ordinal", importId);
                List<Map<String, Object>> chunks = TextbookRecallEvalSupport.rows(connection,
                        "SELECT section_id,source_refs FROM airag_textbook_chunk WHERE import_id=? ORDER BY section_id,ordinal", importId);
                List<Map<String, Object>> entities = TextbookRecallEvalSupport.rows(connection,
                        "SELECT id,payload FROM airag_textbook_graph_entity WHERE import_id=? ORDER BY id", importId);
                List<Map<String, Object>> relations = TextbookRecallEvalSupport.rows(connection,
                        "SELECT id,source_id,target_id,payload FROM airag_textbook_graph_relation WHERE import_id=? ORDER BY id", importId);
                List<Map<String, Object>> links = TextbookRecallEvalSupport.rows(connection,
                        "SELECT entity_id,section_id,source_ref FROM airag_textbook_graph_link"
                                + " WHERE import_id=? AND status='matched' ORDER BY entity_id,section_id,source_ref", importId);
                var dataset = generate(knowledgeId, textbookId, importId, sections, chunks, entities, relations, links);
                write(output, dataset);
                System.out.println("候选评测集：" + output + "；" + dataset.cases().size() + " 题，全部 confirmed:false");
                Map<String, Long> counts = dataset.cases().stream().collect(java.util.stream.Collectors.groupingBy(
                        TextbookRecallEval.Case::type, LinkedHashMap::new, java.util.stream.Collectors.counting()));
                System.out.println(counts);
            }
        } catch (Exception error) {
            String reason = TextbookRecallEvalSupport.failure(error);
            System.err.println("候选题生成未完成：" + reason);
            if (!Files.exists(output)) {
                try {
                    write(output, new TextbookRecallEval.Dataset(knowledgeId, textbookId, null,
                            "BLOCKED: " + reason + "；仅保留四道域外种子题，未生成范围内题或伪造期望 ID", outsideCases()));
                } catch (Exception writeError) {
                    System.err.println("无法保存生成状态：" + writeError.getClass().getSimpleName());
                }
            }
            System.exit(1);
        }
    }

    static void write(Path output, TextbookRecallEval.Dataset dataset) throws Exception {
        Files.createDirectories(output.toAbsolutePath().getParent());
        Files.writeString(output, JSON.toJSONString(dataset, JSONWriter.Feature.PrettyFormat, JSONWriter.Feature.WriteNulls));
    }

    static List<TextbookRecallEval.Case> outsideCases() {
        List<TextbookRecallEval.Case> result = new ArrayList<>();
        for (String question : List.of("如何用酵母制作酸面包？", "怎样用 Python 编写快速排序程序？",
                "番茄种植时应该怎样施肥？", "唐代科举考试主要包括哪些科目？")) {
            result.add(new TextbookRecallEval.Case("o" + String.format("%03d", result.size() + 1), "out_of_scope",
                    question, List.of(), List.of(), List.of(), "与民航无关；人工确认是否确实不在教材范围内", false));
        }
        return result;
    }

    private record Evidence(String sectionId, String titlePath, List<String> blocks) { }
    private record Entity(String id, String name, List<Evidence> evidence) { }

    static TextbookRecallEval.Dataset generate(String knowledgeId, String textbookId, String importId,
            List<Map<String, Object>> sectionRows, List<Map<String, Object>> chunkRows,
            List<Map<String, Object>> entityRows, List<Map<String, Object>> relationRows,
            List<Map<String, Object>> linkRows) {
        Map<String, Map<String, Object>> sections = new LinkedHashMap<>();
        sectionRows.forEach(section -> sections.put((String) section.get("id"), section));
        Map<String, Set<String>> blocks = new LinkedHashMap<>();
        for (Map<String, Object> chunk : chunkRows) {
            List<Map<String, Object>> refs = TextbookImportService.sourceRefs((String) chunk.get("source_refs"));
            Set<String> current = blocks.computeIfAbsent((String) chunk.get("section_id"), ignored -> new LinkedHashSet<>());
            refs.forEach(ref -> current.add((String) ref.get("blockId")));
        }
        Map<String, Entity> entities = new LinkedHashMap<>();
        for (Map<String, Object> row : entityRows) {
            String entityId = (String) row.get("id");
            String name = String.valueOf(TextbookRecallEvalSupport.object((String) row.get("payload")).getOrDefault("text", "")).strip();
            if (name.length() < 2 || name.length() > 40 || name.matches(".*[？?\r\n].*")) continue;
            Map<String, Evidence> evidence = new LinkedHashMap<>();
            for (Map<String, Object> link : linkRows) {
                if (!entityId.equals(link.get("entity_id"))) continue;
                String root = (String) link.get("section_id");
                for (String sectionId : evidenceSections(root, sections, blocks)) {
                    Map<String, Object> section = sections.get(sectionId);
                    Set<String> expected = new LinkedHashSet<>(blocks.get(sectionId));
                    String ref = (String) link.get("source_ref");
                    Object json = section.get("blocks_json");
                    if (json instanceof String text && ref != null) {
                        Object sourceBlocks = TextbookRecallEvalSupport.object(text).get("blocks");
                        if (sourceBlocks instanceof List<?> values) {
                            Set<String> anchored = new LinkedHashSet<>();
                            for (Object value : values) {
                                if (value instanceof Map<?, ?> block && ref.equals(block.get("ref"))
                                        && expected.contains(block.get("id"))) anchored.add((String) block.get("id"));
                            }
                            if (!anchored.isEmpty()) expected = anchored;
                        }
                    }
                    Evidence previous = evidence.get(sectionId);
                    if (previous != null) expected.addAll(previous.blocks());
                    evidence.put(sectionId, new Evidence(sectionId, (String) section.get("title_path"), List.copyOf(expected)));
                }
            }
            if (!evidence.isEmpty()) entities.put(entityId, new Entity(entityId, name, List.copyOf(evidence.values())));
        }
        List<Entity> ordered = new ArrayList<>(entities.values());
        ordered.sort(Comparator.comparing(entity -> entity.evidence().get(0).titlePath() + entity.name()));
        List<TextbookRecallEval.Case> cases = new ArrayList<>();
        for (Entity entity : spread(ordered, 15)) {
            add(cases, "definition", "什么是" + entity.name() + "？", entity.evidence(),
                    "entity=" + entity.id() + "；实体关联正文候选，需确认这些块是否完整解释定义");
        }
        int relationCount = 0;
        Set<String> relationQuestions = new LinkedHashSet<>();
        for (Map<String, Object> row : relationRows) {
            Map<String, Object> payload = TextbookRecallEvalSupport.object((String) row.get("payload"));
            Object sources = payload.get("sources");
            if (!(sources instanceof List<?> sourceList) || sourceList.isEmpty()
                    || sourceList.contains("editorial_inference")) continue;
            Entity source = entities.get(row.get("source_id"));
            Entity target = entities.get(row.get("target_id"));
            if (source == null || target == null || source.name().equals(target.name())) continue;
            String question = source.name() + "和" + target.name() + "是什么关系？";
            if (!relationQuestions.add(question)) continue;
            List<Evidence> evidence = new ArrayList<>(source.evidence());
            evidence.addAll(target.evidence());
            add(cases, "relation", question, evidence, "relation=" + row.get("id") + "；label=" + payload.get("label")
                    + "；两端实体正文的并集，需核实正文确实支持该关系");
            if (++relationCount == 10) break;
        }
        int crossCount = 0;
        for (Entity entity : ordered) {
            if (entity.evidence().size() < 2) continue;
            List<Evidence> pair = List.of(entity.evidence().get(0), entity.evidence().get(entity.evidence().size() - 1));
            add(cases, "cross_section", "综合教材不同章节，" + entity.name() + "有哪些主要特点和作用？", pair,
                    "entity=" + entity.id() + "；选取两个关联章节，需核实是否需要跨节综合");
            if (++crossCount == 8) break;
        }
        int listCount = 0;
        for (Entity entity : ordered) {
            List<Entity> children = new ArrayList<>();
            for (Map<String, Object> row : relationRows) {
                if (!entity.id().equals(row.get("source_id"))) continue;
                Map<String, Object> payload = TextbookRecallEvalSupport.object((String) row.get("payload"));
                if (!String.valueOf(payload.get("label")).matches(".*(包括|包含|组成|分类|分为|构成).*")) continue;
                if (!(payload.get("sources") instanceof List<?> sources) || sources.isEmpty()
                        || sources.contains("editorial_inference")) continue;
                Entity child = entities.get(row.get("target_id"));
                if (child != null) children.add(child);
            }
            if (children.size() < 2) continue;
            List<Evidence> evidence = new ArrayList<>(entity.evidence());
            children.forEach(child -> evidence.addAll(child.evidence()));
            add(cases, "list", entity.name() + "包括哪些？", evidence,
                    "entity=" + entity.id() + "；依据包含/组成/分类关系生成，需核实列表是否完整");
            if (++listCount == 5) break;
        }
        cases.addAll(outsideCases());
        boolean complete = cases.size() == 42;
        String status = complete ? "CANDIDATES_REQUIRING_REVIEW"
                : "INSUFFICIENT_EVIDENCE: 目标为 definition=15/relation=10/cross_section=8/list=5/out_of_scope=4，未伪造不足类别";
        return new TextbookRecallEval.Dataset(knowledgeId, textbookId, importId, status, cases);
    }

    private static List<String> evidenceSections(String root, Map<String, Map<String, Object>> sections,
                                                  Map<String, Set<String>> blocks) {
        if (!sections.containsKey(root)) return List.of();
        if (blocks.containsKey(root) && !blocks.get(root).isEmpty()) return List.of(root);
        Set<String> descendants = new LinkedHashSet<>();
        descendants.add(root);
        int previous;
        do {
            previous = descendants.size();
            sections.forEach((id, section) -> { if (descendants.contains(section.get("parent_id"))) descendants.add(id); });
        } while (previous != descendants.size());
        return descendants.stream().filter(id -> blocks.containsKey(id) && !blocks.get(id).isEmpty()).toList();
    }

    private static <Value> List<Value> spread(List<Value> values, int count) {
        if (values.size() <= count) return List.copyOf(values);
        List<Value> selected = new ArrayList<>();
        for (int index = 0; index < count; index++) selected.add(values.get(index * values.size() / count));
        return selected;
    }

    private static void add(List<TextbookRecallEval.Case> cases, String type, String question,
                            List<Evidence> evidence, String note) {
        Map<String, Evidence> unique = new LinkedHashMap<>();
        evidence.forEach(value -> unique.merge(value.sectionId(), value, (left, right) -> {
            Set<String> blocks = new LinkedHashSet<>(left.blocks());
            blocks.addAll(right.blocks());
            return new Evidence(left.sectionId(), left.titlePath(), List.copyOf(blocks));
        }));
        cases.add(new TextbookRecallEval.Case(String.format("q%03d", cases.size() + 1), type, question,
                List.copyOf(unique.keySet()), unique.values().stream().flatMap(value -> value.blocks().stream()).distinct().toList(),
                unique.values().stream().map(Evidence::titlePath).distinct().toList(), note
                + "；期望块 ID 仅在课时内唯一，人工复核同名块及跨课时重复内容", false));
    }
}
