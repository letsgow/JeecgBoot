package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TextbookIntentClassifierTest {

    @Test
    void routesChapterReferencesToChapterCategory() {
        assertEquals(TextbookIntentClassifier.Category.CHAPTER,
                TextbookIntentClassifier.categoryOf("第三章讲了什么？"));
        assertEquals(TextbookIntentClassifier.Category.CHAPTER,
                TextbookIntentClassifier.categoryOf("这一章的主要内容"));
        assertEquals(TextbookIntentClassifier.Category.CHAPTER,
                TextbookIntentClassifier.categoryOf("第 2 节的要点"));
        assertEquals(TextbookIntentClassifier.Category.CHAPTER,
                TextbookIntentClassifier.categoryOf("当前章节总结一下"));
    }

    @Test
    void chapterWinsOverLocalWording() {
        // 「是什么」是局部线索，但明确指向某一章时仍按章节问题处理。
        assertEquals(TextbookIntentClassifier.Category.CHAPTER,
                TextbookIntentClassifier.categoryOf("第一章是什么内容"));
    }

    @Test
    void routesGlobalQuestionsToGlobalCategory() {
        assertEquals(TextbookIntentClassifier.Category.GLOBAL,
                TextbookIntentClassifier.categoryOf("整本书的知识结构是怎样的"));
        assertEquals(TextbookIntentClassifier.Category.GLOBAL,
                TextbookIntentClassifier.categoryOf("这本书一共讲了哪些主题"));
        assertEquals(TextbookIntentClassifier.Category.GLOBAL,
                TextbookIntentClassifier.categoryOf("给我一个全书概览"));
    }

    @Test
    void routesDefinitionQuestionsToLocalFact() {
        assertEquals(TextbookIntentClassifier.Category.LOCAL_FACT,
                TextbookIntentClassifier.categoryOf("孤僻的定义是什么"));
        assertEquals(TextbookIntentClassifier.Category.LOCAL_FACT,
                TextbookIntentClassifier.categoryOf("怎么理解心理健康"));
    }

    @Test
    void fallsBackToGeneralWhenNoCueMatches() {
        assertEquals(TextbookIntentClassifier.Category.GENERAL,
                TextbookIntentClassifier.categoryOf("嗯"));
        assertEquals(TextbookIntentClassifier.Category.GENERAL,
                TextbookIntentClassifier.categoryOf(null));
        assertEquals(TextbookIntentClassifier.Category.GENERAL,
                TextbookIntentClassifier.categoryOf("   "));
    }

    @Test
    void extractsChapterReferenceText() {
        assertEquals("第三章", TextbookIntentClassifier.extractChapterReference("第三章讲了什么？"));
        // 指示代词没有实际章节名，兼容方法返回 null，避免拿去匹配标题。
        assertNull(TextbookIntentClassifier.extractChapterReference("这一章的主要内容"));
        assertNull(TextbookIntentClassifier.extractChapterReference("孤僻的定义是什么"));
    }

    @Test
    void distinguishesExplicitReferenceFromDeicticPronoun() {
        var explicit = TextbookIntentClassifier.parseChapterReference("第三章讲了什么？");
        assertEquals(TextbookIntentClassifier.ChapterReferenceType.EXPLICIT, explicit.type());
        assertEquals("第三章", explicit.text());

        var deictic = TextbookIntentClassifier.parseChapterReference("这一章讲了什么");
        assertEquals(TextbookIntentClassifier.ChapterReferenceType.DEICTIC, deictic.type());
        assertEquals("这一章", deictic.text());

        var deicticSection = TextbookIntentClassifier.parseChapterReference("本节的重点");
        assertEquals(TextbookIntentClassifier.ChapterReferenceType.DEICTIC, deicticSection.type());

        var none = TextbookIntentClassifier.parseChapterReference("孤僻的定义是什么");
        assertEquals(TextbookIntentClassifier.ChapterReferenceType.NONE, none.type());
        assertNull(none.text());
    }

    @Test
    void explicitReferenceWinsWhenBothPatternsPresent() {
        // 同时出现「第三章」和「这一章」时，优先采用可定位的明确引用。
        var reference = TextbookIntentClassifier.parseChapterReference("第三章和这一章的区别");
        assertEquals(TextbookIntentClassifier.ChapterReferenceType.EXPLICIT, reference.type());
        assertEquals("第三章", reference.text());
    }

    @Test
    void classificationExposesChapterReferenceType() {
        assertEquals("EXPLICIT", TextbookIntentClassifier.classify("第三章讲了什么？").get("chapterReferenceType"));
        assertEquals("DEICTIC", TextbookIntentClassifier.classify("这一章讲了什么").get("chapterReferenceType"));
        assertEquals("NONE", TextbookIntentClassifier.classify("孤僻的定义是什么").get("chapterReferenceType"));
        assertEquals("NONE", TextbookIntentClassifier.classify("整本书的知识结构").get("chapterReferenceType"));
    }

    @Test
    void deicticPronounRoutesToChapterCategory() {
        assertEquals(TextbookIntentClassifier.Category.CHAPTER,
                TextbookIntentClassifier.categoryOf("本节的重点是什么"));
        assertEquals(TextbookIntentClassifier.Category.CHAPTER,
                TextbookIntentClassifier.categoryOf("当前章节总结一下"));
    }

    @Test
    void classificationResultCarriesDebugFlags() {
        var result = TextbookIntentClassifier.classify("第三章讲了什么？");
        assertEquals("CHAPTER", result.get("category"));
        assertEquals(Boolean.TRUE, result.get("chapter"));
        assertTrue(String.valueOf(result.get("reason")).contains("章节线索"));
    }
}
