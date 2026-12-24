package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.pgvector.PgVectorEmbeddingStore;
import org.jeecg.ai.factory.AiModelFactory;
import org.jeecg.modules.airag.llm.entity.AiragModel;
import org.jeecg.modules.airag.llm.handler.EmbeddingHandler;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

/** 新增教材快照和书籍索引。可供未来页面复用，不向普通文档表写入。 */
public final class TextbookImportService implements AutoCloseable {
    /** 召回相似度下限：低于这个值的分片基本是噪声，正常命中通常在 0.75 以上。 */
    private static final double MIN_SEARCH_SCORE = 0.5;

    /** 正文去空白后的最短长度：低于此值多半只有页码或标题，模型据此只能靠扩写凑答案。 */
    private static final int MIN_CONTENT_CHARS = 20;

    /**
     * MySQL 连接。非 final：SSE 场景下工具执行发生在模型回调线程，
     * 可能晚于创建它的线程，连接被关闭后需要能重新打开。
     */
    private Connection mysql;
    private final Map<String, Object> config;
    private final String knowledgeId;
    private final String knowledgeName;
    private final String tenantId;
    private final AiragModel model;
    private final String modelKey;
    private final String lockName;
    private final boolean readOnly;
    /** 连接已被显式关闭后不再自动重连，避免 close 之后又被工具悄悄打开。 */
    private volatile boolean closed;
    /**
     * 当前主库是否为 PostgreSQL。
     * 教材导入的建表 DDL、锁函数和 upsert 语法在 MySQL 与 PG 之间不兼容，
     * 这里在建立连接时探测一次，后续按方言走不同分支。
     */
    private volatile Boolean postgresDialect;

    public TextbookImportService(Map<String, Object> config, String knowledgeId) throws Exception {
        this(config, knowledgeId, false);
    }

    public static TextbookImportService forRecallEvaluation(Map<String, Object> config, String knowledgeId)
            throws Exception {
        return new TextbookImportService(config, knowledgeId, true);
    }

