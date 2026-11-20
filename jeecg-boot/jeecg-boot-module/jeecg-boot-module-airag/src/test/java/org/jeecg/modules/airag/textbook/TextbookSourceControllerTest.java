package org.jeecg.modules.airag.textbook;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.springframework.core.env.Environment;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

class TextbookSourceControllerTest {
    private static final String BOOK = "1234567890123456789";
    private static final String FILENAME = BOOK + "_2234567890123456789_3234567890123456789.md";
    private static final String MARKDOWN = "---\ntextbookId: " + BOOK
            + "\nunitId: 2234567890123456789\nlessonId: 3234567890123456789\n---\n"
            + "## 标题 {data-hash=heading}\n完整上传正文😀";
    private MockMvc mvc;
    private final List<Map<String, Object>> stored = new ArrayList<>();

    @BeforeEach
    void setup() {
        Environment environment = mock(Environment.class);
        when(environment.getProperty(anyString())).thenReturn("test-config");
        TextbookSourceController controller = new TextbookSourceController();
        ReflectionTestUtils.setField(controller, "environment", environment);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(new MappingJackson2HttpMessageConverter()).build();
    }

    @Test
    void markdownUploadStagesBlocksAndListAndDetailReturnTheConvertedJson() throws Exception {
        try (MockedConstruction<TextbookImportService> services = services()) {
            JSONObject uploaded = upload(FILENAME, MARKDOWN);
            assertTrue(uploaded.getBooleanValue("success"), uploaded.toJSONString());
            assertEquals(1, stored.size());
            JSONObject listing = response(mvc.perform(get("/airag/textbook/source/list")
                    .param("knowledgeId", "101").param("category", "textbook").param("textbookId", BOOK))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            JSONObject row = listing.getJSONArray("result").getJSONObject(0);
            assertEquals(FILENAME, row.getString("filename"));
            assertEquals("blocks", row.getString("contentFormat"));
            assertFalse(row.containsKey("content"));
            JSONObject detailResponse = detail("101", row.getString("id"));
            assertTrue(detailResponse.getBooleanValue("success"));
            JSONObject detail = detailResponse.getJSONObject("result");
            String expected = new TextbookMarkdownToBlockConverter().convert(FILENAME, MARKDOWN);
            assertEquals(expected, detail.getString("content"));
            assertEquals(stored.get(0).get("content"), detail.getString("content"));
            assertEquals("blocks", detail.getString("contentFormat"));
            assertEquals(FILENAME, detail.getString("filename"));
            assertEquals(BOOK, detail.getString("textbookId"));
            assertEquals(10, detail.size());
            assertFalse(detail("202", row.getString("id")).getBooleanValue("success"));
            assertFalse(detail("101", "missing").getBooleanValue("success"));
            assertTrue(new TextbookParser().parseBlocks(List.of(new TextbookSourceInput(FILENAME, expected)),
                    "{\"entities\":[],\"relations\":[]}").sections().get(0).content().contains("完整上传正文😀"));
            assertTrue(services.constructed().size() >= 5);
            for (TextbookImportService service : services.constructed()) verify(service).close();
        }
    }

    @Test
    void jsonUploadRemainsSupportedAndOverwritesTheConvertedLesson() throws Exception {
        try (MockedConstruction<TextbookImportService> ignored = services()) {
            assertTrue(upload(FILENAME, MARKDOWN).getBooleanValue("success"));
            String id = (String) stored.get(0).get("id");
            String json = new TextbookMarkdownToBlockConverter().convert(FILENAME, MARKDOWN);
            assertTrue(upload("renamed.JSON", json).getBooleanValue("success"));
            assertEquals(1, stored.size());
            assertEquals(id, stored.get(0).get("id"));
            assertEquals("renamed.JSON", stored.get(0).get("filename"));
            assertEquals("blocks", detail("101", id).getJSONObject("result").getString("contentFormat"));
        }
    }

    @Test
    void invalidSuffixFrontmatterAndEmptyUploadNeverStageContent() throws Exception {
        try (MockedConstruction<TextbookImportService> ignored = services()) {
            assertFalse(upload("lesson.txt", MARKDOWN).getBooleanValue("success"));
            assertFalse(upload("lesson.json.exe", "{}").getBooleanValue("success"));
            assertFalse(upload(FILENAME, MARKDOWN.replace(BOOK, "9" + BOOK.substring(1))).getBooleanValue("success"));
            assertFalse(upload(FILENAME, "").getBooleanValue("success"));
            assertTrue(stored.isEmpty());
            assertEquals(400, mvc.perform(get("/airag/textbook/source/detail").param("knowledgeId", "101"))
                    .andReturn().getResponse().getStatus());
            assertEquals(400, mvc.perform(get("/airag/textbook/source/detail").param("id", "source"))
                    .andReturn().getResponse().getStatus());
            assertFalse(detail("not-an-id", "source").getBooleanValue("success"));
        }
    }

    private MockedConstruction<TextbookImportService> services() {
        return mockConstruction(TextbookImportService.class, withSettings().defaultAnswer(CALLS_REAL_METHODS),
                (service, context) -> new TextbookImportServiceTest.Fixture(service, (String) context.arguments().get(1), stored));
    }

    private JSONObject upload(String filename, String content) throws Exception {
        return response(mvc.perform(multipart("/airag/textbook/source/uploadTextbook").file(
                new MockMultipartFile("file", filename, "text/plain", content.getBytes(StandardCharsets.UTF_8)))
                .param("knowledgeId", "101")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JSONObject detail(String knowledgeId, String id) throws Exception {
        return response(mvc.perform(get("/airag/textbook/source/detail").param("knowledgeId", knowledgeId).param("id", id))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static JSONObject response(String json) {
        return JSON.parseObject(json);
    }
}
