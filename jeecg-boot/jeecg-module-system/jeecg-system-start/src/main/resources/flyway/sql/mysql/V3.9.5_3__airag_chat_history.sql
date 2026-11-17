-- AI 应用对话历史与知识库检索记录。
-- 目标：MySQL 8.0+；沿用业务库，不新建数据库，不写入向量库。
-- 正式聊天入口传数字 saveHistory=1 时写入；mianyang 入口不传默认按 1 写入，显式传 0 可关闭。
-- 应用调试入口不写入。
-- izSaveSession=false 或有效会话已关闭保存时不归档；沿用 jeecg.airag.history.enabled 总开关。
-- 写入由后台队列消费者异步完成，聊天请求内不直接写这三张表。
-- 关系：airag_chat_history 1:N airag_chat_retrieval 1:N airag_chat_retrieval_chunk。
-- ID 由应用生成；关联采用逻辑外键，父子写入及删除的一致性由业务事务保证。
-- tenant_id 的空字符串仅表示服务端确认的无租户场景，不接受客户端自行指定。
-- 本脚本使用 CREATE TABLE IF NOT EXISTS，可重复执行，不包含 DROP 或历史数据回填。
-- 本项目 Flyway 开关按 profile：dev/prod 默认关闭（spring.flyway.enabled=false，且排除
-- FlywayAutoConfiguration），test/docker 开启。关闭时不会自动执行，需要手工连到 MySQL 的
-- jeecg-boot 库执行本文件；开启时按版本自动迁移。
-- 注意：手工执行不会写入 flyway_schema_history。若库中最新记录停留在 3.9.5.0，之后开启 Flyway
-- 会补跑 V3.9.5_1（会删除瘦身菜单权限）和 V3.9.5_2；开启前必须先评估这两个脚本。

