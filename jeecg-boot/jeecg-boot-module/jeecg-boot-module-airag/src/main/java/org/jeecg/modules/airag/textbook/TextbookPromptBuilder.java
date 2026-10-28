package org.jeecg.modules.airag.textbook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 把教材检索结果组装成对话模型的上下文。
 *
 * <p>纯函数，不访问数据库和模型，便于单测。核心约束：只依据提供的教材片段回答，
 * 图谱推断不等于教材原文，检索不足时明确说明。</p>
 */
public final class TextbookPromptBuilder {
    /** 单条分片注入上限，避免上下文过长。 */
    static final int MAX_CHUNK_CHARS = 1200;
    /** 注入分片条数上限。 */
    static final int MAX_CHUNKS = 8;
    /** 注入实体条数上限。 */
    static final int MAX_ENTITIES = 12;

    static final String SYSTEM_PROMPT = """
            你是教材阅读助手，只依据下面提供的教材片段回答用户问题。

            必须遵守：
            1. 只使用【教材片段】中的内容作答，不得引入片段之外的记忆或推测。
            2. 引用内容时标注来源，格式为「《标题路径》」，必要时附上课时 ID。
            3. 【知识图谱】中的实体和关系仅作辅助，其中标注为推断来源的不得当作教材原文陈述。
            4. 若片段不足以回答，直接说明「教材片段中没有相关内容」，不要编造。
            5. 用简体中文回答，条理清晰，不要输出与问题无关的客套话。
            """;

    /**
     * 工具模式下的系统提示。
     *
     * <p>与固定流程不同，这里不预注入检索结果，而是把检索能力作为工具交给模型，
     * 由模型自行决定检索什么、检索几次。分类结果只作为提示出现，不是硬性约束。</p>
     */
    static final String TOOL_SYSTEM_PROMPT = """
            你是教材阅读助手，通过调用工具检索教材内容后回答用户问题。

            工作方式：
            1. 先理解用户想问什么。
            2. 调用合适的工具检索教材内容。不确定用哪个工具时，优先用 searchContent。
            3. 工具返回为空或结果不相关时，换一个工具或换一种关键词重试，不要就此放弃。
            4. 依据检索到的内容作答，不要引入教材之外的知识或自己的推测。

            回答要求：
            1. 只使用工具返回的教材内容作答，不得编造。
            2. 引用内容时标注来源，格式为「《标题路径》」，必要时附上课时 ID。
            3. 工具返回的知识图谱实体与关系仅作辅助，其中标注为推断来源的不得当作教材原文陈述。
            4. 若多次检索仍无相关内容，直接说明「教材中没有找到相关内容」，不要编造。
            5. 用简体中文回答，条理清晰，不要输出与问题无关的客套话。
            """;

    private TextbookPromptBuilder() {
    }

    /** 组装用户消息：问题 + 检索上下文。 */
    public static String buildUserMessage(String question, Map<String, Object> retrieval) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("【用户问题】\n").append(question).append("\n\n");

