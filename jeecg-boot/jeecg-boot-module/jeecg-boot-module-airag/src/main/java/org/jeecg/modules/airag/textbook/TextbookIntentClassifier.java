package org.jeecg.modules.airag.textbook;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 教材问题的规则意图分类。
 *
 * <p>规则优先，不确定时返回 {@link Category#GENERAL} 走通用检索兜底，不强行路由到图谱。
 * 分类结果只决定「优先用哪些工具」，不决定最终答案。</p>
 */
public final class TextbookIntentClassifier {

    public enum Category {
        /** 局部事实：定义、含义、某个具体知识点。 */
        LOCAL_FACT,
        /** 章节问题：这一章、第几节、某一课。 */
        CHAPTER,
        /** 全局问题：整本书、知识结构、整体概览。 */
        GLOBAL,
        /** 无法判断，走通用检索。 */
        GENERAL
    }

    /** 章节引用类型：明确引用可直接匹配标题，指示代词必须结合阅读位置。 */
    public enum ChapterReferenceType {
        /** 第X章、第2节 —— 可用标题匹配定位。 */
        EXPLICIT,
        /** 这一章、本节、当前章节 —— 代词，需要阅读位置。 */
        DEICTIC,
        /** 未出现章节引用。 */
        NONE
    }

    /** 解析出的章节引用及其类型。 */
    public record ChapterReference(String text, ChapterReferenceType type) { }

    /** 明确引用：第X章/节/课/讲/篇/单元，可用于标题匹配。 */
    private static final Pattern EXPLICIT_CHAPTER = Pattern.compile(
            "第\\s*[零〇一二两三四五六七八九十百千万\\d]{1,8}\\s*(?:章|节|课|讲|篇|单元)");

    /** 指示代词：这一章/本节/当前章节等，必须结合阅读位置才能定位。 */
    private static final Pattern DEICTIC_CHAPTER = Pattern.compile(
            "(?:这一|那一|哪一|本)(?:章|节|课|讲|篇|单元)|(?:当前|现在)(?:章|节|课)");
    /** 全局线索。 */
    private static final Pattern GLOBAL = Pattern.compile(
            "(?:整本|全书|整部|这本书|這本書|本书|全篇|通篇|知识结构|知识体系|整体|概览|目录|大纲|框架|都有哪些|一共|总共)");
    /** 局部事实线索。 */
    private static final Pattern LOCAL = Pattern.compile(
            "(?:是什么|什麼|定义|含义|含义是|概念|是什么意思|怎么理解|如何理解|解释一下|指的是|包括什么|有哪些特点)");

    private TextbookIntentClassifier() {
    }

    /** 分类并返回命中的线索，便于调试与验证。 */
    public static Map<String, Object> classify(String question) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (question == null || question.isBlank()) {
            result.put("category", Category.GENERAL.name());
            result.put("reason", "空问题");
            return result;
        }
        String text = java.text.Normalizer.normalize(question, java.text.Normalizer.Form.NFKC).trim();
        Matcher chapter = EXPLICIT_CHAPTER.matcher(text);
        Matcher deictic = DEICTIC_CHAPTER.matcher(text);
        Matcher global = GLOBAL.matcher(text);
        Matcher local = LOCAL.matcher(text);
        boolean hasChapter = chapter.find();
        boolean hasDeictic = deictic.find();
        boolean hasGlobal = global.find();
        boolean hasLocal = local.find();

        Category category;
        String reason;
        String chapterReferenceType;
        // 章节线索优先级最高：明确指向某一章时，即使同时出现「是什么」也按章节问题处理。
        if (hasChapter) {
            category = Category.CHAPTER;
            chapterReferenceType = ChapterReferenceType.EXPLICIT.name();
            reason = "命中章节线索：" + chapter.group();
        } else if (hasDeictic) {
            category = Category.CHAPTER;
            chapterReferenceType = ChapterReferenceType.DEICTIC.name();
            reason = "命中章节指示代词：" + deictic.group();
        } else if (hasGlobal) {
            category = Category.GLOBAL;
            chapterReferenceType = ChapterReferenceType.NONE.name();
            reason = "命中全局线索：" + global.group();
        } else if (hasLocal) {
            category = Category.LOCAL_FACT;
            chapterReferenceType = ChapterReferenceType.NONE.name();
            reason = "命中局部线索：" + local.group();
        } else {
            category = Category.GENERAL;
            chapterReferenceType = ChapterReferenceType.NONE.name();
            reason = "无明确线索，走通用检索";
        }
        result.put("category", category.name());
        result.put("reason", reason);
        result.put("chapter", hasChapter);
        result.put("chapterReferenceType", chapterReferenceType);
        result.put("global", hasGlobal);
        result.put("local", hasLocal);
        return result;
    }

    /** 便捷方法：只要分类结果。 */
    public static Category categoryOf(String question) {
        return Category.valueOf((String) classify(question).get("category"));
    }

    /**
     * 解析章节引用：优先返回明确引用，其次返回指示代词。
     *
     * <p>明确引用可直接用于标题匹配；指示代词没有实际章节名，
     * 必须结合阅读位置才能定位，不能拿去匹配标题。</p>
     */
    public static ChapterReference parseChapterReference(String question) {
        if (question == null || question.isBlank()) {
            return new ChapterReference(null, ChapterReferenceType.NONE);
        }
        String text = java.text.Normalizer.normalize(question, java.text.Normalizer.Form.NFKC);
        Matcher explicit = EXPLICIT_CHAPTER.matcher(text);
        if (explicit.find()) {
            return new ChapterReference(explicit.group(), ChapterReferenceType.EXPLICIT);
        }
        Matcher deictic = DEICTIC_CHAPTER.matcher(text);
        if (deictic.find()) {
            return new ChapterReference(deictic.group(), ChapterReferenceType.DEICTIC);
        }
        return new ChapterReference(null, ChapterReferenceType.NONE);
    }

    /**
     * 兼容方法：仅返回明确引用的文本。
     *
     * <p>指示代词会返回 null，避免调用方拿「这一章」去匹配标题。
     * 新代码请使用 {@link #parseChapterReference(String)}。</p>
     */
    public static String extractChapterReference(String question) {
        ChapterReference reference = parseChapterReference(question);
        return reference.type() == ChapterReferenceType.EXPLICIT ? reference.text() : null;
    }
}
