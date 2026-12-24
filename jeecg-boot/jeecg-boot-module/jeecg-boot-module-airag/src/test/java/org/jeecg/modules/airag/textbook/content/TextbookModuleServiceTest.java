package org.jeecg.modules.airag.textbook.content;

import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class TextbookModuleServiceTest {

    @Test
    void onlineRequiresBothDataAndSwitchAndBookEnabled() {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("enabledModules", List.of("self-learning", "knowledge-cards", "podcast", "unit-graph"));
        TextbookModuleService.BookRow row = new TextbookModuleService.BookRow(
                "8753330031725715456",
                "客舱设备与旅客服务",
                true,
                meta,
                null,
                List.of(Map.of("id", 1, "lessonid", "7989338958046234896"))
        );
        Map<String, Long> docCounts = Map.of(
                "card", 21L,
                "kp", 21L,        // 有数据但开关未开 -> 不上线
                "ideology", 21L   // 有数据但开关未开 -> 不上线
                // unitGraph 无数据但开关打开 -> 不上线
        );
        TextbookModuleService.ChatAppBinding chatApp = new TextbookModuleService.ChatAppBinding(
                "2135919856065224706", "《客舱设备与旅客服务》", "2135659133418409985", "import-1");

        Map<String, Object> summary = TextbookModuleService.assembleBookSummary(row, docCounts, 513L, chatApp);

        assertEquals(true, summary.get("switchConfigured"));
        assertEquals(List.of("self-learning", "knowledge-cards", "podcast"), summary.get("onlineModules"));
        assertNotNull(summary.get("chatApp"));
        assertNotNull(summary.get("boundChatApp"));
    }

    @Test
    void disabledBookTurnsAllModulesOfflineEvenWithDataAndSwitches() {
        TextbookModuleService.BookRow row = new TextbookModuleService.BookRow(
                "8753330031725715456",
                "客舱设备与旅客服务",
                false,
                Map.of("enabledModules", List.of("self-learning", "knowledge-cards")),
                null,
                List.of()
        );
        TextbookModuleService.ChatAppBinding chatApp = new TextbookModuleService.ChatAppBinding(
                "app-1", "伴学", "kb-1", "imp-1");

        Map<String, Object> summary = TextbookModuleService.assembleBookSummary(row, Map.of("card", 10L), 0L, chatApp);

        assertEquals(List.of(), summary.get("onlineModules"));
        assertNull(summary.get("chatApp"));
        assertNotNull(summary.get("boundChatApp"));
    }

    @Test
    void unconfiguredMetaDefaultsToAllSwitchesEnabledWhileEmptyListTurnsAllOff() {
        TextbookModuleService.SwitchConfig legacy = TextbookModuleService.parseSwitchConfig(Map.of("id", "b1"));
        assertFalse(legacy.configured());
        assertEquals(TextbookModuleService.ALL_MODULE_CODES, legacy.enabledModules());

        TextbookModuleService.SwitchConfig explicitEmpty =
                TextbookModuleService.parseSwitchConfig(Map.of("enabledModules", List.of()));
        assertTrue(explicitEmpty.configured());
        assertEquals(List.of(), explicitEmpty.enabledModules());
    }

    @Test
    void normalizeModuleCodesOrdersDeduplicatesAndRejectsUnknown() {
        assertEquals(
                List.of("self-learning", "podcast", "knowledge-graph"),
                TextbookModuleService.normalizeModuleCodes(List.of("knowledge-graph", "podcast", "self-learning", "podcast"))
        );
        assertThrows(IllegalArgumentException.class,
                () -> TextbookModuleService.normalizeModuleCodes(List.of("invalid-module")));
    }

    @Test
    void extractsPodcastAndCatalogLessonMappingsAndSplitsCsvCleanly() {
        Set<String> podcastLessons = TextbookModuleService.extractPodcastLessonIds(List.of(
                Map.of("id", 1, "lessonid", "7989338958046234896"),
                Map.of("id", 2, "lessonId", "7989338958046234897")
        ));
        assertEquals(Set.of("7989338958046234896", "7989338958046234897"), podcastLessons);

        Map<String, Set<String>> ordered = new LinkedHashMap<>();
        Map<String, List<String>> unitMap = TextbookModuleService.parseCatalogUnitLessons(
                Map.of("unitList", List.of(Map.of(
                        "id", "u1",
                        "lessonList", List.of(Map.of("id", "l1"), Map.of("id", "l2"))
                ))),
                ordered
        );
        assertEquals(List.of("l1", "l2"), unitMap.get("u1"));
        assertEquals(List.of("l1", "l2"), new ArrayList<>(ordered.keySet()));

        assertEquals(List.of("kb1", "kb2"), TextbookModuleService.splitCsv(" kb1 , , kb2 "));
    }
}
