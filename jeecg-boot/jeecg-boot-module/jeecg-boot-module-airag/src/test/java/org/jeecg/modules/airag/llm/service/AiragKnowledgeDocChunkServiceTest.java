package org.jeecg.modules.airag.llm.service;

import jakarta.servlet.http.HttpServletRequest;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.modules.airag.llm.controller.AiragKnowledgeController;
import org.jeecg.modules.airag.llm.entity.AiragKnowledge;
import org.jeecg.modules.airag.llm.entity.AiragKnowledgeDoc;
import org.jeecg.modules.airag.llm.repository.AiragKnowledgeDocChunkRepository;
import org.jeecg.modules.airag.llm.vo.AiragKnowledgeDocChunkPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AiragKnowledgeDocChunkServiceTest {
    @Mock
    private IAiragKnowledgeDocService docService;
    @Mock
    private IAiragKnowledgeService knowledgeService;
    @Mock
    private AiragKnowledgeDocChunkRepository repository;
    private AiragKnowledgeDocChunkService service;
    private AiragKnowledgeDoc doc;
    private AiragKnowledge knowledge;

    @BeforeEach
    void setUp() {
        service = new AiragKnowledgeDocChunkService(docService, knowledgeService, repository);
        doc = new AiragKnowledgeDoc();
        doc.setId("doc-1");
        doc.setKnowledgeId("know-1");
        doc.setTitle("青岛测试");
        doc.setStatus("complete");
        doc.setCreateBy("alice");
        doc.setTenantId("1");
        knowledge = new AiragKnowledge();
        knowledge.setId("know-1");
        knowledge.setType("knowledge");
        knowledge.setTenantId("1");
    }

    @Test
    void returnsDocumentMetadataAndTrimmedSearch() {
        stubDocument();
        AiragKnowledgeDocChunkPage stored = new AiragKnowledgeDocChunkPage();
        stored.setChunkCount(12);
        when(repository.queryPage("know-1", "doc-1", null, 2, 10, "青岛")).thenReturn(stored);
        AiragKnowledgeDocChunkPage page = service.queryPage("know-1", "doc-1", 2, 10, "  青岛  ", "1", "alice");
        assertEquals("青岛测试", page.getDocName());
        assertEquals("doc-1", page.getDocId());
        assertEquals("complete", page.getDocStatus());
        assertEquals(12, page.getChunkCount());
    }

    @Test
    void rejectsInvalidParametersBeforeAccessingAnyStore() {
        assertThrows(JeecgBootException.class, () -> service.queryPage("", "doc-1", 1, 10, null, "1", "alice"));
        assertThrows(JeecgBootException.class, () -> service.queryPage("know-1", "doc-1", 0, 10, null, "1", "alice"));
        assertThrows(JeecgBootException.class, () -> service.queryPage("know-1", "doc-1", 1, 101, null, "1", "alice"));
        assertThrows(JeecgBootException.class, () -> service.queryPage("know-1", "doc-1", 1, 0, null, "1", "alice"));
        assertThrows(JeecgBootException.class, () -> service.queryPage("know-1", "doc-1", 1, 10, "x".repeat(201), "1", "alice"));
        verifyNoInteractions(docService, knowledgeService, repository);
    }

    @Test
    void rejectsDocumentFromAnotherKnowledgeBase() {
        doc.setKnowledgeId("another-knowledge");
        stubDocument();
        assertThrows(JeecgBootException.class, () -> query("alice"));
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsMissingDocument() {
        when(knowledgeService.getById("know-1")).thenReturn(knowledge);
        assertThrows(JeecgBootException.class, () -> query("alice"));
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsOtherUsersMemoryAndMissingIdentity() {
        knowledge.setType("memory");
        stubDocument();
        assertThrows(JeecgBootException.class, () -> query("bob"));
        assertThrows(JeecgBootException.class, () -> query(null));
        verifyNoInteractions(repository);
    }

    @Test
    void passesMemoryUsernameToVectorFilter() {
        knowledge.setType("memory");
        stubDocument();
        when(repository.queryPage("know-1", "doc-1", "alice", 1, 10, ""))
                .thenReturn(new AiragKnowledgeDocChunkPage());
        query("alice");
        verify(repository).queryPage("know-1", "doc-1", "alice", 1, 10, "");
    }

    @Test
    void tenantGuardRequiresBothDocumentAndKnowledgeTenant() {
        assertDoesNotThrow(() -> AiragKnowledgeDocChunkService.assertTenantAccess(doc, knowledge, "1"));
        assertThrows(JeecgBootException.class, () -> AiragKnowledgeDocChunkService.assertTenantAccess(doc, knowledge, null));
        assertThrows(JeecgBootException.class, () -> AiragKnowledgeDocChunkService.assertTenantAccess(doc, knowledge, "2"));
        knowledge.setTenantId("2");
        assertThrows(JeecgBootException.class, () -> AiragKnowledgeDocChunkService.assertTenantAccess(doc, knowledge, "1"));
    }

    @Test
    void endpointRequiresExistingDocumentListPermission() throws Exception {
        RequiresPermissions permission = AiragKnowledgeController.class.getMethod("queryDocumentChunks",
                String.class, String.class, Integer.class, Integer.class, String.class, HttpServletRequest.class)
                .getAnnotation(RequiresPermissions.class);
        assertArrayEquals(new String[]{"airag:knowledge:doc:list"}, permission.value());
    }

    private void stubDocument() {
        when(docService.getById("doc-1")).thenReturn(doc);
        when(knowledgeService.getById("know-1")).thenReturn(knowledge);
    }

    private AiragKnowledgeDocChunkPage query(String username) {
        return service.queryPage("know-1", "doc-1", 1, 10, null, "1", username);
    }
}
