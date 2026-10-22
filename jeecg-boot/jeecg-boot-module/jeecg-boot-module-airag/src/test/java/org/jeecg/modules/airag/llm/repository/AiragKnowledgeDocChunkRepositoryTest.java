package org.jeecg.modules.airag.llm.repository;

import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.airag.llm.config.EmbedStoreConfigBean;
import org.jeecg.modules.airag.llm.vo.AiragKnowledgeDocChunkPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class AiragKnowledgeDocChunkRepositoryTest {
    private final EmbedStoreConfigBean config = new EmbedStoreConfigBean();
    private final DataSource dataSource = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private final PreparedStatement catalog = mock(PreparedStatement.class);
    private final PreparedStatement count = mock(PreparedStatement.class);
    private final PreparedStatement filteredCount = mock(PreparedStatement.class);
    private final PreparedStatement pageStatement = mock(PreparedStatement.class);
    private final ResultSet tableRows = mock(ResultSet.class);
    private final ResultSet pageRows = mock(ResultSet.class);
    private final List<String> sqls = new ArrayList<>();
    private AiragKnowledgeDocChunkRepository repository;

    @BeforeEach
    void setUp() throws Exception {
        repository = new AiragKnowledgeDocChunkRepository(config, dataSource);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenAnswer(invocation -> {
            String sql = invocation.getArgument(0);
            sqls.add(sql);
            if (sql.contains("pg_catalog.pg_class")) return catalog;
            if (sql.startsWith("SELECT count(*)")) {
                return sql.contains("strpos(") ? filteredCount : count;
            }
            return pageStatement;
        });
        when(catalog.executeQuery()).thenReturn(tableRows);
        when(tableRows.next()).thenReturn(true, false);
        when(tableRows.getString(1)).thenReturn("public");
        when(tableRows.getString(2)).thenReturn("embeddings_1024");
        stubCount(count, 21);
        stubCount(filteredCount, 1);
        when(pageStatement.executeQuery()).thenReturn(pageRows);
        when(pageRows.next()).thenReturn(true, false);
        when(pageRows.getString("store_table")).thenReturn("public.embeddings_1024");
        when(pageRows.getString("embedding_id")).thenReturn("embedding-1");
        when(pageRows.getString("content")).thenReturn("青岛\n原始分片");
        when(pageRows.getLong("chunk")).thenReturn(10L);
        when(pageRows.getInt("character_count")).thenReturn(7);
    }

    @Test
    void readsDimensionTableWithBoundIdsAndStableNumericPaging() throws Exception {
        AiragKnowledgeDocChunkPage result = repository.queryPage("know-1", "doc-1", null, 2, 10, "");
        assertEquals(21, result.getChunkCount());
        assertEquals(21, result.getTotal());
        assertEquals(10L, result.getRecords().get(0).getChunk());
        assertEquals("青岛\n原始分片", result.getRecords().get(0).getContent());
        assertEquals("public.embeddings_1024:embedding-1", result.getRecords().get(0).getId());
        assertTrue(sqls.get(2).contains("\"public\".\"embeddings_1024\""));
        assertTrue(sqls.get(2).contains("index_text::bigint"));
        assertTrue(sqls.get(2).contains("ORDER BY chunk ASC NULLS LAST, store_table, embedding_id"));
        assertFalse(sqls.get(2).contains("know-1"));
        verify(pageStatement).setObject(2, "know-1");
        verify(pageStatement).setObject(3, "doc-1");
        verify(pageStatement).setObject(4, 10);
        verify(pageStatement).setObject(5, 10L);
        verify(connection).setReadOnly(true);
        verify(connection).setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
        verify(connection).commit();
        verify(connection).close();
    }

    @Test
    void searchesLiteralContentAndFiltersMemoryUsername() throws Exception {
        String keyword = "50%_O'Reilly";
        AiragKnowledgeDocChunkPage result = repository.queryPage("know-1", "doc-1", "alice", 1, 20, keyword);
        assertEquals(21, result.getChunkCount());
        assertEquals(1, result.getTotal());
        assertTrue(sqls.get(3).contains("metadata->>'username' = ?"));
        assertTrue(sqls.get(3).contains("strpos(lower(content), lower(?)) > 0"));
        assertFalse(sqls.get(3).contains(keyword));
        verify(filteredCount).setObject(4, "alice");
        verify(filteredCount).setObject(5, keyword);
        verify(pageStatement).setObject(5, keyword);
        verify(pageStatement).setObject(6, 20);
    }

    @Test
    void supportsBaseAndDimensionTablesWithoutLoadingVectorArrays() throws Exception {
        when(tableRows.next()).thenReturn(true, true, false);
        when(tableRows.getString(2)).thenReturn("embeddings", "embeddings_1024");
        repository.queryPage("know-1", "doc-1", null, 1, 10, "");
        assertTrue(sqls.get(2).contains(" UNION ALL "));
        assertTrue(sqls.get(2).contains("\"public\".\"embeddings\""));
        assertFalse(sqls.get(2).contains("SELECT *"));
        assertFalse(sqls.get(2).contains("embedding,"));
        verify(catalog).setObject(2, "^embeddings_[0-9]+$");
        verify(pageStatement).setObject(5, "know-1");
        verify(pageStatement).setObject(6, "doc-1");
    }

    @Test
    void handlesMissingIndexAndLargeOffsets() throws Exception {
        when(pageRows.wasNull()).thenReturn(true);
        AiragKnowledgeDocChunkPage page = repository.queryPage("know-1", "doc-1", null, Integer.MAX_VALUE, 100, "");
        assertNull(page.getRecords().get(0).getChunk());
        verify(pageStatement).setObject(5, 214748364600L);
    }

    @Test
    void returnsEmptyWhenNoVectorTableExistsWithoutCreatingAnything() throws Exception {
        when(tableRows.next()).thenReturn(false);
        AiragKnowledgeDocChunkPage page = repository.queryPage("know-1", "doc-1", null, 1, 10, "");
        assertEquals(0, page.getTotal());
        assertTrue(page.getRecords().isEmpty());
        assertEquals(1, sqls.size());
        verifyNoInteractions(count, filteredCount, pageStatement);
        verify(connection).commit();
    }

    @Test
    void restrictsConfiguredSchemaAndRejectsUnsafeTableIdentifiers() throws Exception {
        config.setTable("rag.embeddings");
        repository.queryPage("know-1", "doc-1", null, 1, 10, "");
        assertTrue(sqls.get(0).contains("AND n.nspname = ?"));
        assertFalse(sqls.get(0).contains("pg_table_is_visible"));
        verify(catalog).setObject(3, "rag");
        reset(dataSource);
        config.setTable("embeddings; DROP TABLE x");
        assertThrows(JeecgBootException.class, () -> repository.queryPage("know-1", "doc-1", null, 1, 10, ""));
        verifyNoInteractions(dataSource);
    }

    @Test
    void reportsConnectionFailureInsteadOfReturningEmptySuccess() throws Exception {
        when(dataSource.getConnection()).thenThrow(new SQLException("offline", "08001"));
        JeecgBootException error = assertThrows(JeecgBootException.class,
                () -> repository.queryPage("know-1", "doc-1", null, 1, 10, ""));
        assertTrue(error.getMessage().contains("分片查询失败"));
    }

    private void stubCount(PreparedStatement statement, long value) throws SQLException {
        ResultSet rows = mock(ResultSet.class);
        when(statement.executeQuery()).thenReturn(rows);
        when(rows.next()).thenReturn(true);
        when(rows.getLong(1)).thenReturn(value);
    }
}
