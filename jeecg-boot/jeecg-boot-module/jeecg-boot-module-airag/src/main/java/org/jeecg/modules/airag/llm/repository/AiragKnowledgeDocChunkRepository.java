package org.jeecg.modules.airag.llm.repository;

import lombok.extern.slf4j.Slf4j;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.airag.llm.config.EmbedStoreConfigBean;
import org.jeecg.modules.airag.llm.vo.AiragKnowledgeDocChunk;
import org.jeecg.modules.airag.llm.vo.AiragKnowledgeDocChunkPage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

import static org.jeecg.modules.airag.llm.handler.EmbeddingHandler.*;

/**
 * 按文档读取真实 pgvector 分片。独立于业务主库，不调用模型或创建向量表。
 */
@Slf4j
@Repository
public class AiragKnowledgeDocChunkRepository {
    private final EmbedStoreConfigBean config;
    private final DataSource dataSource;

    @Autowired
    public AiragKnowledgeDocChunkRepository(EmbedStoreConfigBean config) {
        this(config, new DriverManagerDataSource(
                "jdbc:postgresql://" + config.getHost() + ":" + config.getPort() + "/" + config.getDatabase()
                        + "?connectTimeout=5&socketTimeout=30",
                config.getUser(), config.getPassword()));
    }

    AiragKnowledgeDocChunkRepository(EmbedStoreConfigBean config, DataSource dataSource) {
        this.config = config;
        this.dataSource = dataSource;
    }

    public AiragKnowledgeDocChunkPage queryPage(String knowledgeId, String docId, String username,
                                               int pageNo, int pageSize, String keyword) {
        AiragKnowledgeDocChunkPage page = new AiragKnowledgeDocChunkPage();
        page.setCurrent(pageNo);
        page.setSize(pageSize);
        String table = config.getTable();
        if (table == null || !table.matches("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)?")) {
            throw new JeecgBootException("向量存储表配置不合法");
        }

        try (Connection connection = dataSource.getConnection()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            List<String[]> tables = findTables(connection, table.toLowerCase(Locale.ROOT));
            if (tables.isEmpty()) {
                connection.commit();
                return page;
            }

            // 只允许配置的基础表和数字维度后缀表，标明来源以区分历史物理存储。
            StringJoiner union = new StringJoiner(" UNION ALL ");
            List<Object> params = new ArrayList<>();
            for (String[] source : tables) {
                union.add("SELECT ?::text AS store_table, embedding_id::text AS embedding_id, "
                        + "COALESCE(text, '') AS content, metadata->>'index' AS index_text FROM "
                        + quote(source[0]) + "." + quote(source[1])
                        + " WHERE metadata->>'" + EMBED_STORE_METADATA_KNOWLEDGEID + "' = ?"
                        + " AND metadata->>'" + EMBED_STORE_METADATA_DOCID + "' = ?"
                        + (username == null ? "" : " AND metadata->>'" + EMBED_STORE_METADATA_USER_NAME + "' = ?"));
                params.add(source[0] + "." + source[1]);
                params.add(knowledgeId);
                params.add(docId);
                if (username != null) {
                    params.add(username);
                }
            }
            String from = " FROM (" + union + ") chunks";
            long chunkCount = count(connection, from, params);
            page.setChunkCount(chunkCount);
            if (!keyword.isEmpty()) {
                from += " WHERE strpos(lower(content), lower(?)) > 0";
                params.add(keyword);
                page.setTotal(count(connection, from, params));
            } else {
                page.setTotal(chunkCount);
            }
            if (page.getTotal() > 0) {
                // 守卫转换兼容字符串/数字 index、缺失编号和异常历史元数据。
                String sql = "SELECT store_table, embedding_id, content, char_length(content) AS character_count, "
                        + "CASE WHEN index_text ~ '^[0-9]{1,18}$' THEN index_text::bigint END AS chunk"
                        + from + " ORDER BY chunk ASC NULLS LAST, store_table, embedding_id LIMIT ? OFFSET ?";
                List<Object> pageParams = new ArrayList<>(params);
                pageParams.add(pageSize);
                pageParams.add(((long) pageNo - 1) * pageSize);
                try (PreparedStatement statement = prepare(connection, sql, pageParams);
                     ResultSet rows = statement.executeQuery()) {
                    List<AiragKnowledgeDocChunk> records = new ArrayList<>();
                    while (rows.next()) {
                        AiragKnowledgeDocChunk chunk = new AiragKnowledgeDocChunk();
                        chunk.setStoreTable(rows.getString("store_table"));
                        chunk.setId(chunk.getStoreTable() + ":" + rows.getString("embedding_id"));
                        long index = rows.getLong("chunk");
                        chunk.setChunk(rows.wasNull() ? null : index);
                        chunk.setContent(rows.getString("content"));
                        chunk.setCharacterCount(rows.getInt("character_count"));
                        records.add(chunk);
                    }
                    page.setRecords(records);
                }
            }
            connection.commit();
            return page;
        } catch (SQLException e) {
            log.warn("查询知识库文档分片失败，SQLState={}", e.getSQLState(), e);
            throw new JeecgBootException("分片查询失败，请检查向量存储连接和表配置后重试");
        }
    }

    private List<String[]> findTables(Connection connection, String configuredTable) throws SQLException {
        String[] parts = configuredTable.split("\\.");
        String base = parts[parts.length - 1];
        List<Object> params = new ArrayList<>(List.of(base, "^" + base + "_[0-9]+$"));
        String sql = "SELECT n.nspname, c.relname FROM pg_catalog.pg_class c"
                + " JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace"
                + " WHERE c.relkind IN ('r', 'p') AND (c.relname = ? OR c.relname ~ ?)";
        if (parts.length == 2) {
            sql += " AND n.nspname = ?";
            params.add(parts[0]);
        } else {
            sql += " AND pg_catalog.pg_table_is_visible(c.oid)";
        }
        sql += " ORDER BY n.nspname, c.relname";
        try (PreparedStatement statement = prepare(connection, sql, params);
             ResultSet rows = statement.executeQuery()) {
            List<String[]> tables = new ArrayList<>();
            while (rows.next()) {
                tables.add(new String[]{rows.getString(1), rows.getString(2)});
            }
            return tables;
        }
    }

    private long count(Connection connection, String from, List<Object> params) throws SQLException {
        try (PreparedStatement statement = prepare(connection, "SELECT count(*)" + from, params);
             ResultSet rows = statement.executeQuery()) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private PreparedStatement prepare(Connection connection, String sql, List<Object> params) throws SQLException {
        PreparedStatement statement = connection.prepareStatement(sql);
        try {
            statement.setQueryTimeout(15);
            for (int i = 0; i < params.size(); i++) {
                statement.setObject(i + 1, params.get(i));
            }
            return statement;
        } catch (SQLException e) {
            statement.close();
            throw e;
        }
    }

    private static String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