CREATE TABLE IF NOT EXISTS `airag_chat_history` (
    `id` varchar(36) NOT NULL COMMENT '历史记录ID，一次请求一条，不以topic_id去重',
    `tenant_id` varchar(32) NOT NULL DEFAULT '' COMMENT '服务端解析的租户ID，无租户使用空字符串',
    `request_id` varchar(36) NOT NULL COMMENT '服务端请求ID，用于回调幂等及流式续接关联',
    `app_id` varchar(36) NOT NULL COMMENT 'AI应用ID',
    `app_name` varchar(100) DEFAULT NULL COMMENT '请求时的应用名称快照',
    `conversation_id` varchar(36) NOT NULL COMMENT '服务端确认的会话ID，多轮对话共用',
    `topic_id` varchar(36) DEFAULT NULL COMMENT '沿用现有聊天topicId，不作为本表唯一键',
    `user_id` varchar(36) DEFAULT NULL COMMENT '服务端认证的用户ID，匿名为NULL',
    `response_mode` varchar(16) NOT NULL COMMENT 'STREAM流式、BLOCKING非流式',
    `question` mediumtext NOT NULL COMMENT '用户本次原始问题，不含系统提示词或注入的凭证',
    `answer` mediumtext COMMENT '最终回答正文；未成功时可保存已生成的部分正文',
    `attachments_json` json DEFAULT NULL COMMENT '图片及文件的安全资源标识，不存base64或带凭证URL',
    `status` varchar(16) NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING/SUCCESS/FAILED/CANCELLED/TIMED_OUT/INTERRUPTED；入库即终态，写入时显式赋值，默认值仅作兜底',
    `error_code` varchar(64) DEFAULT NULL COMMENT '失败或中止的错误分类',
    `error_message` varchar(1000) DEFAULT NULL COMMENT '脱敏错误摘要，不存堆栈和凭证',
    `retrieval_capture_status` varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING待结束、COMPLETE采集完整、INCOMPLETE采集有缺口；写入时显式赋值',
    `is_gap_candidate` tinyint unsigned DEFAULT NULL COMMENT '1有疑似知识缺口、0已完整评估且无弱命中、NULL无法判定或不适用',
    `review_status` varchar(32) NOT NULL DEFAULT 'UNREVIEWED' COMMENT 'UNREVIEWED/MISSING_KNOWLEDGE/RETRIEVAL_ISSUE/NOT_A_GAP/KNOWLEDGE_ADDED',
    `review_remark` varchar(1000) DEFAULT NULL COMMENT '人工核查结论及知识库补充说明',
    `review_by` varchar(50) DEFAULT NULL COMMENT '核查人账号',
    `review_time` datetime(3) DEFAULT NULL COMMENT '最近一次人工核查时间',
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '请求记录创建时间',
    `finish_time` datetime(3) DEFAULT NULL COMMENT '生成任务结束时间，不是SSE对象创建时间',
    `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最近更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_history_request` (`tenant_id`, `request_id`),
    KEY `idx_history_app_time` (`tenant_id`, `app_id`, `create_time`, `id`),
    KEY `idx_history_conversation` (`tenant_id`, `conversation_id`, `create_time`, `id`),
    KEY `idx_history_gap_review` (`tenant_id`, `app_id`, `is_gap_candidate`, `review_status`, `create_time`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci ROW_FORMAT=DYNAMIC
COMMENT='AI应用按请求选择保存的对话历史与知识缺口复核';

CREATE TABLE IF NOT EXISTS `airag_chat_retrieval` (
    `id` varchar(36) NOT NULL COMMENT '知识库检索记录ID',
    `tenant_id` varchar(32) NOT NULL DEFAULT '' COMMENT '与所属历史记录租户一致',
    `history_id` varchar(36) NOT NULL COMMENT '关联airag_chat_history.id',
    `retrieval_key` varchar(36) NOT NULL COMMENT '一次逻辑检索调用的服务端ID，同次多知识库检索共用',
    `knowledge_id` varchar(36) NOT NULL COMMENT '本次实际查询的知识库ID',
    `knowledge_name` varchar(100) DEFAULT NULL COMMENT '知识库名称快照',
    `source_type` varchar(16) NOT NULL COMMENT 'KNOWLEDGE业务知识库、MEMORY用户记忆库',
    `flow_id` varchar(36) DEFAULT NULL COMMENT '工作流ID，非工作流检索为NULL',
    `node_id` varchar(64) DEFAULT NULL COMMENT '工作流节点ID，非节点检索为NULL',
    `query_text` mediumtext NOT NULL COMMENT '实际检索问题，可能经过改写，与原始question分别保留',
    `embedding_model_id` varchar(36) DEFAULT NULL COMMENT '本次实际使用的向量模型配置ID',
    `score_metric` varchar(64) NOT NULL COMMENT '实际分值口径标识，同一口径内按分数越高越相关处理',
    `top_k` int unsigned NOT NULL COMMENT '实际生效的本知识库检索数量上限',
    `min_score` double DEFAULT NULL COMMENT '实际生效的召回过滤阈值；未设过滤阈值时为NULL',
    `low_score_threshold` double DEFAULT NULL COMMENT '本次弱命中判定阈值快照；未校准时为NULL',
    `retrieval_status` varchar(16) NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING/NO_HIT/LOW_SCORE/HIT/UNASSESSED/ERROR/INTERRUPTED',
    `hit_count` int unsigned DEFAULT NULL COMMENT '本知识库过滤后、合并及上下文裁剪前的返回分片数；未完成为NULL',
    `max_score` double DEFAULT NULL COMMENT '上述返回分片的最高分；零命中或未完成为NULL',
    `error_code` varchar(64) DEFAULT NULL COMMENT '检索失败或中断分类',
    `error_message` varchar(1000) DEFAULT NULL COMMENT '检索失败脱敏摘要',
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '检索开始时间',
    `finish_time` datetime(3) DEFAULT NULL COMMENT '检索结束时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_retrieval_call` (`tenant_id`, `history_id`, `retrieval_key`, `knowledge_id`),
    KEY `idx_retrieval_knowledge` (`tenant_id`, `knowledge_id`, `retrieval_status`, `create_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci ROW_FORMAT=DYNAMIC
COMMENT='每次检索按知识库记录，保留零命中、弱命中及异常';

CREATE TABLE IF NOT EXISTS `airag_chat_retrieval_chunk` (
    `id` varchar(36) NOT NULL COMMENT '命中分片记录ID',
    `tenant_id` varchar(32) NOT NULL DEFAULT '' COMMENT '与所属检索及历史记录租户一致',
    `retrieval_id` varchar(36) NOT NULL COMMENT '关联airag_chat_retrieval.id',
    `rank_no` int unsigned NOT NULL COMMENT '本次本知识库返回结果的相关性排名，从1开始',
    `embedding_id` varchar(128) DEFAULT NULL COMMENT '向量记录原始ID，来源未暴露时为NULL，不生成假ID',
    `store_location` varchar(255) DEFAULT NULL COMMENT '向量存储集合或表的定位信息，不含连接凭证',
    `doc_id` varchar(36) DEFAULT NULL COMMENT '知识库文档ID，历史向量元数据缺失时允许NULL',
    `doc_name` varchar(255) DEFAULT NULL COMMENT '检索时的文档名称快照',
    `chunk_index` int DEFAULT NULL COMMENT '原始分片编号，当前index从0开始；旧数据缺失时为NULL',
    `score` double NOT NULL COMMENT '本次检索的原始相关性得分，不是生成贡献权重',
    `chunk_text` mediumtext NOT NULL COMMENT '检索返回的分片正文快照，文档更新后仍可核查',
    `used_in_context` tinyint unsigned DEFAULT NULL COMMENT '1实际送入模型上下文、0未送入、NULL采集不到',
    `context_text` mediumtext COMMENT '实际送入模型的该片文本，包含裁剪结果；未知或未送入时为NULL',
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '记录创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_chunk_rank` (`tenant_id`, `retrieval_id`, `rank_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci ROW_FORMAT=DYNAMIC
COMMENT='知识库检索返回分片及分值快照，不保存向量数组';
