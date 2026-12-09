-- JeecgBoot PostgreSQL 建表脚本（由 extra_mysql.sql 自动转换生成）
-- 目标 schema：public
-- 生成方式：见 /tmp/pgmig/convert_mysql_to_pg.py
--
-- 转换规则摘要：
--   tinyint(n)  -> smallint        （保持实体 Integer 映射，不用 boolean）
--   int(n)      -> integer
--   bigint(n)   -> bigint
--   datetime    -> timestamp
--   longtext    -> text
--   blob        -> bytea
--   json        -> text
--   反引号标识符 -> 双引号标识符
--   ENGINE / CHARSET / COLLATE / ROW_FORMAT -> 丢弃
--   ON UPDATE CURRENT_TIMESTAMP -> 丢弃（PG 需触发器实现，脚本末尾有提示）

SET client_encoding = 'UTF8';
SET search_path TO public;

BEGIN;

CREATE TABLE IF NOT EXISTS airag_chat_history (
  "id" varchar(36) NOT NULL,
  "tenant_id" varchar(32) NOT NULL DEFAULT '',
  "request_id" varchar(36) NOT NULL,
  "app_id" varchar(36) NOT NULL,
  "app_name" varchar(100),
  "conversation_id" varchar(36) NOT NULL,
  "topic_id" varchar(36),
  "user_id" varchar(36),
  "response_mode" varchar(16) NOT NULL,
  "question" text NOT NULL,
  "answer" text,
  "attachments_json" text,
  "status" varchar(16) NOT NULL DEFAULT 'RUNNING',
  "error_code" varchar(64),
  "error_message" varchar(1000),
  "retrieval_capture_status" varchar(16) NOT NULL DEFAULT 'PENDING',
  "is_gap_candidate" smallint,
  "review_status" varchar(32) NOT NULL DEFAULT 'UNREVIEWED',
  "review_remark" varchar(1000),
  "review_by" varchar(50),
  "review_time" timestamp,
  "create_time" timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  "finish_time" timestamp,
  "update_time" timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_history_request ON airag_chat_history ("tenant_id", "request_id");

CREATE INDEX IF NOT EXISTS idx_history_app_time ON airag_chat_history ("tenant_id", "app_id", "create_time", "id");

CREATE INDEX IF NOT EXISTS idx_history_conversation ON airag_chat_history ("tenant_id", "conversation_id", "create_time", "id");

CREATE INDEX IF NOT EXISTS idx_history_gap_review ON airag_chat_history ("tenant_id", "app_id", "is_gap_candidate", "review_status", "create_time", "id");

COMMENT ON TABLE airag_chat_history IS 'AI应用按请求选择保存的对话历史与知识缺口复核';

COMMENT ON COLUMN airag_chat_history."id" IS '历史记录ID，一次请求一条，不以topic_id去重';

COMMENT ON COLUMN airag_chat_history."tenant_id" IS '服务端解析的租户ID，无租户使用空字符串';

COMMENT ON COLUMN airag_chat_history."request_id" IS '服务端请求ID，用于回调幂等及流式续接关联';

COMMENT ON COLUMN airag_chat_history."app_id" IS 'AI应用ID';

COMMENT ON COLUMN airag_chat_history."app_name" IS '请求时的应用名称快照';

COMMENT ON COLUMN airag_chat_history."conversation_id" IS '服务端确认的会话ID，多轮对话共用';

COMMENT ON COLUMN airag_chat_history."topic_id" IS '沿用现有聊天topicId，不作为本表唯一键';

COMMENT ON COLUMN airag_chat_history."user_id" IS '服务端认证的用户ID，匿名为NULL';

COMMENT ON COLUMN airag_chat_history."response_mode" IS 'STREAM流式、BLOCKING非流式';

COMMENT ON COLUMN airag_chat_history."question" IS '用户本次原始问题，不含系统提示词或注入的凭证';

COMMENT ON COLUMN airag_chat_history."answer" IS '最终回答正文；未成功时可保存已生成的部分正文';

COMMENT ON COLUMN airag_chat_history."attachments_json" IS '图片及文件的安全资源标识，不存base64或带凭证URL';

COMMENT ON COLUMN airag_chat_history."status" IS 'RUNNING/SUCCESS/FAILED/CANCELLED/TIMED_OUT/INTERRUPTED；入库即终态，写入时显式赋值，默认值仅作兜底';

COMMENT ON COLUMN airag_chat_history."error_code" IS '失败或中止的错误分类';

COMMENT ON COLUMN airag_chat_history."error_message" IS '脱敏错误摘要，不存堆栈和凭证';

COMMENT ON COLUMN airag_chat_history."retrieval_capture_status" IS 'PENDING待结束、COMPLETE采集完整、INCOMPLETE采集有缺口；写入时显式赋值';

COMMENT ON COLUMN airag_chat_history."is_gap_candidate" IS '1有疑似知识缺口、0已完整评估且无弱命中、NULL无法判定或不适用';

COMMENT ON COLUMN airag_chat_history."review_status" IS 'UNREVIEWED/MISSING_KNOWLEDGE/RETRIEVAL_ISSUE/NOT_A_GAP/KNOWLEDGE_ADDED';

COMMENT ON COLUMN airag_chat_history."review_remark" IS '人工核查结论及知识库补充说明';

COMMENT ON COLUMN airag_chat_history."review_by" IS '核查人账号';

COMMENT ON COLUMN airag_chat_history."review_time" IS '最近一次人工核查时间';

COMMENT ON COLUMN airag_chat_history."create_time" IS '请求记录创建时间';

COMMENT ON COLUMN airag_chat_history."finish_time" IS '生成任务结束时间，不是SSE对象创建时间';

COMMENT ON COLUMN airag_chat_history."update_time" IS '最近更新时间';

CREATE TABLE IF NOT EXISTS airag_chat_retrieval (
  "id" varchar(36) NOT NULL,
  "tenant_id" varchar(32) NOT NULL DEFAULT '',
  "history_id" varchar(36) NOT NULL,
  "retrieval_key" varchar(36) NOT NULL,
  "knowledge_id" varchar(36) NOT NULL,
  "knowledge_name" varchar(100),
  "source_type" varchar(16) NOT NULL,
  "flow_id" varchar(36),
  "node_id" varchar(64),
  "query_text" text NOT NULL,
  "embedding_model_id" varchar(36),
  "score_metric" varchar(64) NOT NULL,
  "top_k" integer NOT NULL,
  "min_score" double precision,
  "low_score_threshold" double precision,
  "retrieval_status" varchar(16) NOT NULL DEFAULT 'RUNNING',
  "hit_count" integer,
  "max_score" double precision,
  "error_code" varchar(64),
  "error_message" varchar(1000),
  "create_time" timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  "finish_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_retrieval_call ON airag_chat_retrieval ("tenant_id", "history_id", "retrieval_key", "knowledge_id");

CREATE INDEX IF NOT EXISTS idx_retrieval_knowledge ON airag_chat_retrieval ("tenant_id", "knowledge_id", "retrieval_status", "create_time");

COMMENT ON TABLE airag_chat_retrieval IS '每次检索按知识库记录，保留零命中、弱命中及异常';

COMMENT ON COLUMN airag_chat_retrieval."id" IS '知识库检索记录ID';

COMMENT ON COLUMN airag_chat_retrieval."tenant_id" IS '与所属历史记录租户一致';

COMMENT ON COLUMN airag_chat_retrieval."history_id" IS '关联airag_chat_history.id';

COMMENT ON COLUMN airag_chat_retrieval."retrieval_key" IS '一次逻辑检索调用的服务端ID，同次多知识库检索共用';

COMMENT ON COLUMN airag_chat_retrieval."knowledge_id" IS '本次实际查询的知识库ID';

COMMENT ON COLUMN airag_chat_retrieval."knowledge_name" IS '知识库名称快照';

COMMENT ON COLUMN airag_chat_retrieval."source_type" IS 'KNOWLEDGE业务知识库、MEMORY用户记忆库';

COMMENT ON COLUMN airag_chat_retrieval."flow_id" IS '工作流ID，非工作流检索为NULL';

COMMENT ON COLUMN airag_chat_retrieval."node_id" IS '工作流节点ID，非节点检索为NULL';

COMMENT ON COLUMN airag_chat_retrieval."query_text" IS '实际检索问题，可能经过改写，与原始question分别保留';

COMMENT ON COLUMN airag_chat_retrieval."embedding_model_id" IS '本次实际使用的向量模型配置ID';

COMMENT ON COLUMN airag_chat_retrieval."score_metric" IS '实际分值口径标识，同一口径内按分数越高越相关处理';

COMMENT ON COLUMN airag_chat_retrieval."top_k" IS '实际生效的本知识库检索数量上限';

COMMENT ON COLUMN airag_chat_retrieval."min_score" IS '实际生效的召回过滤阈值；未设过滤阈值时为NULL';

COMMENT ON COLUMN airag_chat_retrieval."low_score_threshold" IS '本次弱命中判定阈值快照；未校准时为NULL';

COMMENT ON COLUMN airag_chat_retrieval."retrieval_status" IS 'RUNNING/NO_HIT/LOW_SCORE/HIT/UNASSESSED/ERROR/INTERRUPTED';

COMMENT ON COLUMN airag_chat_retrieval."hit_count" IS '本知识库过滤后、合并及上下文裁剪前的返回分片数；未完成为NULL';

COMMENT ON COLUMN airag_chat_retrieval."max_score" IS '上述返回分片的最高分；零命中或未完成为NULL';

COMMENT ON COLUMN airag_chat_retrieval."error_code" IS '检索失败或中断分类';

COMMENT ON COLUMN airag_chat_retrieval."error_message" IS '检索失败脱敏摘要';

COMMENT ON COLUMN airag_chat_retrieval."create_time" IS '检索开始时间';

COMMENT ON COLUMN airag_chat_retrieval."finish_time" IS '检索结束时间';

CREATE TABLE IF NOT EXISTS airag_chat_retrieval_chunk (
  "id" varchar(36) NOT NULL,
  "tenant_id" varchar(32) NOT NULL DEFAULT '',
  "retrieval_id" varchar(36) NOT NULL,
  "rank_no" integer NOT NULL,
  "embedding_id" varchar(128),
  "store_location" varchar(255),
  "doc_id" varchar(36),
  "doc_name" varchar(255),
  "chunk_index" integer,
  "score" double precision NOT NULL,
  "chunk_text" text NOT NULL,
  "used_in_context" smallint,
  "context_text" text,
  "create_time" timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_chunk_rank ON airag_chat_retrieval_chunk ("tenant_id", "retrieval_id", "rank_no");

COMMENT ON TABLE airag_chat_retrieval_chunk IS '知识库检索返回分片及分值快照，不保存向量数组';

COMMENT ON COLUMN airag_chat_retrieval_chunk."id" IS '命中分片记录ID';

COMMENT ON COLUMN airag_chat_retrieval_chunk."tenant_id" IS '与所属检索及历史记录租户一致';

COMMENT ON COLUMN airag_chat_retrieval_chunk."retrieval_id" IS '关联airag_chat_retrieval.id';

COMMENT ON COLUMN airag_chat_retrieval_chunk."rank_no" IS '本次本知识库返回结果的相关性排名，从1开始';

COMMENT ON COLUMN airag_chat_retrieval_chunk."embedding_id" IS '向量记录原始ID，来源未暴露时为NULL，不生成假ID';

COMMENT ON COLUMN airag_chat_retrieval_chunk."store_location" IS '向量存储集合或表的定位信息，不含连接凭证';

COMMENT ON COLUMN airag_chat_retrieval_chunk."doc_id" IS '知识库文档ID，历史向量元数据缺失时允许NULL';

COMMENT ON COLUMN airag_chat_retrieval_chunk."doc_name" IS '检索时的文档名称快照';

COMMENT ON COLUMN airag_chat_retrieval_chunk."chunk_index" IS '原始分片编号，当前index从0开始；旧数据缺失时为NULL';

COMMENT ON COLUMN airag_chat_retrieval_chunk."score" IS '本次检索的原始相关性得分，不是生成贡献权重';

COMMENT ON COLUMN airag_chat_retrieval_chunk."chunk_text" IS '检索返回的分片正文快照，文档更新后仍可核查';

COMMENT ON COLUMN airag_chat_retrieval_chunk."used_in_context" IS '1实际送入模型上下文、0未送入、NULL采集不到';

COMMENT ON COLUMN airag_chat_retrieval_chunk."context_text" IS '实际送入模型的该片文本，包含裁剪结果；未知或未送入时为NULL';

COMMENT ON COLUMN airag_chat_retrieval_chunk."create_time" IS '记录创建时间';

CREATE TABLE IF NOT EXISTS airag_textbook_session (
  "id" varchar(64) NOT NULL,
  "user_id" varchar(64) NOT NULL,
  "app_id" varchar(36) NOT NULL,
  "knowledge_id" varchar(36) NOT NULL,
  "title" varchar(200),
  "turn_count" integer NOT NULL DEFAULT 0,
  "last_active_time" timestamp,
  "status" varchar(16) DEFAULT 'active',
  "active_turn_id" varchar(64),
  "active_until" timestamp,
  "context_version" integer NOT NULL DEFAULT 0,
  "del_flag" smallint NOT NULL DEFAULT 0,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_textbook_session_user ON airag_textbook_session ("user_id", "last_active_time");

CREATE INDEX IF NOT EXISTS idx_textbook_session_knowledge ON airag_textbook_session ("knowledge_id");

COMMENT ON TABLE airag_textbook_session IS '教材AI会话';

COMMENT ON COLUMN airag_textbook_session."id" IS '会话ID，业务侧自定义或服务端生成';

COMMENT ON COLUMN airag_textbook_session."user_id" IS '业务侧用户标识，参与归属匹配（内部调试入口只校验归属，不作为身份凭证）';

COMMENT ON COLUMN airag_textbook_session."app_id" IS '教材Agent应用ID';

COMMENT ON COLUMN airag_textbook_session."knowledge_id" IS '教材知识库ID';

COMMENT ON COLUMN airag_textbook_session."title" IS '会话标题，默认取首轮问题';

COMMENT ON COLUMN airag_textbook_session."turn_count" IS '已开启的轮次数量，含失败轮次';

COMMENT ON COLUMN airag_textbook_session."last_active_time" IS '最后活跃时间';

COMMENT ON COLUMN airag_textbook_session."status" IS '会话状态：active进行中 / archived已归档';

COMMENT ON COLUMN airag_textbook_session."active_turn_id" IS '正在进行中的轮次ID，为空表示没有进行中的轮次';

COMMENT ON COLUMN airag_textbook_session."active_until" IS '进行中轮次的截止时间，由数据库时间计算';

COMMENT ON COLUMN airag_textbook_session."context_version" IS '上下文快照版本，每次轮次收尾/超时收尾/删除 +1，Redis 缓存 key 带该版本';

COMMENT ON COLUMN airag_textbook_session."del_flag" IS '删除标记：0正常 1已删除（逻辑删除后消息保留）';

COMMENT ON COLUMN airag_textbook_session."create_by" IS '创建人';

COMMENT ON COLUMN airag_textbook_session."create_time" IS '创建时间';

COMMENT ON COLUMN airag_textbook_session."update_by" IS '更新人';

COMMENT ON COLUMN airag_textbook_session."update_time" IS '更新时间';

CREATE TABLE IF NOT EXISTS airag_textbook_message (
  "id" varchar(36) NOT NULL,
  "session_id" varchar(64) NOT NULL,
  "turn_id" varchar(64) NOT NULL,
  "turn_index" integer NOT NULL,
  "seq" integer NOT NULL,
  "role" varchar(16) NOT NULL,
  "content" text,
  "status" varchar(16) NOT NULL DEFAULT 'completed',
  "metadata_json" text,
  "create_time" timestamp,
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_textbook_message_request ON airag_textbook_message ("session_id", "turn_id", "role");

CREATE UNIQUE INDEX IF NOT EXISTS uk_textbook_message_turn ON airag_textbook_message ("session_id", "turn_index", "role");

CREATE UNIQUE INDEX IF NOT EXISTS uk_textbook_message_seq ON airag_textbook_message ("session_id", "seq");

CREATE INDEX IF NOT EXISTS idx_textbook_message_session ON airag_textbook_message ("session_id", "turn_index");

COMMENT ON TABLE airag_textbook_message IS '教材AI会话消息';

COMMENT ON COLUMN airag_textbook_message."id" IS '消息ID，服务端生成的雪花ID';

COMMENT ON COLUMN airag_textbook_message."session_id" IS '所属会话ID';

COMMENT ON COLUMN airag_textbook_message."turn_id" IS '轮次ID，即业务侧 requestId，同一轮的提问与回答共用';

COMMENT ON COLUMN airag_textbook_message."turn_index" IS '会话内轮次序号，从1开始';

COMMENT ON COLUMN airag_textbook_message."seq" IS '会话内消息序号：用户为2n-1，助手为2n';

COMMENT ON COLUMN airag_textbook_message."role" IS '角色：user / assistant';

COMMENT ON COLUMN airag_textbook_message."content" IS '消息正文；超时补写的失败占位为空串';

COMMENT ON COLUMN airag_textbook_message."status" IS '状态：completed完成 / failed失败 / aborted超时未完成由服务端收尾';

COMMENT ON COLUMN airag_textbook_message."metadata_json" IS '意图、工具调用轨迹与失败原因';

COMMENT ON COLUMN airag_textbook_message."create_time" IS '创建时间';

COMMENT ON COLUMN airag_textbook_message."update_time" IS '更新时间';

COMMIT;
