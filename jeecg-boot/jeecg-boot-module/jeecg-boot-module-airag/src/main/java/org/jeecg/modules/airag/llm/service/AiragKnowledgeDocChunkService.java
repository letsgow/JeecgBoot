package org.jeecg.modules.airag.llm.service;

import org.jeecg.common.exception.JeecgBootException;
import org.jeecg.config.mybatis.MybatisPlusSaasConfig;
import org.jeecg.modules.airag.llm.consts.LLMConsts;
import org.jeecg.modules.airag.llm.entity.AiragKnowledge;
import org.jeecg.modules.airag.llm.entity.AiragKnowledgeDoc;
import org.jeecg.modules.airag.llm.repository.AiragKnowledgeDocChunkRepository;
import org.jeecg.modules.airag.llm.vo.AiragKnowledgeDocChunkPage;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 文档分片只读查询及访问边界。
 */
@Service
public class AiragKnowledgeDocChunkService {
    private final IAiragKnowledgeDocService docService;
    private final IAiragKnowledgeService knowledgeService;
    private final AiragKnowledgeDocChunkRepository repository;

    public AiragKnowledgeDocChunkService(IAiragKnowledgeDocService docService,
                                        IAiragKnowledgeService knowledgeService,
                                        AiragKnowledgeDocChunkRepository repository) {
        this.docService = docService;
        this.knowledgeService = knowledgeService;
        this.repository = repository;
    }

    public AiragKnowledgeDocChunkPage queryPage(String knowledgeId, String docId, Integer pageNo,
                                               Integer pageSize, String keyword, String tenantId, String username) {
        if (knowledgeId == null || knowledgeId.isBlank() || docId == null || docId.isBlank()) {
            throw new JeecgBootException("请选择知识库和文档");
        }
        if (pageNo == null || pageNo < 1 || pageSize == null || pageSize < 1 || pageSize > 100) {
            throw new JeecgBootException("分页参数不合法，每页条数应为1至100");
        }
        String search = keyword == null ? "" : keyword.trim();
        if (search.length() > 200) {
            throw new JeecgBootException("搜索关键词不能超过200个字符");
        }

        // 不使用 ignoreTenant 查询，先验证业务数据再访问独立向量库。
        AiragKnowledgeDoc doc = docService.getById(docId);
        AiragKnowledge knowledge = knowledgeService.getById(knowledgeId);
        if (doc == null || knowledge == null || !knowledgeId.equals(doc.getKnowledgeId())) {
            throw new JeecgBootException("文档不存在或无权访问");
        }
        if (MybatisPlusSaasConfig.OPEN_SYSTEM_TENANT_CONTROL) {
            assertTenantAccess(doc, knowledge, tenantId);
        }
        String memoryUsername = null;
        if (LLMConsts.KNOWLEDGE_TYPE_MEMORY.equalsIgnoreCase(knowledge.getType())) {
            if (username == null || username.isBlank() || !username.equals(doc.getCreateBy())) {
                throw new JeecgBootException("文档不存在或无权访问");
            }
            memoryUsername = username;
        }

        AiragKnowledgeDocChunkPage page = repository.queryPage(knowledgeId, docId, memoryUsername,
                pageNo, pageSize, search);
        page.setDocId(doc.getId());
        page.setDocName(doc.getTitle());
        page.setDocStatus(doc.getStatus());
        return page;
    }

    static void assertTenantAccess(AiragKnowledgeDoc doc, AiragKnowledge knowledge, String tenantId) {
        if (tenantId == null || tenantId.isBlank() || !Objects.equals(tenantId, doc.getTenantId())
                || !Objects.equals(tenantId, knowledge.getTenantId())) {
            throw new JeecgBootException("文档不存在或无权访问");
        }
    }
}
