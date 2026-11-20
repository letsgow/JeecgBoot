package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.textbook.TextbookQueryService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把教材检索能力包装成模型可调用的工具。
 *
 * <p>与固定流程（按分类直接走某条检索路径）不同，这里把「检索什么、检索几次」
 * 交给模型决定：模型可以先用目录定位章节，再按章节召回正文，也可以直接全库召回。
 * 因此分类准确与否不再决定最终结果。</p>
 *
 * <p>工具执行失败时返回可读的说明文本而不是抛异常，让模型有机会换一个工具重试。</p>
 */
@Slf4j
public final class TextbookToolBuilder {

    /** 单次工具返回的片段条数上限，避免上下文被单次调用撑爆。 */
    private static final int MAX_HITS = 8;
    /** 单条片段注入的字符上限。 */
    private static final int MAX_CONTENT_CHARS = 1200;
    /** 目录一次返回的条数上限。 */
    private static final int MAX_OUTLINE = 40;

    private TextbookToolBuilder() {
    }

    /**
     * 命中上报出口。
     *
     * <p>模型只需要精简后的命中，但调试面板要看到 chunkId、score 等完整字段。
     * 因此由执行器把原始命中交给本接口，SSE 事件直接使用，不再从工具返回文本反解 ——
     * 否则为了面板能解析，就不得不把一堆 ID 塞进模型上下文。</p>
     */
    @FunctionalInterface
    public interface HitReporter {
        void report(String toolName, List<Map<String, Object>> hits);
    }

    /**
     * 构建教材检索工具集。
     *
     * @param service 教材服务，提供检索与查询能力
     * @return 工具规格到执行器的映射，可直接放入 {@code AIChatParams.setTools}
     */
    public static Map<ToolSpecification, ToolExecutor> buildTools(TextbookImportService service) {
        return buildTools(service, null);
    }

    /**
     * 构建教材检索工具集，并把检索命中同步上报给调用方。
     *
     * @param service  教材服务，提供检索与查询能力
     * @param reporter 命中上报出口，可为 null（只关心模型可见的返回时）
     * @return 工具规格到执行器的映射，可直接放入 {@code AIChatParams.setTools}
     */
    public static Map<ToolSpecification, ToolExecutor> buildTools(TextbookImportService service,
                                                                  HitReporter reporter) {
        Map<ToolSpecification, ToolExecutor> tools = new LinkedHashMap<>();
        tools.put(searchByGraphSpec(), searchByGraphExecutor(service, reporter));
        tools.put(searchContentSpec(), searchContentExecutor(service, reporter));
        tools.put(getBookOutlineSpec(), getBookOutlineExecutor(service));
        tools.put(getChapterContentSpec(), getChapterContentExecutor(service, reporter));
        tools.put(getChapterEntitiesSpec(), getChapterEntitiesExecutor(service));
        tools.put(findSectionByTitleSpec(), findSectionByTitleExecutor(service));
        return tools;
    }

    // ==================== searchContent：按关键词/主题全库召回 ====================

