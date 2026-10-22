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
    /** 连接已被显式关闭后不再自动重连，避免 close 之后又被工具悄悄打开。 */
    private volatile boolean closed;

    public TextbookImportService(Map<String, Object> config, String knowledgeId) throws Exception {
        this.config = config;
        this.knowledgeId = knowledgeId;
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
        return DriverManager.getConnection(
                setting(config, "spring.datasource.dynamic.datasource.master.url"), props);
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
        if (bundle.chunks().isEmpty()) throw new IllegalArgumentException("没有可向量化正文");
        Set<String> textbooks = new TreeSet<>();
        bundle.lessons().forEach(lesson -> textbooks.add(lesson.textbookId()));
        if (textbooks.size() != 1) throw new IllegalArgumentException("单次导入必须属于同一本教材");
        String textbookId = textbooks.iterator().next();
        acquireLock();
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
                    if (section.dataHash() != null) metadata.put("dataHash", section.dataHash());
                    return TextSegment.from(section.titlePath() + "\n\n" + chunk.content(), metadata);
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
                                + " ON DUPLICATE KEY UPDATE active_import_id=VALUES(active_import_id)",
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
        } finally {
            execute("SELECT RELEASE_LOCK(?)", lockName);
        }
    }

    private void saveBundle(String runId, TextbookParser.Bundle bundle) throws SQLException {
        batch("INSERT INTO airag_textbook_lesson (import_id,id,textbook_id,unit_id,lesson_id,filename,markdown)"
                        + " VALUES (?,?,?,?,?,?,?)", bundle.lessons().stream().map(l -> new Object[]{runId,
                        l.id(), l.textbookId(), l.unitId(), l.lessonId(), l.filename(), l.markdown()}).toList());
        batch("INSERT INTO airag_textbook_section (import_id,id,lesson_record_id,data_hash,title,level,parent_id,"
                        + "ordinal,start_offset,end_offset,content,title_path) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
                bundle.sections().stream().map(s -> new Object[]{runId, s.id(), s.lessonRecordId(), s.dataHash(),
                        s.title(), s.level(), s.parentId(), s.ordinal(), s.startOffset(), s.endOffset(), s.content(),
                        s.titlePath()}).toList());
        batch("INSERT INTO airag_textbook_chunk (import_id,id,section_id,ordinal,start_offset,end_offset,content)"
                        + " VALUES (?,?,?,?,?,?,?)", bundle.chunks().stream().map(c -> new Object[]{runId, c.id(),
                        c.sectionId(), c.ordinal(), c.startOffset(), c.endOffset(), c.content()}).toList());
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
                        + "data_hash,status) VALUES (?,?,?,?,?,?,?,?)", bundle.graphLinks().stream().map(l -> new Object[]{
                        runId, l.entityId(), l.sectionId(), l.textbookId(), l.unitId(), l.lessonId(), l.dataHash(), l.status()}).toList());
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
        long checked = 0;
        try (PreparedStatement statement = connection().prepareStatement("SELECT c.start_offset chunk_start,c.end_offset chunk_end,"
                + "c.content chunk_content,s.start_offset section_start,s.end_offset section_end,s.content section_content,"
                + "l.markdown FROM airag_textbook_chunk c JOIN airag_textbook_section s"
                + " ON s.import_id=c.import_id AND s.id=c.section_id JOIN airag_textbook_lesson l"
                + " ON l.import_id=s.import_id AND l.id=s.lesson_record_id WHERE c.import_id=?")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String markdown = rows.getString("markdown");
                    String body = rows.getString("section_content");
                    String chunk = rows.getString("chunk_content");
                    int ss = rows.getInt("section_start"), se = rows.getInt("section_end");
                    int cs = rows.getInt("chunk_start"), ce = rows.getInt("chunk_end");
                    if (ss < 0 || se < ss || se > markdown.length() || cs < 0 || ce < cs || ce > body.length()
                            || !markdown.substring(ss, se).equals(body) || !body.substring(cs, ce).equals(chunk)) {
                        throw new IllegalStateException("教材正文与保存的位置范围不一致");
                    }
                    checked++;
                }
            }
        }
        if (checked != expectedChunks) throw new IllegalStateException("教材分片存在缺失的标题或课时关联");
        long invalidLinks = scalar("SELECT COUNT(*) FROM airag_textbook_graph_link g"
                + " LEFT JOIN airag_textbook_section s ON s.import_id=g.import_id AND s.id=g.section_id"
                + " LEFT JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE g.import_id=? AND g.status='matched' AND (s.id IS NULL OR l.id IS NULL"
                + " OR NOT (g.data_hash <=> s.data_hash) OR NOT (g.textbook_id <=> l.textbook_id)"
                + " OR NOT (g.unit_id <=> l.unit_id) OR NOT (g.lesson_id <=> l.lesson_id))", runId);
        if (invalidLinks != 0) throw new IllegalStateException("图谱正文映射未保留正确业务 ID 或锚点");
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
        try (PreparedStatement statement = connection().prepareStatement("SELECT s.title_path,s.data_hash,"
                + "COUNT(DISTINCT g.entity_id) n FROM airag_textbook_section s"
                + " JOIN airag_textbook_graph_link g ON g.import_id=s.import_id AND g.section_id=s.id"
                + " AND g.status='matched' WHERE s.import_id=? GROUP BY s.id,s.title_path,s.data_hash"
                + " ORDER BY n DESC, s.title_path LIMIT 20")) {
            statement.setString(1, runId);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("titlePath", rows.getString("title_path"));
                    item.put("dataHash", rows.getString("data_hash"));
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
                            EmbeddingSearchRequest.builder().queryEmbedding(queryVector).maxResults(limit).minScore(0.0)
                                    .filter(filter).build()).matches();
                    for (var match : matches) {
                        String chunkId = match.embedded().metadata().getString("chunkId");
                        results.add(readHit(runId, chunkId, match.score()));
                    }
                }
            }
        }
        if (embeddingModel == null) throw new IllegalStateException("目标知识库没有已发布的教材导入版本");
        results.sort(Comparator.comparingDouble(r -> -(Double) r.get("score")));
        return results.stream().limit(limit).toList();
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
            List<Map<String, Object>> candidates = query.findSectionsByTitle(reference.text(), 5);
            result.put("chapterCandidates", candidates);
            if (candidates.isEmpty()) {
                // 明确引用却匹配不到：要求澄清，不静默回退到向量检索。
                result.put("status", "needClarification");
                result.put("message", "未找到与「" + reference.text() + "」匹配的章节，请确认章节名或编号");
                result.put("suggestions", query.listOutline(null, null, 20));
                return;
            }
            sectionId = (String) candidates.get(0).get("sectionId");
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
        result.put("outline", query.listOutline(null, null, 60));
        result.put("note", "全局问题返回目录概览；如需具体内容请指定章节或知识点");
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

    /** 目录查询，供 listOutline 工具使用。 */
    public List<Map<String, Object>> listOutlineForTool(String lessonId, String parentId, int limit)
            throws SQLException {
        return query().listOutline(lessonId, parentId, limit);
    }

    /** 按标题查章节，供 findSectionByTitle 工具使用。 */
    public List<Map<String, Object>> findSectionsForTool(String keyword, int limit) throws SQLException {
        return query().findSectionsByTitle(keyword, limit);
    }

    /** 章节关联实体，供 getChapterEntities 工具使用。 */
    public List<Map<String, Object>> getEntitiesForTool(String sectionId) throws SQLException {
        return query().getEntitiesBySection(sectionId);
    }

    /**
     * 读取章节内容，供 getChapterContent 工具使用。
     *
     * <p>章级标题节点自身正文往往很短，因此按整棵子树过滤召回；
     * 传入 query 时在子树内做语义检索，不传时返回章节开头若干片段。</p>
     *
     * @param sectionId 章节 ID
     * @param query     可选的检索关键词
     * @param topK      返回片段上限
     */
    public Map<String, Object> getChapterContentForTool(String sectionId, String query, int topK)
            throws Exception {
        TextbookQueryService queryService = query();
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> meta = queryService.getSection(sectionId, 4000);
        result.put("sectionId", meta.get("sectionId"));
        result.put("titlePath", meta.get("titlePath"));
        List<String> sectionIds = queryService.collectSectionIds(sectionId);
        result.put("sectionCount", sectionIds.size());
        // 有 query 时按子树过滤做语义召回，没有则用章节标题当检索词取开头内容
        String searchText = (query == null || query.isBlank())
                ? String.valueOf(meta.get("titlePath")) : query;
        List<Map<String, Object>> hits = search(searchText, sectionIds, topK);
        result.put("hits", hits.stream().map(TextbookToolBuilder::compactHitForTool).toList());
        if (hits.isEmpty()) {
            result.put("note", "该章节未召回到正文片段，可能尚未向量化");
        }
        return result;
    }

    /** 复用与 ask 相同的查询入口，保证工具与固定流程看到一致的数据。 */
    private TextbookQueryService query() throws SQLException {
        return new TextbookQueryService(mysql, knowledgeId, activeRunId());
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
        if (chunkId == null || chunkId.isBlank()) {
            throw new IllegalArgumentException("分片 ID 不能为空");
        }
        String runId = activeRunId();
        try (PreparedStatement statement = connection().prepareStatement(
                "SELECT c.id chunk_id,c.ordinal,c.content,c.start_offset,c.end_offset,"
                        + "s.id section_id,s.data_hash,s.title,s.title_path,s.level,"
                        + "l.textbook_id,l.unit_id,l.lesson_id,l.filename"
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
                detail.put("chunkId", rows.getString("chunk_id"));
                detail.put("ordinal", rows.getInt("ordinal"));
                detail.put("content", rows.getString("content"));
                detail.put("startOffset", rows.getInt("start_offset"));
                detail.put("endOffset", rows.getInt("end_offset"));
                detail.put("sectionId", rows.getString("section_id"));
                detail.put("dataHash", rows.getString("data_hash"));
                detail.put("title", rows.getString("title"));
                detail.put("titlePath", rows.getString("title_path"));
                detail.put("level", rows.getInt("level"));
                detail.put("textbookId", rows.getString("textbook_id"));
                detail.put("unitId", rows.getString("unit_id"));
                detail.put("lessonId", rows.getString("lesson_id"));
                detail.put("filename", rows.getString("filename"));
                return detail;
            }
        }
    }

    private Map<String, Object> readHit(String runId, String chunkId, double score) throws SQLException {
        try (PreparedStatement statement = connection().prepareStatement("SELECT c.content,c.start_offset,c.end_offset,"
                + "s.id section_id,s.data_hash,s.title_path,l.textbook_id,l.unit_id,l.lesson_id,l.filename"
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
                hit.put("textbookId", rows.getString("textbook_id"));
                hit.put("unitId", rows.getString("unit_id"));
                hit.put("lessonId", rows.getString("lesson_id"));
                hit.put("dataHash", rows.getString("data_hash"));
                hit.put("titlePath", rows.getString("title_path"));
                hit.put("filename", rows.getString("filename"));
                hit.put("startOffset", rows.getInt("start_offset"));
                hit.put("endOffset", rows.getInt("end_offset"));
                hit.put("content", rows.getString("content"));
                return hit;
            }
        }
    }

    private void createSchema() throws SQLException {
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
                        + "markdown LONGTEXT NOT NULL,PRIMARY KEY(import_id,id),UNIQUE KEY lesson_identity(import_id,textbook_id,unit_id,lesson_id))",
                "airag_textbook_section (import_id VARCHAR(36) NOT NULL,id VARCHAR(36) NOT NULL,lesson_record_id VARCHAR(36) NOT NULL,"
                        + "data_hash VARCHAR(128),title TEXT NOT NULL,level INT NOT NULL,parent_id VARCHAR(36),ordinal INT NOT NULL,"
                        + "start_offset INT NOT NULL,end_offset INT NOT NULL,content LONGTEXT NOT NULL,title_path TEXT NOT NULL,"
                        + "PRIMARY KEY(import_id,id),KEY lesson_sections(import_id,lesson_record_id))",
                "airag_textbook_chunk (import_id VARCHAR(36) NOT NULL,id VARCHAR(36) NOT NULL,section_id VARCHAR(36) NOT NULL,"
                        + "ordinal INT NOT NULL,start_offset INT NOT NULL,end_offset INT NOT NULL,content TEXT NOT NULL,"
                        + "PRIMARY KEY(import_id,id),KEY section_chunks(import_id,section_id))",
                "airag_textbook_graph_entity (import_id VARCHAR(36) NOT NULL,id VARCHAR(128) NOT NULL,payload LONGTEXT NOT NULL,"
                        + "PRIMARY KEY(import_id,id))",
                "airag_textbook_graph_relation (import_id VARCHAR(36) NOT NULL,id VARCHAR(128) NOT NULL,source_id VARCHAR(128),"
                        + "target_id VARCHAR(128),payload LONGTEXT NOT NULL,PRIMARY KEY(import_id,id))",
                "airag_textbook_graph_link (id BIGINT AUTO_INCREMENT PRIMARY KEY,import_id VARCHAR(36) NOT NULL,"
                        + "entity_id VARCHAR(128) NOT NULL,section_id VARCHAR(36),textbook_id VARCHAR(32),unit_id VARCHAR(32),"
                        + "lesson_id VARCHAR(32),data_hash VARCHAR(128),status VARCHAR(24) NOT NULL,KEY import_links(import_id))");
        for (String definition : definitions) execute("CREATE TABLE IF NOT EXISTS " + definition + suffix);
    }

    private void acquireLock() throws SQLException {
        if (scalar("SELECT GET_LOCK(?,0)", lockName) != 1) {
            throw new IllegalStateException("该知识库已有教材导入正在运行，请稍后重试");
        }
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
