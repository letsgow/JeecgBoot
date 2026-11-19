package org.jeecg.modules.airag.app.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.jeecg.common.exception.JeecgBootBizTipException;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.airag.app.consts.AiAppConsts;
import org.jeecg.modules.airag.app.entity.AiragApp;
import org.jeecg.modules.airag.app.mapper.AiragAppMapper;
import org.jeecg.modules.airag.app.service.impl.AiragAppServiceImpl;
import org.jeecg.modules.airag.app.service.impl.AiragChatServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class AiragAppShareTokenTest {
    private static final String APP_ID = "share-app";
    private static final String FIRST_PROMPT = "简短回答";
    private static final String NEW_PROMPT = "详细回答并举例";

    private EmbeddedDatabase database;
    private AiragAppServiceImpl apps;
    private AiragAppController controller;
    private AiragChatServiceImpl chat;
    private final MockHttpServletRequest request = new MockHttpServletRequest();

    @BeforeEach
    void setUp() throws Exception {
        database = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        new JdbcTemplate(database).execute("""
                CREATE TABLE airag_app (
                  id VARCHAR(36) PRIMARY KEY, create_by VARCHAR(64), create_time TIMESTAMP,
                  update_by VARCHAR(64), update_time TIMESTAMP, sys_org_code VARCHAR(64), tenant_id VARCHAR(36),
                  name VARCHAR(64), descr VARCHAR(64), icon VARCHAR(64), type VARCHAR(32), prologue VARCHAR(64),
                  preset_question VARCHAR(64), prompt VARCHAR(128), model_id VARCHAR(36), msg_num INT,
                  knowledge_ids VARCHAR(64), flow_id VARCHAR(36), quick_command VARCHAR(64), status VARCHAR(16),
                  share_token VARCHAR(32), metadata VARCHAR(64), plugins VARCHAR(64), iz_open_memory INT,
                  memory_id VARCHAR(36), variables VARCHAR(64), memory_prompt VARCHAR(64)
                )
                """);
        var factory = new MybatisSqlSessionFactoryBean();
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        factory.setConfiguration(configuration);
        factory.setDataSource(database);
        factory.setMapperLocations(new ClassPathResource("org/jeecg/modules/airag/app/mapper/xml/AiragAppMapper.xml"));
        var mapper = new SqlSessionTemplate(factory.getObject()).getMapper(AiragAppMapper.class);

        apps = new AiragAppServiceImpl();
        ReflectionTestUtils.setField(apps, "baseMapper", mapper);
        controller = new AiragAppController();
        ReflectionTestUtils.setField(controller, "airagAppService", apps);
        chat = new AiragChatServiceImpl(null, null);
        ReflectionTestUtils.setField(chat, "airagAppMapper", mapper);

        assertTrue(controller.edit(appChanges(FIRST_PROMPT, "client-token"), request).isSuccess());
        assertNull(apps.getById(APP_ID).getShareToken());
    }

    @AfterEach
    void cleanUp() {
        if (database != null) {
            database.shutdown();
        }
    }

    @Test
    void republishingAfterPromptEditRestoresTheOriginalLink() {
        String original = publish();
        assertDoesNotThrow(() -> chat.validateAnonymousShareAccess(APP_ID, original));

        var unpublished = controller.release(APP_ID, false, request);
        assertTrue(unpublished.isSuccess());
        assertNull(unpublished.getResult());
        assertThrows(JeecgBootException.class, () -> chat.validateAnonymousShareAccess(APP_ID, original));

        assertTrue(controller.edit(appChanges(NEW_PROMPT, "stale-form-token"), request).isSuccess());
        assertEquals(NEW_PROMPT, apps.getById(APP_ID).getPrompt());
        assertEquals(original, publish());
        assertDoesNotThrow(() -> chat.validateAnonymousShareAccess(APP_ID, original));
    }

    @Test
    void resettingWhilePublishedRevokesTheOldLinkAndDoesNotUnpublish() {
        String original = publish();
        String replacement = reset();

        assertNotEquals(original, replacement);
        assertEquals(AiAppConsts.STATUS_RELEASE, apps.getById(APP_ID).getStatus());
        assertThrows(JeecgBootException.class, () -> chat.validateAnonymousShareAccess(APP_ID, original));
        assertDoesNotThrow(() -> chat.validateAnonymousShareAccess(APP_ID, replacement));
        assertEquals(replacement, publish());
    }

    @Test
    void resettingWhileUnpublishedRequiresAnExistingTokenAndKeepsAccessPaused() {
        assertThrows(JeecgBootBizTipException.class, () -> controller.resetShareToken(APP_ID, request));
        String original = publish();
        assertTrue(controller.release(APP_ID, false, request).isSuccess());

        String replacement = reset();
        assertNotEquals(original, replacement);
        assertEquals(AiAppConsts.STATUS_ENABLE, apps.getById(APP_ID).getStatus());
        assertThrows(JeecgBootException.class, () -> chat.validateAnonymousShareAccess(APP_ID, replacement));
        assertTrue(controller.edit(appChanges(NEW_PROMPT, original), request).isSuccess());
        assertEquals(replacement, publish());
        assertThrows(JeecgBootException.class, () -> chat.validateAnonymousShareAccess(APP_ID, original));
        assertDoesNotThrow(() -> chat.validateAnonymousShareAccess(APP_ID, replacement));
    }

    private AiragApp appChanges(String prompt, String shareToken) {
        return new AiragApp().setId(APP_ID).setName("分享应用").setType(AiAppConsts.APP_TYPE_CHAT_SIMPLE)
                .setPrompt(prompt).setShareToken(shareToken);
    }

    private String publish() {
        var response = controller.release(APP_ID, true, request);
        assertTrue(response.isSuccess());
        assertNotNull(response.getResult());
        assertTrue(response.getResult().matches("[0-9a-f]{32}"));
        return response.getResult();
    }

    private String reset() {
        var response = controller.resetShareToken(APP_ID, request);
        assertTrue(response.isSuccess());
        assertNotNull(response.getResult());
        assertTrue(response.getResult().matches("[0-9a-f]{32}"));
        return response.getResult();
    }
}
