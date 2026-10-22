package org.jeecg.modules.airag.llm.vo;

import lombok.Data;

import java.util.Collections;
import java.util.List;

/**
 * 文档分片分页信息，total 为搜索结果数，chunkCount 为文档实际入库总数。
 */
@Data
public class AiragKnowledgeDocChunkPage {
    private String docId;
    private String docName;
    private String docStatus;
    private long chunkCount;
    private long total;
    private long current;
    private long size;
    private List<AiragKnowledgeDocChunk> records = Collections.emptyList();
}
