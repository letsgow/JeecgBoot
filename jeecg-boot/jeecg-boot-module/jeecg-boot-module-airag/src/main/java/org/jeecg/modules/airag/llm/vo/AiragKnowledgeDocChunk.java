package org.jeecg.modules.airag.llm.vo;

import lombok.Data;

/**
 * 已入库的文档分片，不包含向量数组。
 */
@Data
public class AiragKnowledgeDocChunk {
    private String id;
    /** 存储的原始分片编号；历史数据可能没有编号。 */
    private Long chunk;
    private String content;
    private Integer characterCount;
    /** 物理存储来源，区分基础表及不同向量维度的表。 */
    private String storeTable;
}