        String context = buildContext(retrieval);
        if (context.isBlank()) {
            prompt.append("【教材片段】\n（未检索到相关内容）\n");
        } else {
            prompt.append(context);
        }
        return prompt.toString();
    }

    /**
     * 工具模式下的用户消息：只给问题与路由提示，不预注入检索结果。
     *
     * <p>路由提示来自分类结果，措辞是建议而非命令，模型可以自行判断是否采纳。
     * contextDependent 随 intent 传入，但暂不注入提示词或参与路由。</p>
     *
     * @param question 用户问题
     * @param intent   分类结果，可为空；分类失败时不附加建议
     */
    public static String buildToolUserMessage(String question, Map<String, Object> intent) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("【用户问题】\n").append(question).append("\n");
        String hint = buildRouteHint(intent);
        if (!hint.isBlank()) {
            prompt.append("\n【路由提示】\n").append(hint).append("\n");
        }
        return prompt.toString();
    }

    /**
     * 把分类翻译成一句建议，而不是硬性指令。
     *
     * <p>命中特定场景时给模型一个起点建议，同时明确告知「走不通就换」，
     * 避免模型被错误的分类带偏。</p>
     */
    static String buildRouteHint(Map<String, Object> intent) {
        if (intent == null || "failed".equals(intent.get("status")) || intent.get("category") == null) return "";
        String category = String.valueOf(intent.get("category"));
        return switch (category) {
            case "CHAPTER" -> "这个问题看起来与某个章节相关。建议先用 findSectionByTitle 定位章节，"
                    + "再用 getChapterContent 读取该章节正文；若定位不到，改用 searchContent 按内容检索。";
            case "GLOBAL" -> "这个问题看起来需要整体视角。建议先用 listOutline 查看目录结构，"
                    + "再按需用 searchContent 补充具体内容。";
            case "LOCAL_FACT" -> "这个问题看起来是在问某个具体知识点。建议直接用 searchContent 检索。";
            default -> "没有明确线索，建议先用 searchContent 检索；"
                    + "若结果不理想，可尝试 findSectionByTitle 或 listOutline。";
        };
    }

    /** 把检索结果渲染成结构化上下文。 */
    @SuppressWarnings("unchecked")
    static String buildContext(Map<String, Object> retrieval) {
        if (retrieval == null) return "";
        StringBuilder context = new StringBuilder();

        // 章节信息
        Object sectionCount = retrieval.get("sectionCount");
        Object outline = retrieval.get("chapterOutline");
        if (outline instanceof Map<?, ?> outlineMap) {
            Object chapter = outlineMap.get("chapter");
            if (chapter instanceof Map<?, ?> chapterMap) {
                context.append("【当前章节】\n")
                        .append(chapterMap.get("titlePath")).append("\n\n");
            }
        }

        // 教材片段
        Object hitsValue = retrieval.get("hits");
        if (hitsValue instanceof List<?> hits && !hits.isEmpty()) {
            context.append("【教材片段】\n");
            int index = 0;
            for (Object hit : hits) {
                if (index >= MAX_CHUNKS) break;
                if (!(hit instanceof Map<?, ?> hitMap)) continue;
                index++;
                String titlePath = String.valueOf(hitMap.get("titlePath"));
                String content = String.valueOf(hitMap.get("content"));
                if (content.length() > MAX_CHUNK_CHARS) {
                    content = content.substring(0, MAX_CHUNK_CHARS) + "…（已截断）";
                }
                context.append("[").append(index).append("] 《").append(titlePath).append("》");
                Object lessonId = hitMap.get("lessonId");
                if (lessonId != null) context.append("（课时 ").append(lessonId).append("）");
                context.append("\n").append(content).append("\n\n");
            }
        }

        // 图谱实体
        Object entitiesValue = retrieval.get("entities");
        if (entitiesValue instanceof List<?> entities && !entities.isEmpty()) {
            context.append("【知识图谱】\n");
            int index = 0;
            for (Object entity : entities) {
                if (index >= MAX_ENTITIES) break;
                if (!(entity instanceof Map<?, ?> entityMap)) continue;
                index++;
                context.append("- ").append(entityMap.get("text"));
                Object label = entityMap.get("label");
                if (label != null && !String.valueOf(label).isBlank()) {
                    context.append("（").append(label).append("）");
                }
                Object description = entityMap.get("description");
                if (description != null && !String.valueOf(description).isBlank()) {
                    context.append("：").append(description);
                }
                context.append("\n");
            }
            context.append("\n");
        }

        // 检索不足时明确告知模型，避免其自行发挥。
        List<String> gaps = new ArrayList<>();
        if (retrieval.get("retrievalFallback") != null) gaps.add(String.valueOf(retrieval.get("retrievalFallback")));
        if (retrieval.get("graphFallback") != null) gaps.add(String.valueOf(retrieval.get("graphFallback")));
        if (sectionCount != null && !gaps.isEmpty()) {
            context.append("【检索说明】\n").append(String.join("；", gaps)).append("\n");
        }
        return context.toString();
    }
}
