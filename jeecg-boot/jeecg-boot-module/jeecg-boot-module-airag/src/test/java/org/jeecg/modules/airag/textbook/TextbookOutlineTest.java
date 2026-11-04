package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TextbookOutlineTest {
    @Test
    void rendersAllNodesWithActualParentDepthWithoutIdsOrArtificialChapterNumbers() {
        List<TextbookOutline.Entry> entries = new ArrayList<>();
        entries.add(entry("root", null, "认识心理健康", "认识心理健康", 2));
        entries.add(entry("child", "root", "四、大学生心理健康标准", "认识心理健康 / 四、大学生心理健康标准", 5));
        for (int i = 0; i < 80; i++) {
            entries.add(entry("leaf-" + i, "child", "标准" + i, "认识心理健康 / 四、大学生心理健康标准 / 标准" + i, 6));
        }

        String markdown = TextbookOutline.render(entries);

        assertEquals(82, markdown.lines().count());
        assertTrue(markdown.startsWith("- 认识心理健康\n  - 四、大学生心理健康标准\n    - 标准0\n"));
        assertTrue(markdown.endsWith("    - 标准79\n"), "不能沿用40或60条截断");
        assertFalse(markdown.contains("leaf-"));
        assertFalse(markdown.contains("sectionId"));
        assertFalse(markdown.contains("01-04"), "不得把显示顺序编成教材章号");
    }

    @Test
    void hidesOnlyColumnHeadingsAndPromotesTheirChildren() {
        List<TextbookOutline.Entry> entries = List.of(
                entry("intro", null, "导言", "导言", 0),
                entry("root", null, "认识心理健康", "认识心理健康", 2),
                entry("goals", "root", "任务目标：", "认识心理健康 / 任务目标：", 4),
                entry("child", "goals", "知识目标", "认识心理健康 / 任务目标： / 知识目标", 5),
                entry("project", null, "【项目描述】", "【项目描述】", 3));

        assertEquals("- 认识心理健康\n  - 知识目标\n", TextbookOutline.render(entries));
        Map<String, Object> resolved = TextbookOutline.resolve(entries, "认识心理健康 / 知识目标", 5);
        assertEquals("child", candidates(resolved).get(0).get("sectionId"));
        assertEquals(true, resolved.get("matched"));
        assertEquals("root", candidates(TextbookOutline.resolve(entries, "认识心理健康", 5)).get(0).get("sectionId"));
        assertEquals(true, TextbookOutline.resolve(entries, "认识心理健康", 5).get("matched"),
                "隐藏栏目不能借用父路径成为父目录的同分候选");
        assertEquals("goals", candidates(TextbookOutline.resolve(entries, "任务目标", 5)).get(0).get("sectionId"),
                "栏目只在目录展示时隐藏，仍应能定位和读取");
    }

    @Test
    void duplicateTitlesStayAmbiguousEvenWhenOnlyOneCandidateIsReturned() {
        List<TextbookOutline.Entry> entries = definitions();
        Map<String, Object> result = TextbookOutline.resolve(entries, "（一）定义", 1);

        assertEquals(false, result.get("matched"));
        assertEquals(true, result.get("ambiguous"));
        assertEquals(2, result.get("total"));
        assertEquals(true, result.get("truncated"));
        assertEquals(1, candidates(result).size());
    }

    @Test
    void fullPathDisambiguatesAndNormalizesNumberingAndPunctuation() {
        Map<String, Object> result = TextbookOutline.resolve(definitions(), "情绪 ＞ (一) 定义", 5);

        assertEquals(true, result.get("matched"));
        assertEquals(false, result.get("ambiguous"));
        assertEquals("emotion-definition", candidates(result).get(0).get("sectionId"));
        assertEquals("path", candidates(result).get(0).get("resolvedBy"));
    }

    @Test
    void fuzzyMatchReturnsAWeakCandidateRatherThanPretendingToResolveReliably() {
        var entries = List.of(entry("standard", null, "大学生心理健康标准", "大学生心理健康标准", 2));
        Map<String, Object> result = TextbookOutline.resolve(entries, "大学生心里健康标准", 5);

        assertEquals("standard", candidates(result).get(0).get("sectionId"));
        assertEquals("fuzzy", candidates(result).get(0).get("resolvedBy"));
        assertEquals(false, result.get("matched"));
        assertEquals(true, result.get("ambiguous"));
        assertTrue(candidates(TextbookOutline.resolve(entries, "第三章", 5)).isEmpty(),
                "教材无章号时不得把第三个标题当第三章");
        assertTrue(candidates(TextbookOutline.resolve(entries, "量子力学", 5)).isEmpty());
    }

    @Test
    void identicalPathsInDifferentLessonsAreNotSilentlyMerged() {
        var entries = List.of(entry("one", null, "心理学", "心理学", 2),
                new TextbookOutline.Entry("two", null, "心理学", "心理学", "other-lesson", 2));
        Map<String, Object> result = TextbookOutline.resolve(entries, "心理学", 5);

        assertEquals(2, candidates(result).size());
        assertEquals(true, result.get("ambiguous"));
        assertEquals("other-lesson", candidates(result).get(1).get("lessonId"));
    }

    @Test
    void emptyOutlineInvalidReferencesAndBrokenTreesAreExplicit() {
        assertEquals("", TextbookOutline.render(List.of()));
        assertEquals(false, TextbookOutline.resolve(List.of(), "健康", 5).get("matched"));
        assertThrows(IllegalArgumentException.class, () -> TextbookOutline.resolve(List.of(), "  ", 5));
        assertThrows(IllegalArgumentException.class, () -> TextbookOutline.resolve(List.of(), "。！", 5));
        assertThrows(IllegalStateException.class, () -> TextbookOutline.render(List.of(
                entry("one", "two", "甲", "甲", 2), entry("two", "one", "乙", "乙", 3))));
    }

    private static List<TextbookOutline.Entry> definitions() {
        return List.of(entry("personality", null, "个性", "个性", 2),
                entry("personality-definition", "personality", "（一）定义", "个性 / （一）定义", 4),
                entry("emotion", null, "情绪", "情绪", 2),
                entry("emotion-definition", "emotion", "（一）定义", "情绪 / （一）定义", 4));
    }

    private static TextbookOutline.Entry entry(String id, String parent, String title, String path, int level) {
        return new TextbookOutline.Entry(id, parent, title, path, "lesson-1", level);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> candidates(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("candidates");
    }
}