    private TextbookImportService(Map<String, Object> config, String knowledgeId, boolean readOnly) throws Exception {
        this.config = config;
        this.knowledgeId = knowledgeId;
        this.readOnly = readOnly;
        mysql = openConnection();
        try {
            String embedId;
            try (PreparedStatement statement = connection().prepareStatement(
                    "SELECT name, embed_id, tenant_id, type FROM airag_knowledge WHERE id = ?")) {
                statement.setString(1, knowledgeId);
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) throw new IllegalArgumentException("目标知识库不存在：" + knowledgeId);
                    knowledgeName = rows.getString("name");
                    tenantId = rows.getString("tenant_id");
                    if ("memory".equalsIgnoreCase(rows.getString("type"))) {
                        throw new IllegalArgumentException("教材不能导入个人记忆库");
                    }
                    embedId = rows.getString("embed_id");
                }
            }
            model = loadModel(embedId);
            // 密钥不参与索引命名；模型身份与维度同时区分，避免同维度不同模型混用。
            modelKey = sha256(String.join("\n", Objects.toString(model.getId(), "yaml"),
                    model.getProvider(), model.getModelName(), Objects.toString(model.getBaseUrl(), "")));
            lockName = "airag-textbook-" + sha256(knowledgeId).substring(0, 32);
        } catch (Exception e) {
            closeQuietly(mysql);
            throw e;
        }
    }

    private Connection openConnection() throws SQLException {
        Properties props = new Properties();
        props.setProperty("user", setting(config, "spring.datasource.dynamic.datasource.master.username"));
        props.setProperty("password", setting(config, "spring.datasource.dynamic.datasource.master.password"));
        props.setProperty("connectTimeout", "10000");
        props.setProperty("socketTimeout", "30000");
        Connection opened = DriverManager.getConnection(
                setting(config, "spring.datasource.dynamic.datasource.master.url"), props);
        try {
            if (readOnly) opened.setReadOnly(true);
            return opened;
        } catch (SQLException error) {
            closeQuietly(opened);
            throw error;
        }
    }

    /**
     * 取一个可用的 MySQL 连接。
     *
     * <p>SSE 问答里工具由模型回调线程执行，可能晚于创建本对象的线程，
     * 若连接已被关闭或服务端断开，这里重新建立，避免工具全部失败。</p>
     */
    private synchronized Connection connection() throws SQLException {
        if (closed) {
            throw new SQLException("教材服务已关闭，无法再执行查询");
        }
        if (mysql == null || mysql.isClosed()) {
            mysql = openConnection();
        }
        return mysql;
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) return;
        try {
            connection.close();
        } catch (SQLException ignored) {
            // 关闭失败无需处理，连接即将被丢弃
        }
    }

    /**
     * 判断当前主库是否为 PostgreSQL（按连接元数据探测一次后缓存）。
     */
    private boolean isPostgres() throws SQLException {
        Boolean cached = postgresDialect;
        if (cached != null) {
            return cached;
        }
        java.sql.DatabaseMetaData meta = connection().getMetaData();
        String productName = meta == null ? null : meta.getDatabaseProductName();
        boolean detected = productName != null && productName.toLowerCase(Locale.ROOT).contains("postgre");
        postgresDialect = detected;
        return detected;
    }

    /**
     * 获取导入互斥锁。
     *
     * <p>MySQL 用 {@code GET_LOCK}，PG 用会话级咨询锁 {@code pg_try_advisory_lock}，
     * 两者都是会话级、无需额外建表，能在进程崩溃时随连接断开自动释放。</p>
     */
    private void acquireLock() throws SQLException {
        if (isPostgres()) {
            long lockKey = lockNameHash();
            try (PreparedStatement statement = connection().prepareStatement(
                    "SELECT pg_try_advisory_lock(?)")) {
                statement.setLong(1, lockKey);
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next() || !rows.getBoolean(1)) {
                        throw new IllegalStateException("该知识库已有教材导入正在运行，请稍后重试");
                    }
                }
            }
            return;
        }
        if (scalar("SELECT GET_LOCK(?,0)", lockName) != 1) {
            throw new IllegalStateException("该知识库已有教材导入正在运行，请稍后重试");
        }
    }

    /**
     * 释放导入互斥锁。MySQL 与 PG 的释放函数名不同，统一在这里分流。
     */
    private void releaseLock() throws SQLException {
        if (isPostgres()) {
            execute("SELECT pg_advisory_unlock(?)", lockNameHash());
            return;
        }
        execute("SELECT RELEASE_LOCK(?)", lockName);
    }

    /** 把锁名字符串稳定映射为 PG 咨询锁需要的 64 位整数。 */
    private long lockNameHash() {
        long hash = 1125899906842597L;
        for (int i = 0; i < lockName.length(); i++) {
            hash = 31 * hash + lockName.charAt(i);
        }
        return hash;
    }

    /**
     * 生成 upsert 的冲突更新子句。
     *
     * <p>MySQL 为 {@code ON DUPLICATE KEY UPDATE col=VALUES(col)}，
     * PG 为 {@code ON CONFLICT (cols) DO UPDATE SET col=EXCLUDED.col}。</p>
     */
    private String upsertClause(String conflictColumns, String... updateColumns) throws SQLException {
        if (isPostgres()) {
            StringJoiner assignments = new StringJoiner(", ");
            for (String column : updateColumns) {
                assignments.add(column + "=EXCLUDED." + column);
            }
            return " ON CONFLICT (" + conflictColumns + ") DO UPDATE SET " + assignments;
        }
        StringJoiner assignments = new StringJoiner(", ");
        for (String column : updateColumns) {
            assignments.add(column + "=VALUES(" + column + ")");
        }
        return " ON DUPLICATE KEY UPDATE " + assignments;
    }

    /**
     * NULL 安全的「不相等」比较表达式。
     *
     * <p>MySQL 用 {@code NOT (a <=> b)}，PostgreSQL 用标准 SQL {@code a IS DISTINCT FROM b}。</p>
     */
    private String isDistinctFrom(String left, String right) throws SQLException {
        return isPostgres()
                ? left + " IS DISTINCT FROM " + right
                : "NOT (" + left + " <=> " + right + ")";
    }

    private AiragModel loadModel(String embedId) throws SQLException {
        if (embedId != null && !embedId.isBlank()) {
            try (PreparedStatement statement = connection().prepareStatement(
                    "SELECT id, provider, model_name, base_url, credential, model_type, activate_flag"
                            + " FROM airag_model WHERE id = ?")) {
                statement.setString(1, embedId);
                try (ResultSet rows = statement.executeQuery()) {
                    if (rows.next()) {
                        if (!"EMBED".equals(rows.getString("model_type"))) {
                            throw new IllegalArgumentException("知识库配置的不是向量模型");
                        }
                        if (rows.getInt("activate_flag") == 1) {
                            AiragModel m = new AiragModel();
                            m.setId(rows.getString("id"));
                            m.setProvider(rows.getString("provider"));
                            m.setModelName(rows.getString("model_name"));
                            m.setBaseUrl(rows.getString("base_url"));
                            m.setCredential(rows.getString("credential"));
                            return m;
                        }
                    }
                }
            }
        }
        AiragModel m = new AiragModel();
        m.setProvider(setting(config, "jeecg.ai-chat.ai-model-embed.provider"));
        m.setModelName(setting(config, "jeecg.ai-chat.ai-model-embed.model"));
        m.setBaseUrl(setting(config, "jeecg.ai-chat.ai-model-embed.apiHost"));
        JSONObject credential = new JSONObject();
        credential.put("apiKey", setting(config, "jeecg.ai-chat.ai-model-embed.apiKey"));
        m.setCredential(credential.toJSONString());
        return m;
    }

    public Map<String, Object> targetSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("knowledgeName", knowledgeName);
        summary.put("provider", model.getProvider());
        summary.put("embeddingModel", model.getModelName());
        summary.put("modelId", Objects.toString(model.getId(), "yaml-default"));
        summary.put("tenantId", tenantId);
        return summary;
    }

    /**
     * 命令行入口按 appId 解析教材 agent 配置。
     *
     * <p>与 Web 入口的 {@link TextbookAgentResolver} 读取同一张 {@code airag_app} 表，
     * 保证两条链路用同一个远端模型与提示词；命令行没有 Spring 容器，故直接查库。</p>
     */
    public TextbookAgentResolver.ResolvedAgent resolveAgent(String appId) throws SQLException {
        if (appId == null || appId.isBlank()) throw new IllegalArgumentException("请提供教材应用 ID");
        try (PreparedStatement statement = connection().prepareStatement(
                "SELECT id, name, model_id, prompt, metadata FROM airag_app WHERE id = ?")) {
            statement.setString(1, appId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new IllegalArgumentException("教材应用不存在：" + appId);
                String modelId = rows.getString("model_id");
                if (modelId == null || modelId.isBlank()) {
                    throw new IllegalArgumentException("教材应用未配置模型：" + rows.getString("name"));
                }
                return new TextbookAgentResolver.ResolvedAgent(rows.getString("id"), modelId,
                        rows.getString("prompt"), null, null, null);
            }
        }
    }

    /** 读取应用指定的对话模型记录，模型名与凭证都来自数据库而非 yml。 */
    public AiragModel loadChatModel(String modelId) throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement(
                "SELECT id, name, provider, model_name, base_url, credential, model_type, activate_flag"
                        + " FROM airag_model WHERE id = ?")) {
            statement.setString(1, modelId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new IllegalArgumentException("模型记录不存在：" + modelId);
                if (!"LLM".equals(rows.getString("model_type"))) {
                    throw new IllegalArgumentException("教材应用选择的不是对话模型：" + rows.getString("name"));
                }
                if (rows.getInt("activate_flag") == 0) {
                    throw new IllegalArgumentException("模型未激活，请在模型管理中启用：" + rows.getString("name"));
                }
                AiragModel chatModel = new AiragModel();
                chatModel.setId(rows.getString("id"));
                chatModel.setProvider(rows.getString("provider"));
                chatModel.setModelName(rows.getString("model_name"));
                chatModel.setBaseUrl(rows.getString("base_url"));
                chatModel.setCredential(rows.getString("credential"));
                return chatModel;
            }
        }
    }

    public Map<String, Object> importBundle(TextbookParser.Bundle bundle) throws Exception {
        acquireLock();
        try {
            return importBundleLocked(bundle);
        } finally {
            releaseLock();
        }
    }

    private Map<String, Object> importBundleLocked(TextbookParser.Bundle bundle) throws Exception {
        if (bundle.chunks().isEmpty()) throw new IllegalArgumentException("没有可向量化正文");
        Set<String> textbooks = new TreeSet<>();
        bundle.lessons().forEach(lesson -> textbooks.add(lesson.textbookId()));
        if (textbooks.size() != 1) throw new IllegalArgumentException("单次导入必须属于同一本教材");
        String textbookId = textbooks.iterator().next();
        String runId = UUID.randomUUID().toString();
        boolean runCreated = false;
        try {
            createSchema();
            String existing = activeImport(textbookId);
            if (existing != null && scalar("SELECT COUNT(*) FROM airag_textbook_import WHERE id=?"
                    + " AND content_hash=? AND model_key=? AND state='COMPLETE'", existing,
                    bundle.fingerprint(), modelKey) == 1) {
                return Map.of("status", "SKIPPED_UNCHANGED", "importId", existing);
            }
            EmbeddingModel embeddingModel = AiModelFactory.createEmbeddingModel(EmbeddingHandler.buildModelOptions(model));
            // 先验证真实模型输出；模型错误时不创建向量表或内容版本。
            Embedding probe = embeddingModel.embed(bundle.chunks().get(0).content()).content();
            int dimension = probe.vector().length;
            String table = vectorTable(dimension);
            PgVectorEmbeddingStore store = store(table, dimension, true);
            try {
                connection().setAutoCommit(false);
                execute("INSERT INTO airag_textbook_import (id,knowledge_id,textbook_id,tenant_id,content_hash,"
                                + "model_key,vector_table,dimension,state,graph_json,warnings_json) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                        runId, knowledgeId, textbookId, tenantId, bundle.fingerprint(), modelKey, table, dimension,
                        "BUILDING", bundle.graphJson(), JSON.toJSONString(bundle.warnings()));
                saveBundle(runId, bundle);
                purgeStaleLinks(runId);
                connection().commit();
                runCreated = true;
            } catch (Exception e) {
                connection().rollback();
                throw e;
            } finally {
                connection().setAutoCommit(true);
            }

            Map<String, TextbookParser.Section> sections = new HashMap<>();
            bundle.sections().forEach(s -> sections.put(s.id(), s));
            Map<String, TextbookParser.Lesson> lessons = new HashMap<>();
            bundle.lessons().forEach(l -> lessons.put(l.id(), l));
            int total = bundle.chunks().size();
            for (int start = 0; start < total; start += 16) {
                List<TextbookParser.Chunk> batch = bundle.chunks().subList(start, Math.min(start + 16, total));
                List<TextSegment> segments = batch.stream().map(chunk -> {
                    TextbookParser.Section section = sections.get(chunk.sectionId());
                    TextbookParser.Lesson lesson = lessons.get(section.lessonRecordId());
                    Metadata metadata = Metadata.metadata("knowledgeId", knowledgeId)
                            .put("importId", runId).put("textbookId", lesson.textbookId())
                            .put("unitId", lesson.unitId()).put("lessonId", lesson.lessonId())
                            .put("sectionId", section.id()).put("chunkId", chunk.id())
                            .put("titlePath", section.titlePath()).put("modelKey", modelKey)
                            .put("startOffset", chunk.startOffset()).put("endOffset", chunk.endOffset());
                    if (section.ref() != null) metadata.put("ref", section.ref());
                    return TextSegment.from(section.titlePath() + "\n\n"
                            + (lesson.blocksJson() != null ? chunk.content()
                            : TextbookParser.stripDataHash(chunk.content())), metadata);
                }).toList();
                List<Embedding> vectors = embeddingModel.embedAll(segments).content();
                if (vectors.size() != batch.size() || vectors.stream().anyMatch(v -> v.vector().length != dimension)) {
                    throw new IllegalStateException("向量模型输出数量或维度不一致");
                }
                List<String> embeddingIds = batch.stream().map(c -> UUID.nameUUIDFromBytes((runId + ":" + c.id())
                        .getBytes(StandardCharsets.UTF_8)).toString()).toList();
                store.addAll(embeddingIds, vectors, segments);
                System.out.println("教材向量构建：" + (start + batch.size()) + "/" + total);
            }
            if (vectorCount(table, runId) != total) throw new IllegalStateException("向量入库数量与分片不一致");
            verifyContent(runId, total);
            try {
                connection().setAutoCommit(false);
                execute("UPDATE airag_textbook_import SET state='COMPLETE' WHERE id=?", runId);
                execute("INSERT INTO airag_textbook_binding (knowledge_id,textbook_id,active_import_id) VALUES (?,?,?)"
                                + upsertClause("knowledge_id,textbook_id", "active_import_id"),
                        knowledgeId, textbookId, runId);
                connection().commit();
            } catch (Exception e) {
                connection().rollback();
                throw e;
            } finally {
                connection().setAutoCommit(true);
            }
            return Map.of("status", "COMPLETE", "importId", runId, "vectorTable", table, "dimension", dimension);
        } catch (Exception e) {
            if (runCreated) {
                try {
                    execute("UPDATE airag_textbook_import SET state='FAILED' WHERE id=? AND state='BUILDING'", runId);
                } catch (SQLException markFailure) {
                    e.addSuppressed(markFailure);
                }
            }
            throw e;
        }
    }

    private void saveBundle(String runId, TextbookParser.Bundle bundle) throws SQLException {
        batch("INSERT INTO airag_textbook_lesson (import_id,id,textbook_id,unit_id,lesson_id,filename,markdown,blocks_json)"
                        + " VALUES (?,?,?,?,?,?,?,?)", bundle.lessons().stream().map(l -> new Object[]{runId,
                        l.id(), l.textbookId(), l.unitId(), l.lessonId(), l.filename(), l.markdown(), l.blocksJson()}).toList());
        batch("INSERT INTO airag_textbook_section (import_id,id,lesson_record_id,source_ref,title,level,parent_id,"
                        + "ordinal,start_offset,end_offset,content,title_path,heading_block_id) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                bundle.sections().stream().map(s -> new Object[]{runId, s.id(), s.lessonRecordId(), s.ref(),
                        s.title(), s.level(), s.parentId(), s.ordinal(), s.startOffset(), s.endOffset(), s.content(),
                        s.titlePath(), s.headingBlockId()}).toList());
        batch("INSERT INTO airag_textbook_chunk (import_id,id,section_id,ordinal,start_offset,end_offset,content,source_refs)"
                        + " VALUES (?,?,?,?,?,?,?,?)", bundle.chunks().stream().map(c -> new Object[]{runId, c.id(),
                        c.sectionId(), c.ordinal(), c.startOffset(), c.endOffset(), c.content(),
                        c.sourceRefs() == null ? null : com.alibaba.fastjson2.JSON.toJSONString(c.sourceRefs())}).toList());
        JSONObject graph = JSON.parseObject(bundle.graphJson());
        batch("INSERT INTO airag_textbook_graph_entity (import_id,id,payload) VALUES (?,?,?)",
                graph.getJSONArray("entities").stream().map(e -> new Object[]{runId,
                        ((JSONObject) e).getString("id"), JSON.toJSONString(e)}).toList());
        batch("INSERT INTO airag_textbook_graph_relation (import_id,id,source_id,target_id,payload) VALUES (?,?,?,?,?)",
                graph.getJSONArray("relations").stream().map(e -> {
                    JSONObject r = (JSONObject) e;
                    return new Object[]{runId, r.getString("id"), r.getString("source_id"), r.getString("target_id"),
                            r.toJSONString()};
                }).toList());
        batch("INSERT INTO airag_textbook_graph_link (import_id,entity_id,section_id,textbook_id,unit_id,lesson_id,"
                        + "source_ref,status) VALUES (?,?,?,?,?,?,?,?)", bundle.graphLinks().stream().map(l -> new Object[]{
                        runId, l.entityId(), l.sectionId(), l.textbookId(), l.unitId(), l.lessonId(), l.ref(), l.status()}).toList());
    }

    /**
     * 发布前统一清理失效锚点映射：只删 link，实体和关系原样保留。
     * 与解析层「不再生成 missing」语义一致，作为历史残留的兜底。
     */
    private void purgeStaleLinks(String runId) throws SQLException {
        execute("DELETE FROM airag_textbook_graph_link WHERE import_id=? AND status='missing'", runId);
    }

    public List<Map<String, Object>> verify() throws Exception {
        List<Map<String, Object>> reports = new ArrayList<>();
        try (PreparedStatement statement = connection().prepareStatement("SELECT i.* FROM airag_textbook_binding b"
                + " JOIN airag_textbook_import i ON i.id=b.active_import_id WHERE b.knowledge_id=?")) {
            statement.setString(1, knowledgeId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String id = rows.getString("id");
                    Map<String, Object> report = new LinkedHashMap<>();
                    report.put("importId", id);
                    report.put("textbookId", rows.getString("textbook_id"));
                    report.put("state", rows.getString("state"));
                    long chunks = 0;
                    for (String kind : List.of("lesson", "section", "chunk", "graph_entity", "graph_relation", "graph_link")) {
                        long count = scalar("SELECT COUNT(*) FROM airag_textbook_" + kind + " WHERE import_id=?", id);
                        report.put(kind, count);
                        if (kind.equals("chunk")) chunks = count;
                    }
                    String table = rows.getString("vector_table");
                    long vectors = vectorCount(table, id);
                    report.put("vectorCount", vectors);
                    report.put("vectorTable", table);
                    if (vectors != chunks || chunks == 0 || !"COMPLETE".equals(rows.getString("state"))) {
                        throw new IllegalStateException("教材业务数据与向量数据校验失败");
                    }
                    verifyContent(id, chunks);
                    report.put("contentIntegrity", "PASS");
                    Map<String, Long> linkStates = graphLinkStates(id);
                    // 失效锚点应已在发布前清理；残留说明清理未生效。
                    if (linkStates.getOrDefault("missing", 0L) != 0) {
                        throw new IllegalStateException("失效锚点映射未清理，仍存在 "
                                + linkStates.get("missing") + " 条");
                    }
                    report.put("graphLinkStates", linkStates);
                    report.put("warnings", JSON.parseArray(rows.getString("warnings_json")));
                    reports.add(report);
                }
            }
        }
        if (reports.isEmpty()) throw new IllegalStateException("目标知识库没有已发布的教材导入版本");
        return reports;
    }

    private void verifyContent(String runId, long expectedChunks) throws SQLException {
        TextbookParser.Bundle snapshot = blockSnapshot(runId);
        Map<String, TextbookParser.Section> expectedSections = new HashMap<>();
        Map<String, TextbookParser.Chunk> expectedBlockChunks = new HashMap<>();
        if (snapshot != null) {
            snapshot.sections().forEach(section -> expectedSections.put(section.id(), section));
            snapshot.chunks().forEach(chunk -> expectedBlockChunks.put(chunk.id(), chunk));
            verifyBlockSections(runId, expectedSections);
        }
        Set<String> checkedBlockChunks = new HashSet<>();
        long checked = 0;
        try (PreparedStatement statement = connection().prepareStatement("SELECT c.start_offset chunk_start,c.end_offset chunk_end,"
                + "c.id chunk_id,c.ordinal,c.source_refs,c.content chunk_content,s.id section_id,"
                + "s.start_offset section_start,s.end_offset section_end,s.content section_content,"
                + "l.markdown,l.blocks_json FROM airag_textbook_chunk c JOIN airag_textbook_section s"
                + " ON s.import_id=c.import_id AND s.id=c.section_id JOIN airag_textbook_lesson l"
                + " ON l.import_id=s.import_id AND l.id=s.lesson_record_id WHERE c.import_id=?")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String markdown = rows.getString("markdown");
                    String body = rows.getString("section_content");
                    String chunk = rows.getString("chunk_content");
                    int cs = rows.getInt("chunk_start"), ce = rows.getInt("chunk_end");
                    if (rows.getString("blocks_json") != null) {
                        String chunkId = rows.getString("chunk_id");
                        TextbookParser.Chunk expected = expectedBlockChunks.get(chunkId);
                        if (expected == null || rows.getInt("ordinal") != expected.ordinal()) {
                            throw new IllegalStateException("教材块分片序号与正式快照不一致");
                        }
                        verifyBlockChunk(expectedSections.get(rows.getString("section_id")),
                                expected, body, chunk, cs, ce, rows.getString("source_refs"));
                        checkedBlockChunks.add(chunkId);
                    } else {
                        int ss = rows.getInt("section_start"), se = rows.getInt("section_end");
                        if (markdown == null || ss < 0 || se < ss || se > markdown.length() || cs < 0 || ce < cs
                                || ce > body.length() || !markdown.substring(ss, se).equals(body)
                                || !body.substring(cs, ce).equals(chunk)) {
                            throw new IllegalStateException("教材正文与保存的位置范围不一致");
                        }
                    }
                    checked++;
                }
            }
        }
        if (!checkedBlockChunks.equals(expectedBlockChunks.keySet())) {
            throw new IllegalStateException("教材块分片与正式快照不一致");
        }
        if (checked != expectedChunks) throw new IllegalStateException("教材分片存在缺失的标题或课时关联");
        long invalidLinks = scalar("SELECT COUNT(*) FROM airag_textbook_graph_link g"
                + " LEFT JOIN airag_textbook_section s ON s.import_id=g.import_id AND s.id=g.section_id"
                + " LEFT JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE g.import_id=? AND g.status='matched' AND (s.id IS NULL OR l.id IS NULL"
                + " OR (l.blocks_json IS NULL AND " + isDistinctFrom("g.source_ref", "s.source_ref") + ")"
                + " OR " + isDistinctFrom("g.textbook_id", "l.textbook_id")
                + " OR " + isDistinctFrom("g.unit_id", "l.unit_id")
                + " OR " + isDistinctFrom("g.lesson_id", "l.lesson_id") + ")", runId);
        if (invalidLinks != 0) throw new IllegalStateException("图谱正文映射未保留正确业务 ID 或锚点");
        if (snapshot != null) {
            Map<String, Set<String>> blockRefs;
            try {
                blockRefs = TextbookParser.sectionBlockRefs(snapshot.lessons());
            } catch (java.io.IOException error) {
                throw new IllegalStateException("正式教材块锚点无法重建", error);
            }
            try (PreparedStatement statement = connection().prepareStatement("SELECT g.section_id,g.source_ref"
                    + " FROM airag_textbook_graph_link g JOIN airag_textbook_section s"
                    + " ON s.import_id=g.import_id AND s.id=g.section_id JOIN airag_textbook_lesson l"
                    + " ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                    + " WHERE g.import_id=? AND g.status='matched' AND l.blocks_json IS NOT NULL")) {
                statement.setString(1, runId);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String sectionId = rows.getString("section_id");
                        String ref = rows.getString("source_ref");
                        TextbookParser.Section section = expectedSections.get(sectionId);
                        if (section == null || (!Objects.equals(ref, section.ref())
                                && (ref == null || !blockRefs.getOrDefault(sectionId, Set.of()).contains(ref)))) {
                            throw new IllegalStateException("图谱正文映射未保留正确业务 ID 或锚点");
                        }
                    }
                }
            }
        }
    }

    private TextbookParser.Bundle blockSnapshot(String runId) throws SQLException {
        List<TextbookSourceInput> lessons = new ArrayList<>();
        Map<String, List<String>> identities = new HashMap<>();
        try (PreparedStatement statement = connection().prepareStatement("SELECT id,filename,blocks_json,textbook_id,unit_id,lesson_id"
                + " FROM airag_textbook_lesson WHERE import_id=? AND blocks_json IS NOT NULL")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    lessons.add(new TextbookSourceInput(rows.getString("filename"), rows.getString("blocks_json")));
                    identities.put(rows.getString("id"), Arrays.asList(rows.getString("textbook_id"),
                            rows.getString("unit_id"), rows.getString("lesson_id")));
                }
            }
        }
        if (lessons.isEmpty()) return null;
        try {
            TextbookParser.Bundle bundle = new TextbookParser().parseBlocks(lessons, "{\"entities\":[],\"relations\":[]}");
            for (TextbookParser.Lesson lesson : bundle.lessons()) {
                if (!List.of(lesson.textbookId(), lesson.unitId(), lesson.lessonId()).equals(identities.get(lesson.id()))) {
                    throw new IllegalStateException("正式 lesson 的业务身份与块 JSON 不一致");
                }
            }
            return bundle;
        } catch (java.io.IOException error) {
            throw new IllegalStateException("正式教材块 JSON 无法重建", error);
        }
    }

    private void verifyBlockSections(String runId, Map<String, TextbookParser.Section> expected) throws SQLException {
        Set<String> checked = new HashSet<>();
        try (PreparedStatement statement = connection().prepareStatement("SELECT s.id,s.lesson_record_id,s.title,s.title_path,"
                + "s.level,s.parent_id,s.ordinal,s.content,s.heading_block_id,s.source_ref,"
                + "s.start_offset,s.end_offset FROM airag_textbook_section s JOIN airag_textbook_lesson l"
                + " ON l.import_id=s.import_id AND l.id=s.lesson_record_id WHERE s.import_id=? AND l.blocks_json IS NOT NULL")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String sectionId = rows.getString("id");
                    TextbookParser.Section section = expected.get(sectionId);
                    if (section == null || !section.content().equals(rows.getString("content"))
                            || !section.lessonRecordId().equals(rows.getString("lesson_record_id"))
                            || !section.title().equals(rows.getString("title"))
                            || !section.titlePath().equals(rows.getString("title_path"))
                            || !Objects.equals(section.parentId(), rows.getString("parent_id"))
                            || section.level() != rows.getInt("level") || section.ordinal() != rows.getInt("ordinal")
                            || !Objects.equals(section.headingBlockId(), rows.getString("heading_block_id"))
                            || !Objects.equals(section.ref(), rows.getString("source_ref"))
                            || rows.getObject("start_offset") != null || rows.getObject("end_offset") != null) {
                        throw new IllegalStateException("教材章节与正式块快照不一致");
                    }
                    checked.add(sectionId);
                }
            }
        }
        if (!checked.equals(expected.keySet())) throw new IllegalStateException("教材正式块章节存在缺失");
    }

    static void verifyBlockChunk(TextbookParser.Section section, TextbookParser.Chunk expected,
                                 String body, String content, int start, int end, String refsJson) {
        if (section == null || expected == null || !expected.sectionId().equals(section.id())
                || !section.content().equals(body) || start != expected.startOffset() || end != expected.endOffset()
                || !expected.content().equals(content) || !body.substring(start, end).equals(content)
                || !Objects.equals(sourceRefs(com.alibaba.fastjson2.JSON.toJSONString(expected.sourceRefs())), sourceRefs(refsJson))) {
            throw new IllegalStateException("教材分片正文或来源范围与正式块快照不一致");
        }
    }

    private Map<String, Long> graphLinkStates(String runId) throws SQLException {
        Map<String, Long> result = new TreeMap<>();
        try (PreparedStatement s = connection().prepareStatement("SELECT status,COUNT(*) n FROM airag_textbook_graph_link"
                + " WHERE import_id=? GROUP BY status")) {
            s.setString(1, runId);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) result.put(r.getString(1), r.getLong(2));
            }
        }
        return result;
    }

    /**
     * 统计章节的图谱实体覆盖率，用于判断图谱在章节问题中的可用程度。
     * 只读查询；以当前可用导入版本为范围，不修改任何数据。
     */
    public Map<String, Object> graphCoverage() throws SQLException {
        String runId = activeRunId();
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("importId", runId);
        report.put("lessons", coverageByLesson(runId));
        report.put("topSections", coverageBySection(runId));
        report.put("summary", coverageSummary(runId));
        return report;
    }

    private String activeRunId() throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement("SELECT b.active_import_id FROM airag_textbook_binding b"
                + " JOIN airag_textbook_import i ON i.id=b.active_import_id"
                + " WHERE b.knowledge_id=? AND i.state='COMPLETE'")) {
            statement.setString(1, knowledgeId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new IllegalStateException("目标知识库没有已发布的教材导入版本");
                return rows.getString(1);
            }
        }
    }

    private Map<String, Object> coverageSummary(String runId) throws SQLException {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("sections", scalar("SELECT COUNT(*) FROM airag_textbook_section WHERE import_id=?", runId));
        summary.put("sectionsWithEntity", scalar("SELECT COUNT(DISTINCT s.id) FROM airag_textbook_section s"
                + " JOIN airag_textbook_graph_link g ON g.import_id=s.import_id AND g.section_id=s.id"
                + " WHERE s.import_id=? AND g.status='matched'", runId));
        summary.put("entities", scalar("SELECT COUNT(*) FROM airag_textbook_graph_entity WHERE import_id=?", runId));
        summary.put("entitiesLinked", scalar("SELECT COUNT(DISTINCT entity_id) FROM airag_textbook_graph_link"
                + " WHERE import_id=? AND status='matched'", runId));
        summary.put("relations", scalar("SELECT COUNT(*) FROM airag_textbook_graph_relation WHERE import_id=?", runId));
        summary.put("relationsBothEndsLinked", scalar("SELECT COUNT(*) FROM airag_textbook_graph_relation r"
                + " WHERE r.import_id=? AND EXISTS (SELECT 1 FROM airag_textbook_graph_link a WHERE a.import_id=r.import_id"
                + " AND a.entity_id=r.source_id AND a.status='matched') AND EXISTS (SELECT 1 FROM airag_textbook_graph_link b"
                + " WHERE b.import_id=r.import_id AND b.entity_id=r.target_id AND b.status='matched')", runId));
        return summary;
    }

    private List<Map<String, Object>> coverageByLesson(String runId) throws SQLException {
        List<Map<String, Object>> result = new ArrayList<>();
        try (PreparedStatement statement = connection().prepareStatement("SELECT l.lesson_id,l.filename,"
                + "COUNT(s.id) section_count,COUNT(DISTINCT s.id) covered_sections,"
                + "COUNT(DISTINCT g.entity_id) entity_count FROM airag_textbook_lesson l"
                + " LEFT JOIN airag_textbook_section s ON s.import_id=l.import_id AND s.lesson_record_id=l.id"
                + " LEFT JOIN airag_textbook_graph_link g ON g.import_id=s.import_id AND g.section_id=s.id"
                + " AND g.status='matched' WHERE l.import_id=? GROUP BY l.lesson_id,l.filename ORDER BY l.filename")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    long sections = rows.getLong("section_count");
                    long covered = rows.getLong("covered_sections");
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("lessonId", rows.getString("lesson_id"));
                    item.put("filename", rows.getString("filename"));
                    item.put("sections", sections);
                    item.put("sectionsWithEntity", covered);
                    item.put("entities", rows.getLong("entity_count"));
                    item.put("coverage", sections == 0 ? 0.0 : Math.round(covered * 1000.0 / sections) / 1000.0);
                    result.add(item);
                }
            }
        }
        return result;
    }

    private List<Map<String, Object>> coverageBySection(String runId) throws SQLException {
        List<Map<String, Object>> result = new ArrayList<>();
        try (PreparedStatement statement = connection().prepareStatement("SELECT s.title_path,s.source_ref,"
                + "COUNT(DISTINCT g.entity_id) n FROM airag_textbook_section s"
                + " JOIN airag_textbook_graph_link g ON g.import_id=s.import_id AND g.section_id=s.id"
                + " AND g.status='matched' WHERE s.import_id=? GROUP BY s.id,s.title_path,s.source_ref"
                + " ORDER BY n DESC, s.title_path LIMIT 20")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("titlePath", rows.getString("title_path"));
                    item.put("ref", rows.getString("source_ref"));
                    item.put("entities", rows.getLong("n"));
                    result.add(item);
                }
            }
        }
        return result;
    }

    /** 返回原始正文与可定位元数据；不调用对话模型，也不把图谱推断当原文。 */
    public List<Map<String, Object>> search(String query) throws Exception {
        return search(query, null, 5);
    }

    /**
     * 向量召回，可按章节过滤。
     *
     * @param sectionIds 非空时只召回这些章节下的分片；为空表示全库召回
     * @param topK       返回条数上限
     */
    public List<Map<String, Object>> search(String query, List<String> sectionIds, int topK) throws Exception {
        if (query.isBlank() || query.length() > 2000) throw new IllegalArgumentException("检索问题长度应为1至2000字符");
        int limit = topK <= 0 ? 5 : Math.min(topK, 50);
        // 同一段正文可能在多个课时下各建一次索引，召回后要先去重，所以多取一些候选
        int candidates = Math.min(limit * 3, 150);
        List<Map<String, Object>> results = new ArrayList<>();
        EmbeddingModel embeddingModel = null;
        Embedding queryVector = null;
        try (PreparedStatement statement = connection().prepareStatement("SELECT i.id,i.vector_table,i.dimension,i.model_key"
                + " FROM airag_textbook_binding b JOIN airag_textbook_import i ON i.id=b.active_import_id"
                + " WHERE b.knowledge_id=? AND i.state='COMPLETE'")) {
            statement.setString(1, knowledgeId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (!modelKey.equals(rows.getString("model_key"))) {
                        throw new IllegalStateException("知识库向量模型已变化，请重新导入建索引后检索");
                    }
                    if (embeddingModel == null) {
                        embeddingModel = AiModelFactory.createEmbeddingModel(EmbeddingHandler.buildModelOptions(model));
                        queryVector = embeddingModel.embed(query).content();
                    }
                    int dimension = rows.getInt("dimension");
                    if (queryVector.vector().length != dimension) throw new IllegalStateException("检索向量维度不一致");
                    String runId = rows.getString("id");
                    // 章节问题只召回该章节下的分片，避免跨章节噪声。
                    var filter = metadataKey("importId").isEqualTo(runId);
                    if (sectionIds != null && !sectionIds.isEmpty()) {
                        filter = filter.and(metadataKey("sectionId").isIn(sectionIds));
                    }
                    var matches = store(rows.getString("vector_table"), dimension, false).search(
                            EmbeddingSearchRequest.builder().queryEmbedding(queryVector).maxResults(candidates)
                                    .minScore(MIN_SEARCH_SCORE).filter(filter).build()).matches();
                    for (var match : matches) {
                        String chunkId = match.embedded().metadata().getString("chunkId");
                        results.add(readHit(runId, chunkId, match.score()));
                    }
                }
            }
        }
        if (embeddingModel == null) throw new IllegalStateException("目标知识库没有已发布的教材导入版本");
        results.sort(Comparator.comparingDouble(r -> -(Double) r.get("score")));
        return distinctHits(results).stream().filter(TextbookImportService::usableHit).limit(limit).toList();
    }

    /**
     * 分片是否值得交给模型。
     *
     * <p>教材里存在只有页码的"空心分片"（正文就是 {@code "\n1 \n"} 这种），它们的向量位置
     * 常常离问题很近，会挤掉真正有内容的命中；模型拿到这种片段只能靠扩写凑答案，
     * 是重复退化的温床。正文去掉空白后过短的一律不返回。</p>
     */
    static boolean usableHit(Map<String, Object> hit) {
        Object content = hit.get("content");
        String text = TextbookParser.stripDataHash(content == null ? "" : String.valueOf(content));
        return text.replaceAll("\\s+", "").length() >= MIN_CONTENT_CHARS;
    }

    /**
     * 按「标题路径 + 正文」折叠重复命中，保留相似度最高的那条。
     *
     * <p>教材里同一段正文若在多个课时中重复出现，会各自建成分片，全库召回时就会连着
     * 返回好几条同文结果：既挤占 topK 额度，又让模型看到多个只差 ID 的相似条目
     * （实测出现过同一标题三条、各自带不同 sectionId，模型据此串号引用）。
     * 入参已按分数降序排列，因此保留先出现的一条即可。</p>
     */
    private static List<Map<String, Object>> distinctHits(List<Map<String, Object>> hits) {
        Map<String, Map<String, Object>> distinct = new LinkedHashMap<>();
        for (Map<String, Object> hit : hits) {
            String key = hit.get("titlePath") + "\u0000" + String.valueOf(hit.get("content")).strip();
            distinct.putIfAbsent(key, hit);
        }
        return new ArrayList<>(distinct.values());
    }

    /**
     * 按意图路由的教材问答编排（只做检索与结构化返回，不调用对话模型）。
     *
     * <p>章节问题优先用目录 + 图谱实体；图谱覆盖不足时回退到章节正文与向量检索。
     * 局部事实与全局问题走向量检索 / 目录概览。返回内容均标注来源，不把图谱推断当教材原文。</p>
     */
    public Map<String, Object> ask(String question) throws Exception {
        return ask(question, null);
    }

    /**
     * 按意图路由的教材问答编排，可传入当前阅读位置。
     *
     * @param currentSectionId 当前阅读位置对应的章节；用于解析「这一章」这类指示代词，可为空
     */
    public Map<String, Object> ask(String question, String currentSectionId) throws Exception {
        if (question == null || question.isBlank()) throw new IllegalArgumentException("问题不能为空");
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> intent = TextbookIntentClassifier.classify(question);
        result.put("question", question);
        result.put("intent", intent);
        result.put("status", "ok");
        TextbookQueryService query = new TextbookQueryService(mysql, knowledgeId, activeRunId());
        String category = (String) intent.get("category");
        switch (category) {
            case "CHAPTER" -> askChapter(question, currentSectionId, query, result);
            case "GLOBAL" -> askGlobal(query, result);
            default -> askLocal(question, query, result);
        }
        return result;
    }

    private void askChapter(String question, String currentSectionId, TextbookQueryService query,
                            Map<String, Object> result) throws Exception {
        TextbookIntentClassifier.ChapterReference reference =
                TextbookIntentClassifier.parseChapterReference(question);
        result.put("chapterReference", reference.text());
        result.put("chapterReferenceType", reference.type().name());

        String sectionId;
        if (reference.type() == TextbookIntentClassifier.ChapterReferenceType.EXPLICIT) {
            // 编号与标点归一化后匹配；重名或低置信时要求澄清，不盲选第一条 LIKE 结果。
            Map<String, Object> resolved = query.resolveSections(reference.text(), 5);
            result.put("chapterCandidates", resolved.get("candidates"));
            result.put("chapterMatched", resolved.get("matched"));
            result.put("chapterAmbiguous", resolved.get("ambiguous"));
            if (!Boolean.TRUE.equals(resolved.get("matched"))) {
                // 明确引用却匹配不到：要求澄清，不静默回退到向量检索。
                result.put("status", "needClarification");
                result.put("message", "未能唯一确定「" + reference.text() + "」对应的章节，请用完整标题路径确认");
                result.put("suggestions", query.listOutline(null, null, 20));
                return;
            }
            List<?> candidates = (List<?>) resolved.get("candidates");
            sectionId = (String) ((Map<?, ?>) candidates.get(0)).get("sectionId");
        } else if (reference.type() == TextbookIntentClassifier.ChapterReferenceType.DEICTIC) {
            if (currentSectionId == null || currentSectionId.isBlank()) {
                // 指示代词没有实际章节名，必须结合阅读位置，不能拿代词去匹配标题。
                result.put("status", "needContext");
                result.put("message", "「" + reference.text() + "」需要当前阅读位置才能定位，请直接说明章节名或编号");
                return;
            }
            sectionId = currentSectionId;
            result.put("resolvedFrom", "currentSection");
        } else {
            result.put("status", "needClarification");
            result.put("message", "未能识别章节引用，请说明章节名或编号");
            result.put("suggestions", query.listOutline(null, null, 20));
            return;
        }

        Map<String, Object> outline = query.getChapterOutline(sectionId);
        result.put("chapterOutline", outline);
        List<Map<String, Object>> entities = query.getEntitiesBySection(sectionId);
        result.put("entities", entities);
        result.put("entityCount", entities.size());
        // 图谱覆盖不足时明确回退，不假装有数据。
        result.put("graphCovered", !entities.isEmpty());
        result.put("section", query.getSection(sectionId, 4000));
        // 章级节点自身正文通常很短，真正内容在子孙节点；按整棵子树过滤召回。
        List<String> sectionIds = query.collectSectionIds(sectionId);
        result.put("sectionCount", sectionIds.size());
        List<Map<String, Object>> hits = search(question, sectionIds, 8);
        result.put("hits", hits);
        result.put("hitCount", hits.size());
        if (hits.isEmpty()) {
            result.put("retrievalFallback", "该章节未召回到分片，可能尚未向量化");
        }
        if (entities.isEmpty()) {
            result.put("graphFallback", "该章节无关联实体，已回退到目录与正文");
        }
    }

    private void askGlobal(TextbookQueryService query, Map<String, Object> result) throws SQLException {
        String outline = query.getBookOutline();
        result.put("outline", outline);
        result.put("outlineLines", outline.lines().count());
        result.put("note", "全局问题返回完整目录；正文总结需要读取相关章节，不能只依据目录或少量片段");
    }

    private void askLocal(String question, TextbookQueryService query, Map<String, Object> result) throws Exception {
        List<Map<String, Object>> hits = search(question);
        result.put("hits", hits);
        if (!hits.isEmpty()) {
            String sectionId = (String) hits.get(0).get("sectionId");
            result.put("entities", query.getEntitiesBySection(sectionId));
            result.put("section", query.getSection(sectionId, 4000));
        }
    }

    // ==================== 供模型工具调用的薄封装 ====================

    /** 新目录工具只返回完整 Markdown 标题树，既有 listOutline 保持不变。 */
    public String bookOutlineForTool() throws SQLException {
        return query().getBookOutline();
    }

    /** 返回匹配候选及歧义标记，不把第一个 LIKE 结果默认为用户指定章节。 */
    public Map<String, Object> resolveSectionsForTool(String keyword, int limit) throws SQLException {
        return query().resolveSections(keyword, limit);
    }

    /** 目录查询，供 listOutline 工具使用：两层有界返回，并带上截断标记。 */
    public Map<String, Object> outlineNodesForTool(String lessonId, String parentId, int limit)
            throws SQLException {
        return query().outlineNodesForTool(lessonId, parentId, limit);
    }

    /** 章节关联实体，供 getChapterEntities 工具使用。 */
    public List<Map<String, Object>> getEntitiesForTool(String sectionId) throws SQLException {
        return query().getEntitiesBySection(sectionId);
    }

    public Map<String, Object> searchByGraphForTool(String query, int topK) throws Exception {
        return searchByGraphForTool(query, topK, null);
    }

    public Map<String, Object> searchByGraphForTool(String query, int topK,
                                                  TextbookToolBuilder.HitReporter reporter) throws Exception {
        return searchByGraph(query, topK, reporter, true);
    }

    public Map<String, Object> searchByGraphForEvaluation(String query, int topK) throws Exception {
        return searchByGraph(query, topK, null, false);
    }

    private Map<String, Object> searchByGraph(String query, int topK,
                                             TextbookToolBuilder.HitReporter reporter, boolean compact) throws Exception {
        if (query == null || query.isBlank() || query.length() > 2000) {
            throw new IllegalArgumentException("检索问题长度应为1至2000字符");
        }
        int limit = topK <= 0 ? 5 : Math.min(topK, 50);
        TextbookQueryService queryService = query();
        Map<String, Object> graph = queryService.searchGraph(query, 10, 16);
        Set<String> expandedSectionIds = new LinkedHashSet<>();
        for (Object sectionId : (List<?>) graph.get("sectionIds")) {
            String id = String.valueOf(sectionId);
            if (!expandedSectionIds.contains(id)) expandedSectionIds.addAll(queryService.collectSectionIds(id));
        }
        Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
        if (!expandedSectionIds.isEmpty()) {
            for (Map<String, Object> hit : search(query, new ArrayList<>(expandedSectionIds), limit)) {
                merged.putIfAbsent(String.valueOf(hit.get("chunkId")), hit);
            }
        }
        boolean supplementGlobal = expandedSectionIds.isEmpty() || merged.size() < Math.min(3, limit);
        if (supplementGlobal) {
            for (Map<String, Object> hit : search(query, null, limit)) {
                merged.putIfAbsent(String.valueOf(hit.get("chunkId")), hit);
            }
        }
        List<Map<String, Object>> hits = merged.values().stream().limit(limit).toList();
        if (reporter != null && !hits.isEmpty()) reporter.report("searchByGraph", hits);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", expandedSectionIds.isEmpty() ? "global_fallback"
                : supplementGlobal ? "graph_plus_global" : "graph_guided");
        result.put("entities", compactGraphItems(graph.get("entities"), List.of("name", "description", "sectionTitlePaths")));
        result.put("relations", compactGraphItems(graph.get("relations"), List.of("source", "relation", "target")));
        result.put("hits", compact ? hits.stream().map(TextbookToolBuilder::compactHitForTool).toList() : hits);
        return result;
    }

    private static List<Map<String, Object>> compactGraphItems(Object items, List<String> fields) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (items instanceof List<?> values) {
            for (Object value : values) {
                if (!(value instanceof Map<?, ?> item)) continue;
                Map<String, Object> compact = new LinkedHashMap<>();
                for (String field : fields) compact.put(field, item.get(field));
                result.add(compact);
            }
        }
        return result;
    }

    /**
     * 读取章节内容，供 getChapterContent 工具使用。
     *
     * <p>不传 query 时按子树顺序读取正文；传入 query 时才做子树内语义检索。</p>
     *
     * @param sectionId 章节 ID
     * @param query     可选的检索关键词
     * @param topK      返回片段上限
     */
    public Map<String, Object> getChapterContentForTool(String sectionId, String query, int topK)
            throws Exception {
        return getChapterContentForTool(sectionId, query, topK, 0);
    }

    /** offset 是顺序正文的字符位置；检索模式不接受续读位置。 */
    public Map<String, Object> getChapterContentForTool(String sectionId, String query, int topK, int offset)
            throws Exception {
        return getChapterContentForTool(sectionId, query, topK, offset, null);
    }

    public Map<String, Object> getChapterContentForTool(String sectionId, String query, int topK,
                                                      TextbookToolBuilder.HitReporter reporter) throws Exception {
        return getChapterContentForTool(sectionId, query, topK, 0, reporter);
    }

    public Map<String, Object> getChapterContentForTool(String sectionId, String query, int topK, int offset,
                                                      TextbookToolBuilder.HitReporter reporter) throws Exception {
        TextbookQueryService queryService = query();
        if (query == null || query.isBlank()) {
            return queryService.readSectionTree(sectionId, offset, TextbookQueryService.READ_BUDGET_CHARS);
        }
        if (offset != 0) throw new IllegalArgumentException("带 query 的检索不支持 offset；续读请不传 query");
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> meta = queryService.getSection(sectionId, 4000);
        result.put("sectionId", meta.get("sectionId"));
        result.put("titlePath", meta.get("titlePath"));
        List<String> sectionIds = queryService.collectSectionIds(sectionId);
        result.put("sectionCount", sectionIds.size());
        List<Map<String, Object>> hits = search(query, sectionIds, topK);
        if (reporter != null && !hits.isEmpty()) reporter.report("getChapterContent", hits);
        result.put("mode", "search");
        result.put("coverage", "partial");
        result.put("hits", hits.stream().map(TextbookToolBuilder::compactHitForTool).toList());
        result.put("note", "仅返回章节子树内相关片段，不代表已经读取完整章节；需要通读时不要传 query");
        if (hits.isEmpty()) {
            result.put("note", "该章节未召回到正文片段，可能尚未向量化");
        }
        return result;
    }

    /** 复用与 ask 相同的查询入口，保证工具与固定流程看到一致的数据。 */
    private TextbookQueryService query() throws SQLException {
        return new TextbookQueryService(connection(), knowledgeId, activeRunId());
    }

    /**
     * 按分片 ID 查询完整分片详情。
     *
     * <p>调试面板从 SSE 的 tool 事件里只拿到分片标识，正文按需通过本方法拉取，
     * 避免把正文塞进 SSE 事件。查询限定在当前生效版本内。</p>
     *
     * @param chunkId 分片 ID
     */
    public Map<String, Object> chunkDetail(String chunkId) throws Exception {
        return chunkDetail(chunkId, null);
    }

    public Map<String, Object> chunkDetail(String chunkId, String importId) throws Exception {
        if (chunkId == null || chunkId.isBlank()) {
            throw new IllegalArgumentException("分片 ID 不能为空");
        }
        String runId = importId == null ? activeRunId() : importId;
        if (runId.isBlank() || scalar("SELECT COUNT(*) FROM airag_textbook_import"
                + " WHERE id=? AND knowledge_id=? AND state='COMPLETE'", runId, knowledgeId) != 1) {
            throw new IllegalArgumentException("导入版本不存在、未发布或不属于当前知识库");
        }
        try (PreparedStatement statement = connection().prepareStatement(
                "SELECT c.id chunk_id,c.ordinal,c.content,c.start_offset,c.end_offset,c.source_refs,"
                        + "s.id section_id,s.source_ref,s.heading_block_id,s.title,s.title_path,s.level,"
                        + "l.id lesson_record_id,l.textbook_id,l.unit_id,l.lesson_id,l.filename,l.blocks_json"
                        + " FROM airag_textbook_chunk c"
                        + " JOIN airag_textbook_section s ON s.import_id=c.import_id AND s.id=c.section_id"
                        + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                        + " WHERE c.import_id=? AND c.id=?")) {
            statement.setString(1, runId);
            statement.setString(2, chunkId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new IllegalArgumentException("分片不存在或不属于当前教材版本：" + chunkId);
                }
                Map<String, Object> detail = new LinkedHashMap<>();
                detail.put("importId", runId);
                detail.put("chunkId", rows.getString("chunk_id"));
                detail.put("ordinal", rows.getInt("ordinal"));
                detail.put("content", rows.getString("content"));
                detail.put("startOffset", rows.getInt("start_offset"));
                detail.put("endOffset", rows.getInt("end_offset"));
                detail.put("sectionId", rows.getString("section_id"));
                detail.put("ref", rows.getString("source_ref"));
                detail.put("headingBlockId", rows.getString("heading_block_id"));
                detail.put("title", rows.getString("title"));
                detail.put("titlePath", rows.getString("title_path"));
                detail.put("level", rows.getInt("level"));
                detail.put("lessonRecordId", rows.getString("lesson_record_id"));
                detail.put("textbookId", rows.getString("textbook_id"));
                detail.put("unitId", rows.getString("unit_id"));
                detail.put("lessonId", rows.getString("lesson_id"));
                detail.put("filename", rows.getString("filename"));
                detail.put("sourceRefs", enrichSourceRefs(rows.getString("source_refs"), rows.getString("blocks_json")));
                return detail;
            }
        }
    }

    private Map<String, Object> readHit(String runId, String chunkId, double score) throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement("SELECT c.content,c.start_offset,c.end_offset,c.source_refs,"
                + "s.id section_id,s.source_ref,s.heading_block_id,s.title_path,l.id lesson_record_id,"
                + "l.textbook_id,l.unit_id,l.lesson_id,l.filename"
                + " FROM airag_textbook_chunk c JOIN airag_textbook_section s ON s.import_id=c.import_id AND s.id=c.section_id"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE c.import_id=? AND c.id=?")) {
            statement.setString(1, runId);
            statement.setString(2, chunkId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) throw new IllegalStateException("索引指向不存在的教材分片");
                Map<String, Object> hit = new LinkedHashMap<>();
                hit.put("score", score);
                hit.put("importId", runId);
                hit.put("chunkId", chunkId);
                hit.put("sectionId", rows.getString("section_id"));
                hit.put("lessonRecordId", rows.getString("lesson_record_id"));
                hit.put("textbookId", rows.getString("textbook_id"));
                hit.put("unitId", rows.getString("unit_id"));
                hit.put("lessonId", rows.getString("lesson_id"));
                hit.put("ref", rows.getString("source_ref"));
                hit.put("headingBlockId", rows.getString("heading_block_id"));
                hit.put("titlePath", rows.getString("title_path"));
                hit.put("filename", rows.getString("filename"));
                hit.put("startOffset", rows.getInt("start_offset"));
                hit.put("endOffset", rows.getInt("end_offset"));
                hit.put("content", rows.getString("content"));
                hit.put("sourceRefs", sourceRefs(rows.getString("source_refs")));
                return hit;
            }
        }
    }

    static List<Map<String, Object>> sourceRefs(String json) {
        if (json == null) return null;
        try {
            Object parsed = com.alibaba.fastjson2.JSON.parse(json);
            if (!(parsed instanceof List<?> sources)) throw new IllegalArgumentException("source_refs 必须是数组");
            List<Map<String, Object>> result = new ArrayList<>();
            for (Object source : sources) {
                if (!(source instanceof Map<?, ?> values) || values.size() != 3
                        || !(values.get("blockId") instanceof String blockId) || blockId.isBlank()
                        || !(values.get("startOffset") instanceof Integer start)
                        || !(values.get("endOffset") instanceof Integer end) || start < 0 || start >= end) {
                    throw new IllegalArgumentException("source_refs 来源对象不合法");
                }
                Map<String, Object> ref = new LinkedHashMap<>();
                ref.put("blockId", blockId);
                ref.put("startOffset", start);
                ref.put("endOffset", end);
                result.add(ref);
            }
            return result;
        } catch (RuntimeException error) {
            throw new IllegalStateException("教材分片来源 JSON 不合法", error);
        }
    }

    static List<Map<String, Object>> enrichSourceRefs(String refsJson, String blocksJson) {
        List<Map<String, Object>> refs = sourceRefs(refsJson);
        if (blocksJson == null) return refs;
        if (refs == null || refs.isEmpty()) throw new IllegalStateException("块 JSON 分片缺少来源范围");
        try {
            com.alibaba.fastjson2.JSONObject lesson = com.alibaba.fastjson2.JSON.parseObject(blocksJson);
            Map<String, com.alibaba.fastjson2.JSONObject> blocks = new HashMap<>();
            for (Object value : lesson.getJSONArray("blocks")) {
                com.alibaba.fastjson2.JSONObject block = (com.alibaba.fastjson2.JSONObject) value;
                if (blocks.putIfAbsent(block.getString("id"), block) != null) {
                    throw new IllegalStateException("正式快照存在重复块 ID");
                }
            }
            for (Map<String, Object> ref : refs) {
                com.alibaba.fastjson2.JSONObject block = blocks.get(ref.get("blockId"));
                if (block == null || !(block.get("text") instanceof String text)) {
                    throw new IllegalStateException("来源块不属于正式课时快照");
                }
                int start = (Integer) ref.get("startOffset"), end = (Integer) ref.get("endOffset");
                if (end > text.length() || splitsSurrogate(text, start) || splitsSurrogate(text, end)) {
                    throw new IllegalStateException("来源范围超出原块或切开 UTF-16 代理对");
                }
                ref.put("ref", block.getString("ref"));
                ref.put("type", block.getString("type"));
                ref.put("text", text);
            }
            return refs;
        } catch (RuntimeException error) {
            throw new IllegalStateException("教材正式块来源无法回查", error);
        }
    }

    private static boolean splitsSurrogate(String text, int offset) {
        return offset > 0 && offset < text.length() && Character.isHighSurrogate(text.charAt(offset - 1))
                && Character.isLowSurrogate(text.charAt(offset));
    }

    /**
     * 建教材导入相关的表。
     *
     * <p>这批表用原始 JDBC 建表，没有走 MyBatis，因此 DDL 必须自己区分方言：
     * MySQL 用 {@code LONGTEXT / JSON / AUTO_INCREMENT / UNIQUE KEY}，
     * PG 用 {@code text / jsonb / GENERATED BY DEFAULT AS IDENTITY / 独立的 UNIQUE 约束}。
     * 表已存在时 {@code CREATE TABLE IF NOT EXISTS} 直接跳过，索引单独建。</p>
     */
    private void createSchema() throws SQLException {
        if (isPostgres()) {
            createPostgresSchema();
            return;
        }
        String suffix = " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
        List<String> definitions = List.of(
                "airag_textbook_import (id VARCHAR(36) PRIMARY KEY,knowledge_id VARCHAR(32) NOT NULL,"
                        + "textbook_id VARCHAR(32) NOT NULL,tenant_id VARCHAR(32),content_hash CHAR(64) NOT NULL,"
                        + "model_key CHAR(64) NOT NULL,vector_table VARCHAR(63) NOT NULL,dimension INT NOT NULL,"
                        + "state VARCHAR(16) NOT NULL,graph_json LONGTEXT NOT NULL,warnings_json LONGTEXT NOT NULL,"
                        + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,KEY knowledge_version(knowledge_id,textbook_id))",
                "airag_textbook_binding (knowledge_id VARCHAR(32) NOT NULL,textbook_id VARCHAR(32) NOT NULL,"
                        + "active_import_id VARCHAR(36) NOT NULL,PRIMARY KEY(knowledge_id,textbook_id))",
                "airag_textbook_lesson (import_id VARCHAR(36) NOT NULL,id VARCHAR(36) NOT NULL,textbook_id VARCHAR(32) NOT NULL,"
                        + "unit_id VARCHAR(32) NOT NULL,lesson_id VARCHAR(32) NOT NULL,filename VARCHAR(255) NOT NULL,"
                        + "markdown LONGTEXT NULL,blocks_json JSON NULL,PRIMARY KEY(import_id,id),UNIQUE KEY lesson_identity(import_id,textbook_id,unit_id,lesson_id))",
                "airag_textbook_section (import_id VARCHAR(36) NOT NULL,id VARCHAR(36) NOT NULL,lesson_record_id VARCHAR(36) NOT NULL,"
                        + "source_ref VARCHAR(128),heading_block_id VARCHAR(128),title TEXT NOT NULL,level INT NOT NULL,parent_id VARCHAR(36),ordinal INT NOT NULL,"
                        + "start_offset INT NULL,end_offset INT NULL,content LONGTEXT NOT NULL,title_path TEXT NOT NULL,"
                        + "PRIMARY KEY(import_id,id),KEY lesson_sections(import_id,lesson_record_id))",
                "airag_textbook_chunk (import_id VARCHAR(36) NOT NULL,id VARCHAR(36) NOT NULL,section_id VARCHAR(36) NOT NULL,"
                        + "ordinal INT NOT NULL,start_offset INT NOT NULL,end_offset INT NOT NULL,content TEXT NOT NULL,source_refs JSON NULL,"
                        + "PRIMARY KEY(import_id,id),KEY section_chunks(import_id,section_id))",
                "airag_textbook_graph_entity (import_id VARCHAR(36) NOT NULL,id VARCHAR(128) NOT NULL,payload LONGTEXT NOT NULL,"
                        + "PRIMARY KEY(import_id,id))",
                "airag_textbook_graph_relation (import_id VARCHAR(36) NOT NULL,id VARCHAR(128) NOT NULL,source_id VARCHAR(128),"
                        + "target_id VARCHAR(128),payload LONGTEXT NOT NULL,PRIMARY KEY(import_id,id))",
                "airag_textbook_graph_link (id BIGINT AUTO_INCREMENT PRIMARY KEY,import_id VARCHAR(36) NOT NULL,"
                        + "entity_id VARCHAR(128) NOT NULL,section_id VARCHAR(36),textbook_id VARCHAR(32),unit_id VARCHAR(32),"
                        + "lesson_id VARCHAR(32),source_ref VARCHAR(128),status VARCHAR(24) NOT NULL,KEY import_links(import_id))",
                // 页面「教材 / 知识图谱」分类分开上传的暂存区：构建时才把两类合并成一次导入。
                "airag_textbook_source (id VARCHAR(36) PRIMARY KEY,knowledge_id VARCHAR(32) NOT NULL,tenant_id VARCHAR(32),"
                        + "category VARCHAR(16) NOT NULL,filename VARCHAR(255) NOT NULL,textbook_id VARCHAR(32) NOT NULL,"
                        + "unit_id VARCHAR(32) NOT NULL DEFAULT '',lesson_id VARCHAR(32) NOT NULL DEFAULT '',content LONGTEXT NOT NULL,create_by VARCHAR(32),"
                        + "create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                        + "UNIQUE KEY source_identity(knowledge_id,category,textbook_id,unit_id,lesson_id),"
                        + "KEY knowledge_category(knowledge_id,category),KEY knowledge_textbook(knowledge_id,textbook_id,category))");
        for (String definition : definitions) execute("CREATE TABLE IF NOT EXISTS " + definition + suffix);
        if (legacySourceFileIndexExists()) {
            throw new IllegalStateException("请先备份并执行 jeecg-boot/db/textbook-block-json-migration.sql，"
                    + "旧文件名唯一键不支持多教材业务身份覆盖");
        }
    }

    /**
     * PostgreSQL 版本的教材表结构。
     *
     * <p>与 MySQL 版本的字段语义保持一致，仅替换方言写法：LONGTEXT→text、JSON→jsonb、
     * AUTO_INCREMENT→IDENTITY、UNIQUE KEY/KEY→单独的约束与索引语句。</p>
     */
    private void createPostgresSchema() throws SQLException {
        List<String> tableDefinitions = List.of(
                "airag_textbook_import (id VARCHAR(36) PRIMARY KEY,knowledge_id VARCHAR(32) NOT NULL,"
                        + "textbook_id VARCHAR(32) NOT NULL,tenant_id VARCHAR(32),content_hash CHAR(64) NOT NULL,"
                        + "model_key CHAR(64) NOT NULL,vector_table VARCHAR(63) NOT NULL,dimension INT NOT NULL,"
                        + "state VARCHAR(16) NOT NULL,graph_json TEXT NOT NULL,warnings_json TEXT NOT NULL,"
                        + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
                "airag_textbook_binding (knowledge_id VARCHAR(32) NOT NULL,textbook_id VARCHAR(32) NOT NULL,"
                        + "active_import_id VARCHAR(36) NOT NULL,PRIMARY KEY(knowledge_id,textbook_id))",
                "airag_textbook_lesson (import_id VARCHAR(36) NOT NULL,id VARCHAR(36) NOT NULL,textbook_id VARCHAR(32) NOT NULL,"
                        + "unit_id VARCHAR(32) NOT NULL,lesson_id VARCHAR(32) NOT NULL,filename VARCHAR(255) NOT NULL,"
                        + "markdown TEXT NULL,blocks_json JSONB NULL,PRIMARY KEY(import_id,id))",
                "airag_textbook_section (import_id VARCHAR(36) NOT NULL,id VARCHAR(36) NOT NULL,lesson_record_id VARCHAR(36) NOT NULL,"
                        + "source_ref VARCHAR(128),heading_block_id VARCHAR(128),title TEXT NOT NULL,level INT NOT NULL,parent_id VARCHAR(36),ordinal INT NOT NULL,"
                        + "start_offset INT NULL,end_offset INT NULL,content TEXT NOT NULL,title_path TEXT NOT NULL,"
                        + "PRIMARY KEY(import_id,id))",
                "airag_textbook_chunk (import_id VARCHAR(36) NOT NULL,id VARCHAR(36) NOT NULL,section_id VARCHAR(36) NOT NULL,"
                        + "ordinal INT NOT NULL,start_offset INT NOT NULL,end_offset INT NOT NULL,content TEXT NOT NULL,source_refs JSONB NULL,"
                        + "PRIMARY KEY(import_id,id))",
                "airag_textbook_graph_entity (import_id VARCHAR(36) NOT NULL,id VARCHAR(128) NOT NULL,payload TEXT NOT NULL,"
                        + "PRIMARY KEY(import_id,id))",
                "airag_textbook_graph_relation (import_id VARCHAR(36) NOT NULL,id VARCHAR(128) NOT NULL,source_id VARCHAR(128),"
                        + "target_id VARCHAR(128),payload TEXT NOT NULL,PRIMARY KEY(import_id,id))",
                "airag_textbook_graph_link (id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,import_id VARCHAR(36) NOT NULL,"
                        + "entity_id VARCHAR(128) NOT NULL,section_id VARCHAR(36),textbook_id VARCHAR(32),unit_id VARCHAR(32),"
                        + "lesson_id VARCHAR(32),source_ref VARCHAR(128),status VARCHAR(24) NOT NULL)",
                // 页面「教材 / 知识图谱」分类分开上传的暂存区：构建时才把两类合并成一次导入。
                "airag_textbook_source (id VARCHAR(36) PRIMARY KEY,knowledge_id VARCHAR(32) NOT NULL,tenant_id VARCHAR(32),"
                        + "category VARCHAR(16) NOT NULL,filename VARCHAR(255) NOT NULL,textbook_id VARCHAR(32) NOT NULL,"
                        + "unit_id VARCHAR(32) NOT NULL DEFAULT '',lesson_id VARCHAR(32) NOT NULL DEFAULT '',content TEXT NOT NULL,create_by VARCHAR(32),"
                        + "create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        for (String definition : tableDefinitions) {
            execute("CREATE TABLE IF NOT EXISTS " + definition);
        }

        // 唯一约束用约束形式声明，ON CONFLICT 依赖它做冲突判定
        executeOnce("ALTER TABLE airag_textbook_lesson ADD CONSTRAINT lesson_identity"
                + " UNIQUE(import_id,textbook_id,unit_id,lesson_id)");
        executeOnce("ALTER TABLE airag_textbook_source ADD CONSTRAINT source_identity"
                + " UNIQUE(knowledge_id,category,textbook_id,unit_id,lesson_id)");

        // 普通索引
        execute("CREATE INDEX IF NOT EXISTS knowledge_version ON airag_textbook_import(knowledge_id,textbook_id)");
        execute("CREATE INDEX IF NOT EXISTS lesson_sections ON airag_textbook_section(import_id,lesson_record_id)");
        execute("CREATE INDEX IF NOT EXISTS section_chunks ON airag_textbook_chunk(import_id,section_id)");
        execute("CREATE INDEX IF NOT EXISTS import_links ON airag_textbook_graph_link(import_id)");
        execute("CREATE INDEX IF NOT EXISTS knowledge_category ON airag_textbook_source(knowledge_id,category)");
        execute("CREATE INDEX IF NOT EXISTS knowledge_textbook"
                + " ON airag_textbook_source(knowledge_id,textbook_id,category)");
    }

    /**
     * 执行一条"可重复执行"的结构变更：目标已存在时忽略重复错误。
     *
     * <p>PG 的 {@code ADD CONSTRAINT} 没有 IF NOT EXISTS，重复执行会抛 duplicate_object，
     * 这里捕获该错误当作"已经加过"处理。</p>
     */
    private void executeOnce(String sql) throws SQLException {
        try {
            execute(sql);
        } catch (SQLException error) {
            String state = error.getSQLState();
            if ("42710".equals(state) || "42P07".equals(state) || "42701".equals(state)) {
                return;
            }
            throw error;
        }
    }

    /**
     * 判断旧版本遗留的 {@code source_file} 唯一键是否仍然存在。
     *
     * <p>MySQL 查 {@code information_schema.statistics}，PG 查 {@code pg_indexes}，
     * 用于阻止用户在不清理旧唯一键的情况下直接导入（会导致多教材业务身份冲突）。</p>
     */
    private boolean legacySourceFileIndexExists() throws SQLException {
        if (isPostgres()) {
            return scalar("SELECT COUNT(*) FROM pg_indexes WHERE schemaname = ANY (current_schemas(false))"
                    + " AND tablename='airag_textbook_source' AND indexname='source_file'") > 0;
        }
        return scalar("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE()"
                + " AND table_name='airag_textbook_source' AND index_name='source_file'") > 0;
    }

    private String activeImport(String textbookId) throws SQLException {
        try (PreparedStatement s = connection().prepareStatement("SELECT active_import_id FROM airag_textbook_binding"
                + " WHERE knowledge_id=? AND textbook_id=?")) {
            s.setString(1, knowledgeId);
            s.setString(2, textbookId);
            try (ResultSet r = s.executeQuery()) { return r.next() ? r.getString(1) : null; }
        }
    }

    private String vectorTable(int dimension) {
        String base = setting(config, "jeecg.ai-rag.embed-store.table");
        validateTable(base);
        String table = base + "_textbook_" + modelKey.substring(0, 12) + "_" + dimension;
        validateTable(table);
        return table;
    }

    private PgVectorEmbeddingStore store(String table, int dimension, boolean create) {
        validateTable(table);
        return PgVectorEmbeddingStore.builder().host(setting(config, "jeecg.ai-rag.embed-store.host"))
                .port(Integer.parseInt(setting(config, "jeecg.ai-rag.embed-store.port")))
                .database(setting(config, "jeecg.ai-rag.embed-store.database"))
                .user(setting(config, "jeecg.ai-rag.embed-store.user"))
                .password(setting(config, "jeecg.ai-rag.embed-store.password"))
                .table(table).dimension(dimension).useIndex(false).createTable(create).dropTableFirst(false).build();
    }

    private long vectorCount(String table, String runId) throws SQLException {
        validateTable(table);
        String url = "jdbc:postgresql://" + setting(config, "jeecg.ai-rag.embed-store.host") + ":"
                + setting(config, "jeecg.ai-rag.embed-store.port") + "/"
                + setting(config, "jeecg.ai-rag.embed-store.database") + "?connectTimeout=10&socketTimeout=30";
        try (Connection pg = DriverManager.getConnection(url, setting(config, "jeecg.ai-rag.embed-store.user"),
                setting(config, "jeecg.ai-rag.embed-store.password"));
             PreparedStatement s = pg.prepareStatement("SELECT COUNT(*) FROM \"" + table
                     + "\" WHERE metadata->>'importId'=?")) {
            s.setString(1, runId);
            try (ResultSet r = s.executeQuery()) { r.next(); return r.getLong(1); }
        }
    }

    static void validateTable(String table) {
        if (table == null || table.length() > 63 || !table.matches("[a-z_][a-z0-9_]*")) {
            throw new IllegalArgumentException("教材索引表名必须是63字符以内的小写标识符");
        }
    }

    private void batch(String sql, List<Object[]> rows) throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            for (Object[] row : rows) {
                for (int i = 0; i < row.length; i++) statement.setObject(i + 1, row[i]);
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private void execute(String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            statement.execute();
        }
    }

    private long scalar(String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            try (ResultSet rows = statement.executeQuery()) { rows.next(); return rows.getLong(1); }
        }
    }

    static String setting(Map<String, Object> root, String path) {
        Object value = root;
        for (String part : path.split("\\.")) {
            if (!(value instanceof Map<?, ?> map)) throw new IllegalArgumentException("缺少开发环境配置：" + path);
            value = map.get(part);
        }
        if (value == null || value.toString().isBlank() || value.toString().contains("${")) {
            throw new IllegalArgumentException("缺少配置或包含未解析变量：" + path);
        }
        return value.toString();
    }

    private static String sha256(String input) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
    }

    // ==================== 页面「教材 / 知识图谱」分类上传与构建 ====================

    /** 暂存分类：课时块 JSON。 */
    public static final String SOURCE_CATEGORY_TEXTBOOK = "textbook";
    /** 暂存分类：知识图谱 graph.json。 */
    public static final String SOURCE_CATEGORY_GRAPH = "graph";

    /**
     * 保存上传的课时块 JSON。
     *
     * <p>按知识库、分类和三个业务 ID 覆盖；文件名只用于展示。</p>
     *
     * @param files 上传的源文件（文件名 + 文本内容）
     * @return 该知识库当前的教材文件清单
     */
    public List<Map<String, Object>> saveTextbookSources(List<TextbookSourceInput> files) throws Exception {
        if (files == null || files.isEmpty()) throw new IllegalArgumentException("请选择要上传的课时块 JSON 文件");
        List<TextbookParser.Lesson> lessons = new ArrayList<>();
        for (TextbookSourceInput file : files) {
            if (file == null) throw new IllegalArgumentException("教材文件不能为空");
            String filename = sourceFilename(file.filename());
            try {
                lessons.add(TextbookParser.validateBlockSource(new TextbookSourceInput(filename, file.content())));
            } catch (java.io.IOException error) {
                throw new IllegalArgumentException(filename + "：" + error.getMessage(), error);
            }
        }
        createSchema();
        acquireLock();
        try {
            connection().setAutoCommit(false);
            try {
                for (TextbookParser.Lesson lesson : lessons) {
                    execute("INSERT INTO airag_textbook_source (id,knowledge_id,tenant_id,category,filename,textbook_id,"
                                    + "unit_id,lesson_id,content,create_by) VALUES (?,?,?,?,?,?,?,?,?,?)"
                                    + upsertClause("knowledge_id,category,textbook_id,unit_id,lesson_id",
                                    "content", "filename", "create_by"),
                            UUID.randomUUID().toString(), knowledgeId, tenantId, SOURCE_CATEGORY_TEXTBOOK, lesson.filename(),
                            lesson.textbookId(), lesson.unitId(), lesson.lessonId(), lesson.blocksJson(), currentUser());
                }
                connection().commit();
            } catch (Exception error) {
                connection().rollback();
                throw error;
            } finally {
                connection().setAutoCommit(true);
            }
            return sourceRows(SOURCE_CATEGORY_TEXTBOOK, null, false);
        } finally {
            releaseLock();
        }
    }

    /**
     * 保存知识图谱 graph.json。
     *
     * <p>每本教材独立覆盖图谱，不影响其他教材。</p>
     *
     * @param filename 原始文件名，仅用于展示
     * @param content  graph.json 文本
     * @return 保存后的图谱记录
     */
    public Map<String, Object> saveGraphSource(String filename, String content) throws Exception {
        return saveGraphSource(filename, content, null);
    }

    public Map<String, Object> saveGraphSource(String filename, String content, String textbookId) throws Exception {
        String graphFilename = basename(filename);
        if (!graphFilename.toLowerCase(Locale.ROOT).endsWith(".json")) {
            throw new IllegalArgumentException("知识图谱仅支持 .json 文件");
        }
        String resolvedId;
        try {
            resolvedId = TextbookParser.resolveGraphTextbookId(content, textbookId);
        } catch (java.io.IOException error) {
            throw new IllegalArgumentException(error.getMessage(), error);
        }
        createSchema();
        acquireLock();
        try {
            execute("INSERT INTO airag_textbook_source (id,knowledge_id,tenant_id,category,filename,textbook_id,"
                            + "unit_id,lesson_id,content,create_by) VALUES (?,?,?,?,?,?,?,?,?,?)"
                            + upsertClause("knowledge_id,category,textbook_id,unit_id,lesson_id",
                            "content", "filename", "create_by"),
                    UUID.randomUUID().toString(), knowledgeId, tenantId, SOURCE_CATEGORY_GRAPH,
                    graphFilename, resolvedId, "", "", content, currentUser());
            List<Map<String, Object>> rows = sourceRows(SOURCE_CATEGORY_GRAPH, resolvedId, false);
            return rows.isEmpty() ? Map.of() : rows.get(0);
        } finally {
            releaseLock();
        }
    }

    /**
     * 列出暂存的教材 / 图谱文件（不含正文）。
     *
     * @param category {@link #SOURCE_CATEGORY_TEXTBOOK}、{@link #SOURCE_CATEGORY_GRAPH} 或空（全部）
     */
    public List<Map<String, Object>> listSources(String category) throws SQLException {
        return listSources(category, null);
    }

    public List<Map<String, Object>> listSources(String category, String textbookId) throws SQLException {
        validateSourceFilters(category, textbookId);
        createSchema();
        return sourceRows(category, textbookId, false);
    }

    public Map<String, Object> sourceDetail(String id) throws SQLException {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("暂存记录 ID 不能为空");
        createSchema();
        try (PreparedStatement statement = connection().prepareStatement(
                "SELECT id,category,filename,textbook_id,unit_id,lesson_id,CHAR_LENGTH(content) size,create_time,content"
                        + " FROM airag_textbook_source WHERE knowledge_id=? AND id=?")) {
            statement.setString(1, knowledgeId);
            statement.setString(2, id);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) throw new IllegalArgumentException("暂存记录不存在或不属于当前知识库");
                return sourceRow(result, true);
            }
        }
    }

    /** 删除指定的暂存文件。 */
    public void deleteSources(List<String> ids) throws SQLException {
        if (ids == null || ids.isEmpty()) return;
        createSchema();
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        List<Object> args = new ArrayList<>();
        args.add(knowledgeId);
        args.addAll(ids);
        acquireLock();
        try {
            execute("DELETE FROM airag_textbook_source WHERE knowledge_id=? AND id IN (" + placeholders + ")", args.toArray());
        } finally {
            releaseLock();
        }
    }

    /** 清空某分类的暂存文件；category 为空时清空全部。 */
    public void clearSources(String category) throws SQLException {
        clearSources(category, null);
    }

    public void clearSources(String category, String textbookId) throws SQLException {
        validateSourceFilters(category, textbookId);
        createSchema();
        List<Object> args = new ArrayList<>(List.of(knowledgeId));
        String sql = "DELETE FROM airag_textbook_source WHERE knowledge_id=?";
        if (category != null && !category.isBlank()) {
            sql += " AND category=?";
            args.add(category);
        }
        if (textbookId != null) {
            sql += " AND textbook_id=?";
            args.add(textbookId);
        }
        acquireLock();
        try {
            execute(sql, args.toArray());
        } finally {
            releaseLock();
        }
    }

    /**
     * 把当前暂存的「教材 + 知识图谱」合并成一个导入版本并构建向量索引。
     *
     * <p>构建与暂存写操作共用知识库锁；本次教材快照直接从块 JSON 解析。</p>
     */
    public Map<String, Object> buildFromSources() throws Exception {
        return buildFromSources(null);
    }

    public Map<String, Object> buildFromSources(String textbookId) throws Exception {
        validateSourceFilters(null, textbookId);
        createSchema();
        acquireLock();
        try {
            String selectedId = textbookId;
            if (selectedId == null) {
                Set<String> textbooks = new TreeSet<>();
                sourceRows(null, null, false).forEach(source -> textbooks.add(Objects.toString(source.get("textbookId"), "")));
                if (textbooks.isEmpty()) throw new IllegalArgumentException("请先上传课时块 JSON 与知识图谱");
                if (textbooks.size() != 1 || textbooks.contains("")) {
                    throw new IllegalArgumentException("暂存中有多本教材或未归属来源，请指定 textbookId 并检查迁移");
                }
                selectedId = textbooks.iterator().next();
            }
            List<Map<String, Object>> lessons = sourceRows(SOURCE_CATEGORY_TEXTBOOK, selectedId, true);
            List<Map<String, Object>> graphs = sourceRows(SOURCE_CATEGORY_GRAPH, selectedId, true);
            if (lessons.isEmpty()) throw new IllegalArgumentException("请先上传该教材的课时块 JSON 文件");
            if (graphs.size() != 1) throw new IllegalArgumentException("该教材必须有且仅有一份知识图谱 graph.json");
            List<TextbookSourceInput> inputs = lessons.stream().map(lesson -> new TextbookSourceInput(
                    String.valueOf(lesson.get("filename")), String.valueOf(lesson.get("content")))).toList();
            TextbookParser.Bundle bundle;
            try {
                bundle = new TextbookParser().parseBlocks(inputs, String.valueOf(graphs.get(0).get("content")));
            } catch (java.io.IOException error) {
                throw new IllegalArgumentException(error.getMessage(), error);
            }
            String target = selectedId;
            if (bundle.lessons().stream().anyMatch(lesson -> !target.equals(lesson.textbookId()))) {
                throw new IllegalArgumentException("教材暂存身份与 JSON meta 不一致");
            }
            return importBundleLocked(bundle);
        } finally {
            releaseLock();
        }
    }

    private List<Map<String, Object>> sourceRows(String category, String textbookId, boolean withContent) throws SQLException {
        validateSourceFilters(category, textbookId);
        boolean filterCategory = category != null && !category.isBlank();
        String sql = "SELECT id,category,filename,textbook_id,unit_id,lesson_id,CHAR_LENGTH(content) size,create_time,content"
                + " FROM airag_textbook_source WHERE knowledge_id=?"
                + (filterCategory ? " AND category=?" : "")
                + (textbookId != null ? " AND textbook_id=?" : "")
                + " ORDER BY category,textbook_id,unit_id,lesson_id,filename";
        List<Map<String, Object>> rows = new ArrayList<>();
        try (PreparedStatement statement = connection().prepareStatement(sql)) {
            statement.setString(1, knowledgeId);
            int index = 2;
            if (filterCategory) statement.setString(index++, category);
            if (textbookId != null) statement.setString(index, textbookId);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    rows.add(sourceRow(result, withContent));
                }
            }
        }
        return rows;
    }

    private static Map<String, Object> sourceRow(ResultSet result, boolean withContent) throws SQLException {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", result.getString("id"));
        item.put("category", result.getString("category"));
        item.put("filename", result.getString("filename"));
        item.put("textbookId", result.getString("textbook_id"));
        item.put("unitId", result.getString("unit_id"));
        item.put("lessonId", result.getString("lesson_id"));
        item.put("size", result.getLong("size"));
        item.put("createTime", result.getTimestamp("create_time"));
        String content = result.getString("content");
        item.put("contentFormat", sourceContentFormat(result.getString("category"), content));
        if (withContent) item.put("content", content);
        return item;
    }

    private static String sourceContentFormat(String category, String content) {
        if (SOURCE_CATEGORY_GRAPH.equals(category)) return "graph";
        try {
            TextbookParser.validateBlockSource(new TextbookSourceInput("source.json", content));
            return "blocks";
        } catch (java.io.IOException error) {
            return "markdown";
        }
    }

    /** 取文件名（去掉浏览器可能带上的相对路径），空时回退为 graph.json。 */
    private static String basename(String name) {
        if (name == null || name.isBlank()) return "graph.json";
        String filename = name.replace('\\', '/');
        int slash = filename.lastIndexOf('/');
        return slash >= 0 ? filename.substring(slash + 1) : filename;
    }

    /** 取教材文件名并校验扩展名。 */
    private static String sourceFilename(String name) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("文件名不能为空");
        String filename = basename(name);
        if (!filename.toLowerCase(Locale.ROOT).matches(".+\\.(json|md)")) {
            throw new IllegalArgumentException("仅支持 .json 或已转换为块 JSON 的 .md 课时文件：" + filename);
        }
        return filename;
    }

    private static void validateSourceFilters(String category, String textbookId) {
        if (category != null && !category.isBlank()
                && !Set.of(SOURCE_CATEGORY_TEXTBOOK, SOURCE_CATEGORY_GRAPH).contains(category)) {
            throw new IllegalArgumentException("暂存分类必须是 textbook 或 graph");
        }
        if (textbookId != null && !textbookId.matches("\\d{19}")) {
            throw new IllegalArgumentException("textbookId 必须是 19 位数字字符串");
        }
    }

    /** 取当前登录用户，命令行走不到 Shiro 上下文时返回 null。 */
    private static String currentUser() {
        try {
            Object principal = org.apache.shiro.SecurityUtils.getSubject().getPrincipal();
            if (principal instanceof org.jeecg.common.system.vo.LoginUser user) {
                return user.getUsername();
            }
        } catch (Exception ignored) {
            // 无安全上下文时（例如命令行）不记录创建人
        }
        return null;
    }

    /**
     * 关闭服务。
     *
     * <p>先置 closed 再关连接，避免关闭过程中被工具线程重新打开。</p>
     */
    @Override
    public synchronized void close() throws SQLException {
        closed = true;
        if (mysql != null && !mysql.isClosed()) {
            mysql.close();
        }
    }
}
