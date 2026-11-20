package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TextbookImportServiceTest {
    private static final String BOOK = "1234567890123456789";
    private static final String OTHER_BOOK = "9234567890123456789";
    private static final String BLOCKS = """
            {"schemaVersion":"1","meta":{"textbookId":"1234567890123456789",
            "unitId":"2234567890123456789","lessonId":"3234567890123456789"},"blocks":[
            {"id":"heading","type":"h2","text":"标题","ref":"heading-ref"},
            {"id":"body","type":"paragraph","text":"原块正文","ref":"external-ref"}]}
            """;

    @Test
    void lessonUploadUsesBusinessIdentityAndUpdatesTheDisplayFilename() throws Exception {
        Fixture fixture = new Fixture();
        fixture.service.saveTextbookSources(List.of(new TextbookSourceInput("renamed.json", BLOCKS)));
        RecordedStatement insert = fixture.statement("INSERT INTO airag_textbook_source");
        assertEquals(BOOK, insert.args.get(6));
        assertEquals("2234567890123456789", insert.args.get(7));
        assertEquals("3234567890123456789", insert.args.get(8));
        assertEquals("renamed.json", insert.args.get(5));
        assertTrue(insert.sql.contains("filename=VALUES(filename)"));
        assertEquals(0, com.alibaba.fastjson2.JSON.parseObject((String) insert.args.get(9))
                .getJSONArray("blocks").getJSONObject(0).getIntValue("ordinal"));
        verify(fixture.connection).commit();
        assertTrue(fixture.statement("CREATE TABLE IF NOT EXISTS airag_textbook_source").sql
                .contains("source_identity(knowledge_id,category,textbook_id,unit_id,lesson_id)"));
        for (String table : List.of("airag_textbook_section", "airag_textbook_graph_link")) {
            String definition = fixture.statement("CREATE TABLE IF NOT EXISTS " + table).sql;
            assertTrue(definition.contains("source_ref VARCHAR(128)"));
            assertFalse(definition.contains("data_hash"));
        }
    }

    @Test
    void invalidBatchDoesNotPartiallyWriteOrAcceptMarkdown() throws Exception {
        Fixture fixture = new Fixture();
        assertThrows(IllegalArgumentException.class, () -> fixture.service.saveTextbookSources(List.of(
                new TextbookSourceInput("valid.json", BLOCKS), new TextbookSourceInput("invalid.json", "{}"))));
        assertTrue(fixture.statements.isEmpty());
        assertThrows(IllegalArgumentException.class, () -> fixture.service.saveTextbookSources(
                List.of(new TextbookSourceInput("old.md", BLOCKS))));
        assertTrue(fixture.statements.isEmpty());
    }

    @Test
    void convertedMarkdownIsStagedAsBlocksAndOverwritesJsonByBusinessIdentity() throws Exception {
        Fixture fixture = new Fixture();
        fixture.service.saveTextbookSources(List.of(new TextbookSourceInput("original.json", BLOCKS)));
        String filename = BOOK + "_2234567890123456789_3234567890123456789.md";
        String converted = new TextbookMarkdownToBlockConverter().convert(filename, "---\ntextbookId: " + BOOK
                + "\nunitId: 2234567890123456789\nlessonId: 3234567890123456789\n---\n"
                + "## 标题 {data-hash=heading}\n转换后完整正文");
        List<Map<String, Object>> saved = fixture.service.saveTextbookSources(List.of(new TextbookSourceInput(filename, converted)));
        assertEquals(1, saved.size());
        Map<String, Object> listing = fixture.service.listSources("textbook", BOOK).get(0);
        assertEquals(filename, listing.get("filename"));
        assertEquals("blocks", listing.get("contentFormat"));
        assertFalse(listing.containsKey("content"));
        Map<String, Object> detail = fixture.service.sourceDetail((String) listing.get("id"));
        assertEquals(converted, detail.get("content"));
        assertEquals("blocks", detail.get("contentFormat"));
        assertEquals((long) converted.length(), detail.get("size"));
        assertEquals(Timestamp.valueOf("2026-11-20 12:00:00"), detail.get("createTime"));
        assertEquals(BOOK, detail.get("textbookId"));
        assertEquals("2234567890123456789", detail.get("unitId"));
        assertEquals("3234567890123456789", detail.get("lessonId"));
        assertEquals("textbook", detail.get("category"));
        assertThrows(IllegalArgumentException.class, () -> fixture.service.saveTextbookSources(List.of(
                new TextbookSourceInput(filename, "---\ntextbookId: " + BOOK + "\n---\n原始 Markdown"))));
    }

    @Test
    void listIdentifiesContentRatherThanTheFilenameSuffixAndDetailPreservesRawContent() throws Exception {
        Fixture fixture = new Fixture();
        Map<String, Object> converted = new LinkedHashMap<>(source(BOOK));
        converted.putAll(Map.of("id", "converted", "filename", "lesson.md", "content", BLOCKS));
        Map<String, Object> legacy = new LinkedHashMap<>(source(BOOK));
        legacy.putAll(Map.of("id", "legacy", "filename", "old.md", "content", "# 遗留 Markdown"));
        Map<String, Object> graph = Map.of("id", "graph", "category", "graph", "filename", "graph.json",
                "content", "{\"entities\":[],\"relations\":[]}");
        Map<String, Object> invalidBlocks = new LinkedHashMap<>(source(BOOK));
        invalidBlocks.putAll(Map.of("id", "invalid", "content", BLOCKS.replace("heading\",\"type", "body\",\"type")));
        fixture.sources = List.of(converted, legacy, graph, invalidBlocks);
        assertEquals(List.of("blocks", "markdown", "graph", "markdown"), fixture.service.listSources(null)
                .stream().map(row -> row.get("contentFormat")).toList());
        assertEquals("# 遗留 Markdown", fixture.service.sourceDetail("legacy").get("content"));
        assertEquals("graph", fixture.service.sourceDetail("graph").get("contentFormat"));
    }

    @Test
    void sourceDetailScopesTheQueryToKnowledgeAndRejectsMissingOrForeignRows() throws Exception {
        Fixture fixture = new Fixture();
        fixture.sources = List.of(Map.of("id", "foreign", "knowledge_id", "other-knowledge",
                "category", "textbook", "filename", "lesson.json", "content", BLOCKS));
        assertThrows(IllegalArgumentException.class, () -> fixture.service.sourceDetail("foreign"));
        RecordedStatement detail = fixture.statement("SELECT id,category,filename");
        assertTrue(detail.sql.contains("WHERE knowledge_id=? AND id=?"));
        assertEquals(Map.of(1, "knowledge", 2, "foreign"), detail.args);
        assertThrows(IllegalArgumentException.class, () -> fixture.service.sourceDetail("missing"));
        assertThrows(IllegalArgumentException.class, () -> fixture.service.sourceDetail(" "));
    }

    @Test
    void oldFilenameUniqueIndexMustBeMigratedBeforeAnyUpsert() throws Exception {
        Fixture fixture = new Fixture();
        fixture.legacySourceIndex = true;
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> fixture.service.saveTextbookSources(List.of(new TextbookSourceInput("lesson.json", BLOCKS))));
        assertTrue(error.getMessage().contains("textbook-block-json-migration.sql"));
        assertFalse(fixture.statements.stream().anyMatch(statement -> statement.sql.startsWith("INSERT")));
    }

    @Test
    void graphUploadIsAnIsolatedUpsertWithNonNullableIdentity() throws Exception {
        Fixture fixture = new Fixture();
        fixture.service.saveGraphSource("graph.json", "{\"entities\":[],\"relations\":[]}", BOOK);
        RecordedStatement insert = fixture.statement("INSERT INTO airag_textbook_source");
        assertEquals("graph", insert.args.get(4));
        assertEquals(BOOK, insert.args.get(6));
        assertEquals("", insert.args.get(7));
        assertEquals("", insert.args.get(8));
        assertTrue(insert.sql.contains("ON DUPLICATE KEY UPDATE"));
        assertFalse(fixture.statements.stream().anyMatch(statement -> statement.sql.startsWith("DELETE")));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> fixture.service.saveGraphSource("graph.json",
                "{\"entities\":[],\"relations\":[]}", null));
        assertTrue(error.getMessage().contains("textbookId"));
    }

    @Test
    void listAndClearApplyKnowledgeCategoryAndTextbookFilters() throws Exception {
        Fixture fixture = new Fixture();
        fixture.service.listSources("textbook", BOOK);
        RecordedStatement listing = fixture.statement("SELECT id,category,filename");
        assertTrue(listing.sql.contains("AND category=? AND textbook_id=?"));
        assertEquals(Map.of(1, "knowledge", 2, "textbook", 3, BOOK), listing.args);
        fixture.service.clearSources("graph", BOOK);
        RecordedStatement clearing = fixture.statement("DELETE FROM airag_textbook_source");
        assertTrue(clearing.sql.contains("AND category=? AND textbook_id=?"));
        assertEquals(Map.of(1, "knowledge", 2, "graph", 3, BOOK), clearing.args);
        assertThrows(IllegalArgumentException.class, () -> fixture.service.clearSources(null, "bad"));
    }

    @Test
    void multipleTextbooksRequireAnExplicitBuildTarget() throws Exception {
        Fixture fixture = new Fixture();
        fixture.sources = List.of(source(BOOK), source(OTHER_BOOK));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, fixture.service::buildFromSources);
        assertTrue(error.getMessage().contains("textbookId"));
        assertFalse(fixture.statements.stream().anyMatch(statement -> statement.sql.startsWith("INSERT")));
        assertTrue(fixture.statements.stream().anyMatch(statement -> statement.sql.startsWith("SELECT RELEASE_LOCK")));
    }

    @Test
    void selectedBuildReadsOnlyItsLessonsAndGraphBeforeRejectingMissingGraph() throws Exception {
        Fixture fixture = new Fixture();
        assertThrows(IllegalArgumentException.class, () -> fixture.service.buildFromSources(BOOK));
        List<RecordedStatement> selects = fixture.statements.stream()
                .filter(statement -> statement.sql.startsWith("SELECT id,category,filename")).toList();
        assertEquals(2, selects.size());
        assertEquals(Map.of(1, "knowledge", 2, "textbook", 3, BOOK), selects.get(0).args);
        assertEquals(Map.of(1, "knowledge", 2, "graph", 3, BOOK), selects.get(1).args);
    }

    @Test
    void explicitCompleteVersionDetailsUseFormalBlocksNotStagingSources() throws Exception {
        Fixture fixture = new Fixture();
        fixture.detail = detailRow();
        Map<String, Object> detail = fixture.service.chunkDetail("chunk", "old-run");
        assertEquals("old-run", detail.get("importId"));
        assertEquals("record", detail.get("lessonRecordId"));
        assertEquals("heading", detail.get("headingBlockId"));
        assertEquals("heading-ref", detail.get("ref"));
        assertFalse(detail.containsKey("dataHash"));
        assertEquals(BOOK, detail.get("textbookId"));
        List<?> sources = (List<?>) detail.get("sourceRefs");
        assertEquals("external-ref", ((Map<?, ?>) sources.get(0)).get("ref"));
        assertEquals("原块正文", ((Map<?, ?>) sources.get(0)).get("text"));
        assertTrue(fixture.statement("SELECT COUNT(*) FROM airag_textbook_import").sql.contains("state='COMPLETE'"));
        assertEquals(Map.of(1, "old-run", 2, "knowledge"), fixture.statement("SELECT COUNT(*) FROM airag_textbook_import").args);
        assertFalse(fixture.statements.stream().anyMatch(statement -> statement.sql.contains("airag_textbook_source")));
    }

    @Test
    void foreignOrUnpublishedVersionsAreRejectedBeforeReadingChunks() throws Exception {
        Fixture fixture = new Fixture();
        fixture.authorized = false;
        assertThrows(IllegalArgumentException.class, () -> fixture.service.chunkDetail("chunk", "foreign-or-building"));
        assertFalse(fixture.statements.stream().anyMatch(statement -> statement.sql.contains("FROM airag_textbook_chunk")));
    }

    @Test
    void singleArgumentDetailUsesPublishedBindingAndRecallCarriesSourceArray() throws Exception {
        Fixture fixture = new Fixture();
        fixture.detail = detailRow();
        assertEquals("active-run", fixture.service.chunkDetail("chunk").get("importId"));
        Method method = TextbookImportService.class.getDeclaredMethod("readHit", String.class, String.class, double.class);
        method.setAccessible(true);
        Map<?, ?> hit = (Map<?, ?>) method.invoke(fixture.service, "active-run", "chunk", 0.9);
        assertEquals("record", hit.get("lessonRecordId"));
        assertEquals("heading", hit.get("headingBlockId"));
        assertEquals("heading-ref", hit.get("ref"));
        assertFalse(hit.containsKey("dataHash"));
        assertTrue(hit.get("sourceRefs") instanceof List<?>);
        assertEquals(0.9, hit.get("score"));
    }

    @Test
    void bundleStorageSeparatesCleanContentFromFormalJsonAndSourceRanges() throws Exception {
        Fixture fixture = new Fixture();
        TextbookParser.Bundle bundle = new TextbookParser().parseBlocks(
                List.of(new TextbookSourceInput("lesson.json", BLOCKS)), "{\"entities\":[],\"relations\":[]}");
        Method method = TextbookImportService.class.getDeclaredMethod("saveBundle", String.class, TextbookParser.Bundle.class);
        method.setAccessible(true);
        method.invoke(fixture.service, "run", bundle);
        RecordedStatement lesson = fixture.statement("INSERT INTO airag_textbook_lesson");
        assertEquals(null, lesson.args.get(7));
        assertEquals(bundle.lessons().get(0).blocksJson(), lesson.args.get(8));
        RecordedStatement section = fixture.statement("INSERT INTO airag_textbook_section");
        assertEquals(null, section.args.get(9));
        assertEquals(null, section.args.get(10));
        assertEquals("heading", section.args.get(13));
        assertTrue(section.sql.contains("source_ref"));
        assertFalse(section.sql.contains("data_hash"));
        assertEquals("heading-ref", section.args.get(4));
        RecordedStatement chunk = fixture.statement("INSERT INTO airag_textbook_chunk");
        assertEquals("标题\n\n原块正文", chunk.args.get(7));
        List<Map<String, Object>> refs = TextbookImportService.sourceRefs((String) chunk.args.get(8));
        assertEquals(List.of("heading", "body"), refs.stream().map(ref -> ref.get("blockId")).toList());
        assertTrue(refs.stream().allMatch(ref -> ref.size() == 3));
    }

    @Test
    void graphStorageUsesSourceRefForBothCurrentAndLegacyLabels() throws Exception {
        for (String label : List.of("ref", "data-hash")) {
            Fixture fixture = new Fixture();
            String graph = com.alibaba.fastjson2.JSON.toJSONString(Map.of("entities", List.of(Map.of("id", "entity",
                    "attributes", List.of(Map.of("label", label, "text", "heading-ref")),
                    "location_codes", List.of(Map.of("textbook_id", BOOK, "unit_id", "2234567890123456789",
                            "lesson_id", "3234567890123456789")))), "relations", List.of()));
            TextbookParser.Bundle bundle = new TextbookParser().parseBlocks(
                    List.of(new TextbookSourceInput("lesson.json", BLOCKS)), graph);
            Method save = TextbookImportService.class.getDeclaredMethod("saveBundle", String.class, TextbookParser.Bundle.class);
            save.setAccessible(true);
            save.invoke(fixture.service, "run", bundle);
            RecordedStatement link = fixture.statement("INSERT INTO airag_textbook_graph_link");
            assertTrue(link.sql.contains("source_ref,status"));
            assertFalse(link.sql.contains("data_hash"));
            assertEquals("heading-ref", link.args.get(7));
            assertEquals("matched", link.args.get(8));
        }
    }

    @Test
    void bundleStorageKeepsHeadingOnlyParentsButInsertsOnlyBodyChunks() throws Exception {
        Fixture fixture = new Fixture();
        String json = BLOCKS.replace("\"blocks\":[", "\"blocks\":["
                + "{\"id\":\"parent\",\"type\":\"h1\",\"text\":\"知识准备\",\"ref\":\"parent-ref\"},");
        TextbookParser.Bundle bundle = new TextbookParser().parseBlocks(
                List.of(new TextbookSourceInput("lesson.json", json)), "{\"entities\":[],\"relations\":[]}");
        Method save = TextbookImportService.class.getDeclaredMethod("saveBundle", String.class, TextbookParser.Bundle.class);
        save.setAccessible(true);
        save.invoke(fixture.service, "run", bundle);
        RecordedStatement sections = fixture.statement("INSERT INTO airag_textbook_section");
        assertEquals(2, sections.batches.size());
        assertEquals(bundle.sections().get(0).id(), sections.batches.get(0).get(2));
        assertEquals("parent-ref", sections.batches.get(0).get(4));
        RecordedStatement chunks = fixture.statement("INSERT INTO airag_textbook_chunk");
        assertEquals(1, chunks.batches.size());
        assertEquals(bundle.sections().get(1).id(), chunks.batches.get(0).get(3));
    }

    @Test
    void sectionVerificationRejectsForeignLessonEvenWhenBlocksAndTextAreIdentical() throws Exception {
        Fixture fixture = new Fixture();
        TextbookParser.Bundle bundle = new TextbookParser().parseBlocks(
                List.of(new TextbookSourceInput("lesson.json", BLOCKS)), "{\"entities\":[],\"relations\":[]}");
        TextbookParser.Section section = bundle.sections().get(0);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", section.id());
        row.put("lesson_record_id", section.lessonRecordId());
        row.put("title", section.title());
        row.put("title_path", section.titlePath());
        row.put("level", section.level());
        row.put("parent_id", section.parentId());
        row.put("ordinal", section.ordinal());
        row.put("content", section.content());
        row.put("heading_block_id", section.headingBlockId());
        row.put("source_ref", section.ref());
        fixture.sectionRows = List.of(row);
        Method method = TextbookImportService.class.getDeclaredMethod("verifyBlockSections", String.class, Map.class);
        method.setAccessible(true);
        method.invoke(fixture.service, "run", Map.of(section.id(), section));
        row.put("lesson_record_id", "other-lesson-with-identical-blocks");
        InvocationTargetException error = assertThrows(InvocationTargetException.class,
                () -> method.invoke(fixture.service, "run", Map.of(section.id(), section)));
        assertTrue(error.getCause() instanceof IllegalStateException);
    }

    private static Map<String, Object> source(String textbookId) {
        return Map.of("textbook_id", textbookId, "category", "textbook", "filename", "lesson.json");
    }

    private static Map<String, Object> detailRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("chunk_id", "chunk");
        row.put("content", "原块正文");
        row.put("ordinal", 0);
        row.put("start_offset", 4);
        row.put("end_offset", 8);
        row.put("section_id", "section");
        row.put("source_ref", "heading-ref");
        row.put("heading_block_id", "heading");
        row.put("title", "标题");
        row.put("title_path", "标题");
        row.put("level", 2);
        row.put("lesson_record_id", "record");
        row.put("textbook_id", BOOK);
        row.put("unit_id", "2234567890123456789");
        row.put("lesson_id", "3234567890123456789");
        row.put("filename", "formal.json");
        row.put("blocks_json", BLOCKS);
        row.put("source_refs", "[{\"blockId\":\"body\",\"startOffset\":0,\"endOffset\":4}]");
        return row;
    }

    private static final class RecordedStatement {
        private final String sql;
        private final Map<Integer, Object> args = new LinkedHashMap<>();
        private final List<Map<Integer, Object>> batches = new ArrayList<>();

        private RecordedStatement(String sql) {
            this.sql = sql;
        }
    }

    static final class Fixture {
        private final Connection connection = mock(Connection.class);
        private final TextbookImportService service;
        private final List<RecordedStatement> statements = new ArrayList<>();
        private List<Map<String, Object>> sources;
        private List<Map<String, Object>> sectionRows = List.of();
        private Map<String, Object> detail;
        private boolean authorized = true;
        private boolean legacySourceIndex;

        private Fixture() throws Exception {
            this(mock(TextbookImportService.class, CALLS_REAL_METHODS), "knowledge", new ArrayList<>());
        }

        Fixture(TextbookImportService service, String knowledgeId, List<Map<String, Object>> sources) throws Exception {
            this.service = service;
            this.sources = sources;
            set("mysql", connection);
            set("knowledgeId", knowledgeId);
            set("lockName", "lock");
            when(connection.prepareStatement(anyString())).thenAnswer(call -> {
                String sql = call.getArgument(0);
                RecordedStatement record = new RecordedStatement(sql);
                statements.add(record);
                PreparedStatement statement = mock(PreparedStatement.class);
                doAnswer(binding -> {
                    record.args.put(binding.getArgument(0), binding.getArgument(1));
                    return null;
                }).when(statement).setObject(anyInt(), any());
                doAnswer(binding -> {
                    record.args.put(binding.getArgument(0), binding.getArgument(1));
                    return null;
                }).when(statement).setString(anyInt(), any());
                doAnswer(ignored -> {
                    record.batches.add(new LinkedHashMap<>(record.args));
                    return null;
                }).when(statement).addBatch();
                when(statement.execute()).thenAnswer(update -> {
                    if (sql.startsWith("INSERT INTO airag_textbook_source")) saveSource(record);
                    return false;
                });
                when(statement.executeQuery()).thenAnswer(query -> {
                    if (sql.startsWith("SELECT GET_LOCK")) return rows(List.of(Map.of("1", 1L)));
                    if (sql.contains("information_schema.statistics")) return rows(List.of(Map.of("1", legacySourceIndex ? 1L : 0L)));
                    if (sql.startsWith("SELECT COUNT(*) FROM airag_textbook_import")) return rows(List.of(Map.of("1", authorized ? 1L : 0L)));
                    if (sql.startsWith("SELECT b.active_import_id")) return rows(List.of(Map.of("1", "active-run")));
                    if (sql.startsWith("SELECT id,category,filename")) return rows(this.sources.stream().filter(source -> {
                        if (!record.args.get(1).equals(source.getOrDefault("knowledge_id", knowledgeId))) return false;
                        if (sql.contains("AND id=?")) return record.args.get(2).equals(source.get("id"));
                        int index = 2;
                        if (sql.contains("AND category=?") && !record.args.get(index++).equals(source.get("category"))) return false;
                        return !sql.contains("AND textbook_id=?") || record.args.get(index).equals(source.get("textbook_id"));
                    }).toList());
                    if (sql.startsWith("SELECT s.id,s.lesson_record_id")) return rows(sectionRows);
                    if (sql.contains("FROM airag_textbook_chunk")) return rows(detail == null ? List.of() : List.of(detail));
                    return rows(List.of());
                });
                return statement;
            });
        }

        private void saveSource(RecordedStatement record) {
            Map<String, Object> saved = new LinkedHashMap<>();
            saved.put("id", record.args.get(1));
            saved.put("knowledge_id", record.args.get(2));
            saved.put("category", record.args.get(4));
            saved.put("filename", record.args.get(5));
            saved.put("textbook_id", record.args.get(6));
            saved.put("unit_id", record.args.get(7));
            saved.put("lesson_id", record.args.get(8));
            saved.put("content", record.args.get(9));
            saved.put("size", (long) ((String) record.args.get(9)).length());
            saved.put("create_time", Timestamp.valueOf("2026-11-20 12:00:00"));
            sources.removeIf(source -> {
                boolean same = List.of("knowledge_id", "category", "textbook_id", "unit_id", "lesson_id").stream()
                        .allMatch(key -> saved.get(key).equals(source.get(key)));
                if (same) saved.put("id", source.get("id"));
                return same;
            });
            sources.add(saved);
        }

        private void set(String name, Object value) throws Exception {
            Field field = TextbookImportService.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(service, value);
        }

        private RecordedStatement statement(String prefix) {
            return statements.stream().filter(statement -> statement.sql.startsWith(prefix)).findFirst().orElseThrow();
        }
    }

    private static ResultSet rows(List<Map<String, Object>> values) throws Exception {
        ResultSet result = mock(ResultSet.class);
        int[] index = {-1};
        when(result.next()).thenAnswer(call -> ++index[0] < values.size());
        when(result.getString(anyString())).thenAnswer(call -> values.get(index[0]).get(call.getArgument(0)));
        when(result.getString(anyInt())).thenAnswer(call -> values.get(index[0]).get(String.valueOf((int) call.getArgument(0))));
        when(result.getInt(anyString())).thenAnswer(call -> ((Number) values.get(index[0]).getOrDefault(call.getArgument(0), 0)).intValue());
        when(result.getLong(anyString())).thenAnswer(call -> ((Number) values.get(index[0]).getOrDefault(call.getArgument(0), 0L)).longValue());
        when(result.getLong(anyInt())).thenAnswer(call -> ((Number) values.get(index[0]).get(String.valueOf((int) call.getArgument(0)))).longValue());
        when(result.getTimestamp(anyString())).thenAnswer(call -> values.get(index[0]).get(call.getArgument(0)));
        return result;
    }
}
