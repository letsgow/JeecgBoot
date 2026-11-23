package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TextbookRecallEvalTest {
    @TempDir Path directory;

    private Map<String, Object> hit(String section, double score, String... blocks) {
        return Map.of("sectionId", section, "score", score, "sourceRefs",
                java.util.Arrays.stream(blocks).map(block -> Map.of("blockId", block)).toList());
    }

    @Test
    void calculatesIndependentLevelsAndDeduplicatesExpectedBlockCoverage() {
        var item = new TextbookRecallEval.Case("q001", "definition", "什么是升力？",
                List.of("s1"), List.of("b1", "b2", "b2"), List.of("升力"), "", true);
        var result = TextbookRecallEval.measure(item, List.of(hit("s1", .9, "other"),
                hit("other", .8, "b1"), hit("s1", .7, "b1")), 8);
        assertEquals(0, result.blockLevel().hitAt1());
        assertEquals(1, result.blockLevel().hitAt3());
        assertEquals(1, result.blockLevel().hitAtK());
        assertEquals(.5, result.blockLevel().recallAtK());
        assertEquals(.5, result.blockLevel().mrr());
        assertEquals(1, result.sectionLevel().hitAt1());
        assertEquals(1, result.sectionLevel().recallAtK());
        assertEquals(1, result.sectionLevel().mrr());
    }

    @Test
    void respectsTopKAndEmptyResultsAndMissingGroundTruth() {
        var item = new TextbookRecallEval.Case("q001", "list", "包括哪些？",
                List.of("s1"), List.of("b1"), List.of(), "", true);
        var limited = TextbookRecallEval.measure(item,
                List.of(hit("other", .9, "other"), hit("s1", .8, "b1")), 1);
        assertEquals(0, limited.blockLevel().mrr());
        assertEquals(0, limited.blockLevel().hitAtK());
        assertEquals(0, TextbookRecallEval.measure(item, List.of(), 8).sectionLevel().recallAtK());
        var missing = new TextbookRecallEval.Case("q2", "definition", "问题？",
                List.of("s1"), List.of(), List.of(), "", true);
        assertNull(TextbookRecallEval.measure(missing, List.of(hit("s1", .9)), 8).blockLevel());
    }

    @Test
    void groupsMacroAveragesAndExcludesOutOfScopeFromPositiveMetrics() {
        var first = new TextbookRecallEval.Case("q1", "definition", "甲？", List.of("s1"),
                List.of("b1"), List.of(), "", true);
        var second = new TextbookRecallEval.Case("q2", "relation", "乙？", List.of("s2"),
                List.of("b2"), List.of(), "", false);
        var outside = new TextbookRecallEval.Case("q3", "out_of_scope", "种花？", List.of(),
                List.of(), List.of(), "", false);
        var summaries = TextbookRecallEval.summarize(List.of(
                TextbookRecallEval.result(first, "A", "vector", List.of(hit("s1", .9, "b1")), 8),
                TextbookRecallEval.result(second, "A", "vector", List.of(), 8),
                TextbookRecallEval.result(outside, "A", "vector", List.of(hit("s1", .7)), 8)),
                List.of(.6, .7, .8));
        var total = summaries.stream().filter(group -> group.type().equals("overall")).findFirst().orElseThrow();
        assertEquals(2, total.blockLevel().count());
        assertEquals(.5, total.blockLevel().hitAtK());
        assertEquals(.5, total.sectionLevel().mrr());
        assertEquals(1, total.missedBlockIds().size());
        assertEquals(List.of("q2"), total.missedSectionIds());
        assertEquals(1, total.outOfScope().count());
        assertEquals(1.0, total.outOfScope().falseRecallRates().get("0.7"));
        assertEquals(0.0, total.outOfScope().falseRecallRates().get("0.8"));
    }

    @Test
    void outOfScopeUsesMaximumScoreAndEmptyHitsHaveNoScore() {
        var distribution = TextbookRecallEval.outOfScope(List.of(.8, .6), 3, List.of(.6, .7, .8));
        assertEquals(1, distribution.noHitCount());
        assertEquals(.7, distribution.mean(), 1e-9);
        assertEquals(2.0 / 3, distribution.falseRecallRates().get("0.6"));
        assertEquals(1.0 / 3, distribution.falseRecallRates().get("0.8"));
        var item = new TextbookRecallEval.Case("o1", "out_of_scope", "如何种番茄？",
                List.of(), List.of(), List.of(), "", false);
        var result = TextbookRecallEval.result(item, "B", "graph_plus_global",
                List.of(hit("s1", .6), hit("s2", .8)), 8);
        assertEquals(.8, result.topScore());
        assertNull(result.measurement().blockLevel());
        assertNull(TextbookRecallEval.result(item, "A", "vector", List.of(), 8).topScore());
    }

    @Test
    void configAllowsOnlyDevLocalAndResolvesDefaultsIncludingEmptyAndColon() throws Exception {
        Path local = directory.resolve("application-local.yml");
        Files.writeString(local, "host: ${RECALL_TEST_MISSING:127.0.0.1}\nport: ${RECALL_TEST_MISSING:15432}\n"
                + "empty: '${RECALL_TEST_MISSING:}'\nurl: '${RECALL_TEST_MISSING:http://localhost:9000/v1}'\n");
        var config = TextbookRecallEvalSupport.loadConfig(local);
        assertEquals("127.0.0.1", config.get("host"));
        assertEquals("15432", config.get("port"));
        assertEquals("", config.get("empty"));
        assertEquals("http://localhost:9000/v1", config.get("url"));
        assertThrows(IllegalArgumentException.class,
                () -> TextbookRecallEvalSupport.loadConfig(directory.resolve("application-prod.yml")));
        Files.writeString(local, "host: ${RECALL_TEST_MISSING}\n");
        assertThrows(IllegalArgumentException.class, () -> TextbookRecallEvalSupport.loadConfig(local));
    }

    @Test
    void defaultsToConfirmedAndRejectsContradictoryFlagsAndInvalidTopK() {
        assertFalse(TextbookRecallEvalCli.options(new String[]{}).containsKey("include-unconfirmed"));
        assertThrows(IllegalArgumentException.class, () -> TextbookRecallEvalCli.options(
                new String[]{"--only-confirmed", "--include-unconfirmed"}));
        assertThrows(IllegalArgumentException.class, () -> TextbookRecallEvalCli.options(new String[]{"--top-k", "0"}));
        assertThrows(IllegalArgumentException.class, () -> TextbookRecallEvalCli.options(new String[]{"--top-k", "51"}));
    }
}
