package org.jeecg.modules.airag.textbook;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TextbookBlockStorageTest {
    private static final String LESSON_JSON = """
            {"schemaVersion":"1","meta":{"textbookId":"1234567890123456789",
            "unitId":"2234567890123456789","lessonId":"3234567890123456789"},"blocks":[
            {"id":"heading","type":"h2","text":"## 标题","ref":"heading-ref"},
            {"id":"body","type":"paragraph","text":"原文😀\\r\\n下一行","ref":"body-ref"}]}
            """;

    @Test
    void sourceRefsRemainArraysAndHistoricalNullRemainsNull() {
        assertNull(TextbookImportService.sourceRefs(null));
        assertEquals(List.of(Map.of("blockId", "body", "startOffset", 0, "endOffset", 4)),
                TextbookImportService.sourceRefs("[{\"blockId\":\"body\",\"startOffset\":0,\"endOffset\":4}]"));
        assertThrows(IllegalStateException.class, () -> TextbookImportService.sourceRefs("{}"));
    }

    @Test
    void detailSourcesComeFromFormalBlocksAndPreserveOriginalText() {
        List<Map<String, Object>> sources = TextbookImportService.enrichSourceRefs(
                "[{\"blockId\":\"body\",\"startOffset\":0,\"endOffset\":4}]", LESSON_JSON);
        assertEquals("body-ref", sources.get(0).get("ref"));
        assertEquals("paragraph", sources.get(0).get("type"));
        assertEquals("原文😀\r\n下一行", sources.get(0).get("text"));
        assertEquals(4, sources.get(0).get("endOffset"));
    }

    @Test
    void detailsRejectMissingBlocksAndInvalidOrSplitSurrogateRanges() {
        assertThrows(IllegalStateException.class, () -> TextbookImportService.enrichSourceRefs(
                "[{\"blockId\":\"missing\",\"startOffset\":0,\"endOffset\":1}]", LESSON_JSON));
        assertThrows(IllegalStateException.class, () -> TextbookImportService.enrichSourceRefs(
                "[{\"blockId\":\"body\",\"startOffset\":0,\"endOffset\":99}]", LESSON_JSON));
        assertThrows(IllegalStateException.class, () -> TextbookImportService.enrichSourceRefs(
                "[{\"blockId\":\"body\",\"startOffset\":0,\"endOffset\":3}]", LESSON_JSON));
    }

    @Test
    void rebuildValidatesContentAndAllSourceRangesRatherThanOnlyExternalRef() throws Exception {
        TextbookParser.Bundle snapshot = new TextbookParser().parseBlocks(
                List.of(new TextbookSourceInput("lesson.json", LESSON_JSON)), "{\"entities\":[],\"relations\":[]}");
        TextbookParser.Section section = snapshot.sections().get(0);
        TextbookParser.Chunk chunk = snapshot.chunks().get(0);
        String refs = com.alibaba.fastjson2.JSON.toJSONString(chunk.sourceRefs());
        TextbookImportService.verifyBlockChunk(section, chunk, section.content(), chunk.content(),
                chunk.startOffset(), chunk.endOffset(), refs);
        assertThrows(IllegalStateException.class, () -> TextbookImportService.verifyBlockChunk(section, chunk,
                section.content() + "篡改", chunk.content(), chunk.startOffset(), chunk.endOffset(), refs));
        assertThrows(IllegalStateException.class, () -> TextbookImportService.verifyBlockChunk(section, chunk,
                section.content(), chunk.content(), chunk.startOffset(), chunk.endOffset(), "[]"));
    }

    @Test
    void verifyContentAcceptsBodyBlockRefsAndPreservesHistoricalMarkdownHashCheck() throws Exception {
        List<String> sql = verifyContentWithLink("body-ref");
        assertTrue(sql.stream().anyMatch(query -> query.contains("l.blocks_json IS NULL")
                && query.contains("g.source_ref <=> s.source_ref")));
        assertTrue(sql.stream().anyMatch(query -> query.contains("s.id IS NULL OR l.id IS NULL")
                && query.contains("g.textbook_id <=> l.textbook_id")
                && query.contains("g.unit_id <=> l.unit_id")
                && query.contains("g.lesson_id <=> l.lesson_id")));
        assertTrue(sql.stream().anyMatch(query -> query.contains("g.status='matched'")
                && query.contains("l.blocks_json IS NOT NULL")));
        verifyContentWithLink("heading-ref");
        InvocationTargetException error = assertThrows(InvocationTargetException.class,
                () -> verifyContentWithLink("foreign-body-ref"));
        assertTrue(error.getCause() instanceof IllegalStateException);
    }

    @Test
    void verifyContentAcceptsAnchoredParentsWithoutChunksAndHeadingOnlyLessons() throws Exception {
        String parentAndChild = LESSON_JSON.replace("\"blocks\":[", "\"blocks\":["
                + "{\"id\":\"parent\",\"type\":\"h1\",\"text\":\"知识准备\",\"ref\":\"parent-ref\"},");
        verifyContentWithLink("parent-ref", parentAndChild);
        String headingOnly = """
                {"schemaVersion":"1","meta":{"textbookId":"1234567890123456789",
                "unitId":"2234567890123456789","lessonId":"3234567890123456789"},"blocks":[
                {"id":"parent","type":"h2","text":"知识准备","ref":"parent-ref"}]}
                """;
        verifyContentWithLink("parent-ref", headingOnly);
    }

    @Test
    void blockRefValidationUsesDirectOwningSectionsIncludingEmptyBodyBlocks() throws Exception {
        String json = LESSON_JSON.replace("}]}", "},"
                + "{\"id\":\"child\",\"type\":\"h3\",\"text\":\"子标题\",\"ref\":\"child-ref\"},"
                + "{\"id\":\"empty\",\"type\":\"paragraph\",\"text\":\"\",\"ref\":\"empty-ref\"}]}");
        TextbookParser.Bundle snapshot = new TextbookParser().parseBlocks(
                List.of(new TextbookSourceInput("lesson.json", json)), "{\"entities\":[],\"relations\":[]}");
        Map<String, java.util.Set<String>> refs = TextbookParser.sectionBlockRefs(snapshot.lessons());
        assertEquals(java.util.Set.of("heading-ref", "body-ref"), refs.get(snapshot.sections().get(0).id()));
        assertEquals(java.util.Set.of("child-ref", "empty-ref"), refs.get(snapshot.sections().get(1).id()));
    }

    private static List<String> verifyContentWithLink(String hash) throws Exception {
        return verifyContentWithLink(hash, LESSON_JSON);
    }

    private static List<String> verifyContentWithLink(String ref, String json) throws Exception {
        TextbookParser.Bundle bundle = new TextbookParser().parseBlocks(
                List.of(new TextbookSourceInput("lesson.json", json)), "{\"entities\":[],\"relations\":[]}");
        TextbookParser.Lesson lesson = bundle.lessons().get(0);
        TextbookParser.Section section = bundle.sections().get(0);
        Map<String, Object> lessonRow = new HashMap<>(Map.of("id", lesson.id(), "filename", lesson.filename(),
                "blocks_json", lesson.blocksJson(), "textbook_id", lesson.textbookId(),
                "unit_id", lesson.unitId(), "lesson_id", lesson.lessonId()));
        List<Map<String, Object>> sectionRows = bundle.sections().stream().map(value -> {
            Map<String, Object> row = new HashMap<>();
            row.put("id", value.id());
            row.put("lesson_record_id", value.lessonRecordId());
            row.put("title", value.title());
            row.put("title_path", value.titlePath());
            row.put("level", value.level());
            row.put("parent_id", value.parentId());
            row.put("ordinal", value.ordinal());
            row.put("content", value.content());
            row.put("heading_block_id", value.headingBlockId());
            row.put("source_ref", value.ref());
            return row;
        }).toList();
        List<Map<String, Object>> chunkRows = bundle.chunks().stream().map(chunk -> {
            TextbookParser.Section owner = bundle.sections().stream()
                    .filter(value -> value.id().equals(chunk.sectionId())).findFirst().orElseThrow();
            return Map.<String, Object>of("chunk_start", chunk.startOffset(), "chunk_end", chunk.endOffset(),
                    "chunk_id", chunk.id(), "ordinal", chunk.ordinal(),
                    "source_refs", com.alibaba.fastjson2.JSON.toJSONString(chunk.sourceRefs()), "chunk_content", chunk.content(),
                    "section_id", owner.id(), "section_content", owner.content(), "blocks_json", lesson.blocksJson());
        }).toList();
        Connection connection = mock(Connection.class);
        TextbookImportService service = mock(TextbookImportService.class, CALLS_REAL_METHODS);
        Field mysql = TextbookImportService.class.getDeclaredField("mysql");
        mysql.setAccessible(true);
        mysql.set(service, connection);
        List<String> queries = new ArrayList<>();
        when(connection.prepareStatement(anyString())).thenAnswer(invocation -> {
            String query = invocation.getArgument(0);
            queries.add(query);
            List<Map<String, Object>> data;
            if (query.startsWith("SELECT id,filename,blocks_json")) data = List.of(lessonRow);
            else if (query.startsWith("SELECT s.id,s.lesson_record_id")) data = sectionRows;
            else if (query.startsWith("SELECT c.start_offset")) data = chunkRows;
            else if (query.startsWith("SELECT COUNT(*) FROM airag_textbook_graph_link")) {
                long invalid = query.contains("l.blocks_json IS NULL") || ref.equals(section.ref()) ? 0L : 1L;
                data = List.of(Map.of("count", invalid));
            } else if (query.contains("FROM airag_textbook_graph_link")) {
                data = List.of(Map.of("section_id", section.id(), "source_ref", ref));
            } else throw new AssertionError("Unexpected query: " + query);
            PreparedStatement statement = mock(PreparedStatement.class);
            ResultSet rows = mock(ResultSet.class);
            AtomicInteger position = new AtomicInteger(-1);
            when(rows.next()).thenAnswer(ignored -> position.incrementAndGet() < data.size());
            when(rows.getString(anyString())).thenAnswer(value -> {
                Object result = data.get(position.get()).get(value.getArgument(0));
                return result == null ? null : result.toString();
            });
            when(rows.getObject(anyString())).thenAnswer(value -> data.get(position.get()).get(value.getArgument(0)));
            when(rows.getInt(anyString())).thenAnswer(value -> ((Number) data.get(position.get())
                    .get(value.getArgument(0))).intValue());
            when(rows.getLong(anyInt())).thenAnswer(ignored -> ((Number) data.get(position.get()).get("count")).longValue());
            when(statement.executeQuery()).thenReturn(rows);
            return statement;
        });
        Method verify = TextbookImportService.class.getDeclaredMethod("verifyContent", String.class, long.class);
        verify.setAccessible(true);
        verify.invoke(service, "run", (long) bundle.chunks().size());
        return queries;
    }
}
