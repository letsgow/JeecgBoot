package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.tool.ToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.jeecg.modules.airag.textbook.TextbookQueryService;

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
     * 构建教材检索工具集。
     *
     * @param service 教材服务，提供检索与查询能力
     * @return 工具规格到执行器的映射，可直接放入 {@code AIChatParams.setTools}
     */
    public static Map<ToolSpecification, ToolExecutor> buildTools(TextbookImportService service) {
        Map<ToolSpecification, ToolExecutor> tools = new LinkedHashMap<>();
        tools.put(searchContentSpec(), searchContentExecutor(service));
        tools.put(listOutlineSpec(), listOutlineExecutor(service));
        tools.put(getChapterContentSpec(), getChapterContentExecutor(service));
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
                        这是最常用的检索工具；不确定该用哪个工具时优先用它。

                        返回：片段列表，每条含标题路径、正文内容、相似度与定位信息。
                        若返回条数为 0，说明教材中没有相关内容，不要编造，应如实告知用户。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("query", "检索用的关键词或问题，尽量保留原问题的核心名词")
                        .required("query")
                        .build())
                .build();
    }

    private static ToolExecutor searchContentExecutor(TextbookImportService service) {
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
                return JSON.toJSONString(hits.stream().map(TextbookToolBuilder::compactHitForTool).toList());
            } catch (Exception e) {
                log.warn("searchContent 工具执行失败", e);
                return "检索失败：" + describeForTool(e) + "。可以换一种关键词重试，或改用其他工具。";
            }
        };
    }

    // ==================== listOutline：查看目录结构 ====================

    private static ToolSpecification listOutlineSpec() {
        return ToolSpecification.builder()
                .name("listOutline")
                .description("""
                        查看教材的目录结构（章节标题层级），不返回正文。

                        适用场景：用户问「整本书的结构」「有哪些章节」「目录是什么」；
                        或需要先了解教材结构再决定检索哪个章节。

                        返回：章节列表，每条含章节标题、层级、标题路径与 sectionId。
                        拿到 sectionId 后可用 getChapterContent 读取该章节正文。
                        若返回为空，说明教材尚未导入，如实告知用户，不要编造目录。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("lessonId", "限定某个课时的业务ID，可选；不传则返回全部课时")
                        .addStringProperty("parentId", "限定某个章节下的子节点，可选；传入 sectionId")
                        .build())
                .build();
    }

    private static ToolExecutor listOutlineExecutor(TextbookImportService service) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                List<Map<String, Object>> outline = service.listOutlineForTool(
                        args.getString("lessonId"), args.getString("parentId"), MAX_OUTLINE);
                if (outline.isEmpty()) {
                    return "没有找到目录节点。请确认教材是否已导入。";
                }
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
                        读取指定章节的正文内容（含其所有子章节）。

                        适用场景：用户明确问某一章/某一节讲了什么，且你已经通过
                        listOutline 或 findSectionByTitle 拿到了 sectionId。

                        注意：章级标题节点自身正文往往很短，真正的正文在子章节里，
                        本工具会自动按整棵子树召回，因此章节问题应该用它而不是 searchContent。
                        若返回的片段为空，说明该章节尚未向量化，改用 searchContent 按内容检索。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("sectionId", "章节 ID，来自 listOutline 或 findSectionByTitle 的返回")
                        .addStringProperty("query", "可选：在该章节范围内做语义检索的关键词；不传则返回章节开头内容")
                        .required("sectionId")
                        .build())
                .build();
    }

    private static ToolExecutor getChapterContentExecutor(TextbookImportService service) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                String sectionId = args.getString("sectionId");
                if (sectionId == null || sectionId.isBlank()) {
                    return "读取失败：sectionId 不能为空。请先用 listOutline 或 findSectionByTitle 获取。";
                }
                String query = args.getString("query");
                // 有 query 时在该章节子树内做语义召回，否则直接读章节正文
                Map<String, Object> content = service.getChapterContentForTool(sectionId, query, MAX_HITS);
                return JSON.toJSONString(content);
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
                        读取指定章节关联的知识图谱实体与关系。

                        适用场景：需要了解概念之间的关系、知识体系脉络时作为补充。

                        重要：图谱中的关系可能是编者推断而非教材原文，回答时不得把推断
                        当作教材原话陈述；若图谱为空则说明该章节没有关联实体。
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
                return JSON.toJSONString(entities);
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
                        按章节标题关键词查找章节，返回匹配的章节及其 sectionId。

                        适用场景：用户直接说出章节名（如「认识心理健康」「孤僻VS孤独」），
                        或说出章节编号（如「第一章」「第二节」）时，先用本工具定位。

                        返回：匹配的章节列表，每条含标题、标题路径与 sectionId。
                        若返回为空，说明没有匹配的章节，此时应改用 searchContent 按内容检索，
                        或如实告知用户未找到该章节。
                        """)
                .parameters(JsonObjectSchema.builder()
                        .addStringProperty("keyword", "章节标题关键词或章节编号")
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
                List<Map<String, Object>> sections = service.findSectionsForTool(keyword, MAX_OUTLINE);
                if (sections.isEmpty()) {
                    return "没有找到标题匹配的章节。可以改用 searchContent 按内容检索，"
                            + "或改用 listOutline 查看完整目录。";
                }
                return JSON.toJSONString(sections);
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
     * 压缩单条命中，去掉模型用不到的内部字段，并截断超长正文。
     *
     * <p>服务层组装章节内容时也复用本方法，保证工具返回结构一致。</p>
     */
    public static Map<String, Object> compactHitForTool(Map<String, Object> hit) {
        Map<String, Object> compact = new LinkedHashMap<>();
        // chunkId 是分片的唯一标识：模型用不到（可忽略），但 SSE 的 tool 事件要靠它
        // 认出「这是分片」并把标识回传给调试面板，因此必须保留。
        compact.put("chunkId", hit.get("chunkId"));
        compact.put("titlePath", hit.get("titlePath"));
        compact.put("sectionId", hit.get("sectionId"));
        compact.put("lessonId", hit.get("lessonId"));
        compact.put("dataHash", hit.get("dataHash"));
        compact.put("score", hit.get("score"));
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
        identity.put("chunkId", hit.get("chunkId"));
        identity.put("sectionId", hit.get("sectionId"));
        identity.put("titlePath", hit.get("titlePath"));
        identity.put("lessonId", hit.get("lessonId"));
        identity.put("dataHash", hit.get("dataHash"));
        identity.put("score", hit.get("score"));
        return identity;
    }
}