    private static ToolSpecification searchContentSpec() {
        return ToolSpecification.builder()
                .name("searchContent")
                .description("""
                        按关键词或主题在整本教材中做语义检索，返回最相关的正文片段。

                        适用场景：查定义、查概念、查某个知识点的具体内容、查案例。
                        概念定义、知识点、概念间关系或跨章节主题优先用 searchByGraph；
                        本工具可直接全库召回，或在其他工具结果不相关时换关键词重试。

                        返回：片段列表，每条只有 titlePath（标题路径）、sectionId（章节 ID）与 content（正文）。
                        需要整章正文时，把该条的 sectionId 传给 getChapterContent。
                        不要把任何 ID 写进给用户的回答，引用只用「《标题路径》」。
                        若返回条数为 0，说明教材中没有相关内容，不要编造，应如实告知用户。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("query", "检索用的关键词或问题，尽量保留原问题的核心名词")
                        .required("query")
                        .build())
                .build();
    }

    private static ToolExecutor searchContentExecutor(TextbookImportService service, HitReporter reporter) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                String query = args.getString("query");
                if (query == null || query.isBlank()) {
                    return "检索失败：query 不能为空。请重新调用并传入关键词。";
                }
                List<Map<String, Object>> hits = service.search(query, null, MAX_HITS);
                if (hits.isEmpty()) {
                    return "未检索到相关内容。教材中可能没有这个主题，请如实告知用户，不要编造。";
                }
                if (reporter != null) {
                    // 原始命中先交给调试面板，模型侧随后只保留精简字段
                    reporter.report("searchContent", hits);
                }
                return JSON.toJSONString(hits.stream().map(TextbookToolBuilder::compactHitForTool).toList());
            } catch (Exception e) {
                log.warn("searchContent 工具执行失败", e);
                return "检索失败：" + describeForTool(e) + "。可以换一种关键词重试，或改用其他工具。";
            }
        };
    }

    private static ToolSpecification searchByGraphSpec() {
        return ToolSpecification.builder()
                .name("searchByGraph")
                .description("""
                        问概念定义、知识点、概念间关系或跨章节主题时优先调用本工具。
                        先匹配图谱实体和一跳关系，定位关联章节子树，再语义召回正文；
                        图谱未命中或子树片段不足时自动补查全库，不以图谱命中作为硬门禁。

                        返回 mode、entities、relations、hits；entities 只含名称、描述、关联标题路径，
                        relations 只含 source、relation、target，hits 只含 titlePath、sectionId、content。
                        图谱描述仅为参考，正文以 hits 为准，不能把图谱推断当成教材原话。
                        需要整章正文时把 hits 的 sectionId 交给 getChapterContent；引用只用「《标题路径》」。
                        hits 为空时换关键词或改用其他工具，多次仍未找到则如实告知，不要编造。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("query", "检索关键词或问题，保留核心概念和关系词")
                        .required("query")
                        .build())
                .build();
    }

