package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class TextbookImportCliTest {
    @Test
    void acceptsBlocksDirectoryAndRejectsConflictingLegacyDirectory() {
        Map<String, String> options = TextbookImportCli.options(new String[]{"--blocks-dir", "blocks"});
        assertEquals("blocks", options.get("blocks-dir"));
        assertThrows(IllegalArgumentException.class, () -> TextbookImportCli.options(
                new String[]{"--blocks-dir", "blocks", "--markdown-dir", "markdown"}));
    }

    @Test
    void acceptsLegacyDirectoryOptionAsBlocksDirectoryAlias() {
        Map<String, String> options = TextbookImportCli.options(new String[]{"--markdown-dir", "blocks"});
        assertEquals("blocks", options.get("blocks-dir"));
        assertFalse(options.containsKey("markdown-dir"));
    }

    @Test
    void keepsKnowledgeIdAsExactStringAndDefaultsToReadOnly() {
        Map<String, String> options = TextbookImportCli.options(new String[]{"--knowledge-id", "2110277173271003137"});
        assertEquals("2110277173271003137", options.get("knowledge-id"));
        assertFalse(options.containsKey("apply"));
    }

    @Test
    void rejectsConflictingModesUnknownDuplicateAndMissingArguments() {
        assertThrows(IllegalArgumentException.class, () -> TextbookImportCli.options(new String[]{"--apply", "--verify"}));
        assertThrows(IllegalArgumentException.class, () -> TextbookImportCli.options(new String[]{"--coverage", "--verify"}));
        assertThrows(IllegalArgumentException.class, () -> TextbookImportCli.options(new String[]{"--query", "x", "--apply"}));
        assertThrows(IllegalArgumentException.class, () -> TextbookImportCli.options(new String[]{"--knowledge-id"}));
        assertThrows(IllegalArgumentException.class, () -> TextbookImportCli.options(new String[]{"--unknown"}));
        assertThrows(IllegalArgumentException.class, () -> TextbookImportCli.options(new String[]{"--apply", "--apply"}));
    }

    @Test
    void acceptsReadOnlyCoverageMode() {
        Map<String, String> options = TextbookImportCli.options(new String[]{"--coverage"});
        assertTrue(options.containsKey("coverage"));
        assertFalse(options.containsKey("apply"));
    }

    @Test
    void acceptsSectionOnlyTogetherWithAsk() {
        Map<String, String> options = TextbookImportCli.options(
                new String[]{"--ask", "这一章讲了什么", "--section", "abc-123"});
        assertEquals("这一章讲了什么", options.get("ask"));
        assertEquals("abc-123", options.get("section"));
    }

    @Test
    void acceptsChatWithOptionalSectionForEndToEndDebugging() {
        Map<String, String> options = TextbookImportCli.options(
                new String[]{"--chat", "孤僻的定义是什么", "--app-id", "2110623607551897602",
                        "--section", "abc-123"});
        assertEquals("孤僻的定义是什么", options.get("chat"));
        assertEquals("2110623607551897602", options.get("app-id"));
        assertEquals("abc-123", options.get("section"));
    }

    @Test
    void keepsAppIdAsExactStringSoNineteenDigitIdsSurvive() {
        Map<String, String> options = TextbookImportCli.options(
                new String[]{"--chat", "问题", "--app-id", "2110623607551897602"});
        assertEquals("2110623607551897602", options.get("app-id"));
    }

    @Test
    void rejectsChatCombinedWithOtherModes() {
        assertThrows(IllegalArgumentException.class,
                () -> TextbookImportCli.options(new String[]{"--chat", "x", "--ask", "y"}));
        assertThrows(IllegalArgumentException.class,
                () -> TextbookImportCli.options(new String[]{"--chat", "x", "--apply"}));
    }

    @Test
    void rejectsUnsafeVectorTableNamesAndOverlongIdentifiers() {
        TextbookImportService.validateTable("embeddings_textbook_abc_1024");
        for (String invalid : new String[]{"x; DROP TABLE y", "public.x", "X", "x".repeat(64), ""}) {
            assertThrows(IllegalArgumentException.class, () -> TextbookImportService.validateTable(invalid));
        }
    }

    @Test
    void resolvesOnlyPresentLiteralConfiguration() {
        Map<String, Object> config = Map.of("jeecg", Map.of("port", 5432, "host", "${PGHOST}"));
        assertEquals("5432", TextbookImportService.setting(config, "jeecg.port"));
        assertThrows(IllegalArgumentException.class, () -> TextbookImportService.setting(config, "jeecg.host"));
        assertThrows(IllegalArgumentException.class, () -> TextbookImportService.setting(config, "jeecg.missing"));
    }
}
