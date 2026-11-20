package org.jeecg.modules.airag.app.controller;

import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.authz.SimpleAuthorizationInfo;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.realm.SimpleAccountRealm;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.jeecg.common.exception.JeecgBootExceptionHandler;
import org.jeecg.common.system.vo.LoginUser;
import org.jeecg.modules.airag.app.history.ChatHistoryQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.time.LocalDateTime;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class AiragChatHistoryControllerTest {
    private static final String PATH = "/airag/chat/history";
    private static final String TENANT_HEADER = "X-Tenant-Id";
    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        jdbc = new JdbcTemplate(database);
        jdbc.execute("SET MODE MySQL");
        jdbc.execute("""
                CREATE TABLE airag_chat_history (
                    id VARCHAR(36) PRIMARY KEY, tenant_id VARCHAR(32) NOT NULL, app_id VARCHAR(36) NOT NULL,
                    conversation_id VARCHAR(36) NOT NULL, app_name VARCHAR(100), request_id VARCHAR(36) NOT NULL,
                    topic_id VARCHAR(36), question MEDIUMTEXT NOT NULL, answer MEDIUMTEXT, status VARCHAR(16),
                    error_code VARCHAR(64), retrieval_capture_status VARCHAR(16) DEFAULT 'COMPLETE',
                    create_time DATETIME(3) NOT NULL, finish_time DATETIME(3)
                )
                """);
        jdbc.execute("""
                CREATE TABLE airag_chat_retrieval (
                    id VARCHAR(36) PRIMARY KEY, tenant_id VARCHAR(32) NOT NULL, history_id VARCHAR(36) NOT NULL,
                    retrieval_key VARCHAR(36), knowledge_id VARCHAR(36), knowledge_name VARCHAR(100),
                    source_type VARCHAR(16), query_text MEDIUMTEXT, score_metric VARCHAR(64), retrieval_status VARCHAR(16),
                    create_time DATETIME(3) NOT NULL
                )
                """);
        jdbc.execute("""
                CREATE TABLE airag_chat_retrieval_chunk (
                    id VARCHAR(36) PRIMARY KEY, tenant_id VARCHAR(32) NOT NULL, retrieval_id VARCHAR(36) NOT NULL,
                    rank_no INT, embedding_id VARCHAR(128), doc_id VARCHAR(36), doc_name VARCHAR(255), chunk_index INT,
                    score DOUBLE, chunk_text MEDIUMTEXT, used_in_context TINYINT, context_text MEDIUMTEXT
                )
                """);
        bindUser("10,20", true);
        mvc = buildMvc(true);
    }

    /** 大部分用例验证 SaaS 模式下的租户隔离；租户开关关闭时另建一个不隔离的控制器。 */
    private MockMvc buildMvc(boolean tenantControlEnabled) {
        var serviceProxy = new ProxyFactory(new ChatHistoryQueryService(jdbc));
        serviceProxy.setProxyTargetClass(true);
        serviceProxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(database),
                new AnnotationTransactionAttributeSource()));
        var controller = new AiragChatHistoryController((ChatHistoryQueryService) serviceProxy.getProxy()) {
            @Override
            boolean tenantControlEnabled() {
                return tenantControlEnabled;
            }
        };
        var proxy = new ProxyFactory(controller);
        proxy.setProxyTargetClass(true);
        proxy.addAdvisor(new AuthorizationAttributeSourceAdvisor());
        return MockMvcBuilders.standaloneSetup(proxy.getProxy()).setControllerAdvice(new JeecgBootExceptionHandler()).build();
    }

    @AfterEach
    void tearDown() {
        ThreadContext.unbindSubject();
        database.shutdown();
    }

    @Test
    void statsListAndDetailShareFirstArchivedDayAndTenantScope() throws Exception {
        String firstQuestion = "首问".repeat(80);
        insert("b", "10", "A", "cross-day", "2026-11-17T23:59:59.999", "同一时刻另一轮");
        insert("a", "10", "A", "cross-day", "2026-11-17T23:59:59.999", firstQuestion);
        insert("c", "10", "A", "cross-day", "2026-11-18T00:00:00", "次日继续");
        insert("d", "10", "A", "new-day", "2026-11-18T00:00:00", "新会话");
        insert("e", "10", "B", "cross-day", "2026-11-18T01:00:00", "另一应用继续");
        insert("f", "20", "A", "cross-day", "2026-11-17T12:00:00", "另一租户");
        insert("g", "10", "B", "another-session", "2026-11-17T12:00:00", "另一会话");
        String firstAnswer = "首轮的完整回答".repeat(100);
        jdbc.update("UPDATE airag_chat_history SET answer = ? WHERE id = 'a'", firstAnswer);

        mvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "10"))
                .andExpect(jsonPath("$.result[0].date").value("2026-11-18"))
                .andExpect(jsonPath("$.result[0].sessionCount").value(1))
                .andExpect(jsonPath("$.result[1].date").value("2026-11-17"))
                .andExpect(jsonPath("$.result[1].sessionCount").value(2));
        mvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "10")
                        .param("appId", "A").param("startDate", "2026-11-18").param("endDate", ""))
                .andExpect(jsonPath("$.result.length()").value(1))
                .andExpect(jsonPath("$.result[0].sessionCount").value(1));
        mvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "10").param("endDate", "2026-11-17"))
                .andExpect(jsonPath("$.result.length()").value(1))
                .andExpect(jsonPath("$.result[0].sessionCount").value(2));

        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("date", "2026-11-17").param("pageSize", "1"))
                .andExpect(jsonPath("$.result.total").value(2))
                .andExpect(jsonPath("$.result.records[0].conversationId").value("cross-day"))
                .andExpect(jsonPath("$.result.records[0].appId").value("A"))
                .andExpect(jsonPath("$.result.records[0].firstQuestion").value(firstQuestion))
                .andExpect(jsonPath("$.result.records[0].firstAnswer").value(firstAnswer))
                .andExpect(jsonPath("$.result.records[0].firstTime").value("2026-11-17 23:59:59"))
                .andExpect(jsonPath("$.result.records[0].turnCount").value(4));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("date", "2026-11-17")
                        .param("pageSize", "1").param("pageNo", "2"))
                .andExpect(jsonPath("$.result.records[0].appId").value("B"));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("appId", "A").param("pageNo", "2"))
                .andExpect(jsonPath("$.result.total").value(2))
                .andExpect(jsonPath("$.result.records").isEmpty());
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("appId", "A").param("date", "2026-11-18"))
                .andExpect(jsonPath("$.result.total").value(1))
                .andExpect(jsonPath("$.result.records[0].conversationId").value("new-day"));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("appId", "B").param("date", "2026-11-17"))
                .andExpect(jsonPath("$.result.total").value(2))
                .andExpect(jsonPath("$.result.records[0].appId").value("A"))
                .andExpect(jsonPath("$.result.records[0].firstAnswer").value(firstAnswer))
                .andExpect(jsonPath("$.result.records[0].turnCount").value(4));
        mvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "10").param("appId", "B")
                        .param("startDate", "2026-11-18"))
                .andExpect(jsonPath("$.result").isEmpty());

        mvc.perform(get(PATH + "/detail").header(TENANT_HEADER, "10").param("appId", "B").param("conversationId", "cross-day"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.result.turns.length()").value(4))
                .andExpect(jsonPath("$.result.turns[0].question").value(firstQuestion))
                .andExpect(jsonPath("$.result.turns[0].answer").value(firstAnswer))
                .andExpect(jsonPath("$.result.turns[0].chunks").isEmpty())
                .andExpect(jsonPath("$.result.turns[1].question").value("同一时刻另一轮"))
                .andExpect(jsonPath("$.result.turns[2].question").value("次日继续"))
                .andExpect(jsonPath("$.result.turns[3].question").value("另一应用继续"));
        mvc.perform(get(PATH + "/detail").header(TENANT_HEADER, "10").param("conversationId", "cross-day"))
                .andExpect(jsonPath("$.result.turns.length()").value(4));
        mvc.perform(get(PATH + "/detail").header(TENANT_HEADER, "10").param("appId", "missing-app")
                        .param("conversationId", "cross-day"))
                .andExpect(jsonPath("$.code").value(404));
        mvc.perform(get(PATH + "/detail").header(TENANT_HEADER, "20").param("appId", "A").param("conversationId", "new-day"))
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    void detailsAttachRecallSnapshotsToTheirOwnTurnsWithoutTenantLeaks() throws Exception {
        insert("p", "10", "A", "with-chunks", "2026-11-17T09:00:00", "第一轮问题");
        insert("q", "10", "B", "with-chunks", "2026-11-18T09:00:00", "第二轮问题");
        insert("r", "10", "A", "with-chunks", "2026-11-18T10:00:00", "失败轮次");
        insert("z", "10", "A", "unrelated", "2026-11-18T11:00:00", "其他会话");
        jdbc.update("""
                UPDATE airag_chat_history SET answer = NULL, status = 'FAILED', error_code = 'MODEL_ERROR',
                    retrieval_capture_status = 'INCOMPLETE' WHERE id = 'r'
                """);
        insertRetrieval("rp1", "10", "p", "学校知识库", "2026-11-17T09:00:00");
        insertRetrieval("rp2", "10", "p", "招生知识库", "2026-11-17T09:00:01");
        insertRetrieval("rq", "10", "q", "学校知识库", "2026-11-18T09:00:00");
        insertRetrieval("rz", "10", "z", "无关知识库", "2026-11-18T11:00:00");
        // 乱序写入不同排名，第二次召回允许再次出现同一 embeddingId。
        insertChunk("cp2", "10", "rp1", 2, 0.61, "低排名的召回正文", 0, null);
        insertChunk("cp1", "10", "rp1", 1, 0.93, "高排名的完整召回正文", 1, "实际送入上下文的裁剪正文");
        insertChunk("cp3", "10", "rp2", 1, 0.82, "另一知识库分片", null, null);
        insertChunk("cq", "10", "rq", 1, 0.77, "第二轮独立分片", 1, "第二轮上下文");
        insertChunk("cz", "10", "rz", 1, 0.99, "无关会话分片", 1, "无关正文");
        // 逻辑外键不保证租户一致，读取时须在两条关联上分别隔离。
        insertRetrieval("wrong-tenant", "20", "p", "另一租户", "2026-11-17T09:00:02");
        insertChunk("wrong-parent", "20", "wrong-tenant", 1, 0.99, "不能返回", 1, "不能返回");
        insertChunk("wrong-child", "20", "rp1", 3, 0.99, "也不能返回", 1, "不能返回");

        mvc.perform(get(PATH + "/detail").header(TENANT_HEADER, "10")
                        .param("appId", "B").param("conversationId", "with-chunks"))
                .andExpect(jsonPath("$.result.turns.length()").value(3))
                .andExpect(jsonPath("$.result.turns[0].historyId").value("p"))
                .andExpect(jsonPath("$.result.turns[0].question").value("第一轮问题"))
                .andExpect(jsonPath("$.result.turns[0].answer").value("回答"))
                .andExpect(jsonPath("$.result.turns[0].chunks.length()").value(3))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].id").value("cp1"))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].retrievalId").value("rp1"))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].retrievalKey").value("call-rp1"))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].knowledgeName").value("学校知识库"))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].docName").value("文档 cp1"))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].rankNo").value(1))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].chunkIndex").value(0))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].score").value(0.93))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].scoreMetric").value("COSINE_SIMILARITY"))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].chunkText").value("高排名的完整召回正文"))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].usedInContext").value(1))
                .andExpect(jsonPath("$.result.turns[0].chunks[0].contextText").value("实际送入上下文的裁剪正文"))
                .andExpect(jsonPath("$.result.turns[0].chunks[1].id").value("cp2"))
                .andExpect(jsonPath("$.result.turns[0].chunks[1].usedInContext").value(0))
                .andExpect(jsonPath("$.result.turns[0].chunks[1].contextText").isEmpty())
                .andExpect(jsonPath("$.result.turns[0].chunks[2].id").value("cp3"))
                .andExpect(jsonPath("$.result.turns[0].chunks[2].knowledgeName").value("招生知识库"))
                .andExpect(jsonPath("$.result.turns[0].chunks[2].usedInContext").isEmpty())
                .andExpect(jsonPath("$.result.turns[1].appId").value("B"))
                .andExpect(jsonPath("$.result.turns[1].chunks.length()").value(1))
                .andExpect(jsonPath("$.result.turns[1].chunks[0].id").value("cq"))
                .andExpect(jsonPath("$.result.turns[2].status").value("FAILED"))
                .andExpect(jsonPath("$.result.turns[2].errorCode").value("MODEL_ERROR"))
                .andExpect(jsonPath("$.result.turns[2].answer").isEmpty())
                .andExpect(jsonPath("$.result.turns[2].retrievalCaptureStatus").value("INCOMPLETE"))
                .andExpect(jsonPath("$.result.turns[2].chunks").isEmpty());
        mvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "10").param("appId", "B"))
                .andExpect(jsonPath("$.result.length()").value(1))
                .andExpect(jsonPath("$.result[0].sessionCount").value(1));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("appId", "B"))
                .andExpect(jsonPath("$.result.total").value(1))
                .andExpect(jsonPath("$.result.records[0].firstQuestion").value("第一轮问题"))
                .andExpect(jsonPath("$.result.records[0].firstAnswer").value("回答"));
    }

    @Test
    void validatesDatesPaginationAndTenantMembership() throws Exception {
        mvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "10")
                        .param("startDate", "2026-11-18").param("endDate", "2026-11-17"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("date", "2026-02-30"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("pageSize", "101"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("sortField", "question"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("sortOrder", "random"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get(PATH + "/detail").header(TENANT_HEADER, "10").param("appId", "A"))
                .andExpect(jsonPath("$.code").value(400));
        mvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "30").param("tenantId", "10"))
                .andExpect(jsonPath("$.code").value(510));
    }

    @Test
    void sortsSessionsByWhitelistedFieldAndDirection() throws Exception {
        insert("a", "10", "A", "many-turns", "2026-11-17T09:00:00", "轮次多");
        insert("b", "10", "A", "many-turns", "2026-11-17T10:00:00", "轮次多");
        insert("c", "10", "A", "many-turns", "2026-11-17T13:00:00", "轮次多");
        insert("d", "10", "A", "single-turn", "2026-11-17T12:00:00", "轮次少");

        // 默认按首轮时间倒序。
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("date", "2026-11-17"))
                .andExpect(jsonPath("$.result.records[0].conversationId").value("single-turn"));
        // 最近轮时间倒序：轮次多的会话末轮更晚。
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("date", "2026-11-17")
                        .param("sortField", "lastTime").param("sortOrder", "desc"))
                .andExpect(jsonPath("$.result.records[0].conversationId").value("many-turns"));
        // 归档轮数正序：单轮会话排前。
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("date", "2026-11-17")
                        .param("sortField", "turnCount").param("sortOrder", "asc"))
                .andExpect(jsonPath("$.result.records[0].conversationId").value("single-turn"))
                .andExpect(jsonPath("$.result.records[1].conversationId").value("many-turns"));
        // 分页按排序结果切分：轮数正序时第二页才出现多轮会话。
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10").param("date", "2026-11-17")
                        .param("sortField", "turnCount").param("sortOrder", "asc")
                        .param("pageSize", "1").param("pageNo", "2"))
                .andExpect(jsonPath("$.result.total").value(2))
                .andExpect(jsonPath("$.result.records[0].conversationId").value("many-turns"));
    }

    @Test
    void rejectsLoggedInUserWithoutHistoryPermission() throws Exception {
        bindUser("10,20", false);
        mvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "10"))
                .andExpect(jsonPath("$.code").value(510));
    }

    @Test
    void userWithoutTenantCanOnlyReadUnscopedArchives() throws Exception {
        bindUser("", true);
        insert("a", "10", "A", "tenant-only", "2026-11-17T12:00:00", "租户记录");
        insert("b", "", "A", "unscoped", "2026-11-18T12:00:00", "无租户记录");
        mvc.perform(get(PATH + "/list"))
                .andExpect(jsonPath("$.result.total").value(1))
                .andExpect(jsonPath("$.result.records[0].conversationId").value("unscoped"));
        mvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10"))
                .andExpect(jsonPath("$.code").value(510));
    }

    @Test
    void tenantControlOffAlwaysReadsTenantlessArchives() throws Exception {
        bindUser("10,20", true);
        insert("a", "", "A", "tenantless", "2026-11-17T12:00:00", "无租户归档");
        insert("b", "10", "A", "tenant-scoped", "2026-11-17T13:00:00", "其它口径归档");
        var nonTenantMvc = buildMvc(false);

        // 登录用户即使带着租户 10，也只按归档的无租户口径查询，不再返回 510。
        nonTenantMvc.perform(get(PATH + "/daily").header(TENANT_HEADER, "10"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.result.length()").value(1))
                .andExpect(jsonPath("$.result[0].sessionCount").value(1));
        nonTenantMvc.perform(get(PATH + "/list").header(TENANT_HEADER, "10"))
                .andExpect(jsonPath("$.result.total").value(1))
                .andExpect(jsonPath("$.result.records[0].conversationId").value("tenantless"));
        // 请求头缺失（前端未选租户）同样可用，不再要求选择有效租户。
        nonTenantMvc.perform(get(PATH + "/list"))
                .andExpect(jsonPath("$.result.total").value(1));
        nonTenantMvc.perform(get(PATH + "/detail").header(TENANT_HEADER, "10").param("conversationId", "tenant-scoped"))
                .andExpect(jsonPath("$.code").value(404));
    }

    private static void bindUser(String memberships, boolean permitted) {
        var realm = new SimpleAccountRealm() {
            @Override
            protected AuthorizationInfo doGetAuthorizationInfo(PrincipalCollection principals) {
                var info = new SimpleAuthorizationInfo();
                if (permitted) {
                    info.addStringPermission("airag:chat:history:view");
                }
                return info;
            }
        };
        var user = new LoginUser();
        user.setRelTenantIds(memberships);
        ThreadContext.bind(new Subject.Builder(new DefaultSecurityManager(realm))
                .principals(new SimplePrincipalCollection(user, realm.getName()))
                .authenticated(true).sessionCreationEnabled(false).buildSubject());
    }

    private void insert(String id, String tenantId, String appId, String conversationId, String createdAt, String question) {
        jdbc.update("""
                INSERT INTO airag_chat_history
                (id, tenant_id, app_id, conversation_id, app_name, request_id, question, answer, status, create_time)
                VALUES (?, ?, ?, ?, ?, ?, ?, '回答', 'SUCCESS', ?)
                """, id, tenantId, appId, conversationId, "应用 " + appId, "request-" + id, question, LocalDateTime.parse(createdAt));
    }

    private void insertRetrieval(String id, String tenantId, String historyId, String knowledgeName, String createdAt) {
        jdbc.update("""
                INSERT INTO airag_chat_retrieval
                (id, tenant_id, history_id, retrieval_key, knowledge_id, knowledge_name, source_type,
                 query_text, score_metric, retrieval_status, create_time)
                VALUES (?, ?, ?, ?, ?, ?, 'KNOWLEDGE', '实际检索问题', 'COSINE_SIMILARITY', 'HIT', ?)
                """, id, tenantId, historyId, "call-" + id, "kb-" + id, knowledgeName, LocalDateTime.parse(createdAt));
    }

    private void insertChunk(String id, String tenantId, String retrievalId, int rank, double score, String text,
                              Integer usedInContext, String contextText) {
        jdbc.update("""
                INSERT INTO airag_chat_retrieval_chunk
                (id, tenant_id, retrieval_id, rank_no, embedding_id, doc_id, doc_name, chunk_index,
                 score, chunk_text, used_in_context, context_text)
                VALUES (?, ?, ?, ?, 'repeated-embedding', ?, ?, ?, ?, ?, ?, ?)
                """, id, tenantId, retrievalId, rank, "doc-" + id, "文档 " + id, rank - 1,
                score, text, usedInContext, contextText);
    }
}