    private static ToolExecutor searchByGraphExecutor(TextbookImportService service, HitReporter reporter) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                String query = args.getString("query");
                if (query == null || query.isBlank()) return "检索失败：query 不能为空。请重新调用并传入关键词。";
                return JSON.toJSONString(service.searchByGraphForTool(query, MAX_HITS, reporter));
            } catch (Exception e) {
                log.warn("searchByGraph 工具执行失败", e);
                return "检索失败：" + describeForTool(e) + "。可以换关键词重试，或改用 searchContent。";
            }
        };
    }

    // ==================== getBookOutline：完整 Markdown 目录 ====================

    private static ToolSpecification getBookOutlineSpec() {
        return ToolSpecification.builder()
                .name("getBookOutline")
                .description("""
                        一次读取全书完整标题树，返回只有标题和缩进的 Markdown，不带 ID 或正文，无条数/深度截断。
                        用于查看全书结构、有哪些章节、定位某节属于哪个目录；同轮已有目录时直接复用。
                        栏目标题可能省略，但其正文仍可查询；编号沿用教材原文，不得自行编造章号。
                        需要正文时用 findSectionByTitle 传标题或父/子完整路径，拿到 sectionId 后再读 getChapterContent。
                        目录只能支持结构判断，不能据标题推测正文；返回为空时如实告知，不要编造目录。
                        """)
                .parameters(JsonObjectSchema.builder().build())
                .build();
    }

    private static ToolExecutor getBookOutlineExecutor(TextbookImportService service) {
        return (request, memoryId) -> {
            try {
                String markdown = service.bookOutlineForTool();
                return markdown.isBlank() ? "当前教材没有可展示的目录标题，不要编造目录。" : markdown;
            } catch (Exception e) {
                log.warn("getBookOutline 工具执行失败", e);
                return "读取全书目录失败：" + describeForTool(e) + "。请如实告知，不能将失败当成完整目录。";
            }
        };
    }

    // ==================== listOutline：保留既有实现，不再注册给模型 ====================

    private static ToolSpecification listOutlineSpec() {
        return ToolSpecification.builder()
                .name("listOutline")
                .description("""
                        查看教材的目录结构（章节标题），不返回正文。

                        - 不传 parentId：返回全书（或指定课时）的顶层章节及其直接子节点（两层），
                          也就是整本书的结构骨架；
                        - 传 parentId（某个 sectionId）：返回该章节的直接子节点，用于继续往下看。

                        适用场景：用户问「整本书的结构」「有哪些章节」「目录是什么」，
                        或需要先了解教材结构再决定检索哪个章节。

                        返回 {nodes, returned, total, truncated}，节点含 title、level、titlePath、sectionId、
                        lessonId 与 hasChildren：
                        - hasChildren 为 true 表示还有下级，把该 sectionId 作为 parentId 再调一次即可下钻；
                        - truncated 为 true 表示节点没有返回完，不得据此断言「本书只有这些章节」，
                          可按 lessonId 收窄、按 parentId 下钻或改用 findSectionByTitle 按名称定位；
                        - nodes 为空只表示当前条件下未找到目录节点，请检查筛选条件，不要编造目录。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("lessonId", "限定某个课时的业务ID，可选；不传则返回全部课时")
                        .addStringProperty("parentId",
                                "传入某个 sectionId 时只返回它的直接子节点，可选；不传则返回顶层及其直接子节点")
                        .build())
                .build();
    }

    private static ToolExecutor listOutlineExecutor(TextbookImportService service) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                Map<String, Object> outline = service.outlineNodesForTool(
                        args.getString("lessonId"), args.getString("parentId"), MAX_OUTLINE);
                return JSON.toJSONString(outline);
            } catch (Exception e) {
                log.warn("listOutline 工具执行失败", e);
                return "查询目录失败：" + describeForTool(e) + "。可以改用 searchContent 检索内容。";
            }
        };
    }

    // ==================== getChapterContent：读取指定章节正文 ====================

    private static ToolSpecification getChapterContentSpec() {
        return ToolSpecification.builder()
                .name("getChapterContent")
                .description("""
                        读取指定章节及全部子孙的正文。先用 findSectionByTitle 获取 sectionId，不要编造 ID。

                        不传 query：按文档顺序读取原始正文（不走向量检索，不重复重叠分片），每次最多12000字符。
                        返回 content、sources、coverage、offset、totalChars、truncated；
                        sources 只给每节的标题路径与 sectionId，要单独下钻某节时用；truncated=true 时，
                        用同一 sectionId 和 nextOffset 作为 offset 继续读取，不要传 query，直到所需正文读完。
                        coverage=partial 表示本次只给出部分正文，不能据此断言完整章节的内容或条目数量。

                        仅问该章节中某个主题时才传 query：在该子树内语义召回相关片段，返回 mode=search、hits，
                        coverage 恒为 partial，不支持 offset；这不是章节通读，不能当作完整总结依据。
                        未找到正文时如实告知，不要编造；顺序读取不依赖向量化状态。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("sectionId", "章节 ID，来自 findSectionByTitle 的候选")
                        .addStringProperty("query", "可选：只查该章节中某个主题时才传；通读或总结章节时不传")
                        .addIntegerProperty("offset", "可选：顺序读取的字符位置，默认0；续读必须使用上次返回的 nextOffset")
                        .required("sectionId")
                        .build())
                .build();
    }

    private static ToolExecutor getChapterContentExecutor(TextbookImportService service, HitReporter reporter) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                String sectionId = args.getString("sectionId");
                if (sectionId == null || sectionId.isBlank()) {
                    return "读取失败：sectionId 不能为空。请先用 findSectionByTitle 获取。";
                }
                String query = args.getString("query");
                Integer offset = args.getInteger("offset");
                Map<String, Object> content = service.getChapterContentForTool(
                        sectionId, query, MAX_HITS, offset == null ? 0 : offset, reporter);
                return JSON.toJSONString(compactChapterContentForTool(content));
            } catch (Exception e) {
                log.warn("getChapterContent 工具执行失败", e);
                return "读取章节失败：" + describeForTool(e) + "。请确认 sectionId 是否正确，或改用 searchContent。";
            }
        };
    }

    // ==================== getChapterEntities：读取章节关联的知识图谱 ====================

    private static ToolSpecification getChapterEntitiesSpec() {
        return ToolSpecification.builder()
                .name("getChapterEntities")
                .description("""
                        读取指定章节关联的知识图谱实体（只有实体，没有关系）。

                        适用场景：需要了解概念之间的关系、知识体系脉络时作为补充。
                        返回：实体列表，每条含 text、label 与 description。

                        重要：图谱中的实体描述可能是编者推断而非教材原文，回答时不得把推断
                        当作教材原话陈述；需要实体间关系时应说明本工具不提供关系，不要自行编造。
                        若图谱为空则说明该章节没有关联实体。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("sectionId", "章节 ID")
                        .required("sectionId")
                        .build())
                .build();
    }

    private static ToolExecutor getChapterEntitiesExecutor(TextbookImportService service) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                String sectionId = args.getString("sectionId");
                if (sectionId == null || sectionId.isBlank()) {
                    return "读取失败：sectionId 不能为空。";
                }
                List<Map<String, Object>> entities = service.getEntitiesForTool(sectionId);
                if (entities.isEmpty()) {
                    return "该章节没有关联的知识图谱实体，请直接依据教材正文回答。";
                }
                return JSON.toJSONString(compactEntitiesForTool(entities));
            } catch (Exception e) {
                log.warn("getChapterEntities 工具执行失败", e);
                return "读取图谱失败：" + describeForTool(e) + "。请直接依据教材正文回答。";
            }
        };
    }

    // ==================== findSectionByTitle：按标题定位章节 ====================

    private static ToolSpecification findSectionByTitleSpec() {
        return ToolSpecification.builder()
                .name("findSectionByTitle")
                .description("""
                        按目录原始标题或完整路径定位章节，返回候选 sectionId，不读取正文。

                        优先使用 getBookOutline 中的原始标题；重名时用「父标题 / 子标题」完整路径消歧。
                        进行编号/标点归一化、精确/包含/编辑距离匹配；confidence 是规则分数，不是概率。
                        返回 {candidates,matched,ambiguous,total,truncated}；候选含标题、路径与匹配方式。
                        ambiguous=true 时必须结合目录和上下文选择，不能盲选第一项；无法消歧时询问用户。

                        目录没有章号时不要自行把「第三章」当成第三个标题，应先查看完整目录定位实际标题。
                        candidates 为空时可改用 searchContent 按主题检索，或如实告知未找到该章节。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("keyword", "目录原始标题、关键词，或父标题 / 子标题完整路径")
                        .required("keyword")
                        .build())
                .build();
    }

    private static ToolExecutor findSectionByTitleExecutor(TextbookImportService service) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                String keyword = args.getString("keyword");
                if (keyword == null || keyword.isBlank()) {
                    return "查找失败：keyword 不能为空。";
                }
                return JSON.toJSONString(compactCandidatesForTool(service.resolveSectionsForTool(keyword, 5)));
            } catch (Exception e) {
                log.warn("findSectionByTitle 工具执行失败", e);
                return "查找章节失败：" + describeForTool(e) + "。可以改用 searchContent。";
            }
        };
    }

    /**
     * 把异常压缩成一句可读的说明。
     *
     * <p>异常 message 常常为 null（尤其是包装过 SQL 异常的运行时异常），
     * 只取 message 会得到「检索失败：null」这种无法定位问题的文本，
     * 因此这里回退到异常类名，并带上最内层原因。</p>
     */
    static String describeForTool(Exception e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        String type = root.getClass().getSimpleName();
        return (message == null || message.isBlank()) ? type : type + "：" + message;
    }

    /**
     * 压缩单条命中，只留下模型真正会用到的三个字段，并截断超长正文。
     *
     * <p>压缩前每条命中带 chunkId、sectionId、lessonId、ref、score 五个标识，
     * 一次 8 条就是四十个长串，模型会把它们和标题错配（实测出现过「标题 A + 章节 ID B」
     * 的串号引用），甚至把 sectionId 当成变量占位符回传。因此除了下钻必需的 sectionId，
     * 其余标识一律不进入模型上下文；调试面板需要的完整字段由 {@link HitReporter} 另路提供。</p>
     *
     * <p>服务层组装章节内容时也复用本方法，保证工具返回结构一致。</p>
     */
    public static Map<String, Object> compactHitForTool(Map<String, Object> hit) {
        Map<String, Object> compact = new LinkedHashMap<>();
        compact.put("titlePath", hit.get("titlePath"));
        // sectionId 是下钻 getChapterContent 的唯一凭据，其余标识模型都用不到
        compact.put("sectionId", hit.get("sectionId"));
        Object content = hit.get("content");
        if (content instanceof String text) {
            // MySQL 分片保留了 {data-hash="..."} 锚点，但模型只需正文，这里剥离后再截断。
            String cleaned = TextbookParser.stripDataHash(text);
            compact.put("content", cleaned.length() > MAX_CONTENT_CHARS
                    ? cleaned.substring(0, MAX_CONTENT_CHARS) + "…（已截断）" : cleaned);
        } else {
            compact.put("content", content);
        }
        return compact;
    }

    /**
     * 只保留分片标识，供 SSE 调试事件回传。
     *
     * <p>调试面板只需要看出「命中了哪个分片」，正文由按 id 查询详情的接口按需拉取，
     * 因此这里不带 content，避免 SSE 事件过大。</p>
     */
    public static Map<String, Object> identifyHit(Map<String, Object> hit) {
        Map<String, Object> identity = new LinkedHashMap<>();
        identity.put("importId", hit.get("importId"));
        identity.put("chunkId", hit.get("chunkId"));
        identity.put("sectionId", hit.get("sectionId"));
        identity.put("titlePath", hit.get("titlePath"));
        identity.put("lessonRecordId", hit.get("lessonRecordId"));
        identity.put("textbookId", hit.get("textbookId"));
        identity.put("unitId", hit.get("unitId"));
        identity.put("lessonId", hit.get("lessonId"));
        identity.put("ref", hit.get("ref"));
        identity.put("score", hit.get("score"));
        return identity;
    }

    /**
     * 压缩 findSectionByTitle 的返回，候选里只留标题、路径与匹配方式。
     *
     * <p>候选原本还带 lessonId：模型既没有任何工具能按课时筛选（listOutline 已不注册），
     * 也无法把课时号写进引用，留着只会和 sectionId 混在一起被抄进回答。</p>
     */
    public static Map<String, Object> compactCandidatesForTool(Map<String, Object> resolved) {
        if (resolved == null) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>(resolved);
        if (resolved.get("candidates") instanceof List<?> candidates) {
            List<Map<String, Object>> compact = new ArrayList<>();
            for (Object item : candidates) {
                if (!(item instanceof Map<?, ?> candidate)) continue;
                Map<String, Object> one = new LinkedHashMap<>();
                // sectionId 是继续读正文的凭据，必须留着
                one.put("sectionId", candidate.get("sectionId"));
                one.put("title", candidate.get("title"));
                one.put("titlePath", candidate.get("titlePath"));
                one.put("confidence", candidate.get("confidence"));
                one.put("resolvedBy", candidate.get("resolvedBy"));
                compact.add(one);
            }
            result.put("candidates", compact);
        }
        return result;
    }

    /**
     * 压缩顺序读取章节正文时的 sources，只留每节的标题路径与章节 ID。
     *
     * <p>一次读 12000 字符可能跨十几节，每节都带 lessonId 就是十几个雪花号，
     * 而模型唯一能用上的是 sectionId（要单独下钻某一节时传给 getChapterContent）。</p>
     */
    public static Map<String, Object> compactChapterContentForTool(Map<String, Object> content) {
        if (content == null) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>(content);
        if (content.get("sources") instanceof List<?> sources) {
            List<Map<String, Object>> compact = new ArrayList<>();
            for (Object item : sources) {
                if (!(item instanceof Map<?, ?> source)) continue;
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("sectionId", source.get("sectionId"));
                one.put("titlePath", source.get("titlePath"));
                compact.add(one);
            }
            result.put("sources", compact);
        }
        return result;
    }

    /**
     * 压缩图谱实体，只留可读的 text、label、description。
     *
     * <p>entityId 是 32 位 hex、status 是查询条件里的常量（恒为 matched）、code 图谱里根本没有，
     * 三者都不带来任何模型可用信息，却是每实体固定几十个字符的噪音。</p>
     */
    public static List<Map<String, Object>> compactEntitiesForTool(List<Map<String, Object>> entities) {
        if (entities == null) return List.of();
        List<Map<String, Object>> compact = new ArrayList<>();
        for (Map<String, Object> entity : entities) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("text", entity.get("text"));
            one.put("label", entity.get("label"));
            Object description = entity.get("description");
            if (description != null && !String.valueOf(description).isBlank()) {
                one.put("description", description);
            }
            compact.add(one);
        }
        return compact;
    }
}
