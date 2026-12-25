package org.jeecg.modules.airag.textbook.content;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import org.jeecg.modules.airag.textbook.PortalLoginVerifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TextbookResourceServiceTest {

    private static RSAPrivateKey privateKey;
    private static String publicJwk;

    @BeforeAll
    static void initKeys() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        privateKey = (RSAPrivateKey) pair.getPrivate();
        RSAPublicKey pub = (RSAPublicKey) pair.getPublic();
        String n = Base64.getUrlEncoder().withoutPadding().encodeToString(unsignedBytes(pub.getModulus().toByteArray()));
        String e = Base64.getUrlEncoder().withoutPadding().encodeToString(unsignedBytes(pub.getPublicExponent().toByteArray()));
        publicJwk = "{\"kty\":\"RSA\",\"alg\":\"RS256\",\"use\":\"sig\",\"kid\":\"test-kid\",\"n\":\"" + n + "\",\"e\":\"" + e + "\"}";
    }

    private static byte[] unsignedBytes(byte[] bytes) {
        return (bytes.length > 1 && bytes[0] == 0) ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
    }

    private static String signStudyJwt(String accountId, long textbookId, boolean purchased, boolean freeTrial) {
        Instant now = Instant.now();
        return JWT.create()
                .withKeyId("test-kid")
                .withIssuer("EDU-10001")
                .withSubject(accountId)
                .withClaim("type", "study")
                .withClaim("textbookId", textbookId)
                .withClaim("purchased", purchased)
                .withClaim("freeTrial", freeTrial)
                .withNotBefore(Date.from(now.minusSeconds(30)))
                .withExpiresAt(Date.from(now.plusSeconds(300)))
                .sign(Algorithm.RSA256(null, privateKey));
    }

    private MockMvc buildMvc(PortalLoginVerifier verifier, TextbookResourceService resourceService, TextbookPgClient pg) {
        TextbookContentController controller = new TextbookContentController();
        ReflectionTestUtils.setField(controller, "portalLoginVerifier", verifier);
        ReflectionTestUtils.setField(controller, "resourceService", resourceService);
        ReflectionTestUtils.setField(controller, "pg", pg);
        return MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter())
                .build();
    }

    @Test
    void resourceEndpointEnforcesPortalJwtAndBookScope() throws Exception {
        TextbookResourceService mockRes = mock(TextbookResourceService.class);
        TextbookPgClient mockPg = mock(TextbookPgClient.class);
        when(mockPg.withConnection(any())).thenAnswer(inv -> {
            TextbookPgClient.SqlWork<?> work = inv.getArgument(0);
            return work.run(mock(Connection.class));
        });
        when(mockRes.loadResource(any(), eq("8753330031725715456"), eq("knowledge-cards"),
                eq("7989338958046234896"), isNull(), isNull()))
                .thenReturn(Map.of("bookId", "8753330031725715456", "module", "knowledge-cards", "format", "json"));

        // 1. 未配置公钥 -> 503
        MockMvc unconfiguredMvc = buildMvc(new PortalLoginVerifier(""), mockRes, mockPg);
        unconfiguredMvc.perform(get("/airag/textbook/content/resource").param("module", "knowledge-cards"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503));

        MockMvc mvc = buildMvc(new PortalLoginVerifier(publicJwk), mockRes, mockPg);

        // 2. 缺失凭证 -> 401
        mvc.perform(get("/airag/textbook/content/resource").param("module", "knowledge-cards"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        // 3. 未购买且非试读 -> 403
        String unpaidJwt = signStudyJwt("10086", 8753330031725715456L, false, false);
        mvc.perform(get("/airag/textbook/content/resource")
                        .header("Authorization", "Bearer " + unpaidJwt)
                        .param("module", "knowledge-cards")
                        .param("lessonId", "7989338958046234896"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // 4. 跨书越权 -> 403
        String validJwt = signStudyJwt("10086", 8753330031725715456L, true, false);
        mvc.perform(get("/airag/textbook/content/resource")
                        .header("Authorization", "Bearer " + validJwt)
                        .param("module", "knowledge-cards")
                        .param("bookId", "8542428470715686912")
                        .param("lessonId", "7989338958046234896"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // 5. 省略 bookId 自动使用 JWT 中的 textbookId -> 200
        mvc.perform(get("/airag/textbook/content/resource")
                        .header("Authorization", "Bearer " + validJwt)
                        .param("module", "knowledge-cards")
                        .param("lessonId", "7989338958046234896"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.result.bookId").value("8753330031725715456"))
                .andExpect(jsonPath("$.result.module").value("knowledge-cards"));
    }

    @Test
    void resolvePodcastOssUrlHandlesRelativeChineseAndPassthroughUrls() {
        String base = "https://cdn.example.com/";
        assertEquals(
                "https://cdn.example.com/bookData/8753330031725715456/podcast/1/%E5%AE%A2%E8%88%B1%2001.mp3",
                TextbookResourceService.resolvePodcastOssUrl(
                        "src/config/bookData/8753330031725715456/podcast/1/客舱 01.mp3", base)
        );
        assertEquals(
                "https://cdn.example.com/bookData/8753330031725715456/podcast/L1/ep01.mp3",
                TextbookResourceService.resolvePodcastOssUrl(
                        "/textbook-covers/8753330031725715456/podcast/L1/ep01.mp3", base)
        );
        assertEquals(
                "https://other.example.com/a.mp3",
                TextbookResourceService.resolvePodcastOssUrl("https://other.example.com/a.mp3", base)
        );
        assertNull(TextbookResourceService.resolvePodcastOssUrl("src/statics/other.png", base));
    }

    @Test
    void assemblePodcastEpisodesFiltersEnrichesOssAndAttachesTranscript() {
        List<Map<String, Object>> raw = List.of(
                Map.of("id", "1", "lessonid", "L100", "title", "第一讲",
                        "audioUrl", "src/config/bookData/B1/podcast/1/ep1.mp3",
                        "srtfile", "src/config/bookData/B1/podcast/1/ep1.srt"),
                Map.of("id", "2", "lessonid", "L200", "title", "第二讲",
                        "audioUrl", "src/config/bookData/B1/podcast/2/ep2.mp3")
        );
        Map<String, TextbookResourceService.DocRecord> docs = Map.of(
                "1", new TextbookResourceService.DocRecord("1", "{\"lines\":[{\"speaker\":\"A\",\"text\":\"你好\"}]}", 3L, "2026-12-24T00:00:00Z")
        );

        List<Map<String, Object>> filtered = TextbookResourceService.assemblePodcastEpisodes(
                raw, docs, "L100", null, "https://oss.example.com");
        assertEquals(1, filtered.size());
        Map<String, Object> ep = filtered.get(0);
        assertEquals("https://oss.example.com/bookData/B1/podcast/1/ep1.mp3", ep.get("audioOssUrl"));
        assertEquals("https://oss.example.com/bookData/B1/podcast/1/ep1.srt", ep.get("srtOssUrl"));
        assertEquals(3L, ep.get("transcriptRev"));
        assertInstanceOf(Map.class, ep.get("transcript"));
    }

    @Test
    void resolveUnitIdForLessonAndFilterGraphSubgraph() {
        Map<String, Object> catalog = Map.of("unitList", List.of(
                Map.of("id", "U1", "lessonList", List.of(Map.of("id", "L1"), Map.of("id", "L2"))),
                Map.of("id", "U2", "lessonList", List.of(Map.of("id", "L3")))
        ));
        assertEquals("U1", TextbookResourceService.resolveUnitIdForLesson(catalog, "L2"));
        assertEquals("U2", TextbookResourceService.resolveUnitIdForLesson(catalog, "L3"));
        assertNull(TextbookResourceService.resolveUnitIdForLesson(catalog, "L999"));

        List<Map<String, Object>> entities = List.of(
                Map.of("id", "e1", "lesson_id", "L1", "unit_id", "U1"),
                Map.of("id", "e2", "lesson_id", "L1", "unit_id", "U1"),
                Map.of("id", "e3", "lesson_id", "L2", "unit_id", "U1")
        );
        List<Map<String, Object>> relations = List.of(
                Map.of("id", "r1", "source_id", "e1", "target_id", "e2"),
                Map.of("id", "r2", "source_id", "e2", "target_id", "e3")
        );

        List<Map<String, Object>> l1Entities = TextbookResourceService.filterGraphEntities(entities, "L1", null);
        List<Map<String, Object>> l1Relations = TextbookResourceService.filterGraphRelations(relations, l1Entities);
        assertEquals(2, l1Entities.size());
        assertEquals(1, l1Relations.size());
        assertEquals("r1", l1Relations.get(0).get("id"));
    }

    @Test
    void loadResourceEnforcesSwitchAndBookEnabledAndParsesContent() throws Exception {
        TextbookResourceService service = new TextbookResourceService(new TextbookModuleService(), "https://oss.example.com");

        // 1. 模块开关关闭 -> 403
        Connection connDisabled = mockBookConnection(
                "B1", "测试教材", true, "{\"enabledModules\":[\"knowledge-points\"]}", null, null, null);
        TextbookResourceService.ResourceException exSwitch = assertThrows(
                TextbookResourceService.ResourceException.class,
                () -> service.loadResource(connDisabled, "B1", "knowledge-cards", "L1", null, null));
        assertEquals(403, exSwitch.getCode());

        // 2. 整本书停用 -> 403
        Connection connBookOff = mockBookConnection(
                "B1", "测试教材", false, "{}", null, null, null);
        TextbookResourceService.ResourceException exBook = assertThrows(
                TextbookResourceService.ResourceException.class,
                () -> service.loadResource(connBookOff, "B1", "knowledge-points", "L1", null, null));
        assertEquals(403, exBook.getCode());

        // 3. 缺少 lessonId -> 400
        Connection connNoLesson = mockBookConnection(
                "B1", "测试教材", true, "{}", null, null, null);
        TextbookResourceService.ResourceException exArg = assertThrows(
                TextbookResourceService.ResourceException.class,
                () -> service.loadResource(connNoLesson, "B1", "knowledge-cards", null, null, null));
        assertEquals(400, exArg.getCode());

        // 4. 正常读取知识卡片（JSON 解析）
        Connection connCard = mockBookConnection(
                "B1", "测试教材", true, "{}", null, null,
                new TextbookResourceService.DocRecord("L1", "{\"taskTitle\":\"认识客舱\"}", 5L, "2026-12-24T00:00:00Z"));
        Map<String, Object> cardRes = service.loadResource(connCard, "B1", "knowledge-cards", "L1", null, null);
        assertEquals("json", cardRes.get("format"));
        assertEquals(5L, cardRes.get("rev"));
        @SuppressWarnings("unchecked")
        Map<String, Object> cardData = (Map<String, Object>) cardRes.get("data");
        assertEquals("认识客舱", cardData.get("taskTitle"));
    }

    private Connection mockBookConnection(String bookId, String title, boolean enabled,
                                          String metaJson, String catalogJson, String podcastsJson,
                                          TextbookResourceService.DocRecord doc) throws Exception {
        Connection conn = mock(Connection.class);
        PreparedStatement bookPs = mock(PreparedStatement.class);
        ResultSet bookRs = mock(ResultSet.class);
        when(bookRs.next()).thenReturn(true, false);
        when(bookRs.getString("book_id")).thenReturn(bookId);
        when(bookRs.getString("title")).thenReturn(title);
        when(bookRs.getBoolean("enabled")).thenReturn(enabled);
        when(bookRs.getString("meta_json")).thenReturn(metaJson);
        when(bookRs.getString("catalog_json")).thenReturn(catalogJson);
        when(bookRs.getString("podcasts_json")).thenReturn(podcastsJson);
        when(bookPs.executeQuery()).thenReturn(bookRs);

        PreparedStatement docPs = mock(PreparedStatement.class);
        ResultSet docRs = mock(ResultSet.class);
        if (doc != null) {
            when(docRs.next()).thenReturn(true, false);
            when(docRs.getString("doc_id")).thenReturn(doc.docId());
            when(docRs.getString("content")).thenReturn(doc.content());
            when(docRs.getLong("rev")).thenReturn(doc.rev());
            when(docRs.getTimestamp("updated_at")).thenReturn(Timestamp.from(Instant.parse(doc.updatedAt())));
        } else {
            when(docRs.next()).thenReturn(false);
        }
        when(docPs.executeQuery()).thenReturn(docRs);

        when(conn.prepareStatement(contains("FROM public.textbook_books"))).thenReturn(bookPs);
        when(conn.prepareStatement(contains("FROM public.content_documents"))).thenReturn(docPs);
        return conn;
    }
}
