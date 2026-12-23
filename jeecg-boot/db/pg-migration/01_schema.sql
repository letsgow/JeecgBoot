-- JeecgBoot PostgreSQL 建表脚本（由 jeecgboot-mysql-5.7.sql 自动转换生成）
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

CREATE TABLE IF NOT EXISTS aigc_word_template (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "name" varchar(32),
  "code" varchar(32),
  "header" text,
  "footer" text,
  "main" text,
  "margins" varchar(100),
  "width" integer,
  "height" integer,
  "paper_direction" varchar(32),
  "watermark" varchar(200),
  PRIMARY KEY ("id")
);

COMMENT ON TABLE aigc_word_template IS 'Word模版';

COMMENT ON COLUMN aigc_word_template."create_by" IS '创建人';

COMMENT ON COLUMN aigc_word_template."create_time" IS '创建日期';

COMMENT ON COLUMN aigc_word_template."update_by" IS '更新人';

COMMENT ON COLUMN aigc_word_template."update_time" IS '更新日期';

COMMENT ON COLUMN aigc_word_template."sys_org_code" IS '所属部门';

COMMENT ON COLUMN aigc_word_template."name" IS '模版名称';

COMMENT ON COLUMN aigc_word_template."code" IS '模版编码';

COMMENT ON COLUMN aigc_word_template."header" IS '页眉';

COMMENT ON COLUMN aigc_word_template."footer" IS '页脚';

COMMENT ON COLUMN aigc_word_template."main" IS '主体内容';

COMMENT ON COLUMN aigc_word_template."margins" IS '页边距';

COMMENT ON COLUMN aigc_word_template."width" IS '宽度';

COMMENT ON COLUMN aigc_word_template."height" IS '高度';

COMMENT ON COLUMN aigc_word_template."paper_direction" IS '纸张方向 vertical纵向 horizontal横向';

COMMENT ON COLUMN aigc_word_template."watermark" IS '水印';

CREATE TABLE IF NOT EXISTS airag_app (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" varchar(32),
  "name" varchar(100),
  "descr" varchar(255),
  "icon" varchar(255),
  "type" varchar(50),
  "prologue" text,
  "prompt" text,
  "model_id" varchar(36),
  "knowledge_ids" varchar(255),
  "flow_id" varchar(1000),
  "status" varchar(20),
  "msg_num" integer,
  "metadata" varchar(500),
  "preset_question" text,
  "quick_command" varchar(500),
  "plugins" text,
  "memory_id" varchar(32),
  "variables" text,
  "iz_open_memory" integer,
  "memory_prompt" text,
  "share_token" varchar(64),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_airag_app_share_token ON airag_app ("share_token");

COMMENT ON COLUMN airag_app."create_by" IS '创建人';

COMMENT ON COLUMN airag_app."create_time" IS '创建日期';

COMMENT ON COLUMN airag_app."update_by" IS '更新人';

COMMENT ON COLUMN airag_app."update_time" IS '更新日期';

COMMENT ON COLUMN airag_app."sys_org_code" IS '所属部门';

COMMENT ON COLUMN airag_app."tenant_id" IS '租户id';

COMMENT ON COLUMN airag_app."name" IS '应用名称';

COMMENT ON COLUMN airag_app."descr" IS '应用描述';

COMMENT ON COLUMN airag_app."icon" IS '应用图标';

COMMENT ON COLUMN airag_app."type" IS '应用类型';

COMMENT ON COLUMN airag_app."prologue" IS '开场白';

COMMENT ON COLUMN airag_app."prompt" IS '提示词';

COMMENT ON COLUMN airag_app."model_id" IS '模型id';

COMMENT ON COLUMN airag_app."knowledge_ids" IS '知识库';

COMMENT ON COLUMN airag_app."flow_id" IS '流程id（多个以逗号分隔）';

COMMENT ON COLUMN airag_app."status" IS '状态（enable=启用、disable=禁用、release=发布）';

COMMENT ON COLUMN airag_app."msg_num" IS '历史消息数';

COMMENT ON COLUMN airag_app."metadata" IS '元数据';

COMMENT ON COLUMN airag_app."preset_question" IS '预设问题';

COMMENT ON COLUMN airag_app."quick_command" IS '快捷指令';

COMMENT ON COLUMN airag_app."plugins" IS '插件';

COMMENT ON COLUMN airag_app."memory_id" IS '记忆库(知识库的id)';

COMMENT ON COLUMN airag_app."variables" IS '存放变量的配置';

COMMENT ON COLUMN airag_app."iz_open_memory" IS '是否开启记忆(0 不开启，1开启)';

COMMENT ON COLUMN airag_app."memory_prompt" IS '记忆和变量提示词';

COMMENT ON COLUMN airag_app."share_token" IS '分享令牌（匿名聊天凭证）';

CREATE TABLE IF NOT EXISTS airag_ext_data (
  "id" varchar(32) NOT NULL,
  "biz_type" varchar(100) NOT NULL,
  "name" varchar(200),
  "descr" varchar(500),
  "tags" varchar(255),
  "data_value" text,
  "status" varchar(20),
  "dataset_value" text,
  "metadata" text,
  "create_by" varchar(50),
  "create_time" timestamp DEFAULT CURRENT_TIMESTAMP,
  "update_by" varchar(50),
  "update_time" timestamp DEFAULT CURRENT_TIMESTAMP,
  "sys_org_code" varchar(64),
  "tenant_id" varchar(32),
  "version" integer,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_biz ON airag_ext_data ("biz_type");

COMMENT ON TABLE airag_ext_data IS '通用扩展数据表';

COMMENT ON COLUMN airag_ext_data."id" IS '主键ID';

COMMENT ON COLUMN airag_ext_data."biz_type" IS '业务类型标识（ evaluator:评估器；track:测试追踪 ）';

COMMENT ON COLUMN airag_ext_data."name" IS '名称';

COMMENT ON COLUMN airag_ext_data."descr" IS '描述信息';

COMMENT ON COLUMN airag_ext_data."tags" IS '标签，多个用逗号分隔';

COMMENT ON COLUMN airag_ext_data."data_value" IS '实际存储内容，json';

COMMENT ON COLUMN airag_ext_data."status" IS '状态（run:进行中 completed：已完成）';

COMMENT ON COLUMN airag_ext_data."dataset_value" IS '评测集数据';

COMMENT ON COLUMN airag_ext_data."metadata" IS '元数据，用于存储补充业务数据信息';

COMMENT ON COLUMN airag_ext_data."create_by" IS '创建人';

COMMENT ON COLUMN airag_ext_data."create_time" IS '创建时间';

COMMENT ON COLUMN airag_ext_data."update_by" IS '修改人';

COMMENT ON COLUMN airag_ext_data."update_time" IS '修改时间';

COMMENT ON COLUMN airag_ext_data."sys_org_code" IS '所属部门';

COMMENT ON COLUMN airag_ext_data."tenant_id" IS '租户id';

COMMENT ON COLUMN airag_ext_data."version" IS '版本1开始';

CREATE TABLE IF NOT EXISTS airag_flow (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" varchar(32),
  "application_name" varchar(50),
  "name" varchar(100),
  "descr" varchar(200),
  "icon" varchar(255),
  "chain" text,
  "design" text,
  "status" varchar(20),
  "metadata" text,
  "trigger_cron" text,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN airag_flow."create_by" IS '创建人';

COMMENT ON COLUMN airag_flow."create_time" IS '创建日期';

COMMENT ON COLUMN airag_flow."update_by" IS '更新人';

COMMENT ON COLUMN airag_flow."update_time" IS '更新日期';

COMMENT ON COLUMN airag_flow."sys_org_code" IS '所属部门';

COMMENT ON COLUMN airag_flow."tenant_id" IS '租户id';

COMMENT ON COLUMN airag_flow."application_name" IS '应用名称';

COMMENT ON COLUMN airag_flow."name" IS '名称';

COMMENT ON COLUMN airag_flow."descr" IS '描述';

COMMENT ON COLUMN airag_flow."icon" IS '应用图标';

COMMENT ON COLUMN airag_flow."chain" IS '编排规则';

COMMENT ON COLUMN airag_flow."design" IS '编排设计';

COMMENT ON COLUMN airag_flow."status" IS '状态（enable=启用、disable=禁用、release=发布）';

COMMENT ON COLUMN airag_flow."metadata" IS '元数据';

COMMENT ON COLUMN airag_flow."trigger_cron" IS 'cron定时任务触发器配置JSON';

CREATE TABLE IF NOT EXISTS airag_knowledge (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" varchar(32),
  "name" varchar(100),
  "descr" varchar(500),
  "embed_id" varchar(32),
  "status" varchar(32),
  "type" varchar(10),
  "metadata" text,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN airag_knowledge."create_by" IS '创建人';

COMMENT ON COLUMN airag_knowledge."create_time" IS '创建日期';

COMMENT ON COLUMN airag_knowledge."update_by" IS '更新人';

COMMENT ON COLUMN airag_knowledge."update_time" IS '更新日期';

COMMENT ON COLUMN airag_knowledge."sys_org_code" IS '所属部门';

COMMENT ON COLUMN airag_knowledge."tenant_id" IS '租户id';

COMMENT ON COLUMN airag_knowledge."name" IS '知识库名称';

COMMENT ON COLUMN airag_knowledge."descr" IS '描述';

COMMENT ON COLUMN airag_knowledge."embed_id" IS '向量模型id';

COMMENT ON COLUMN airag_knowledge."status" IS '状态';

COMMENT ON COLUMN airag_knowledge."type" IS '类型(knowledge知识 memory 记忆)';

COMMENT ON COLUMN airag_knowledge."metadata" IS '元数据';

CREATE TABLE IF NOT EXISTS airag_knowledge_doc (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" varchar(32),
  "knowledge_id" varchar(32),
  "title" varchar(100),
  "type" varchar(32),
  "content" text,
  "status" varchar(32),
  "metadata" text,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN airag_knowledge_doc."create_by" IS '创建人';

COMMENT ON COLUMN airag_knowledge_doc."create_time" IS '创建日期';

COMMENT ON COLUMN airag_knowledge_doc."update_by" IS '更新人';

COMMENT ON COLUMN airag_knowledge_doc."update_time" IS '更新日期';

COMMENT ON COLUMN airag_knowledge_doc."sys_org_code" IS '所属部门';

COMMENT ON COLUMN airag_knowledge_doc."tenant_id" IS '租户id';

COMMENT ON COLUMN airag_knowledge_doc."knowledge_id" IS '知识库id';

COMMENT ON COLUMN airag_knowledge_doc."title" IS '标题';

COMMENT ON COLUMN airag_knowledge_doc."type" IS '类型';

COMMENT ON COLUMN airag_knowledge_doc."content" IS '内容';

COMMENT ON COLUMN airag_knowledge_doc."status" IS '状态';

COMMENT ON COLUMN airag_knowledge_doc."metadata" IS '元数据';

CREATE TABLE IF NOT EXISTS airag_mcp (
  "id" varchar(36) NOT NULL,
  "icon" varchar(255),
  "name" varchar(50),
  "descr" varchar(200),
  "category" varchar(20) DEFAULT 'mcp',
  "type" varchar(255),
  "endpoint" text,
  "headers" text,
  "tools" text,
  "status" varchar(20),
  "synced" integer,
  "metadata" text,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" varchar(32),
  PRIMARY KEY ("id")
);

COMMENT ON TABLE airag_mcp IS 'AI MCP';

COMMENT ON COLUMN airag_mcp."icon" IS '图标';

COMMENT ON COLUMN airag_mcp."name" IS '名称';

COMMENT ON COLUMN airag_mcp."descr" IS '描述';

COMMENT ON COLUMN airag_mcp."category" IS '类型（plugin=插件，mcp=MCP）';

COMMENT ON COLUMN airag_mcp."type" IS 'mcp类型（sse：sse类型；stdio：标准类型）';

COMMENT ON COLUMN airag_mcp."endpoint" IS '服务端点（SSE类型为URL，stdio类型为命令）';

COMMENT ON COLUMN airag_mcp."headers" IS '请求头（sse类型）、环境变量（stdio类型）';

COMMENT ON COLUMN airag_mcp."tools" IS '工具列表';

COMMENT ON COLUMN airag_mcp."status" IS '状态（enable=启用、disable=禁用）';

COMMENT ON COLUMN airag_mcp."synced" IS '是否同步';

COMMENT ON COLUMN airag_mcp."metadata" IS '元数据';

COMMENT ON COLUMN airag_mcp."create_by" IS '创建人';

COMMENT ON COLUMN airag_mcp."create_time" IS '创建日期';

COMMENT ON COLUMN airag_mcp."update_by" IS '更新人';

COMMENT ON COLUMN airag_mcp."update_time" IS '更新日期';

COMMENT ON COLUMN airag_mcp."sys_org_code" IS '所属部门';

COMMENT ON COLUMN airag_mcp."tenant_id" IS '租户id';

CREATE TABLE IF NOT EXISTS airag_model (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" varchar(32),
  "name" varchar(100),
  "provider" varchar(50),
  "model_name" varchar(100),
  "credential" varchar(500),
  "base_url" varchar(500),
  "model_type" varchar(32),
  "model_params" varchar(500),
  "activate_flag" integer,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN airag_model."create_by" IS '创建人';

COMMENT ON COLUMN airag_model."create_time" IS '创建日期';

COMMENT ON COLUMN airag_model."update_by" IS '更新人';

COMMENT ON COLUMN airag_model."update_time" IS '更新日期';

COMMENT ON COLUMN airag_model."sys_org_code" IS '所属部门';

COMMENT ON COLUMN airag_model."tenant_id" IS '租户id';

COMMENT ON COLUMN airag_model."name" IS '名称';

COMMENT ON COLUMN airag_model."provider" IS '供应者';

COMMENT ON COLUMN airag_model."model_name" IS '模型名称';

COMMENT ON COLUMN airag_model."credential" IS '凭证信息';

COMMENT ON COLUMN airag_model."base_url" IS 'API域名';

COMMENT ON COLUMN airag_model."model_type" IS '模型类型';

COMMENT ON COLUMN airag_model."model_params" IS '模型参数';

COMMENT ON COLUMN airag_model."activate_flag" IS '是否激活（1=是，0=否）';

CREATE TABLE IF NOT EXISTS airag_prompts (
  "id" varchar(36) NOT NULL,
  "name" varchar(125) NOT NULL,
  "description" varchar(255),
  "content" text,
  "category" varchar(60),
  "tags" varchar(255),
  "model_id" varchar(100),
  "model_param" varchar(500),
  "status" varchar(25) DEFAULT '0',
  "version" varchar(20),
  "del_flag" integer,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" varchar(32)
);

CREATE INDEX IF NOT EXISTS idx_category ON airag_prompts ("category");

CREATE INDEX IF NOT EXISTS idx_status ON airag_prompts ("status");

CREATE INDEX IF NOT EXISTS idx_name ON airag_prompts ("name");

COMMENT ON TABLE airag_prompts IS 'AI提示词表';

COMMENT ON COLUMN airag_prompts."id" IS '主键ID';

COMMENT ON COLUMN airag_prompts."name" IS '提示词名称';

COMMENT ON COLUMN airag_prompts."description" IS '提示词功能描述';

COMMENT ON COLUMN airag_prompts."content" IS '提示词模板内容，支持变量占位符如 {{variable}}';

COMMENT ON COLUMN airag_prompts."category" IS '提示词分类';

COMMENT ON COLUMN airag_prompts."tags" IS '标签，多个逗号分割';

COMMENT ON COLUMN airag_prompts."model_id" IS '适配的大模型ID';

COMMENT ON COLUMN airag_prompts."model_param" IS '大模型的参数配置';

COMMENT ON COLUMN airag_prompts."status" IS '状态（0:未发布 1:已发布）';

COMMENT ON COLUMN airag_prompts."version" IS '版本号(格式 0.0.1)';

COMMENT ON COLUMN airag_prompts."del_flag" IS '删除状态（0未删除 1已删除）';

COMMENT ON COLUMN airag_prompts."create_by" IS '创建人';

COMMENT ON COLUMN airag_prompts."create_time" IS '创建日期';

COMMENT ON COLUMN airag_prompts."update_by" IS '更新人';

COMMENT ON COLUMN airag_prompts."update_time" IS '更新日期';

COMMENT ON COLUMN airag_prompts."sys_org_code" IS '所属部门';

COMMENT ON COLUMN airag_prompts."tenant_id" IS '租户id';

CREATE TABLE IF NOT EXISTS chat2bi_assistant (
  "id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "avatar" varchar(20),
  "description" varchar(500),
  "welcome" varchar(500),
  "domain_id" varchar(32),
  "domain_ids" varchar(1000),
  "show_sql" varchar(1),
  "status" varchar(20),
  "questions_json" text,
  "sort_no" integer,
  "perm_json" text,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_c2b_assistant_domain ON chat2bi_assistant ("domain_id");

COMMENT ON TABLE chat2bi_assistant IS 'Chat2BI 对话助理';

COMMENT ON COLUMN chat2bi_assistant."id" IS '主键';

COMMENT ON COLUMN chat2bi_assistant."name" IS '助理名称';

COMMENT ON COLUMN chat2bi_assistant."avatar" IS '头像emoji';

COMMENT ON COLUMN chat2bi_assistant."description" IS '描述';

COMMENT ON COLUMN chat2bi_assistant."welcome" IS '欢迎语';

COMMENT ON COLUMN chat2bi_assistant."domain_id" IS '绑定数据域id(主域,向后兼容)';

COMMENT ON COLUMN chat2bi_assistant."domain_ids" IS '绑定的全部数据域id列表JSON数组[\"id1\",\"id2\"],按问智能路由,domain_id为主域';

COMMENT ON COLUMN chat2bi_assistant."show_sql" IS '是否展示SQL 1/是,0/否';

COMMENT ON COLUMN chat2bi_assistant."status" IS '状态 online/已上线,draft/草稿,offline/已下线';

COMMENT ON COLUMN chat2bi_assistant."questions_json" IS '推荐问题JSON [\"...\",...]';

COMMENT ON COLUMN chat2bi_assistant."sort_no" IS '排序号';

COMMENT ON COLUMN chat2bi_assistant."perm_json" IS '访问权限配置JSON {grantRoles,grantUsers}';

COMMENT ON COLUMN chat2bi_assistant."create_by" IS '创建人';

COMMENT ON COLUMN chat2bi_assistant."create_time" IS '创建时间';

COMMENT ON COLUMN chat2bi_assistant."update_by" IS '更新人';

COMMENT ON COLUMN chat2bi_assistant."update_time" IS '更新时间';

COMMENT ON COLUMN chat2bi_assistant."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS chat2bi_conversation (
  "id" varchar(32) NOT NULL,
  "assistant_id" varchar(32) NOT NULL,
  "domain_id" varchar(32),
  "title" varchar(100),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_c2b_conv_ast_user ON chat2bi_conversation ("assistant_id", "create_by");

COMMENT ON TABLE chat2bi_conversation IS 'Chat2BI 对话会话';

COMMENT ON COLUMN chat2bi_conversation."id" IS '主键';

COMMENT ON COLUMN chat2bi_conversation."assistant_id" IS '所属助理id';

COMMENT ON COLUMN chat2bi_conversation."domain_id" IS '数据域id（冗余，独立访问时还原数据范围）';

COMMENT ON COLUMN chat2bi_conversation."title" IS '会话标题（默认取首条提问）';

COMMENT ON COLUMN chat2bi_conversation."create_by" IS '归属用户（鉴权用）';

COMMENT ON COLUMN chat2bi_conversation."create_time" IS '创建时间';

COMMENT ON COLUMN chat2bi_conversation."update_by" IS '更新人';

COMMENT ON COLUMN chat2bi_conversation."update_time" IS '更新时间';

COMMENT ON COLUMN chat2bi_conversation."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS chat2bi_domain (
  "id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "description" varchar(500),
  "datasource_id" varchar(36),
  "status" varchar(20),
  "sort_no" integer,
  "joins_json" text,
  "perm_json" text,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE chat2bi_domain IS 'Chat2BI 数据域';

COMMENT ON COLUMN chat2bi_domain."id" IS '主键';

COMMENT ON COLUMN chat2bi_domain."name" IS '数据域名称';

COMMENT ON COLUMN chat2bi_domain."description" IS '描述';

COMMENT ON COLUMN chat2bi_domain."datasource_id" IS '绑定数据源id（jimu_report_data_source.id，空=应用默认库）';

COMMENT ON COLUMN chat2bi_domain."status" IS '状态 enabled/启用,disabled/停用';

COMMENT ON COLUMN chat2bi_domain."sort_no" IS '排序号';

COMMENT ON COLUMN chat2bi_domain."joins_json" IS '表关联JSON [{id,left,right,leftCol,rightCol,type}]';

COMMENT ON COLUMN chat2bi_domain."perm_json" IS '权限/安全护栏配置JSON {grantRoles,grantUsers,sensWords,sensCats,rowRules,colRules,sensitivity,isPublic}';

COMMENT ON COLUMN chat2bi_domain."create_by" IS '创建人';

COMMENT ON COLUMN chat2bi_domain."create_time" IS '创建时间';

COMMENT ON COLUMN chat2bi_domain."update_by" IS '更新人';

COMMENT ON COLUMN chat2bi_domain."update_time" IS '更新时间';

COMMENT ON COLUMN chat2bi_domain."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS chat2bi_message (
  "id" varchar(32) NOT NULL,
  "conversation_id" varchar(32) NOT NULL,
  "role" varchar(10),
  "content" text,
  "msg_json" text,
  "sort_no" integer,
  "create_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_c2b_msg_conv ON chat2bi_message ("conversation_id");

COMMENT ON TABLE chat2bi_message IS 'Chat2BI 对话消息';

COMMENT ON COLUMN chat2bi_message."id" IS '主键';

COMMENT ON COLUMN chat2bi_message."conversation_id" IS '所属会话id';

COMMENT ON COLUMN chat2bi_message."role" IS '角色 user/ai';

COMMENT ON COLUMN chat2bi_message."content" IS '文本内容（预览/检索用）';

COMMENT ON COLUMN chat2bi_message."msg_json" IS '完整消息对象JSON（含dsl/data/sql/chartType/insight等，无损还原）';

COMMENT ON COLUMN chat2bi_message."sort_no" IS '顺序号';

COMMENT ON COLUMN chat2bi_message."create_time" IS '创建时间';

CREATE TABLE IF NOT EXISTS chat2bi_table (
  "id" varchar(32) NOT NULL,
  "domain_id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "label" varchar(100),
  "mode" varchar(20),
  "sql_text" text,
  "columns_json" text,
  "sort_no" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_c2b_table_domain ON chat2bi_table ("domain_id");

COMMENT ON TABLE chat2bi_table IS 'Chat2BI 注册表';

COMMENT ON COLUMN chat2bi_table."id" IS '主键';

COMMENT ON COLUMN chat2bi_table."domain_id" IS '所属数据域id';

COMMENT ON COLUMN chat2bi_table."name" IS '表名/英文标识';

COMMENT ON COLUMN chat2bi_table."label" IS '显示名称';

COMMENT ON COLUMN chat2bi_table."mode" IS '类型 table/数据库表,sql/SQL虚拟表';

COMMENT ON COLUMN chat2bi_table."sql_text" IS 'SQL虚拟表定义（mode=sql时）';

COMMENT ON COLUMN chat2bi_table."columns_json" IS '列定义JSON [{col,type,agg,alias,enabled}]';

COMMENT ON COLUMN chat2bi_table."sort_no" IS '排序号';

COMMENT ON COLUMN chat2bi_table."create_by" IS '创建人';

COMMENT ON COLUMN chat2bi_table."create_time" IS '创建时间';

COMMENT ON COLUMN chat2bi_table."update_by" IS '更新人';

COMMENT ON COLUMN chat2bi_table."update_time" IS '更新时间';

COMMENT ON COLUMN chat2bi_table."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS chat2bi_table_meta (
  "id" varchar(32) NOT NULL,
  "db_source_type" varchar(32) NOT NULL,
  "db_source_id" varchar(32) NOT NULL,
  "schema_name" varchar(128),
  "table_name" varchar(128) NOT NULL,
  "source_comment" varchar(512),
  "table_comment" varchar(512),
  "columns_json" text NOT NULL,
  "relations_json" text,
  "is_enabled" smallint NOT NULL DEFAULT 1,
  "synced_time" timestamp,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_source_table ON chat2bi_table_meta ("db_source_type", "db_source_id", "schema_name", "table_name");

CREATE INDEX IF NOT EXISTS idx_source ON chat2bi_table_meta ("db_source_type", "db_source_id");

CREATE INDEX IF NOT EXISTS idx_table_name ON chat2bi_table_meta ("table_name");

CREATE INDEX IF NOT EXISTS idx_table_name_comment ON chat2bi_table_meta ("table_name", "source_comment", "table_comment");

CREATE INDEX IF NOT EXISTS idx_table_comment ON chat2bi_table_meta ("table_comment");

COMMENT ON TABLE chat2bi_table_meta IS '表元数据(同步+手动维护, 支持多数据源表)';

COMMENT ON COLUMN chat2bi_table_meta."id" IS '主键';

COMMENT ON COLUMN chat2bi_table_meta."db_source_type" IS '数据源来源表标识, 如: db_source / api_source / file_source / system_source';

COMMENT ON COLUMN chat2bi_table_meta."db_source_id" IS '对应来源表的主键ID';

COMMENT ON COLUMN chat2bi_table_meta."schema_name" IS 'Schema名';

COMMENT ON COLUMN chat2bi_table_meta."table_name" IS '表名';

COMMENT ON COLUMN chat2bi_table_meta."source_comment" IS '表注释-源(同步写入, 每次同步覆盖)';

COMMENT ON COLUMN chat2bi_table_meta."table_comment" IS '表注释-用户(用户手动填写, 同步不覆盖)';

COMMENT ON COLUMN chat2bi_table_meta."columns_json" IS '列定义[{name,type,source_comment,comment,is_primary,sample_values,nulltable}]';

COMMENT ON COLUMN chat2bi_table_meta."relations_json" IS '关联关系[{column,ref_table,ref_column,type}]';

COMMENT ON COLUMN chat2bi_table_meta."is_enabled" IS '对LLM可见: 0=否 1=是';

COMMENT ON COLUMN chat2bi_table_meta."synced_time" IS '最近同步时间';

COMMENT ON COLUMN chat2bi_table_meta."create_by" IS '创建人';

COMMENT ON COLUMN chat2bi_table_meta."create_time" IS '创建时间';

COMMENT ON COLUMN chat2bi_table_meta."update_by" IS '更新人';

COMMENT ON COLUMN chat2bi_table_meta."update_time" IS '更新时间';

COMMENT ON COLUMN chat2bi_table_meta."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS chat2bi_term (
  "id" varchar(32) NOT NULL,
  "domain_id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "synonyms_json" text,
  "description" varchar(500),
  "apply_kind" varchar(20),
  "apply_time" varchar(50),
  "apply_clause" varchar(500),
  "sort_no" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_c2b_term_domain ON chat2bi_term ("domain_id");

COMMENT ON TABLE chat2bi_term IS 'Chat2BI 业务术语';

COMMENT ON COLUMN chat2bi_term."id" IS '主键';

COMMENT ON COLUMN chat2bi_term."domain_id" IS '所属数据域id';

COMMENT ON COLUMN chat2bi_term."name" IS '术语名称';

COMMENT ON COLUMN chat2bi_term."synonyms_json" IS '近义词JSON [\"...\",...]';

COMMENT ON COLUMN chat2bi_term."description" IS '释义/描述';

COMMENT ON COLUMN chat2bi_term."apply_kind" IS '应用方式 none/仅释义,time/时间口径,filter/数据筛选';

COMMENT ON COLUMN chat2bi_term."apply_time" IS '时间口径取值（apply_kind=time）';

COMMENT ON COLUMN chat2bi_term."apply_clause" IS '追加WHERE过滤条件（apply_kind=filter）';

COMMENT ON COLUMN chat2bi_term."sort_no" IS '排序号';

COMMENT ON COLUMN chat2bi_term."create_by" IS '创建人';

COMMENT ON COLUMN chat2bi_term."create_time" IS '创建时间';

COMMENT ON COLUMN chat2bi_term."update_by" IS '更新人';

COMMENT ON COLUMN chat2bi_term."update_time" IS '更新时间';

COMMENT ON COLUMN chat2bi_term."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS chat2bi_topic (
  "id" varchar(32) NOT NULL,
  "domain_id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "description" varchar(500),
  "status" varchar(20),
  "fields_json" text,
  "sort_no" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_c2b_topic_domain ON chat2bi_topic ("domain_id");

COMMENT ON TABLE chat2bi_topic IS 'Chat2BI 查询主题';

COMMENT ON COLUMN chat2bi_topic."id" IS '主键';

COMMENT ON COLUMN chat2bi_topic."domain_id" IS '所属数据域id';

COMMENT ON COLUMN chat2bi_topic."name" IS '主题名称';

COMMENT ON COLUMN chat2bi_topic."description" IS '描述';

COMMENT ON COLUMN chat2bi_topic."status" IS '状态 published/已发布,draft/草稿';

COMMENT ON COLUMN chat2bi_topic."fields_json" IS '主题字段JSON [\"table.col\",...]';

COMMENT ON COLUMN chat2bi_topic."sort_no" IS '排序号';

COMMENT ON COLUMN chat2bi_topic."create_by" IS '创建人';

COMMENT ON COLUMN chat2bi_topic."create_time" IS '创建时间';

COMMENT ON COLUMN chat2bi_topic."update_by" IS '更新人';

COMMENT ON COLUMN chat2bi_topic."update_time" IS '更新时间';

COMMENT ON COLUMN chat2bi_topic."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS demo (
  "id" varchar(50) NOT NULL,
  "name" varchar(30),
  "key_word" varchar(255),
  "punch_time" timestamp,
  "salary_money" numeric(10, 3),
  "bonus_money" double precision,
  "sex" varchar(2),
  "age" integer,
  "birthday" date,
  "email" varchar(50),
  "content" varchar(1000),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" integer DEFAULT 0,
  "update_count" integer,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN demo."id" IS '主键ID';

COMMENT ON COLUMN demo."name" IS '姓名';

COMMENT ON COLUMN demo."key_word" IS '关键词';

COMMENT ON COLUMN demo."punch_time" IS '打卡时间';

COMMENT ON COLUMN demo."salary_money" IS '工资';

COMMENT ON COLUMN demo."bonus_money" IS '奖金';

COMMENT ON COLUMN demo."sex" IS '性别 {男:1,女:2}';

COMMENT ON COLUMN demo."age" IS '年龄';

COMMENT ON COLUMN demo."birthday" IS '生日';

COMMENT ON COLUMN demo."email" IS '邮箱';

COMMENT ON COLUMN demo."content" IS '个人简介';

COMMENT ON COLUMN demo."create_by" IS '创建人';

COMMENT ON COLUMN demo."create_time" IS '创建时间';

COMMENT ON COLUMN demo."update_by" IS '修改人';

COMMENT ON COLUMN demo."update_time" IS '修改时间';

COMMENT ON COLUMN demo."sys_org_code" IS '所属部门编码';

COMMENT ON COLUMN demo."update_count" IS '乐观锁测试';

CREATE TABLE IF NOT EXISTS flyway_schema_history (
  "installed_rank" integer NOT NULL,
  "version" varchar(50),
  "description" varchar(200) NOT NULL,
  "type" varchar(20) NOT NULL,
  "script" varchar(1000) NOT NULL,
  "checksum" integer,
  "installed_by" varchar(100) NOT NULL,
  "installed_on" timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  "execution_time" integer NOT NULL,
  "success" smallint NOT NULL,
  PRIMARY KEY ("installed_rank")
);

CREATE INDEX IF NOT EXISTS flyway_schema_history_s_idx ON flyway_schema_history ("success");

CREATE TABLE IF NOT EXISTS ins_claim (
  "id" bigint NOT NULL,
  "claim_no" varchar(32),
  "policy_id" bigint,
  "policy_no" varchar(32),
  "cust_name" varchar(50),
  "product_type" varchar(20),
  "report_date" date,
  "claim_type" varchar(20),
  "claim_amount" numeric(12, 2),
  "settle_amount" numeric(12, 2),
  "status" varchar(12),
  "province" varchar(20),
  PRIMARY KEY ("id")
);

COMMENT ON TABLE ins_claim IS '保险理赔表';

COMMENT ON COLUMN ins_claim."id" IS '理赔ID';

COMMENT ON COLUMN ins_claim."claim_no" IS '理赔单号';

COMMENT ON COLUMN ins_claim."policy_id" IS '保单ID';

COMMENT ON COLUMN ins_claim."policy_no" IS '保单号';

COMMENT ON COLUMN ins_claim."cust_name" IS '客户姓名';

COMMENT ON COLUMN ins_claim."product_type" IS '险种类型';

COMMENT ON COLUMN ins_claim."report_date" IS '报案日期';

COMMENT ON COLUMN ins_claim."claim_type" IS '理赔类型（医疗费用/身故赔付/车辆损失/意外伤害/重疾给付）';

COMMENT ON COLUMN ins_claim."claim_amount" IS '申请理赔金额（元）';

COMMENT ON COLUMN ins_claim."settle_amount" IS '实际赔付金额（元）';

COMMENT ON COLUMN ins_claim."status" IS '理赔状态（待审核/已赔付/已拒赔）';

COMMENT ON COLUMN ins_claim."province" IS '出险省份';

CREATE TABLE IF NOT EXISTS ins_customer (
  "id" bigint NOT NULL,
  "cust_no" varchar(32),
  "cust_name" varchar(50),
  "gender" varchar(4),
  "age" integer,
  "province" varchar(20),
  "city" varchar(20),
  "region" varchar(10),
  "occupation" varchar(20),
  "cust_level" varchar(10),
  "reg_date" date,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE ins_customer IS '保险客户表';

COMMENT ON COLUMN ins_customer."id" IS '客户ID';

COMMENT ON COLUMN ins_customer."cust_no" IS '客户编号';

COMMENT ON COLUMN ins_customer."cust_name" IS '客户姓名';

COMMENT ON COLUMN ins_customer."gender" IS '性别（男/女）';

COMMENT ON COLUMN ins_customer."age" IS '年龄';

COMMENT ON COLUMN ins_customer."province" IS '省份';

COMMENT ON COLUMN ins_customer."city" IS '城市';

COMMENT ON COLUMN ins_customer."region" IS '大区（华东/华南/华北/华中/西南/西北）';

COMMENT ON COLUMN ins_customer."occupation" IS '职业';

COMMENT ON COLUMN ins_customer."cust_level" IS '客户等级（普通/银卡/金卡/白金）';

COMMENT ON COLUMN ins_customer."reg_date" IS '注册日期';

CREATE TABLE IF NOT EXISTS ins_policy (
  "id" bigint NOT NULL,
  "policy_no" varchar(32),
  "cust_id" bigint,
  "cust_name" varchar(50),
  "product_name" varchar(50),
  "product_type" varchar(20),
  "channel" varchar(20),
  "premium" numeric(12, 2),
  "coverage_amount" numeric(14, 2),
  "term_years" integer,
  "sign_date" date,
  "effect_date" date,
  "expire_date" date,
  "status" varchar(12),
  "province" varchar(20),
  "region" varchar(10),
  PRIMARY KEY ("id")
);

COMMENT ON TABLE ins_policy IS '保险保单表';

COMMENT ON COLUMN ins_policy."id" IS '保单ID';

COMMENT ON COLUMN ins_policy."policy_no" IS '保单号';

COMMENT ON COLUMN ins_policy."cust_id" IS '客户ID';

COMMENT ON COLUMN ins_policy."cust_name" IS '客户姓名';

COMMENT ON COLUMN ins_policy."product_name" IS '险种名称';

COMMENT ON COLUMN ins_policy."product_type" IS '险种类型（寿险/健康险/车险/意外险/财产险）';

COMMENT ON COLUMN ins_policy."channel" IS '销售渠道（线上直销/代理人/银保/电销/经纪）';

COMMENT ON COLUMN ins_policy."premium" IS '年保费（元）';

COMMENT ON COLUMN ins_policy."coverage_amount" IS '保额（元）';

COMMENT ON COLUMN ins_policy."term_years" IS '保障年限';

COMMENT ON COLUMN ins_policy."sign_date" IS '投保日期';

COMMENT ON COLUMN ins_policy."effect_date" IS '生效日期';

COMMENT ON COLUMN ins_policy."expire_date" IS '到期日期';

COMMENT ON COLUMN ins_policy."status" IS '保单状态（生效/已过期/退保）';

COMMENT ON COLUMN ins_policy."province" IS '出单省份';

COMMENT ON COLUMN ins_policy."region" IS '大区';

CREATE TABLE IF NOT EXISTS jeecg_order_customer (
  "id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "sex" varchar(4),
  "idcard" varchar(18),
  "idcard_pic" varchar(500),
  "telphone" varchar(32),
  "order_id" varchar(32) NOT NULL,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN jeecg_order_customer."id" IS '主键';

COMMENT ON COLUMN jeecg_order_customer."name" IS '客户名';

COMMENT ON COLUMN jeecg_order_customer."sex" IS '性别';

COMMENT ON COLUMN jeecg_order_customer."idcard" IS '身份证号码';

COMMENT ON COLUMN jeecg_order_customer."idcard_pic" IS '身份证扫描件';

COMMENT ON COLUMN jeecg_order_customer."telphone" IS '电话1';

COMMENT ON COLUMN jeecg_order_customer."order_id" IS '外键';

COMMENT ON COLUMN jeecg_order_customer."create_by" IS '创建人';

COMMENT ON COLUMN jeecg_order_customer."create_time" IS '创建时间';

COMMENT ON COLUMN jeecg_order_customer."update_by" IS '修改人';

COMMENT ON COLUMN jeecg_order_customer."update_time" IS '修改时间';

CREATE TABLE IF NOT EXISTS jeecg_order_main (
  "id" varchar(32) NOT NULL,
  "order_code" varchar(50),
  "ctype" varchar(500),
  "order_date" timestamp,
  "order_money" double precision,
  "content" varchar(500),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "bpm_status" varchar(3),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN jeecg_order_main."id" IS '主键';

COMMENT ON COLUMN jeecg_order_main."order_code" IS '订单号';

COMMENT ON COLUMN jeecg_order_main."ctype" IS '订单类型';

COMMENT ON COLUMN jeecg_order_main."order_date" IS '订单日期';

COMMENT ON COLUMN jeecg_order_main."order_money" IS '订单金额';

COMMENT ON COLUMN jeecg_order_main."content" IS '订单备注';

COMMENT ON COLUMN jeecg_order_main."create_by" IS '创建人';

COMMENT ON COLUMN jeecg_order_main."create_time" IS '创建时间';

COMMENT ON COLUMN jeecg_order_main."update_by" IS '修改人';

COMMENT ON COLUMN jeecg_order_main."update_time" IS '修改时间';

COMMENT ON COLUMN jeecg_order_main."bpm_status" IS '流程状态';

CREATE TABLE IF NOT EXISTS jeecg_order_ticket (
  "id" varchar(32) NOT NULL,
  "ticket_code" varchar(100) NOT NULL,
  "tickect_date" timestamp,
  "order_id" varchar(32) NOT NULL,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN jeecg_order_ticket."id" IS '主键';

COMMENT ON COLUMN jeecg_order_ticket."ticket_code" IS '航班号';

COMMENT ON COLUMN jeecg_order_ticket."tickect_date" IS '航班时间';

COMMENT ON COLUMN jeecg_order_ticket."order_id" IS '外键';

COMMENT ON COLUMN jeecg_order_ticket."create_by" IS '创建人';

COMMENT ON COLUMN jeecg_order_ticket."create_time" IS '创建时间';

COMMENT ON COLUMN jeecg_order_ticket."update_by" IS '修改人';

COMMENT ON COLUMN jeecg_order_ticket."update_time" IS '修改时间';

CREATE TABLE IF NOT EXISTS jimu_dict (
  "id" varchar(32) NOT NULL,
  "dict_name" varchar(100) NOT NULL,
  "dict_code" varchar(100) NOT NULL,
  "description" varchar(255),
  "del_flag" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "type" integer DEFAULT 0,
  "tenant_id" varchar(10),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_jd_dict_code ON jimu_dict ("dict_code");

CREATE INDEX IF NOT EXISTS idx_jd_tenant_id ON jimu_dict ("tenant_id");

CREATE INDEX IF NOT EXISTS idx_jd_create_by ON jimu_dict ("create_by");

CREATE INDEX IF NOT EXISTS idx_jd_dict_code_tenant_id ON jimu_dict ("dict_code", "tenant_id");

CREATE INDEX IF NOT EXISTS idx_jd_dict_code_create_by ON jimu_dict ("dict_code", "create_by");

COMMENT ON COLUMN jimu_dict."dict_name" IS '字典名称';

COMMENT ON COLUMN jimu_dict."dict_code" IS '字典编码';

COMMENT ON COLUMN jimu_dict."description" IS '描述';

COMMENT ON COLUMN jimu_dict."del_flag" IS '删除状态';

COMMENT ON COLUMN jimu_dict."create_by" IS '创建人';

COMMENT ON COLUMN jimu_dict."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_dict."update_by" IS '更新人';

COMMENT ON COLUMN jimu_dict."update_time" IS '更新时间';

COMMENT ON COLUMN jimu_dict."type" IS '字典类型0为string,1为number';

COMMENT ON COLUMN jimu_dict."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS jimu_dict_item (
  "id" varchar(32) NOT NULL,
  "dict_id" varchar(32),
  "item_text" varchar(100) NOT NULL,
  "item_value" varchar(100) NOT NULL,
  "description" varchar(255),
  "sort_order" integer,
  "status" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sdi_role_dict_id ON jimu_dict_item ("dict_id");

CREATE INDEX IF NOT EXISTS idx_sdi_role_sort_order ON jimu_dict_item ("sort_order");

CREATE INDEX IF NOT EXISTS idx_sdi_status ON jimu_dict_item ("status");

CREATE INDEX IF NOT EXISTS idx_sdi_dict_val ON jimu_dict_item ("dict_id", "item_value");

COMMENT ON COLUMN jimu_dict_item."dict_id" IS '字典id';

COMMENT ON COLUMN jimu_dict_item."item_text" IS '字典项文本';

COMMENT ON COLUMN jimu_dict_item."item_value" IS '字典项值';

COMMENT ON COLUMN jimu_dict_item."description" IS '描述';

COMMENT ON COLUMN jimu_dict_item."sort_order" IS '排序';

COMMENT ON COLUMN jimu_dict_item."status" IS '状态（1启用 0不启用）';

CREATE TABLE IF NOT EXISTS jimu_report (
  "id" varchar(32) NOT NULL,
  "code" varchar(50),
  "name" varchar(50),
  "note" varchar(255),
  "status" varchar(10),
  "type" varchar(50),
  "json_str" text,
  "api_url" varchar(255),
  "thumb" text,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "del_flag" smallint,
  "api_method" varchar(255),
  "api_code" varchar(255),
  "template" smallint,
  "view_count" bigint DEFAULT 0,
  "css_str" text,
  "js_str" text,
  "py_str" text,
  "tenant_id" varchar(10),
  "update_count" integer DEFAULT 0,
  "submit_form" smallint,
  "is_multi_sheet" smallint,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_jmreport_code ON jimu_report ("code");

CREATE INDEX IF NOT EXISTS uniq_jmreport_createby ON jimu_report ("create_by");

CREATE INDEX IF NOT EXISTS uniq_jmreport_delflag ON jimu_report ("del_flag");

COMMENT ON TABLE jimu_report IS '在线excel设计器';

COMMENT ON COLUMN jimu_report."id" IS '主键';

COMMENT ON COLUMN jimu_report."code" IS '编码';

COMMENT ON COLUMN jimu_report."name" IS '名称';

COMMENT ON COLUMN jimu_report."note" IS '说明';

COMMENT ON COLUMN jimu_report."status" IS '状态';

COMMENT ON COLUMN jimu_report."type" IS '类型';

COMMENT ON COLUMN jimu_report."json_str" IS 'json字符串';

COMMENT ON COLUMN jimu_report."api_url" IS '请求地址';

COMMENT ON COLUMN jimu_report."thumb" IS '缩略图';

COMMENT ON COLUMN jimu_report."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_report."update_by" IS '修改人';

COMMENT ON COLUMN jimu_report."update_time" IS '修改时间';

COMMENT ON COLUMN jimu_report."del_flag" IS '删除标识0-正常,1-已删除';

COMMENT ON COLUMN jimu_report."api_method" IS '请求方法0-get,1-post';

COMMENT ON COLUMN jimu_report."api_code" IS '请求编码';

COMMENT ON COLUMN jimu_report."template" IS '是否是模板 0不是,1是';

COMMENT ON COLUMN jimu_report."view_count" IS '浏览次数';

COMMENT ON COLUMN jimu_report."css_str" IS 'css增强';

COMMENT ON COLUMN jimu_report."js_str" IS 'js增强';

COMMENT ON COLUMN jimu_report."py_str" IS 'py增强';

COMMENT ON COLUMN jimu_report."tenant_id" IS '多租户标识';

COMMENT ON COLUMN jimu_report."update_count" IS '乐观锁版本';

COMMENT ON COLUMN jimu_report."submit_form" IS '是否填报报表 0不是,1是';

COMMENT ON COLUMN jimu_report."is_multi_sheet" IS '是否多sheet报表 1是 0否';

CREATE TABLE IF NOT EXISTS jimu_report_category (
  "id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "parent_id" varchar(32),
  "iz_leaf" integer,
  "source_type" varchar(10),
  "del_flag" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" varchar(11),
  "sort_no" integer,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE jimu_report_category IS '分类';

COMMENT ON COLUMN jimu_report_category."id" IS '主键';

COMMENT ON COLUMN jimu_report_category."name" IS '分类名称';

COMMENT ON COLUMN jimu_report_category."parent_id" IS '父级id';

COMMENT ON COLUMN jimu_report_category."iz_leaf" IS '是否为叶子节点(0 否 1是)';

COMMENT ON COLUMN jimu_report_category."source_type" IS '来源类型( report 积木报表 screen 大屏  drag 仪表盘)';

COMMENT ON COLUMN jimu_report_category."del_flag" IS '删除标识(0 正常 1 已删除)';

COMMENT ON COLUMN jimu_report_category."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report_category."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_report_category."update_by" IS '更新人';

COMMENT ON COLUMN jimu_report_category."update_time" IS '更新时间';

COMMENT ON COLUMN jimu_report_category."tenant_id" IS '租户id';

COMMENT ON COLUMN jimu_report_category."sort_no" IS '排序';

CREATE TABLE IF NOT EXISTS jimu_report_data_source (
  "id" varchar(36) NOT NULL,
  "name" varchar(100),
  "report_id" varchar(100),
  "code" varchar(100),
  "remark" varchar(200),
  "db_type" varchar(10),
  "db_driver" varchar(100),
  "db_url" varchar(500),
  "db_username" varchar(100),
  "db_password" varchar(100),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "connect_times" integer DEFAULT 0,
  "tenant_id" varchar(10),
  "type" varchar(10),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_jmdatasource_report_id ON jimu_report_data_source ("report_id");

CREATE INDEX IF NOT EXISTS idx_jmdatasource_code ON jimu_report_data_source ("code");

COMMENT ON COLUMN jimu_report_data_source."name" IS '数据源名称';

COMMENT ON COLUMN jimu_report_data_source."report_id" IS '报表_id';

COMMENT ON COLUMN jimu_report_data_source."code" IS '编码';

COMMENT ON COLUMN jimu_report_data_source."remark" IS '备注';

COMMENT ON COLUMN jimu_report_data_source."db_type" IS '数据库类型';

COMMENT ON COLUMN jimu_report_data_source."db_driver" IS '驱动类';

COMMENT ON COLUMN jimu_report_data_source."db_url" IS '数据源地址';

COMMENT ON COLUMN jimu_report_data_source."db_username" IS '用户名';

COMMENT ON COLUMN jimu_report_data_source."db_password" IS '密码';

COMMENT ON COLUMN jimu_report_data_source."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report_data_source."create_time" IS '创建日期';

COMMENT ON COLUMN jimu_report_data_source."update_by" IS '更新人';

COMMENT ON COLUMN jimu_report_data_source."update_time" IS '更新日期';

COMMENT ON COLUMN jimu_report_data_source."connect_times" IS '连接失败次数';

COMMENT ON COLUMN jimu_report_data_source."tenant_id" IS '多租户标识';

COMMENT ON COLUMN jimu_report_data_source."type" IS '类型(report:报表;drag:仪表盘)';

CREATE TABLE IF NOT EXISTS jimu_report_db (
  "id" varchar(36) NOT NULL,
  "jimu_report_id" varchar(32),
  "create_by" varchar(50),
  "update_by" varchar(50),
  "create_time" timestamp,
  "update_time" timestamp,
  "db_code" varchar(32),
  "db_ch_name" varchar(50),
  "db_type" varchar(32),
  "db_table_name" varchar(32),
  "db_dyn_sql" text,
  "db_key" varchar(32),
  "tb_db_key" varchar(32),
  "tb_db_table_name" varchar(32),
  "java_type" varchar(32),
  "java_value" varchar(255),
  "api_url" varchar(255),
  "api_method" varchar(255),
  "is_list" varchar(10) DEFAULT '0',
  "is_page" varchar(10),
  "db_source" varchar(255),
  "db_source_type" varchar(50),
  "json_data" text,
  "api_convert" varchar(255),
  "iz_shared_source" integer,
  "jimu_shared_source_id" varchar(32),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_jmreportdb_db_key ON jimu_report_db ("db_key");

CREATE INDEX IF NOT EXISTS idx_jimu_report_id ON jimu_report_db ("jimu_report_id");

CREATE INDEX IF NOT EXISTS idx_db_source_id ON jimu_report_db ("db_source");

COMMENT ON COLUMN jimu_report_db."id" IS 'id';

COMMENT ON COLUMN jimu_report_db."jimu_report_id" IS '主键字段';

COMMENT ON COLUMN jimu_report_db."create_by" IS '创建人登录名称';

COMMENT ON COLUMN jimu_report_db."update_by" IS '更新人登录名称';

COMMENT ON COLUMN jimu_report_db."create_time" IS '创建日期';

COMMENT ON COLUMN jimu_report_db."update_time" IS '更新日期';

COMMENT ON COLUMN jimu_report_db."db_code" IS '数据集编码';

COMMENT ON COLUMN jimu_report_db."db_ch_name" IS '数据集名字';

COMMENT ON COLUMN jimu_report_db."db_type" IS '数据源类型';

COMMENT ON COLUMN jimu_report_db."db_table_name" IS '数据库表名';

COMMENT ON COLUMN jimu_report_db."db_dyn_sql" IS '动态查询SQL';

COMMENT ON COLUMN jimu_report_db."db_key" IS '数据源KEY';

COMMENT ON COLUMN jimu_report_db."tb_db_key" IS '填报数据源';

COMMENT ON COLUMN jimu_report_db."tb_db_table_name" IS '填报数据表';

COMMENT ON COLUMN jimu_report_db."java_type" IS 'java类数据集  类型（spring:springkey,class:java类名）';

COMMENT ON COLUMN jimu_report_db."java_value" IS 'java类数据源  数值（bean key/java类名）';

COMMENT ON COLUMN jimu_report_db."api_url" IS '请求地址';

COMMENT ON COLUMN jimu_report_db."api_method" IS '请求方法0-get,1-post';

COMMENT ON COLUMN jimu_report_db."is_list" IS '是否是列表0否1是 默认0';

COMMENT ON COLUMN jimu_report_db."is_page" IS '是否作为分页,0:不分页，1:分页';

COMMENT ON COLUMN jimu_report_db."db_source" IS '数据源';

COMMENT ON COLUMN jimu_report_db."db_source_type" IS '数据库类型 MYSQL ORACLE SQLSERVER';

COMMENT ON COLUMN jimu_report_db."json_data" IS 'json数据，直接解析json内容';

COMMENT ON COLUMN jimu_report_db."api_convert" IS 'api转换器';

COMMENT ON COLUMN jimu_report_db."iz_shared_source" IS '是否为共享数据源(0 否 1 是)';

COMMENT ON COLUMN jimu_report_db."jimu_shared_source_id" IS '指向共享数据集的id';

CREATE TABLE IF NOT EXISTS jimu_report_db_field (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "jimu_report_db_id" varchar(32),
  "field_name" varchar(80),
  "field_name_physics" varchar(200),
  "field_text" varchar(50),
  "widget_type" varchar(50),
  "widget_width" integer,
  "order_num" integer,
  "search_flag" integer DEFAULT 0,
  "search_mode" integer,
  "dict_code" varchar(255),
  "search_value" varchar(100),
  "search_format" varchar(50),
  "ext_json" text,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_jrdf_jimu_report_db_id ON jimu_report_db_field ("jimu_report_db_id");

CREATE INDEX IF NOT EXISTS idx_dbfield_order_num ON jimu_report_db_field ("order_num");

COMMENT ON COLUMN jimu_report_db_field."id" IS 'id';

COMMENT ON COLUMN jimu_report_db_field."create_by" IS '创建人登录名称';

COMMENT ON COLUMN jimu_report_db_field."create_time" IS '创建日期';

COMMENT ON COLUMN jimu_report_db_field."update_by" IS '更新人登录名称';

COMMENT ON COLUMN jimu_report_db_field."update_time" IS '更新日期';

COMMENT ON COLUMN jimu_report_db_field."jimu_report_db_id" IS '数据源ID';

COMMENT ON COLUMN jimu_report_db_field."field_name" IS '字段名';

COMMENT ON COLUMN jimu_report_db_field."field_name_physics" IS '物理字段名（文件数据集使用，存的是excel的字段标题）';

COMMENT ON COLUMN jimu_report_db_field."field_text" IS '字段文本';

COMMENT ON COLUMN jimu_report_db_field."widget_type" IS '控件类型';

COMMENT ON COLUMN jimu_report_db_field."widget_width" IS '控件宽度';

COMMENT ON COLUMN jimu_report_db_field."order_num" IS '排序';

COMMENT ON COLUMN jimu_report_db_field."search_flag" IS '查询标识0否1是 默认0';

COMMENT ON COLUMN jimu_report_db_field."search_mode" IS '查询模式1简单2范围';

COMMENT ON COLUMN jimu_report_db_field."dict_code" IS '字典编码支持从表中取数据';

COMMENT ON COLUMN jimu_report_db_field."search_value" IS '查询默认值';

COMMENT ON COLUMN jimu_report_db_field."search_format" IS '查询时间格式化表达式';

COMMENT ON COLUMN jimu_report_db_field."ext_json" IS '参数配置';

CREATE TABLE IF NOT EXISTS jimu_report_db_param (
  "id" varchar(36) NOT NULL,
  "jimu_report_head_id" varchar(36) NOT NULL,
  "param_name" varchar(32) NOT NULL,
  "param_txt" varchar(32),
  "param_value" varchar(1000),
  "order_num" integer,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "search_flag" integer,
  "widget_type" varchar(50),
  "search_mode" integer,
  "dict_code" varchar(255),
  "search_format" varchar(50),
  "ext_json" text,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_jrdp_jimu_report_head_id ON jimu_report_db_param ("jimu_report_head_id");

COMMENT ON COLUMN jimu_report_db_param."jimu_report_head_id" IS '动态报表ID';

COMMENT ON COLUMN jimu_report_db_param."param_name" IS '参数字段';

COMMENT ON COLUMN jimu_report_db_param."param_txt" IS '参数文本';

COMMENT ON COLUMN jimu_report_db_param."param_value" IS '参数默认值';

COMMENT ON COLUMN jimu_report_db_param."order_num" IS '排序';

COMMENT ON COLUMN jimu_report_db_param."create_by" IS '创建人登录名称';

COMMENT ON COLUMN jimu_report_db_param."create_time" IS '创建日期';

COMMENT ON COLUMN jimu_report_db_param."update_by" IS '更新人登录名称';

COMMENT ON COLUMN jimu_report_db_param."update_time" IS '更新日期';

COMMENT ON COLUMN jimu_report_db_param."search_flag" IS '查询标识0否1是 默认0';

COMMENT ON COLUMN jimu_report_db_param."widget_type" IS '查询控件类型';

COMMENT ON COLUMN jimu_report_db_param."search_mode" IS '查询模式1简单2范围';

COMMENT ON COLUMN jimu_report_db_param."dict_code" IS '字典';

COMMENT ON COLUMN jimu_report_db_param."search_format" IS '查询时间格式化表达式';

COMMENT ON COLUMN jimu_report_db_param."ext_json" IS '参数配置';

CREATE TABLE IF NOT EXISTS jimu_report_export_job (
  "id" varchar(32) NOT NULL,
  "name" varchar(100),
  "begin_time" timestamp,
  "end_time" timestamp,
  "exec_interval" varchar(100),
  "report_conf" text,
  "last_run_time" timestamp,
  "receiver_email" text,
  "file_sync_path" varchar(255),
  "status" integer,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "tenant_id" varchar(10),
  PRIMARY KEY ("id")
);

COMMENT ON TABLE jimu_report_export_job IS '积木报表导出计划表';

COMMENT ON COLUMN jimu_report_export_job."id" IS '主键';

COMMENT ON COLUMN jimu_report_export_job."name" IS '任务名称';

COMMENT ON COLUMN jimu_report_export_job."begin_time" IS '开始时间';

COMMENT ON COLUMN jimu_report_export_job."end_time" IS '结束时间';

COMMENT ON COLUMN jimu_report_export_job."exec_interval" IS '执行频率';

COMMENT ON COLUMN jimu_report_export_job."report_conf" IS '导出报表配置';

COMMENT ON COLUMN jimu_report_export_job."last_run_time" IS '最后执行时间';

COMMENT ON COLUMN jimu_report_export_job."receiver_email" IS '接收通知的邮件';

COMMENT ON COLUMN jimu_report_export_job."file_sync_path" IS '文件同步路径';

COMMENT ON COLUMN jimu_report_export_job."status" IS '状态(0:停止;1:启动)';

COMMENT ON COLUMN jimu_report_export_job."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report_export_job."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_report_export_job."update_by" IS '修改人';

COMMENT ON COLUMN jimu_report_export_job."update_time" IS '修改时间';

COMMENT ON COLUMN jimu_report_export_job."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS jimu_report_export_log (
  "id" varchar(32) NOT NULL,
  "batch_no" varchar(50),
  "export_channel" varchar(20),
  "export_type" varchar(10),
  "report_id" text,
  "download_path" varchar(255),
  "status" varchar(15),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_time" timestamp,
  "tenant_id" varchar(10),
  PRIMARY KEY ("id")
);

COMMENT ON TABLE jimu_report_export_log IS '积木报表自动导出记录表';

COMMENT ON COLUMN jimu_report_export_log."batch_no" IS '批次编号';

COMMENT ON COLUMN jimu_report_export_log."export_channel" IS '导出渠道';

COMMENT ON COLUMN jimu_report_export_log."export_type" IS '导出类型';

COMMENT ON COLUMN jimu_report_export_log."report_id" IS '报表id';

COMMENT ON COLUMN jimu_report_export_log."download_path" IS '下载路径';

COMMENT ON COLUMN jimu_report_export_log."status" IS '状态';

COMMENT ON COLUMN jimu_report_export_log."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report_export_log."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_report_export_log."update_time" IS '更新时间';

COMMENT ON COLUMN jimu_report_export_log."tenant_id" IS '多租户标识';

CREATE TABLE IF NOT EXISTS jimu_report_ext_data (
  "id" varchar(32) NOT NULL,
  "biz_type" varchar(100) NOT NULL,
  "name" varchar(200),
  "descr" varchar(500),
  "tags" varchar(255),
  "data_value" text,
  "metadata" varchar(500),
  "status" smallint DEFAULT 1,
  "create_by" varchar(50),
  "create_time" timestamp DEFAULT CURRENT_TIMESTAMP,
  "update_by" varchar(50),
  "update_time" timestamp DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS jimu_report_ext_data_idx_biz ON jimu_report_ext_data ("biz_type");

COMMENT ON TABLE jimu_report_ext_data IS '通用扩展数据表';

COMMENT ON COLUMN jimu_report_ext_data."id" IS '主键ID';

COMMENT ON COLUMN jimu_report_ext_data."biz_type" IS '业务类型标识，如 report_share、temp_config 等';

COMMENT ON COLUMN jimu_report_ext_data."name" IS '名称，展示用';

COMMENT ON COLUMN jimu_report_ext_data."descr" IS '描述信息';

COMMENT ON COLUMN jimu_report_ext_data."tags" IS '标签，多个用逗号分隔';

COMMENT ON COLUMN jimu_report_ext_data."data_value" IS '实际存储内容';

COMMENT ON COLUMN jimu_report_ext_data."metadata" IS '元数据，用于存储补充信息';

COMMENT ON COLUMN jimu_report_ext_data."status" IS '状态标识：1正常 0禁用';

COMMENT ON COLUMN jimu_report_ext_data."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report_ext_data."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_report_ext_data."update_by" IS '修改人';

COMMENT ON COLUMN jimu_report_ext_data."update_time" IS '修改时间';

CREATE TABLE IF NOT EXISTS jimu_report_icon_lib (
  "id" varchar(32) NOT NULL,
  "name" varchar(100),
  "type" varchar(32),
  "image_url" varchar(255),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE jimu_report_icon_lib IS '积木图库表';

COMMENT ON COLUMN jimu_report_icon_lib."id" IS '主键';

COMMENT ON COLUMN jimu_report_icon_lib."name" IS '图片名称';

COMMENT ON COLUMN jimu_report_icon_lib."type" IS '图片类型';

COMMENT ON COLUMN jimu_report_icon_lib."image_url" IS '图片地址';

COMMENT ON COLUMN jimu_report_icon_lib."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report_icon_lib."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_report_icon_lib."update_by" IS '更新人';

COMMENT ON COLUMN jimu_report_icon_lib."update_time" IS '更新时间';

COMMENT ON COLUMN jimu_report_icon_lib."tenant_id" IS '租户id';

CREATE TABLE IF NOT EXISTS jimu_report_link (
  "id" varchar(32) NOT NULL,
  "report_id" varchar(32),
  "parameter" text,
  "eject_type" varchar(1),
  "link_name" varchar(255),
  "api_method" varchar(1),
  "link_type" varchar(1),
  "api_url" varchar(1000),
  "link_chart_id" varchar(50),
  "expression" varchar(255),
  "requirement" varchar(255),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS uniq_link_reportid ON jimu_report_link ("report_id");

COMMENT ON TABLE jimu_report_link IS '超链接配置表';

COMMENT ON COLUMN jimu_report_link."id" IS '主键id';

COMMENT ON COLUMN jimu_report_link."report_id" IS '积木设计器id';

COMMENT ON COLUMN jimu_report_link."parameter" IS '参数';

COMMENT ON COLUMN jimu_report_link."eject_type" IS '弹出方式（0 当前页面 1 新窗口）';

COMMENT ON COLUMN jimu_report_link."link_name" IS '链接名称';

COMMENT ON COLUMN jimu_report_link."api_method" IS '请求方法0-get,1-post';

COMMENT ON COLUMN jimu_report_link."link_type" IS '链接方式(0 网络报表 1 网络连接 2 图表联动)';

COMMENT ON COLUMN jimu_report_link."api_url" IS '外网api';

COMMENT ON COLUMN jimu_report_link."link_chart_id" IS '联动图表的ID';

COMMENT ON COLUMN jimu_report_link."expression" IS '表达式';

COMMENT ON COLUMN jimu_report_link."requirement" IS '条件';

CREATE TABLE IF NOT EXISTS jimu_report_map (
  "id" varchar(64) NOT NULL,
  "label" varchar(125),
  "name" varchar(125),
  "data" text,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "del_flag" varchar(1),
  "sys_org_code" varchar(64),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_jmreport_map_name ON jimu_report_map ("name");

COMMENT ON TABLE jimu_report_map IS '地图配置表';

COMMENT ON COLUMN jimu_report_map."id" IS '主键';

COMMENT ON COLUMN jimu_report_map."label" IS '地图名称';

COMMENT ON COLUMN jimu_report_map."name" IS '地图编码';

COMMENT ON COLUMN jimu_report_map."data" IS '地图数据';

COMMENT ON COLUMN jimu_report_map."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report_map."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_report_map."update_by" IS '修改人';

COMMENT ON COLUMN jimu_report_map."update_time" IS '修改时间';

COMMENT ON COLUMN jimu_report_map."del_flag" IS '0表示未删除,1表示删除';

COMMENT ON COLUMN jimu_report_map."sys_org_code" IS '所属部门';

CREATE TABLE IF NOT EXISTS jimu_report_share (
  "id" varchar(32) NOT NULL,
  "report_id" varchar(32),
  "preview_url" varchar(1000),
  "preview_lock" varchar(4),
  "last_update_time" timestamp,
  "term_of_validity" varchar(1),
  "status" varchar(1),
  "preview_lock_status" varchar(1),
  "share_token" varchar(50),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_report_id ON jimu_report_share ("report_id");

CREATE UNIQUE INDEX IF NOT EXISTS uniq_jrs_report_id ON jimu_report_share ("report_id");

CREATE INDEX IF NOT EXISTS idx_jrs_share_token ON jimu_report_share ("share_token");

COMMENT ON TABLE jimu_report_share IS '积木报表预览权限表';

COMMENT ON COLUMN jimu_report_share."id" IS '主键';

COMMENT ON COLUMN jimu_report_share."report_id" IS '在线excel设计器id';

COMMENT ON COLUMN jimu_report_share."preview_url" IS '预览地址';

COMMENT ON COLUMN jimu_report_share."preview_lock" IS '密码锁';

COMMENT ON COLUMN jimu_report_share."last_update_time" IS '最后更新时间';

COMMENT ON COLUMN jimu_report_share."term_of_validity" IS '有效期(0:永久有效，1:1天，2:7天)';

COMMENT ON COLUMN jimu_report_share."status" IS '是否过期(0未过期，1已过期)';

COMMENT ON COLUMN jimu_report_share."preview_lock_status" IS '是否为密码锁(0 否,1是)';

COMMENT ON COLUMN jimu_report_share."share_token" IS '分享token';

CREATE TABLE IF NOT EXISTS jimu_report_sheet (
  "id" varchar(64) NOT NULL,
  "report_id" varchar(64) NOT NULL,
  "sheet_name" varchar(255) NOT NULL,
  "sheet_order" integer NOT NULL,
  "json_str" text,
  "create_time" timestamp,
  "update_time" timestamp,
  "create_by" varchar(64),
  "update_by" varchar(64),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_report_id ON jimu_report_sheet ("report_id");

CREATE INDEX IF NOT EXISTS idx_sheet_order ON jimu_report_sheet ("report_id", "sheet_order");

COMMENT ON TABLE jimu_report_sheet IS '报表Sheet表';

COMMENT ON COLUMN jimu_report_sheet."id" IS '主键（Sheet ID）';

COMMENT ON COLUMN jimu_report_sheet."report_id" IS '报表ID';

COMMENT ON COLUMN jimu_report_sheet."sheet_name" IS 'Sheet名称';

COMMENT ON COLUMN jimu_report_sheet."sheet_order" IS '排序（可以为负数，负数表示在默认sheet前面）';

COMMENT ON COLUMN jimu_report_sheet."json_str" IS '该sheet的完整jsonStr';

COMMENT ON COLUMN jimu_report_sheet."create_time" IS '创建时间';

COMMENT ON COLUMN jimu_report_sheet."update_time" IS '更新时间';

COMMENT ON COLUMN jimu_report_sheet."create_by" IS '创建人';

COMMENT ON COLUMN jimu_report_sheet."update_by" IS '更新人';

CREATE TABLE IF NOT EXISTS joa_demo (
  "id" varchar(32),
  "name" varchar(100),
  "days" integer,
  "begin_date" timestamp,
  "end_date" timestamp,
  "reason" varchar(500),
  "bpm_status" varchar(50) DEFAULT '1',
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_time" timestamp,
  "update_by" varchar(32)
);

COMMENT ON TABLE joa_demo IS '流程测试';

COMMENT ON COLUMN joa_demo."id" IS 'ID';

COMMENT ON COLUMN joa_demo."name" IS '请假人';

COMMENT ON COLUMN joa_demo."days" IS '请假天数';

COMMENT ON COLUMN joa_demo."begin_date" IS '开始时间';

COMMENT ON COLUMN joa_demo."end_date" IS '请假结束时间';

COMMENT ON COLUMN joa_demo."reason" IS '请假原因';

COMMENT ON COLUMN joa_demo."bpm_status" IS '流程状态';

COMMENT ON COLUMN joa_demo."create_by" IS '创建人id';

COMMENT ON COLUMN joa_demo."create_time" IS '创建时间';

COMMENT ON COLUMN joa_demo."update_time" IS '修改时间';

COMMENT ON COLUMN joa_demo."update_by" IS '修改人id';

CREATE TABLE IF NOT EXISTS oauth2_registered_client (
  "id" varchar(100) NOT NULL,
  "client_id" varchar(100) NOT NULL,
  "client_id_issued_at" timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
  "client_secret" varchar(200),
  "client_secret_expires_at" timestamp,
  "client_name" varchar(200) NOT NULL,
  "client_authentication_methods" varchar(1000) NOT NULL,
  "authorization_grant_types" varchar(1000) NOT NULL,
  "redirect_uris" varchar(1000),
  "post_logout_redirect_uris" varchar(1000),
  "scopes" varchar(1000) NOT NULL,
  "client_settings" varchar(2000) NOT NULL,
  "token_settings" varchar(2000) NOT NULL,
  PRIMARY KEY ("id")
);

CREATE TABLE IF NOT EXISTS onl_auth_data (
  "id" varchar(32) NOT NULL,
  "cgform_id" varchar(32),
  "rule_name" varchar(50),
  "rule_column" varchar(50),
  "rule_operator" varchar(50),
  "rule_value" varchar(255),
  "status" integer,
  "create_time" timestamp,
  "create_by" varchar(50),
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN onl_auth_data."id" IS '主键';

COMMENT ON COLUMN onl_auth_data."cgform_id" IS 'online表ID';

COMMENT ON COLUMN onl_auth_data."rule_name" IS '规则名';

COMMENT ON COLUMN onl_auth_data."rule_column" IS '规则列';

COMMENT ON COLUMN onl_auth_data."rule_operator" IS '规则条件 大于小于like';

COMMENT ON COLUMN onl_auth_data."rule_value" IS '规则值';

COMMENT ON COLUMN onl_auth_data."status" IS '1有效 0无效';

COMMENT ON COLUMN onl_auth_data."create_time" IS '创建时间';

COMMENT ON COLUMN onl_auth_data."create_by" IS '创建人';

COMMENT ON COLUMN onl_auth_data."update_by" IS '更新人';

COMMENT ON COLUMN onl_auth_data."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS onl_auth_page (
  "id" varchar(32) NOT NULL,
  "cgform_id" varchar(32),
  "code" varchar(255),
  "type" integer,
  "control" integer,
  "page" integer,
  "status" integer,
  "create_time" timestamp,
  "create_by" varchar(32),
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_onl_auth_page_code ON onl_auth_page ("code");

CREATE INDEX IF NOT EXISTS idx_onl_auth_page_cgform_id ON onl_auth_page ("cgform_id");

COMMENT ON COLUMN onl_auth_page."id" IS ' 主键';

COMMENT ON COLUMN onl_auth_page."cgform_id" IS 'online表id';

COMMENT ON COLUMN onl_auth_page."code" IS '字段名/按钮编码';

COMMENT ON COLUMN onl_auth_page."type" IS '1字段 2按钮';

COMMENT ON COLUMN onl_auth_page."control" IS '3可编辑 5可见(仅支持两种状态值3,5)';

COMMENT ON COLUMN onl_auth_page."page" IS '3列表 5表单(仅支持两种状态值3,5)';

COMMENT ON COLUMN onl_auth_page."status" IS '1有效 0无效';

COMMENT ON COLUMN onl_auth_page."create_time" IS '创建时间';

COMMENT ON COLUMN onl_auth_page."create_by" IS '创建人';

COMMENT ON COLUMN onl_auth_page."update_by" IS '更新人';

COMMENT ON COLUMN onl_auth_page."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS onl_auth_relation (
  "id" varchar(32) NOT NULL,
  "role_id" varchar(32),
  "auth_id" varchar(32),
  "type" integer,
  "cgform_id" varchar(32),
  "auth_mode" varchar(50),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN onl_auth_relation."role_id" IS '角色id';

COMMENT ON COLUMN onl_auth_relation."auth_id" IS '权限id';

COMMENT ON COLUMN onl_auth_relation."type" IS '1字段 2按钮 3数据权限';

COMMENT ON COLUMN onl_auth_relation."cgform_id" IS 'online表单ID';

COMMENT ON COLUMN onl_auth_relation."auth_mode" IS '授权方式role角色，depart部门，user人';

CREATE TABLE IF NOT EXISTS onl_cgform_button (
  "id" varchar(32) NOT NULL,
  "button_code" varchar(50),
  "button_icon" varchar(50),
  "button_name" varchar(50),
  "button_status" varchar(2),
  "button_style" varchar(20),
  "exp" varchar(255),
  "cgform_head_id" varchar(32),
  "opt_type" varchar(20),
  "order_num" integer,
  "opt_position" varchar(3),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_ocb_cgform_head_id ON onl_cgform_button ("cgform_head_id");

CREATE INDEX IF NOT EXISTS idx_ocb_button_code ON onl_cgform_button ("button_code");

CREATE INDEX IF NOT EXISTS idx_ocb_button_status ON onl_cgform_button ("button_status");

CREATE INDEX IF NOT EXISTS idx_ocb_order_num ON onl_cgform_button ("order_num");

COMMENT ON TABLE onl_cgform_button IS 'Online表单自定义按钮';

COMMENT ON COLUMN onl_cgform_button."id" IS '主键ID';

COMMENT ON COLUMN onl_cgform_button."button_code" IS '按钮编码';

COMMENT ON COLUMN onl_cgform_button."button_icon" IS '按钮图标';

COMMENT ON COLUMN onl_cgform_button."button_name" IS '按钮名称';

COMMENT ON COLUMN onl_cgform_button."button_status" IS '按钮状态';

COMMENT ON COLUMN onl_cgform_button."button_style" IS '按钮样式';

COMMENT ON COLUMN onl_cgform_button."exp" IS '表达式';

COMMENT ON COLUMN onl_cgform_button."cgform_head_id" IS '表单ID';

COMMENT ON COLUMN onl_cgform_button."opt_type" IS '按钮类型';

COMMENT ON COLUMN onl_cgform_button."order_num" IS '排序';

COMMENT ON COLUMN onl_cgform_button."opt_position" IS '按钮位置1侧面 2底部';

CREATE TABLE IF NOT EXISTS onl_cgform_enhance_java (
  "id" varchar(36) NOT NULL,
  "button_code" varchar(32),
  "cg_java_type" varchar(32) NOT NULL,
  "cg_java_value" varchar(200) NOT NULL,
  "cgform_head_id" varchar(32) NOT NULL,
  "active_status" varchar(2) DEFAULT '1',
  "event" varchar(10) NOT NULL DEFAULT 'end',
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_ejava_cgform_head_id ON onl_cgform_enhance_java ("cgform_head_id");

CREATE INDEX IF NOT EXISTS idx_ocej_button_code ON onl_cgform_enhance_java ("button_code");

CREATE INDEX IF NOT EXISTS idx_ocej_active_status ON onl_cgform_enhance_java ("active_status");

COMMENT ON COLUMN onl_cgform_enhance_java."button_code" IS '按钮编码';

COMMENT ON COLUMN onl_cgform_enhance_java."cg_java_type" IS '类型';

COMMENT ON COLUMN onl_cgform_enhance_java."cg_java_value" IS '数值';

COMMENT ON COLUMN onl_cgform_enhance_java."cgform_head_id" IS '表单ID';

COMMENT ON COLUMN onl_cgform_enhance_java."active_status" IS '生效状态';

COMMENT ON COLUMN onl_cgform_enhance_java."event" IS '事件状态(end:结束，start:开始)';

CREATE TABLE IF NOT EXISTS onl_cgform_enhance_js (
  "id" varchar(32) NOT NULL,
  "cg_js" text,
  "cg_js_type" varchar(20),
  "content" varchar(1000),
  "cgform_head_id" varchar(32),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_ejs_cgform_head_id ON onl_cgform_enhance_js ("cgform_head_id");

CREATE INDEX IF NOT EXISTS idx_ejs_cg_js_type ON onl_cgform_enhance_js ("cg_js_type");

COMMENT ON COLUMN onl_cgform_enhance_js."id" IS '主键ID';

COMMENT ON COLUMN onl_cgform_enhance_js."cg_js" IS 'JS增强内容';

COMMENT ON COLUMN onl_cgform_enhance_js."cg_js_type" IS '类型';

COMMENT ON COLUMN onl_cgform_enhance_js."content" IS '备注';

COMMENT ON COLUMN onl_cgform_enhance_js."cgform_head_id" IS '表单ID';

CREATE TABLE IF NOT EXISTS onl_cgform_enhance_sql (
  "id" varchar(32) NOT NULL,
  "button_code" varchar(50),
  "cgb_sql" text,
  "cgb_sql_name" varchar(50),
  "content" varchar(1000),
  "db_source" varchar(100),
  "cgform_head_id" varchar(32),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_oces_cgform_head_id ON onl_cgform_enhance_sql ("cgform_head_id");

COMMENT ON COLUMN onl_cgform_enhance_sql."id" IS '主键ID';

COMMENT ON COLUMN onl_cgform_enhance_sql."button_code" IS '按钮编码';

COMMENT ON COLUMN onl_cgform_enhance_sql."cgb_sql" IS 'SQL内容';

COMMENT ON COLUMN onl_cgform_enhance_sql."cgb_sql_name" IS 'Sql名称';

COMMENT ON COLUMN onl_cgform_enhance_sql."content" IS '备注';

COMMENT ON COLUMN onl_cgform_enhance_sql."db_source" IS 'SQL增强执行的数据源：为空=跟随表单数据源，master=主库/默认数据源，其它=动态数据源编码（关联sys_data_source.code）';

COMMENT ON COLUMN onl_cgform_enhance_sql."cgform_head_id" IS '表单ID';

CREATE TABLE IF NOT EXISTS onl_cgform_field (
  "id" varchar(32) NOT NULL,
  "cgform_head_id" varchar(32) NOT NULL,
  "db_field_name" varchar(32) NOT NULL,
  "db_field_txt" varchar(200),
  "db_field_name_old" varchar(32),
  "db_is_key" smallint,
  "db_is_null" smallint,
  "db_is_persist" smallint,
  "db_type" varchar(32) NOT NULL,
  "db_length" integer NOT NULL,
  "db_point_length" integer,
  "db_default_val" varchar(20),
  "dict_field" varchar(100),
  "dict_table" varchar(255),
  "dict_text" varchar(100),
  "field_show_type" varchar(20),
  "field_href" varchar(200),
  "field_length" integer,
  "field_valid_type" varchar(300),
  "field_must_input" varchar(2),
  "field_extend_json" varchar(500),
  "field_default_value" varchar(100),
  "is_query" smallint,
  "is_show_form" smallint,
  "is_show_list" smallint,
  "is_read_only" smallint DEFAULT 0,
  "query_mode" varchar(10),
  "main_table" varchar(100),
  "main_field" varchar(100),
  "order_num" integer,
  "update_by" varchar(32),
  "update_time" timestamp,
  "create_time" timestamp,
  "create_by" varchar(255),
  "converter" varchar(255),
  "query_def_val" varchar(200),
  "query_dict_text" varchar(100),
  "query_dict_field" varchar(100),
  "query_dict_table" varchar(500),
  "query_show_type" varchar(50),
  "query_config_flag" varchar(3),
  "query_valid_type" varchar(50),
  "query_must_input" varchar(3),
  "sort_flag" varchar(3),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_ocf_cgform_head_id ON onl_cgform_field ("cgform_head_id");

COMMENT ON COLUMN onl_cgform_field."id" IS '主键ID';

COMMENT ON COLUMN onl_cgform_field."cgform_head_id" IS '表ID';

COMMENT ON COLUMN onl_cgform_field."db_field_name" IS '字段名字';

COMMENT ON COLUMN onl_cgform_field."db_field_txt" IS '字段备注';

COMMENT ON COLUMN onl_cgform_field."db_field_name_old" IS '原字段名';

COMMENT ON COLUMN onl_cgform_field."db_is_key" IS '是否主键 0否 1是';

COMMENT ON COLUMN onl_cgform_field."db_is_null" IS '是否允许为空0否 1是';

COMMENT ON COLUMN onl_cgform_field."db_is_persist" IS '是否需要同步数据库字段， 1是0否';

COMMENT ON COLUMN onl_cgform_field."db_type" IS '数据库字段类型';

COMMENT ON COLUMN onl_cgform_field."db_length" IS '数据库字段长度';

COMMENT ON COLUMN onl_cgform_field."db_point_length" IS '小数点';

COMMENT ON COLUMN onl_cgform_field."db_default_val" IS '表字段默认值';

COMMENT ON COLUMN onl_cgform_field."dict_field" IS '字典code';

COMMENT ON COLUMN onl_cgform_field."dict_table" IS '字典表';

COMMENT ON COLUMN onl_cgform_field."dict_text" IS '字典Text';

COMMENT ON COLUMN onl_cgform_field."field_show_type" IS '表单控件类型';

COMMENT ON COLUMN onl_cgform_field."field_href" IS '跳转URL';

COMMENT ON COLUMN onl_cgform_field."field_length" IS '表单控件长度';

COMMENT ON COLUMN onl_cgform_field."field_valid_type" IS '表单字段校验规则';

COMMENT ON COLUMN onl_cgform_field."field_must_input" IS '字段是否必填';

COMMENT ON COLUMN onl_cgform_field."field_extend_json" IS '扩展参数JSON';

COMMENT ON COLUMN onl_cgform_field."field_default_value" IS '控件默认值，不同的表达式展示不同的结果。\r\n1. 纯字符串直接赋给默认值；\r\n2. #{普通变量}；\r\n3. {{ 动态JS表达式 }}；\r\n4. ${填值规则编码}；\r\n填值规则表达式只允许存在一个，且不能和其他规则混用。';

COMMENT ON COLUMN onl_cgform_field."is_query" IS '是否查询条件0否 1是';

COMMENT ON COLUMN onl_cgform_field."is_show_form" IS '表单是否显示0否 1是';

COMMENT ON COLUMN onl_cgform_field."is_show_list" IS '列表是否显示0否 1是';

COMMENT ON COLUMN onl_cgform_field."is_read_only" IS '是否是只读（1是 0否）';

COMMENT ON COLUMN onl_cgform_field."query_mode" IS '查询模式';

COMMENT ON COLUMN onl_cgform_field."main_table" IS '外键主表名';

COMMENT ON COLUMN onl_cgform_field."main_field" IS '外键主键字段';

COMMENT ON COLUMN onl_cgform_field."order_num" IS '排序';

COMMENT ON COLUMN onl_cgform_field."update_by" IS '修改人';

COMMENT ON COLUMN onl_cgform_field."update_time" IS '修改时间';

COMMENT ON COLUMN onl_cgform_field."create_time" IS '创建时间';

COMMENT ON COLUMN onl_cgform_field."create_by" IS '创建人';

COMMENT ON COLUMN onl_cgform_field."converter" IS '自定义值转换器';

COMMENT ON COLUMN onl_cgform_field."query_def_val" IS '查询默认值';

COMMENT ON COLUMN onl_cgform_field."query_dict_text" IS '查询配置字典text';

COMMENT ON COLUMN onl_cgform_field."query_dict_field" IS '查询配置字典code';

COMMENT ON COLUMN onl_cgform_field."query_dict_table" IS '查询配置字典table';

COMMENT ON COLUMN onl_cgform_field."query_show_type" IS '查询显示控件';

COMMENT ON COLUMN onl_cgform_field."query_config_flag" IS '是否启用查询配置1是0否';

COMMENT ON COLUMN onl_cgform_field."query_valid_type" IS '查询字段校验类型';

COMMENT ON COLUMN onl_cgform_field."query_must_input" IS '查询字段是否必填1是0否';

COMMENT ON COLUMN onl_cgform_field."sort_flag" IS '是否支持排序1是0否';

CREATE TABLE IF NOT EXISTS onl_cgform_head (
  "id" varchar(32) NOT NULL,
  "table_name" varchar(50) NOT NULL,
  "table_type" integer NOT NULL,
  "table_version" integer DEFAULT 1,
  "table_txt" varchar(200) NOT NULL,
  "is_checkbox" varchar(5) NOT NULL,
  "is_db_synch" varchar(20) NOT NULL DEFAULT 'N',
  "is_page" varchar(5) NOT NULL,
  "is_tree" varchar(5) NOT NULL,
  "id_sequence" varchar(200),
  "id_type" varchar(100),
  "query_mode" varchar(10),
  "relation_type" integer,
  "sub_table_str" varchar(1000),
  "tab_order_num" integer,
  "tree_parent_id_field" varchar(50),
  "tree_id_field" varchar(50),
  "tree_fieldname" varchar(50),
  "form_category" varchar(50) NOT NULL DEFAULT 'bdfl_ptbd',
  "form_template" varchar(50),
  "form_template_mobile" varchar(50),
  "scroll" integer DEFAULT 0,
  "copy_version" integer,
  "copy_type" integer DEFAULT 0,
  "physic_id" varchar(32),
  "ext_config_json" varchar(1000),
  "update_by" varchar(32),
  "update_time" timestamp,
  "create_by" varchar(32),
  "create_time" timestamp,
  "theme_template" varchar(50),
  "is_des_form" varchar(2),
  "des_form_code" varchar(50),
  "tenant_id" integer DEFAULT 0,
  "low_app_id" varchar(32),
  "db_source" varchar(100),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_och_cgform_head_id ON onl_cgform_head ("table_name");

CREATE INDEX IF NOT EXISTS idx_och_table_name ON onl_cgform_head ("form_template");

CREATE INDEX IF NOT EXISTS idx_och_form_template_mobile ON onl_cgform_head ("form_template_mobile");

CREATE INDEX IF NOT EXISTS idx_och_table_version ON onl_cgform_head ("table_version");

COMMENT ON COLUMN onl_cgform_head."id" IS '主键ID';

COMMENT ON COLUMN onl_cgform_head."table_name" IS '表名';

COMMENT ON COLUMN onl_cgform_head."table_type" IS '表类型: 0单表、1主表、2附表';

COMMENT ON COLUMN onl_cgform_head."table_version" IS '表版本';

COMMENT ON COLUMN onl_cgform_head."table_txt" IS '表说明';

COMMENT ON COLUMN onl_cgform_head."is_checkbox" IS '是否带checkbox';

COMMENT ON COLUMN onl_cgform_head."is_db_synch" IS '同步数据库状态';

COMMENT ON COLUMN onl_cgform_head."is_page" IS '是否分页';

COMMENT ON COLUMN onl_cgform_head."is_tree" IS '是否是树';

COMMENT ON COLUMN onl_cgform_head."id_sequence" IS '主键生成序列';

COMMENT ON COLUMN onl_cgform_head."id_type" IS '主键类型';

COMMENT ON COLUMN onl_cgform_head."query_mode" IS '查询模式';

COMMENT ON COLUMN onl_cgform_head."relation_type" IS '映射关系 0一对多  1一对一';

COMMENT ON COLUMN onl_cgform_head."sub_table_str" IS '子表';

COMMENT ON COLUMN onl_cgform_head."tab_order_num" IS '附表排序序号';

COMMENT ON COLUMN onl_cgform_head."tree_parent_id_field" IS '树形表单父id';

COMMENT ON COLUMN onl_cgform_head."tree_id_field" IS '树表主键字段';

COMMENT ON COLUMN onl_cgform_head."tree_fieldname" IS '树开表单列字段';

COMMENT ON COLUMN onl_cgform_head."form_category" IS '表单分类';

COMMENT ON COLUMN onl_cgform_head."form_template" IS 'PC表单模板';

COMMENT ON COLUMN onl_cgform_head."form_template_mobile" IS '表单模板样式(移动端)';

COMMENT ON COLUMN onl_cgform_head."scroll" IS '是否有横向滚动条';

COMMENT ON COLUMN onl_cgform_head."copy_version" IS '复制版本号';

COMMENT ON COLUMN onl_cgform_head."copy_type" IS '复制表类型1为复制表 0为原始表';

COMMENT ON COLUMN onl_cgform_head."physic_id" IS '原始表ID';

COMMENT ON COLUMN onl_cgform_head."ext_config_json" IS '扩展JSON';

COMMENT ON COLUMN onl_cgform_head."update_by" IS '修改人';

COMMENT ON COLUMN onl_cgform_head."update_time" IS '修改时间';

COMMENT ON COLUMN onl_cgform_head."create_by" IS '创建人';

COMMENT ON COLUMN onl_cgform_head."create_time" IS '创建时间';

COMMENT ON COLUMN onl_cgform_head."theme_template" IS '主题模板';

COMMENT ON COLUMN onl_cgform_head."is_des_form" IS '是否用设计器表单';

COMMENT ON COLUMN onl_cgform_head."des_form_code" IS '设计器表单编码';

COMMENT ON COLUMN onl_cgform_head."tenant_id" IS '租户ID';

COMMENT ON COLUMN onl_cgform_head."low_app_id" IS '关联的应用ID';

COMMENT ON COLUMN onl_cgform_head."db_source" IS '动态数据源编码（关联sys_data_source.code），为空则使用默认数据源';

CREATE TABLE IF NOT EXISTS onl_cgform_index (
  "id" varchar(36) NOT NULL,
  "cgform_head_id" varchar(32),
  "index_name" varchar(100),
  "index_name_old" varchar(100),
  "index_field" varchar(500),
  "index_type" varchar(32),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "is_db_synch" varchar(2) DEFAULT 'N',
  "del_flag" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_oci_cgform_head_id ON onl_cgform_index ("cgform_head_id");

COMMENT ON COLUMN onl_cgform_index."id" IS '主键';

COMMENT ON COLUMN onl_cgform_index."cgform_head_id" IS '主表id';

COMMENT ON COLUMN onl_cgform_index."index_name" IS '索引名称';

COMMENT ON COLUMN onl_cgform_index."index_name_old" IS '原索引名称';

COMMENT ON COLUMN onl_cgform_index."index_field" IS '索引栏位';

COMMENT ON COLUMN onl_cgform_index."index_type" IS '索引类型';

COMMENT ON COLUMN onl_cgform_index."create_by" IS '创建人登录名称';

COMMENT ON COLUMN onl_cgform_index."create_time" IS '创建日期';

COMMENT ON COLUMN onl_cgform_index."update_by" IS '更新人登录名称';

COMMENT ON COLUMN onl_cgform_index."update_time" IS '更新日期';

COMMENT ON COLUMN onl_cgform_index."is_db_synch" IS '是否同步数据库 N未同步 Y已同步';

COMMENT ON COLUMN onl_cgform_index."del_flag" IS '是否删除 0未删除 1删除';

CREATE TABLE IF NOT EXISTS onl_cgreport_head (
  "id" varchar(36) NOT NULL,
  "code" varchar(100) NOT NULL,
  "name" varchar(100) NOT NULL,
  "cgr_sql" varchar(1000) NOT NULL,
  "return_val_field" varchar(100),
  "return_txt_field" varchar(100),
  "return_type" varchar(2) DEFAULT '1',
  "db_source" varchar(100),
  "content" varchar(1000),
  "tenant_id" integer DEFAULT 0,
  "low_app_id" varchar(32),
  "update_time" timestamp,
  "update_by" varchar(32),
  "create_time" timestamp,
  "create_by" varchar(32),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS index_onlinereport_code ON onl_cgreport_head ("code");

COMMENT ON COLUMN onl_cgreport_head."code" IS '报表编码';

COMMENT ON COLUMN onl_cgreport_head."name" IS '报表名字';

COMMENT ON COLUMN onl_cgreport_head."cgr_sql" IS '报表SQL';

COMMENT ON COLUMN onl_cgreport_head."return_val_field" IS '返回值字段';

COMMENT ON COLUMN onl_cgreport_head."return_txt_field" IS '返回文本字段';

COMMENT ON COLUMN onl_cgreport_head."return_type" IS '返回类型，单选或多选';

COMMENT ON COLUMN onl_cgreport_head."db_source" IS '动态数据源';

COMMENT ON COLUMN onl_cgreport_head."content" IS '描述';

COMMENT ON COLUMN onl_cgreport_head."tenant_id" IS '租户ID';

COMMENT ON COLUMN onl_cgreport_head."low_app_id" IS '关联的应用ID';

COMMENT ON COLUMN onl_cgreport_head."update_time" IS '修改时间';

COMMENT ON COLUMN onl_cgreport_head."update_by" IS '修改人id';

COMMENT ON COLUMN onl_cgreport_head."create_time" IS '创建时间';

COMMENT ON COLUMN onl_cgreport_head."create_by" IS '创建人id';

CREATE TABLE IF NOT EXISTS onl_cgreport_item (
  "id" varchar(36) NOT NULL,
  "cgrhead_id" varchar(36) NOT NULL,
  "field_name" varchar(36) NOT NULL,
  "field_txt" varchar(300),
  "field_width" integer,
  "field_type" varchar(10),
  "search_mode" varchar(10),
  "is_order" integer DEFAULT 0,
  "is_search" integer DEFAULT 0,
  "dict_code" varchar(500),
  "field_href" varchar(120),
  "is_show" integer DEFAULT 1,
  "order_num" integer,
  "replace_val" varchar(200),
  "is_total" varchar(2),
  "group_title" varchar(50),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_oci_cgrhead_id ON onl_cgreport_item ("cgrhead_id");

CREATE INDEX IF NOT EXISTS idx_oci_is_show ON onl_cgreport_item ("is_show");

CREATE INDEX IF NOT EXISTS idx_oci_order_num ON onl_cgreport_item ("order_num");

COMMENT ON COLUMN onl_cgreport_item."cgrhead_id" IS '报表ID';

COMMENT ON COLUMN onl_cgreport_item."field_name" IS '字段名字';

COMMENT ON COLUMN onl_cgreport_item."field_txt" IS '字段文本';

COMMENT ON COLUMN onl_cgreport_item."field_type" IS '字段类型';

COMMENT ON COLUMN onl_cgreport_item."search_mode" IS '查询模式';

COMMENT ON COLUMN onl_cgreport_item."is_order" IS '是否排序  0否,1是';

COMMENT ON COLUMN onl_cgreport_item."is_search" IS '是否查询  0否,1是';

COMMENT ON COLUMN onl_cgreport_item."dict_code" IS '字典CODE';

COMMENT ON COLUMN onl_cgreport_item."field_href" IS '字段跳转URL';

COMMENT ON COLUMN onl_cgreport_item."is_show" IS '是否显示  0否,1显示';

COMMENT ON COLUMN onl_cgreport_item."order_num" IS '排序';

COMMENT ON COLUMN onl_cgreport_item."replace_val" IS '取值表达式';

COMMENT ON COLUMN onl_cgreport_item."is_total" IS '是否合计 0否,1是（仅对数值有效）';

COMMENT ON COLUMN onl_cgreport_item."group_title" IS '分组标题';

COMMENT ON COLUMN onl_cgreport_item."create_by" IS '创建人';

COMMENT ON COLUMN onl_cgreport_item."create_time" IS '创建时间';

COMMENT ON COLUMN onl_cgreport_item."update_by" IS '修改人';

COMMENT ON COLUMN onl_cgreport_item."update_time" IS '修改时间';

CREATE TABLE IF NOT EXISTS onl_cgreport_param (
  "id" varchar(36) NOT NULL,
  "cgrhead_id" varchar(36) NOT NULL,
  "param_name" varchar(32) NOT NULL,
  "param_txt" varchar(32),
  "param_value" varchar(32),
  "order_num" integer,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_ocp_cgrhead_id ON onl_cgreport_param ("cgrhead_id");

COMMENT ON COLUMN onl_cgreport_param."cgrhead_id" IS '动态报表ID';

COMMENT ON COLUMN onl_cgreport_param."param_name" IS '参数字段';

COMMENT ON COLUMN onl_cgreport_param."param_txt" IS '参数文本';

COMMENT ON COLUMN onl_cgreport_param."param_value" IS '参数默认值';

COMMENT ON COLUMN onl_cgreport_param."order_num" IS '排序';

COMMENT ON COLUMN onl_cgreport_param."create_by" IS '创建人登录名称';

COMMENT ON COLUMN onl_cgreport_param."create_time" IS '创建日期';

COMMENT ON COLUMN onl_cgreport_param."update_by" IS '更新人登录名称';

COMMENT ON COLUMN onl_cgreport_param."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS onl_drag_comp (
  "id" varchar(32) NOT NULL,
  "parent_id" varchar(32),
  "comp_name" varchar(50),
  "comp_type" varchar(20),
  "icon" varchar(50),
  "order_num" integer,
  "type_id" integer,
  "comp_config" text,
  "status" varchar(2) DEFAULT '0',
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE onl_drag_comp IS '组件库';

COMMENT ON COLUMN onl_drag_comp."id" IS '主键';

COMMENT ON COLUMN onl_drag_comp."comp_name" IS '组件名称';

COMMENT ON COLUMN onl_drag_comp."icon" IS '图标';

COMMENT ON COLUMN onl_drag_comp."order_num" IS '排序';

COMMENT ON COLUMN onl_drag_comp."type_id" IS '组件类型';

COMMENT ON COLUMN onl_drag_comp."comp_config" IS '组件配置';

COMMENT ON COLUMN onl_drag_comp."status" IS '状态0:无效 1:有效';

COMMENT ON COLUMN onl_drag_comp."create_by" IS '创建人登录名称';

COMMENT ON COLUMN onl_drag_comp."create_time" IS '创建日期';

COMMENT ON COLUMN onl_drag_comp."update_by" IS '更新人登录名称';

COMMENT ON COLUMN onl_drag_comp."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS onl_drag_dataset_head (
  "id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "code" varchar(36),
  "parent_id" varchar(36),
  "db_source" varchar(100),
  "query_sql" varchar(5000) DEFAULT '0',
  "content" varchar(1000),
  "iz_agent" varchar(10) DEFAULT '0',
  "data_type" varchar(50),
  "api_method" varchar(10),
  "create_time" timestamp,
  "create_by" varchar(50),
  "update_time" timestamp,
  "update_by" varchar(50),
  "low_app_id" varchar(32),
  "tenant_id" integer,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN onl_drag_dataset_head."id" IS 'id';

COMMENT ON COLUMN onl_drag_dataset_head."name" IS '名称';

COMMENT ON COLUMN onl_drag_dataset_head."code" IS '编码';

COMMENT ON COLUMN onl_drag_dataset_head."parent_id" IS '父id';

COMMENT ON COLUMN onl_drag_dataset_head."db_source" IS '动态数据源';

COMMENT ON COLUMN onl_drag_dataset_head."query_sql" IS '查询数据SQL';

COMMENT ON COLUMN onl_drag_dataset_head."content" IS '描述';

COMMENT ON COLUMN onl_drag_dataset_head."iz_agent" IS 'iz_agent';

COMMENT ON COLUMN onl_drag_dataset_head."data_type" IS '数据类型';

COMMENT ON COLUMN onl_drag_dataset_head."api_method" IS 'api方法：get/post';

COMMENT ON COLUMN onl_drag_dataset_head."low_app_id" IS '应用ID';

COMMENT ON COLUMN onl_drag_dataset_head."tenant_id" IS '租户ID';

CREATE TABLE IF NOT EXISTS onl_drag_dataset_item (
  "id" varchar(32) NOT NULL,
  "head_id" varchar(36) NOT NULL,
  "field_name" varchar(36),
  "field_txt" varchar(1000),
  "field_type" varchar(10),
  "widget_type" varchar(30),
  "dict_code" varchar(500),
  "dict_table" varchar(125),
  "dict_text" varchar(125),
  "iz_show" varchar(5),
  "iz_search" varchar(10),
  "iz_total" varchar(5),
  "search_mode" varchar(10),
  "order_num" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_oddi_head_id ON onl_drag_dataset_item ("head_id");

COMMENT ON COLUMN onl_drag_dataset_item."id" IS 'id';

COMMENT ON COLUMN onl_drag_dataset_item."head_id" IS '主表ID';

COMMENT ON COLUMN onl_drag_dataset_item."field_name" IS '字段名';

COMMENT ON COLUMN onl_drag_dataset_item."field_txt" IS '字段文本';

COMMENT ON COLUMN onl_drag_dataset_item."field_type" IS '字段类型';

COMMENT ON COLUMN onl_drag_dataset_item."widget_type" IS '控件类型';

COMMENT ON COLUMN onl_drag_dataset_item."dict_code" IS '字典Code';

COMMENT ON COLUMN onl_drag_dataset_item."iz_show" IS '是否列表显示';

COMMENT ON COLUMN onl_drag_dataset_item."iz_search" IS '是否查询';

COMMENT ON COLUMN onl_drag_dataset_item."iz_total" IS '是否计算总计（仅对数值有效）';

COMMENT ON COLUMN onl_drag_dataset_item."search_mode" IS '查询模式';

COMMENT ON COLUMN onl_drag_dataset_item."order_num" IS '排序';

COMMENT ON COLUMN onl_drag_dataset_item."create_by" IS '创建人';

COMMENT ON COLUMN onl_drag_dataset_item."create_time" IS '创建时间';

COMMENT ON COLUMN onl_drag_dataset_item."update_by" IS '修改人';

COMMENT ON COLUMN onl_drag_dataset_item."update_time" IS '修改时间';

CREATE TABLE IF NOT EXISTS onl_drag_dataset_param (
  "id" varchar(36) NOT NULL,
  "head_id" varchar(36) NOT NULL,
  "param_name" varchar(32) NOT NULL,
  "param_txt" varchar(32),
  "param_value" varchar(1000),
  "order_num" integer,
  "iz_search" integer,
  "widget_type" varchar(50),
  "search_mode" integer,
  "dict_code" varchar(255),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_oddp_head_id ON onl_drag_dataset_param ("head_id");

COMMENT ON COLUMN onl_drag_dataset_param."head_id" IS '动态报表ID';

COMMENT ON COLUMN onl_drag_dataset_param."param_name" IS '参数字段';

COMMENT ON COLUMN onl_drag_dataset_param."param_txt" IS '参数文本';

COMMENT ON COLUMN onl_drag_dataset_param."param_value" IS '参数默认值';

COMMENT ON COLUMN onl_drag_dataset_param."order_num" IS '排序';

COMMENT ON COLUMN onl_drag_dataset_param."iz_search" IS '查询标识0否1是 默认0';

COMMENT ON COLUMN onl_drag_dataset_param."widget_type" IS '查询控件类型';

COMMENT ON COLUMN onl_drag_dataset_param."search_mode" IS '查询模式1简单2范围';

COMMENT ON COLUMN onl_drag_dataset_param."dict_code" IS '字典';

COMMENT ON COLUMN onl_drag_dataset_param."create_by" IS '创建人登录名称';

COMMENT ON COLUMN onl_drag_dataset_param."create_time" IS '创建日期';

COMMENT ON COLUMN onl_drag_dataset_param."update_by" IS '更新人登录名称';

COMMENT ON COLUMN onl_drag_dataset_param."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS onl_drag_page (
  "id" varchar(50) NOT NULL,
  "name" varchar(100),
  "path" varchar(100),
  "background_color" varchar(10),
  "background_image" varchar(255),
  "design_type" integer,
  "theme" varchar(10),
  "style" varchar(20),
  "cover_url" varchar(500),
  "des_json" varchar(1000),
  "template" text,
  "protection_code" varchar(32),
  "type" varchar(64),
  "iz_template" varchar(10) DEFAULT '0',
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "low_app_id" varchar(50),
  "tenant_id" integer,
  "update_count" integer DEFAULT 1,
  "visits_num" integer,
  "del_flag" integer,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE onl_drag_page IS '可视化拖拽界面';

COMMENT ON COLUMN onl_drag_page."id" IS '主键';

COMMENT ON COLUMN onl_drag_page."name" IS '界面名称';

COMMENT ON COLUMN onl_drag_page."path" IS '访问路径';

COMMENT ON COLUMN onl_drag_page."background_color" IS '背景色';

COMMENT ON COLUMN onl_drag_page."background_image" IS '背景图';

COMMENT ON COLUMN onl_drag_page."design_type" IS '设计模式(1:pc,2:手机,3:平板)';

COMMENT ON COLUMN onl_drag_page."theme" IS '主题色';

COMMENT ON COLUMN onl_drag_page."style" IS '面板主题';

COMMENT ON COLUMN onl_drag_page."cover_url" IS '封面图';

COMMENT ON COLUMN onl_drag_page."des_json" IS '仪表盘主配置JSON';

COMMENT ON COLUMN onl_drag_page."template" IS '布局json';

COMMENT ON COLUMN onl_drag_page."protection_code" IS '保护码';

COMMENT ON COLUMN onl_drag_page."type" IS '所属分类';

COMMENT ON COLUMN onl_drag_page."iz_template" IS '是否模板(1:是；0不是)';

COMMENT ON COLUMN onl_drag_page."create_by" IS '创建人登录名称';

COMMENT ON COLUMN onl_drag_page."create_time" IS '创建日期';

COMMENT ON COLUMN onl_drag_page."update_by" IS '更新人登录名称';

COMMENT ON COLUMN onl_drag_page."update_time" IS '更新日期';

COMMENT ON COLUMN onl_drag_page."low_app_id" IS '应用ID';

COMMENT ON COLUMN onl_drag_page."tenant_id" IS '租户ID';

COMMENT ON COLUMN onl_drag_page."visits_num" IS '访问次数';

COMMENT ON COLUMN onl_drag_page."del_flag" IS '删除状态( 0未删除 1已删除)';

CREATE TABLE IF NOT EXISTS onl_drag_page_comp (
  "id" varchar(32) NOT NULL,
  "parent_id" varchar(32),
  "page_id" varchar(50),
  "comp_id" varchar(32),
  "component" varchar(50),
  "config" text,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE onl_drag_page_comp IS '可视化拖拽页面组件';

COMMENT ON COLUMN onl_drag_page_comp."id" IS '主键';

COMMENT ON COLUMN onl_drag_page_comp."parent_id" IS '父组件ID';

COMMENT ON COLUMN onl_drag_page_comp."page_id" IS '界面ID';

COMMENT ON COLUMN onl_drag_page_comp."comp_id" IS '组件库ID';

COMMENT ON COLUMN onl_drag_page_comp."component" IS '组件名称';

COMMENT ON COLUMN onl_drag_page_comp."config" IS '组件配置';

COMMENT ON COLUMN onl_drag_page_comp."create_by" IS '创建人登录名称';

COMMENT ON COLUMN onl_drag_page_comp."create_time" IS '创建日期';

COMMENT ON COLUMN onl_drag_page_comp."update_by" IS '更新人登录名称';

COMMENT ON COLUMN onl_drag_page_comp."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS onl_drag_share (
  "id" varchar(32) NOT NULL,
  "drag_id" varchar(32),
  "preview_url" varchar(1000),
  "preview_lock" varchar(4),
  "last_update_time" timestamp,
  "term_of_validity" varchar(1),
  "status" varchar(1),
  "preview_lock_status" varchar(1),
  "share_token" varchar(32),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_ods_drag_id ON onl_drag_share ("drag_id");

COMMENT ON TABLE onl_drag_share IS '仪表盘预览分享表';

COMMENT ON COLUMN onl_drag_share."id" IS '主键';

COMMENT ON COLUMN onl_drag_share."drag_id" IS '在线仪表盘设计器id';

COMMENT ON COLUMN onl_drag_share."preview_url" IS '预览地址';

COMMENT ON COLUMN onl_drag_share."preview_lock" IS '密码锁';

COMMENT ON COLUMN onl_drag_share."last_update_time" IS '最后更新时间';

COMMENT ON COLUMN onl_drag_share."term_of_validity" IS '有效期(0:永久有效，1:1天，7:7天)';

COMMENT ON COLUMN onl_drag_share."status" IS '是否过期(0未过期，1已过期)';

COMMENT ON COLUMN onl_drag_share."preview_lock_status" IS '是否为密码锁(0 否,1是)';

COMMENT ON COLUMN onl_drag_share."share_token" IS '分享token';

CREATE TABLE IF NOT EXISTS onl_drag_table_relation (
  "id" varchar(50) NOT NULL,
  "aggregation_name" varchar(100),
  "aggregation_desc" varchar(100),
  "relation_forms" text,
  "filter_condition" text,
  "header_fields" text,
  "calculate_fields" text,
  "validate_info" text,
  "del_flag" smallint,
  "low_app_id" varchar(50),
  "tenant_id" integer,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_aggregation_name ON onl_drag_table_relation ("aggregation_name");

CREATE INDEX IF NOT EXISTS idx_del_flag ON onl_drag_table_relation ("del_flag");

CREATE INDEX IF NOT EXISTS idx_tenant_id ON onl_drag_table_relation ("tenant_id");

CREATE INDEX IF NOT EXISTS idx_create_by ON onl_drag_table_relation ("create_by");

COMMENT ON TABLE onl_drag_table_relation IS '仪表盘聚合表';

COMMENT ON COLUMN onl_drag_table_relation."id" IS '主键';

COMMENT ON COLUMN onl_drag_table_relation."aggregation_name" IS '聚合表名称';

COMMENT ON COLUMN onl_drag_table_relation."aggregation_desc" IS '聚合表描述';

COMMENT ON COLUMN onl_drag_table_relation."relation_forms" IS '关联表单';

COMMENT ON COLUMN onl_drag_table_relation."filter_condition" IS '过滤条件';

COMMENT ON COLUMN onl_drag_table_relation."header_fields" IS '表头字段';

COMMENT ON COLUMN onl_drag_table_relation."calculate_fields" IS '公式字段';

COMMENT ON COLUMN onl_drag_table_relation."validate_info" IS '校验信息';

COMMENT ON COLUMN onl_drag_table_relation."del_flag" IS '删除状态(0-正常,1-已删除)';

COMMENT ON COLUMN onl_drag_table_relation."low_app_id" IS '应用ID';

COMMENT ON COLUMN onl_drag_table_relation."tenant_id" IS '租户ID';

COMMENT ON COLUMN onl_drag_table_relation."create_by" IS '创建人登录名称';

COMMENT ON COLUMN onl_drag_table_relation."create_time" IS '创建日期';

COMMENT ON COLUMN onl_drag_table_relation."update_by" IS '更新人登录名称';

COMMENT ON COLUMN onl_drag_table_relation."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS onl_graphreport_head (
  "id" varchar(32) NOT NULL,
  "name" varchar(100) NOT NULL,
  "code" varchar(36) NOT NULL,
  "cgr_sql" varchar(5000) NOT NULL,
  "xaxis_field" varchar(100) NOT NULL DEFAULT '',
  "yaxis_field" varchar(100) NOT NULL DEFAULT '',
  "yaxis_text" varchar(100) NOT NULL DEFAULT '',
  "content" varchar(1000),
  "extend_js" varchar(1000),
  "graph_type" varchar(50),
  "is_combination" varchar(50) DEFAULT 'combination',
  "display_template" varchar(50),
  "data_type" varchar(50),
  "db_source" varchar(100),
  "tenant_id" integer DEFAULT 0,
  "low_app_id" varchar(32),
  "create_time" timestamp,
  "create_by" varchar(50),
  "update_time" timestamp,
  "update_by" varchar(50),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_gpreport_code ON onl_graphreport_head ("code");

COMMENT ON COLUMN onl_graphreport_head."id" IS 'id';

COMMENT ON COLUMN onl_graphreport_head."name" IS '图表名称';

COMMENT ON COLUMN onl_graphreport_head."code" IS '图表编码';

COMMENT ON COLUMN onl_graphreport_head."cgr_sql" IS '查询数据SQL';

COMMENT ON COLUMN onl_graphreport_head."xaxis_field" IS 'X轴数据字段';

COMMENT ON COLUMN onl_graphreport_head."yaxis_field" IS 'Y轴数据字段';

COMMENT ON COLUMN onl_graphreport_head."yaxis_text" IS 'y轴文字描述';

COMMENT ON COLUMN onl_graphreport_head."content" IS '描述';

COMMENT ON COLUMN onl_graphreport_head."extend_js" IS '扩展JS';

COMMENT ON COLUMN onl_graphreport_head."graph_type" IS '图表类型';

COMMENT ON COLUMN onl_graphreport_head."is_combination" IS '是否组合';

COMMENT ON COLUMN onl_graphreport_head."display_template" IS '展示模板';

COMMENT ON COLUMN onl_graphreport_head."data_type" IS '数据类型';

COMMENT ON COLUMN onl_graphreport_head."db_source" IS '动态数据源';

COMMENT ON COLUMN onl_graphreport_head."tenant_id" IS '租户ID';

COMMENT ON COLUMN onl_graphreport_head."low_app_id" IS '关联的应用ID';

CREATE TABLE IF NOT EXISTS onl_graphreport_item (
  "id" varchar(32) NOT NULL,
  "graphreport_head_id" varchar(36) NOT NULL,
  "field_name" varchar(36),
  "field_txt" varchar(1000),
  "is_show" varchar(5),
  "is_total" varchar(5),
  "search_flag" varchar(2),
  "search_mode" varchar(10),
  "dict_code" varchar(500),
  "field_href" varchar(120),
  "field_type" varchar(10),
  "order_num" integer,
  "replace_val" varchar(36),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_ogi_graphreport_head_id ON onl_graphreport_item ("graphreport_head_id");

CREATE INDEX IF NOT EXISTS idx_ogi_is_show ON onl_graphreport_item ("is_show");

COMMENT ON TABLE onl_graphreport_item IS 'jform_graphreport_item';

COMMENT ON COLUMN onl_graphreport_item."id" IS 'id';

COMMENT ON COLUMN onl_graphreport_item."graphreport_head_id" IS '主表ID';

COMMENT ON COLUMN onl_graphreport_item."field_name" IS '字段名';

COMMENT ON COLUMN onl_graphreport_item."field_txt" IS '字段文本';

COMMENT ON COLUMN onl_graphreport_item."is_show" IS '是否列表显示';

COMMENT ON COLUMN onl_graphreport_item."is_total" IS '是否计算总计（仅对数值有效）';

COMMENT ON COLUMN onl_graphreport_item."search_flag" IS '是否查询';

COMMENT ON COLUMN onl_graphreport_item."search_mode" IS '查询模式';

COMMENT ON COLUMN onl_graphreport_item."dict_code" IS '字典Code';

COMMENT ON COLUMN onl_graphreport_item."field_href" IS '字段href';

COMMENT ON COLUMN onl_graphreport_item."field_type" IS '字段类型';

COMMENT ON COLUMN onl_graphreport_item."order_num" IS '排序';

COMMENT ON COLUMN onl_graphreport_item."replace_val" IS '取值表达式';

COMMENT ON COLUMN onl_graphreport_item."create_by" IS '创建人';

COMMENT ON COLUMN onl_graphreport_item."create_time" IS '创建时间';

COMMENT ON COLUMN onl_graphreport_item."update_by" IS '修改人';

COMMENT ON COLUMN onl_graphreport_item."update_time" IS '修改时间';

CREATE TABLE IF NOT EXISTS onl_graphreport_params (
  "id" varchar(36) NOT NULL,
  "head_id" varchar(36) NOT NULL,
  "param_name" varchar(32) NOT NULL,
  "param_txt" varchar(32),
  "param_value" varchar(32),
  "order_num" integer,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS onl_graphreport_param_head_id ON onl_graphreport_params ("head_id");

COMMENT ON TABLE onl_graphreport_params IS 'Online图表：参数表';

COMMENT ON COLUMN onl_graphreport_params."head_id" IS 'Online图表ID';

COMMENT ON COLUMN onl_graphreport_params."param_name" IS '参数字段';

COMMENT ON COLUMN onl_graphreport_params."param_txt" IS '参数文本';

COMMENT ON COLUMN onl_graphreport_params."param_value" IS '参数默认值';

COMMENT ON COLUMN onl_graphreport_params."order_num" IS '排序';

COMMENT ON COLUMN onl_graphreport_params."create_by" IS '创建人登录名称';

COMMENT ON COLUMN onl_graphreport_params."create_time" IS '创建日期';

COMMENT ON COLUMN onl_graphreport_params."update_by" IS '更新人登录名称';

COMMENT ON COLUMN onl_graphreport_params."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS onl_graphreport_templet (
  "id" varchar(32) NOT NULL,
  "templet_code" varchar(200),
  "templet_name" varchar(200),
  "templet_style" varchar(20),
  "create_time" timestamp,
  "create_by" varchar(50),
  "update_time" timestamp,
  "update_by" varchar(50),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN onl_graphreport_templet."templet_name" IS '报表名称';

COMMENT ON COLUMN onl_graphreport_templet."templet_style" IS '报表风格模板（单排、双排、Tab模式、分组模式-根据配置动态展示、可自定义...）';

CREATE TABLE IF NOT EXISTS onl_graphreport_templet_item (
  "id" varchar(32) NOT NULL,
  "graphreport_templet_id" varchar(32) NOT NULL,
  "graphreport_code" varchar(100),
  "graphreport_type" varchar(10),
  "group_num" integer,
  "group_style" varchar(10),
  "group_txt" varchar(50),
  "order_num" integer,
  "is_show" varchar(1),
  "create_time" timestamp,
  "create_by" varchar(50),
  "update_time" timestamp,
  "update_by" varchar(50),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_ogti_grreport_tempid ON onl_graphreport_templet_item ("graphreport_templet_id");

COMMENT ON COLUMN onl_graphreport_templet_item."graphreport_code" IS '图表编码';

COMMENT ON COLUMN onl_graphreport_templet_item."graphreport_type" IS '图表类型（饼状图、曲线图、柱状图、数据列表等）';

COMMENT ON COLUMN onl_graphreport_templet_item."group_num" IS '组合数字，默认值0 非必填';

COMMENT ON COLUMN onl_graphreport_templet_item."group_style" IS '组合展示风格（1 卡片，2 tab）非必填';

COMMENT ON COLUMN onl_graphreport_templet_item."group_txt" IS '分组描述';

COMMENT ON COLUMN onl_graphreport_templet_item."order_num" IS '排序';

COMMENT ON COLUMN onl_graphreport_templet_item."is_show" IS '是否显示 1显示 0不显示，默认1';

CREATE TABLE IF NOT EXISTS open_api (
  "id" varchar(32) NOT NULL,
  "name" varchar(100),
  "request_method" varchar(50),
  "request_url" varchar(300),
  "white_list" text,
  "remarks" text,
  "description" varchar(255),
  "request_body" varchar(255),
  "origin_url" varchar(255),
  "status" integer,
  "del_flag" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "headers_json" text,
  "params_json" text,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE open_api IS '接口表';

COMMENT ON COLUMN open_api."name" IS '接口名称';

COMMENT ON COLUMN open_api."request_method" IS '请求方法';

COMMENT ON COLUMN open_api."request_url" IS '接口地址';

COMMENT ON COLUMN open_api."white_list" IS 'IP白名单，支持IP、CIDR、通配符，逗号或换行分隔';

COMMENT ON COLUMN open_api."remarks" IS '白名单备注说明';

COMMENT ON COLUMN open_api."description" IS '接口描述';

COMMENT ON COLUMN open_api."request_body" IS '请求体内容';

COMMENT ON COLUMN open_api."origin_url" IS '原始地址';

COMMENT ON COLUMN open_api."status" IS '状态';

COMMENT ON COLUMN open_api."del_flag" IS '删除标识';

COMMENT ON COLUMN open_api."create_by" IS '创建人';

COMMENT ON COLUMN open_api."create_time" IS '创建时间';

COMMENT ON COLUMN open_api."update_by" IS '修改人';

COMMENT ON COLUMN open_api."update_time" IS '修改时间';

COMMENT ON COLUMN open_api."headers_json" IS '请求头json';

COMMENT ON COLUMN open_api."params_json" IS '请求参数json';

CREATE TABLE IF NOT EXISTS open_api_auth (
  "id" varchar(32) NOT NULL,
  "name" varchar(100),
  "ak" varchar(255),
  "sk" varchar(255),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "system_user_id" varchar(50),
  PRIMARY KEY ("id")
);

COMMENT ON TABLE open_api_auth IS '权限表';

COMMENT ON COLUMN open_api_auth."name" IS '授权名称';

COMMENT ON COLUMN open_api_auth."ak" IS 'AK';

COMMENT ON COLUMN open_api_auth."sk" IS 'SK';

COMMENT ON COLUMN open_api_auth."create_by" IS '创建人';

COMMENT ON COLUMN open_api_auth."create_time" IS '创建时间';

COMMENT ON COLUMN open_api_auth."update_by" IS '修改人';

COMMENT ON COLUMN open_api_auth."update_time" IS '修改时间';

COMMENT ON COLUMN open_api_auth."system_user_id" IS '关联系统用户名';

CREATE TABLE IF NOT EXISTS open_api_log (
  "id" varchar(32) NOT NULL,
  "api_id" varchar(50),
  "call_auth_id" varchar(50),
  "caller_ak" varchar(100),
  "request_method" varchar(10),
  "request_path" varchar(500),
  "ip" varchar(50),
  "request_params" varchar(600),
  "request_headers" text,
  "response_code" integer,
  "error_msg" varchar(500),
  "call_time" timestamp,
  "used_time" bigint,
  "response_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE open_api_log IS '调用记录表';

COMMENT ON COLUMN open_api_log."api_id" IS '接口ID';

COMMENT ON COLUMN open_api_log."call_auth_id" IS '调用ID';

COMMENT ON COLUMN open_api_log."caller_ak" IS '调用者AK';

COMMENT ON COLUMN open_api_log."request_method" IS 'HTTP请求方式';

COMMENT ON COLUMN open_api_log."request_path" IS '请求路径';

COMMENT ON COLUMN open_api_log."ip" IS '来源IP';

COMMENT ON COLUMN open_api_log."request_params" IS '请求参数摘要（Query String）';

COMMENT ON COLUMN open_api_log."request_headers" IS '请求头信息';

COMMENT ON COLUMN open_api_log."response_code" IS '响应状态码';

COMMENT ON COLUMN open_api_log."error_msg" IS '失败原因（认证/授权异常描述）';

COMMENT ON COLUMN open_api_log."call_time" IS '调用时间';

COMMENT ON COLUMN open_api_log."used_time" IS '耗时';

COMMENT ON COLUMN open_api_log."response_time" IS '响应时间';

CREATE TABLE IF NOT EXISTS open_api_permission (
  "id" varchar(32) NOT NULL,
  "api_id" varchar(255),
  "api_auth_id" varchar(50),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE open_api_permission IS 'openapi授权';

COMMENT ON COLUMN open_api_permission."api_id" IS '接口ID';

COMMENT ON COLUMN open_api_permission."api_auth_id" IS '认证ID';

COMMENT ON COLUMN open_api_permission."create_by" IS '创建人';

COMMENT ON COLUMN open_api_permission."create_time" IS '创建时间';

COMMENT ON COLUMN open_api_permission."update_by" IS '更新人';

COMMENT ON COLUMN open_api_permission."update_time" IS '更新时间';

CREATE TABLE IF NOT EXISTS oss_file (
  "id" varchar(32) NOT NULL,
  "file_name" varchar(255),
  "url" varchar(1000),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE oss_file IS 'Oss File';

COMMENT ON COLUMN oss_file."id" IS '主键id';

COMMENT ON COLUMN oss_file."file_name" IS '文件名称';

COMMENT ON COLUMN oss_file."url" IS '文件地址';

COMMENT ON COLUMN oss_file."create_by" IS '创建人登录名称';

COMMENT ON COLUMN oss_file."create_time" IS '创建日期';

COMMENT ON COLUMN oss_file."update_by" IS '更新人登录名称';

COMMENT ON COLUMN oss_file."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS qrtz_blob_triggers (
  "sched_name" varchar(120) NOT NULL,
  "trigger_name" varchar(200) NOT NULL,
  "trigger_group" varchar(200) NOT NULL,
  "blob_data" bytea,
  PRIMARY KEY ("sched_name", "trigger_name", "trigger_group")
);

CREATE TABLE IF NOT EXISTS qrtz_calendars (
  "sched_name" varchar(120) NOT NULL,
  "calendar_name" varchar(200) NOT NULL,
  "calendar" bytea NOT NULL,
  PRIMARY KEY ("sched_name", "calendar_name")
);

CREATE TABLE IF NOT EXISTS qrtz_cron_triggers (
  "sched_name" varchar(120) NOT NULL,
  "trigger_name" varchar(200) NOT NULL,
  "trigger_group" varchar(200) NOT NULL,
  "cron_expression" varchar(200) NOT NULL,
  "time_zone_id" varchar(80),
  PRIMARY KEY ("sched_name", "trigger_name", "trigger_group")
);

CREATE TABLE IF NOT EXISTS qrtz_fired_triggers (
  "sched_name" varchar(120) NOT NULL,
  "entry_id" varchar(95) NOT NULL,
  "trigger_name" varchar(200) NOT NULL,
  "trigger_group" varchar(200) NOT NULL,
  "instance_name" varchar(200) NOT NULL,
  "fired_time" bigint NOT NULL,
  "sched_time" bigint NOT NULL,
  "priority" integer NOT NULL,
  "state" varchar(16) NOT NULL,
  "job_name" varchar(200),
  "job_group" varchar(200),
  "is_nonconcurrent" varchar(1),
  "requests_recovery" varchar(1),
  PRIMARY KEY ("sched_name", "entry_id")
);

CREATE TABLE IF NOT EXISTS qrtz_job_details (
  "sched_name" varchar(120) NOT NULL,
  "job_name" varchar(200) NOT NULL,
  "job_group" varchar(200) NOT NULL,
  "description" varchar(250),
  "job_class_name" varchar(250) NOT NULL,
  "is_durable" varchar(1) NOT NULL,
  "is_nonconcurrent" varchar(1) NOT NULL,
  "is_update_data" varchar(1) NOT NULL,
  "requests_recovery" varchar(1) NOT NULL,
  "job_data" bytea,
  PRIMARY KEY ("sched_name", "job_name", "job_group")
);

CREATE TABLE IF NOT EXISTS qrtz_locks (
  "sched_name" varchar(120) NOT NULL,
  "lock_name" varchar(40) NOT NULL,
  PRIMARY KEY ("sched_name", "lock_name")
);

CREATE TABLE IF NOT EXISTS qrtz_paused_trigger_grps (
  "sched_name" varchar(120) NOT NULL,
  "trigger_group" varchar(200) NOT NULL,
  PRIMARY KEY ("sched_name", "trigger_group")
);

CREATE TABLE IF NOT EXISTS qrtz_scheduler_state (
  "sched_name" varchar(120) NOT NULL,
  "instance_name" varchar(200) NOT NULL,
  "last_checkin_time" bigint NOT NULL,
  "checkin_interval" bigint NOT NULL,
  PRIMARY KEY ("sched_name", "instance_name")
);

CREATE TABLE IF NOT EXISTS qrtz_simple_triggers (
  "sched_name" varchar(120) NOT NULL,
  "trigger_name" varchar(200) NOT NULL,
  "trigger_group" varchar(200) NOT NULL,
  "repeat_count" bigint NOT NULL,
  "repeat_interval" bigint NOT NULL,
  "times_triggered" bigint NOT NULL,
  PRIMARY KEY ("sched_name", "trigger_name", "trigger_group")
);

CREATE TABLE IF NOT EXISTS qrtz_simprop_triggers (
  "sched_name" varchar(120) NOT NULL,
  "trigger_name" varchar(200) NOT NULL,
  "trigger_group" varchar(200) NOT NULL,
  "str_prop_1" varchar(512),
  "str_prop_2" varchar(512),
  "str_prop_3" varchar(512),
  "int_prop_1" integer,
  "int_prop_2" integer,
  "long_prop_1" bigint,
  "long_prop_2" bigint,
  "dec_prop_1" numeric(13, 4),
  "dec_prop_2" numeric(13, 4),
  "bool_prop_1" varchar(1),
  "bool_prop_2" varchar(1),
  PRIMARY KEY ("sched_name", "trigger_name", "trigger_group")
);

CREATE TABLE IF NOT EXISTS qrtz_triggers (
  "sched_name" varchar(120) NOT NULL,
  "trigger_name" varchar(200) NOT NULL,
  "trigger_group" varchar(200) NOT NULL,
  "job_name" varchar(200) NOT NULL,
  "job_group" varchar(200) NOT NULL,
  "description" varchar(250),
  "next_fire_time" bigint,
  "prev_fire_time" bigint,
  "priority" integer,
  "trigger_state" varchar(16) NOT NULL,
  "trigger_type" varchar(8) NOT NULL,
  "start_time" bigint NOT NULL,
  "end_time" bigint,
  "calendar_name" varchar(200),
  "misfire_instr" smallint,
  "job_data" bytea,
  PRIMARY KEY ("sched_name", "trigger_name", "trigger_group")
);

CREATE INDEX IF NOT EXISTS sched_name ON qrtz_triggers ("sched_name", "job_name", "job_group");

CREATE TABLE IF NOT EXISTS rep_demo_dxtj (
  "id" varchar(32) NOT NULL,
  "name" varchar(50),
  "gtime" timestamp,
  "update_by" varchar(50),
  "jphone" varchar(125),
  "birth" timestamp,
  "hukou" varchar(32),
  "laddress" varchar(125),
  "jperson" varchar(32),
  "sex" varchar(32),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN rep_demo_dxtj."id" IS '主键';

COMMENT ON COLUMN rep_demo_dxtj."name" IS '姓名';

COMMENT ON COLUMN rep_demo_dxtj."gtime" IS '雇佣日期';

COMMENT ON COLUMN rep_demo_dxtj."update_by" IS '职务';

COMMENT ON COLUMN rep_demo_dxtj."jphone" IS '家庭电话';

COMMENT ON COLUMN rep_demo_dxtj."birth" IS '出生日期';

COMMENT ON COLUMN rep_demo_dxtj."hukou" IS '户口所在地';

COMMENT ON COLUMN rep_demo_dxtj."laddress" IS '联系地址';

COMMENT ON COLUMN rep_demo_dxtj."jperson" IS '紧急联系人';

COMMENT ON COLUMN rep_demo_dxtj."sex" IS 'xingbie';

CREATE TABLE IF NOT EXISTS rep_demo_employee (
  "id" varchar(10) NOT NULL,
  "num" varchar(50),
  "name" varchar(100),
  "sex" varchar(10),
  "birthday" timestamp,
  "nation" varchar(30),
  "political" varchar(30),
  "native_place" varchar(30),
  "height" varchar(30),
  "weight" varchar(30),
  "health" varchar(30),
  "id_card" varchar(80),
  "education" varchar(30),
  "school" varchar(80),
  "major" varchar(80),
  "address" varchar(100),
  "zip_code" varchar(30),
  "email" varchar(30),
  "phone" varchar(30),
  "foreign_language" varchar(30),
  "foreign_language_level" varchar(30),
  "computer_level" varchar(30),
  "graduation_time" timestamp,
  "arrival_time" timestamp,
  "positional_titles" varchar(30),
  "education_experience" text,
  "work_experience" text,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "del_flag" smallint,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN rep_demo_employee."id" IS '主键';

COMMENT ON COLUMN rep_demo_employee."num" IS '编号';

COMMENT ON COLUMN rep_demo_employee."name" IS '姓名';

COMMENT ON COLUMN rep_demo_employee."sex" IS '性别';

COMMENT ON COLUMN rep_demo_employee."birthday" IS '出生日期';

COMMENT ON COLUMN rep_demo_employee."nation" IS '民族';

COMMENT ON COLUMN rep_demo_employee."political" IS '政治面貌';

COMMENT ON COLUMN rep_demo_employee."native_place" IS '籍贯';

COMMENT ON COLUMN rep_demo_employee."height" IS '身高';

COMMENT ON COLUMN rep_demo_employee."weight" IS '体重';

COMMENT ON COLUMN rep_demo_employee."health" IS '健康状况';

COMMENT ON COLUMN rep_demo_employee."id_card" IS '身份证号';

COMMENT ON COLUMN rep_demo_employee."education" IS '学历';

COMMENT ON COLUMN rep_demo_employee."school" IS '毕业学校';

COMMENT ON COLUMN rep_demo_employee."major" IS '专业';

COMMENT ON COLUMN rep_demo_employee."address" IS '联系地址';

COMMENT ON COLUMN rep_demo_employee."zip_code" IS '邮编';

COMMENT ON COLUMN rep_demo_employee."email" IS 'Email';

COMMENT ON COLUMN rep_demo_employee."phone" IS '手机号';

COMMENT ON COLUMN rep_demo_employee."foreign_language" IS '外语语种';

COMMENT ON COLUMN rep_demo_employee."foreign_language_level" IS '外语水平';

COMMENT ON COLUMN rep_demo_employee."computer_level" IS '计算机水平';

COMMENT ON COLUMN rep_demo_employee."graduation_time" IS '毕业时间';

COMMENT ON COLUMN rep_demo_employee."arrival_time" IS '到职时间';

COMMENT ON COLUMN rep_demo_employee."positional_titles" IS '职称';

COMMENT ON COLUMN rep_demo_employee."education_experience" IS '教育经历';

COMMENT ON COLUMN rep_demo_employee."work_experience" IS '工作经历';

COMMENT ON COLUMN rep_demo_employee."create_by" IS '创建人';

COMMENT ON COLUMN rep_demo_employee."create_time" IS '创建时间';

COMMENT ON COLUMN rep_demo_employee."update_by" IS '修改人';

COMMENT ON COLUMN rep_demo_employee."update_time" IS '修改时间';

COMMENT ON COLUMN rep_demo_employee."del_flag" IS '删除标识0-正常,1-已删除';

CREATE TABLE IF NOT EXISTS rep_demo_gongsi (
  "id" integer GENERATED BY DEFAULT AS IDENTITY NOT NULL,
  "gname" varchar(125) NOT NULL,
  "gdata" varchar(255) NOT NULL,
  "tdata" varchar(125) NOT NULL,
  "didian" varchar(255) NOT NULL,
  "zhaiyao" varchar(255) NOT NULL,
  "num" varchar(255) NOT NULL,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN rep_demo_gongsi."gname" IS '货品名称';

COMMENT ON COLUMN rep_demo_gongsi."gdata" IS '返利';

COMMENT ON COLUMN rep_demo_gongsi."tdata" IS '备注';

CREATE TABLE IF NOT EXISTS rep_demo_jianpiao (
  "id" integer GENERATED BY DEFAULT AS IDENTITY NOT NULL,
  "bnum" varchar(125) NOT NULL,
  "ftime" varchar(125) NOT NULL,
  "sfkong" varchar(125) NOT NULL,
  "kaishi" varchar(125) NOT NULL,
  "jieshu" varchar(125) NOT NULL,
  "hezairen" varchar(125) NOT NULL,
  "jpnum" varchar(125) NOT NULL,
  "shihelv" varchar(125) NOT NULL,
  "s_id" integer NOT NULL,
  PRIMARY KEY ("id")
);

CREATE TABLE IF NOT EXISTS rep_demo_order_main (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "order_code" varchar(32),
  "order_date" timestamp,
  "descc" varchar(100),
  "xiala" varchar(32),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN rep_demo_order_main."id" IS '主键';

COMMENT ON COLUMN rep_demo_order_main."create_by" IS '创建人';

COMMENT ON COLUMN rep_demo_order_main."create_time" IS '创建日期';

COMMENT ON COLUMN rep_demo_order_main."update_by" IS '更新人';

COMMENT ON COLUMN rep_demo_order_main."update_time" IS '更新日期';

COMMENT ON COLUMN rep_demo_order_main."order_code" IS '订单编码';

COMMENT ON COLUMN rep_demo_order_main."order_date" IS '下单时间';

COMMENT ON COLUMN rep_demo_order_main."descc" IS '描述';

COMMENT ON COLUMN rep_demo_order_main."xiala" IS '下拉多选';

CREATE TABLE IF NOT EXISTS rep_demo_order_product (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "product_name" varchar(32),
  "price" double precision,
  "num" integer,
  "descc" varchar(32),
  "order_fk_id" varchar(32) NOT NULL,
  "pro_type" varchar(32),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN rep_demo_order_product."id" IS '主键';

COMMENT ON COLUMN rep_demo_order_product."create_by" IS '创建人';

COMMENT ON COLUMN rep_demo_order_product."create_time" IS '创建日期';

COMMENT ON COLUMN rep_demo_order_product."update_by" IS '更新人';

COMMENT ON COLUMN rep_demo_order_product."update_time" IS '更新日期';

COMMENT ON COLUMN rep_demo_order_product."product_name" IS '产品名字';

COMMENT ON COLUMN rep_demo_order_product."price" IS '价格';

COMMENT ON COLUMN rep_demo_order_product."num" IS '数量';

COMMENT ON COLUMN rep_demo_order_product."descc" IS '描述';

COMMENT ON COLUMN rep_demo_order_product."order_fk_id" IS '订单外键ID';

COMMENT ON COLUMN rep_demo_order_product."pro_type" IS '产品类型';

CREATE TABLE IF NOT EXISTS sys_announcement (
  "id" varchar(32) NOT NULL,
  "titile" varchar(100),
  "msg_content" text,
  "start_time" timestamp,
  "end_time" timestamp,
  "sender" varchar(100),
  "priority" varchar(255),
  "msg_category" varchar(10) NOT NULL DEFAULT '2',
  "msg_type" varchar(10),
  "send_status" varchar(10),
  "send_time" timestamp,
  "cancel_time" timestamp,
  "del_flag" varchar(1),
  "bus_type" varchar(20),
  "bus_id" varchar(50),
  "open_type" varchar(20),
  "open_page" varchar(255),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "user_ids" text,
  "msg_abstract" text,
  "dt_task_id" varchar(100),
  "tenant_id" integer DEFAULT 0,
  "files" text,
  "visits_num" integer,
  "iz_top" integer DEFAULT 0,
  "iz_approval" varchar(10),
  "bpm_status" varchar(10),
  "msg_classify" varchar(255),
  "notice_type" varchar(10),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sanno_endtime ON sys_announcement ("end_time");

CREATE INDEX IF NOT EXISTS idx_sanno_start_time ON sys_announcement ("start_time");

CREATE INDEX IF NOT EXISTS idx_sanno_msg_type ON sys_announcement ("msg_type");

CREATE INDEX IF NOT EXISTS idx_sanno_send_status ON sys_announcement ("send_status");

CREATE INDEX IF NOT EXISTS idx_sanno_del_flag ON sys_announcement ("del_flag");

CREATE INDEX IF NOT EXISTS idx_sanno_tenant_id ON sys_announcement ("tenant_id");

CREATE INDEX IF NOT EXISTS idx_sanno_sender ON sys_announcement ("sender");

CREATE INDEX IF NOT EXISTS idx_sanno_create_time ON sys_announcement ("create_time");

COMMENT ON TABLE sys_announcement IS '系统通告表';

COMMENT ON COLUMN sys_announcement."titile" IS '标题';

COMMENT ON COLUMN sys_announcement."msg_content" IS '内容';

COMMENT ON COLUMN sys_announcement."start_time" IS '开始时间';

COMMENT ON COLUMN sys_announcement."end_time" IS '结束时间';

COMMENT ON COLUMN sys_announcement."sender" IS '发布人';

COMMENT ON COLUMN sys_announcement."priority" IS '优先级（L低，M中，H高）';

COMMENT ON COLUMN sys_announcement."msg_category" IS '消息类型1:通知公告2:系统消息';

COMMENT ON COLUMN sys_announcement."msg_type" IS '通告对象类型（USER:指定用户，ALL:全体用户）';

COMMENT ON COLUMN sys_announcement."send_status" IS '发布状态（0未发布，1已发布，2已撤销）';

COMMENT ON COLUMN sys_announcement."send_time" IS '发布时间';

COMMENT ON COLUMN sys_announcement."cancel_time" IS '撤销时间';

COMMENT ON COLUMN sys_announcement."del_flag" IS '删除状态（0，正常，1已删除）';

COMMENT ON COLUMN sys_announcement."bus_type" IS '业务类型(email:邮件 bpm:流程 tenant_invite:租户邀请)';

COMMENT ON COLUMN sys_announcement."bus_id" IS '业务id';

COMMENT ON COLUMN sys_announcement."open_type" IS '打开方式(组件：component 路由：url)';

COMMENT ON COLUMN sys_announcement."open_page" IS '组件/路由 地址';

COMMENT ON COLUMN sys_announcement."create_by" IS '创建人';

COMMENT ON COLUMN sys_announcement."create_time" IS '创建时间';

COMMENT ON COLUMN sys_announcement."update_by" IS '更新人';

COMMENT ON COLUMN sys_announcement."update_time" IS '更新时间';

COMMENT ON COLUMN sys_announcement."user_ids" IS '指定用户';

COMMENT ON COLUMN sys_announcement."msg_abstract" IS '摘要/扩展业务参数';

COMMENT ON COLUMN sys_announcement."dt_task_id" IS '钉钉task_id，用于撤回消息';

COMMENT ON COLUMN sys_announcement."tenant_id" IS '租户ID';

COMMENT ON COLUMN sys_announcement."files" IS '附件';

COMMENT ON COLUMN sys_announcement."visits_num" IS '访问次数';

COMMENT ON COLUMN sys_announcement."iz_top" IS '是否置顶（0:否;  1:是）';

COMMENT ON COLUMN sys_announcement."iz_approval" IS '是否审批（0否 1是）';

COMMENT ON COLUMN sys_announcement."bpm_status" IS '流程状态';

COMMENT ON COLUMN sys_announcement."msg_classify" IS '消息归类';

COMMENT ON COLUMN sys_announcement."notice_type" IS '通知类型(system:系统消息、file:知识库、flow:流程、plan:日程计划、meeting:会议)';

CREATE TABLE IF NOT EXISTS sys_announcement_send (
  "id" varchar(32) NOT NULL,
  "annt_id" varchar(32),
  "user_id" varchar(32),
  "read_flag" integer,
  "read_time" timestamp,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "star_flag" varchar(10),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sacm_annt_id ON sys_announcement_send ("annt_id");

CREATE INDEX IF NOT EXISTS idx_sacm_user_id ON sys_announcement_send ("user_id");

CREATE INDEX IF NOT EXISTS idx_sacm_read_flag ON sys_announcement_send ("read_flag");

CREATE INDEX IF NOT EXISTS idx_sacm_star_flag ON sys_announcement_send ("star_flag");

COMMENT ON TABLE sys_announcement_send IS '用户通告阅读标记表';

COMMENT ON COLUMN sys_announcement_send."annt_id" IS '通告ID';

COMMENT ON COLUMN sys_announcement_send."user_id" IS '用户id';

COMMENT ON COLUMN sys_announcement_send."read_flag" IS '阅读状态（0未读，1已读）';

COMMENT ON COLUMN sys_announcement_send."read_time" IS '阅读时间';

COMMENT ON COLUMN sys_announcement_send."create_by" IS '创建人';

COMMENT ON COLUMN sys_announcement_send."create_time" IS '创建时间';

COMMENT ON COLUMN sys_announcement_send."update_by" IS '更新人';

COMMENT ON COLUMN sys_announcement_send."update_time" IS '更新时间';

COMMENT ON COLUMN sys_announcement_send."star_flag" IS '标星状态( 1为标星 空/0没有标星)';

CREATE TABLE IF NOT EXISTS sys_category (
  "id" varchar(36) NOT NULL,
  "pid" varchar(36),
  "name" varchar(100),
  "code" varchar(100),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "has_child" varchar(3),
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS index_scg_code ON sys_category ("code");

COMMENT ON COLUMN sys_category."pid" IS '父级节点';

COMMENT ON COLUMN sys_category."name" IS '类型名称';

COMMENT ON COLUMN sys_category."code" IS '类型编码';

COMMENT ON COLUMN sys_category."create_by" IS '创建人';

COMMENT ON COLUMN sys_category."create_time" IS '创建日期';

COMMENT ON COLUMN sys_category."update_by" IS '更新人';

COMMENT ON COLUMN sys_category."update_time" IS '更新日期';

COMMENT ON COLUMN sys_category."sys_org_code" IS '所属部门';

COMMENT ON COLUMN sys_category."has_child" IS '是否有子节点';

COMMENT ON COLUMN sys_category."tenant_id" IS '租户ID';

CREATE TABLE IF NOT EXISTS sys_check_rule (
  "id" varchar(32) NOT NULL,
  "rule_name" varchar(100),
  "rule_code" varchar(100),
  "rule_json" varchar(1024),
  "rule_description" varchar(200),
  "update_by" varchar(32),
  "update_time" timestamp,
  "create_by" varchar(32),
  "create_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_scr_rule_code ON sys_check_rule ("rule_code");

COMMENT ON COLUMN sys_check_rule."id" IS '主键id';

COMMENT ON COLUMN sys_check_rule."rule_name" IS '规则名称';

COMMENT ON COLUMN sys_check_rule."rule_code" IS '规则Code';

COMMENT ON COLUMN sys_check_rule."rule_json" IS '规则JSON';

COMMENT ON COLUMN sys_check_rule."rule_description" IS '规则描述';

COMMENT ON COLUMN sys_check_rule."update_by" IS '更新人';

COMMENT ON COLUMN sys_check_rule."update_time" IS '更新时间';

COMMENT ON COLUMN sys_check_rule."create_by" IS '创建人';

COMMENT ON COLUMN sys_check_rule."create_time" IS '创建时间';

CREATE TABLE IF NOT EXISTS sys_comment (
  "id" varchar(32) NOT NULL,
  "table_name" varchar(50) NOT NULL,
  "table_data_id" varchar(32) NOT NULL,
  "from_user_id" varchar(32) NOT NULL,
  "to_user_id" varchar(32),
  "comment_id" varchar(32),
  "comment_content" varchar(255),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_table_data_id ON sys_comment ("table_name", "table_data_id");

COMMENT ON TABLE sys_comment IS '系统评论回复表';

COMMENT ON COLUMN sys_comment."table_name" IS '表名';

COMMENT ON COLUMN sys_comment."table_data_id" IS '数据id';

COMMENT ON COLUMN sys_comment."from_user_id" IS '来源用户id';

COMMENT ON COLUMN sys_comment."to_user_id" IS '发送给用户id(允许为空)';

COMMENT ON COLUMN sys_comment."comment_id" IS '评论id(允许为空，不为空时，则为回复)';

COMMENT ON COLUMN sys_comment."comment_content" IS '回复内容';

COMMENT ON COLUMN sys_comment."create_by" IS '创建人';

COMMENT ON COLUMN sys_comment."create_time" IS '创建日期';

COMMENT ON COLUMN sys_comment."update_by" IS '更新人';

COMMENT ON COLUMN sys_comment."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS sys_data_log (
  "id" varchar(32) NOT NULL,
  "create_by" varchar(32),
  "create_name" varchar(100),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "data_table" varchar(200),
  "data_id" varchar(32),
  "data_content" text,
  "data_version" integer,
  "type" varchar(20) DEFAULT 'json',
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sdl_data_table_id ON sys_data_log ("data_table", "data_id");

COMMENT ON COLUMN sys_data_log."id" IS 'id';

COMMENT ON COLUMN sys_data_log."create_by" IS '创建人登录名称';

COMMENT ON COLUMN sys_data_log."create_name" IS '创建人真实名称';

COMMENT ON COLUMN sys_data_log."create_time" IS '创建日期';

COMMENT ON COLUMN sys_data_log."update_by" IS '更新人登录名称';

COMMENT ON COLUMN sys_data_log."update_time" IS '更新日期';

COMMENT ON COLUMN sys_data_log."data_table" IS '表名';

COMMENT ON COLUMN sys_data_log."data_id" IS '数据ID';

COMMENT ON COLUMN sys_data_log."data_content" IS '数据内容';

COMMENT ON COLUMN sys_data_log."data_version" IS '版本号';

COMMENT ON COLUMN sys_data_log."type" IS '类型';

CREATE TABLE IF NOT EXISTS sys_data_source (
  "id" varchar(36) NOT NULL,
  "code" varchar(100),
  "name" varchar(100),
  "remark" varchar(200),
  "db_type" varchar(10),
  "db_driver" varchar(100),
  "db_url" varchar(500),
  "db_name" varchar(100),
  "db_username" varchar(100),
  "db_password" varchar(100),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_sdc_rule_code ON sys_data_source ("code");

COMMENT ON COLUMN sys_data_source."code" IS '数据源编码';

COMMENT ON COLUMN sys_data_source."name" IS '数据源名称';

COMMENT ON COLUMN sys_data_source."remark" IS '备注';

COMMENT ON COLUMN sys_data_source."db_type" IS '数据库类型';

COMMENT ON COLUMN sys_data_source."db_driver" IS '驱动类';

COMMENT ON COLUMN sys_data_source."db_url" IS '数据源地址';

COMMENT ON COLUMN sys_data_source."db_name" IS '数据库名称';

COMMENT ON COLUMN sys_data_source."db_username" IS '用户名';

COMMENT ON COLUMN sys_data_source."db_password" IS '密码';

COMMENT ON COLUMN sys_data_source."create_by" IS '创建人';

COMMENT ON COLUMN sys_data_source."create_time" IS '创建日期';

COMMENT ON COLUMN sys_data_source."update_by" IS '更新人';

COMMENT ON COLUMN sys_data_source."update_time" IS '更新日期';

COMMENT ON COLUMN sys_data_source."sys_org_code" IS '所属部门';

COMMENT ON COLUMN sys_data_source."tenant_id" IS '租户ID';

CREATE TABLE IF NOT EXISTS sys_depart (
  "id" varchar(32) NOT NULL,
  "parent_id" varchar(32),
  "depart_name" varchar(100) NOT NULL,
  "depart_name_en" varchar(500),
  "depart_name_abbr" varchar(500),
  "depart_order" integer DEFAULT 0,
  "description" varchar(500),
  "org_category" varchar(10) NOT NULL DEFAULT '1',
  "org_type" varchar(10),
  "org_code" varchar(64) NOT NULL,
  "mobile" varchar(32),
  "fax" varchar(32),
  "address" varchar(100),
  "memo" varchar(500),
  "status" varchar(1),
  "del_flag" varchar(1),
  "qywx_identifier" varchar(100),
  "ding_identifier" varchar(100),
  "feishu_identifier" varchar(100),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer DEFAULT 0,
  "iz_leaf" smallint DEFAULT 0,
  "position_id" varchar(32),
  "dep_post_parent_id" varchar(32),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_depart_org_code ON sys_depart ("org_code");

CREATE INDEX IF NOT EXISTS idx_sd_parent_id ON sys_depart ("parent_id");

CREATE INDEX IF NOT EXISTS idx_sd_depart_order ON sys_depart ("depart_order");

CREATE INDEX IF NOT EXISTS idx_sd_position_id ON sys_depart ("position_id");

CREATE INDEX IF NOT EXISTS idx_sd_dep_post_parent_id ON sys_depart ("dep_post_parent_id");

COMMENT ON TABLE sys_depart IS '组织机构表';

COMMENT ON COLUMN sys_depart."id" IS 'ID';

COMMENT ON COLUMN sys_depart."parent_id" IS '父机构ID';

COMMENT ON COLUMN sys_depart."depart_name" IS '机构/部门名称';

COMMENT ON COLUMN sys_depart."depart_name_en" IS '英文名';

COMMENT ON COLUMN sys_depart."depart_name_abbr" IS '缩写';

COMMENT ON COLUMN sys_depart."depart_order" IS '排序';

COMMENT ON COLUMN sys_depart."description" IS '描述';

COMMENT ON COLUMN sys_depart."org_category" IS '机构类别 1公司，2部门，3岗位，4子公司';

COMMENT ON COLUMN sys_depart."org_type" IS '树深度层级level';

COMMENT ON COLUMN sys_depart."org_code" IS '机构编码';

COMMENT ON COLUMN sys_depart."mobile" IS '手机号';

COMMENT ON COLUMN sys_depart."fax" IS '传真';

COMMENT ON COLUMN sys_depart."address" IS '地址';

COMMENT ON COLUMN sys_depart."memo" IS '备注';

COMMENT ON COLUMN sys_depart."status" IS '状态（1启用，0不启用）';

COMMENT ON COLUMN sys_depart."del_flag" IS '删除状态（0，正常，1已删除）';

COMMENT ON COLUMN sys_depart."qywx_identifier" IS '对接企业微信的ID';

COMMENT ON COLUMN sys_depart."ding_identifier" IS '对接钉钉部门的ID';

COMMENT ON COLUMN sys_depart."feishu_identifier" IS '对接飞书的部门ID';

COMMENT ON COLUMN sys_depart."create_by" IS '创建人';

COMMENT ON COLUMN sys_depart."create_time" IS '创建日期';

COMMENT ON COLUMN sys_depart."update_by" IS '更新人';

COMMENT ON COLUMN sys_depart."update_time" IS '更新日期';

COMMENT ON COLUMN sys_depart."tenant_id" IS '租户ID';

COMMENT ON COLUMN sys_depart."iz_leaf" IS '是否有叶子节点: 1是0否';

COMMENT ON COLUMN sys_depart."position_id" IS '职级id';

COMMENT ON COLUMN sys_depart."dep_post_parent_id" IS '上级岗位id';

CREATE TABLE IF NOT EXISTS sys_depart_permission (
  "id" varchar(32) NOT NULL,
  "depart_id" varchar(32),
  "permission_id" varchar(32),
  "data_rule_ids" varchar(1000),
  PRIMARY KEY ("id")
);

COMMENT ON TABLE sys_depart_permission IS '部门权限表';

COMMENT ON COLUMN sys_depart_permission."depart_id" IS '部门id';

COMMENT ON COLUMN sys_depart_permission."permission_id" IS '权限id';

COMMENT ON COLUMN sys_depart_permission."data_rule_ids" IS '数据规则id';

CREATE TABLE IF NOT EXISTS sys_depart_role (
  "id" varchar(32) NOT NULL,
  "depart_id" varchar(32),
  "role_name" varchar(200),
  "role_code" varchar(100),
  "description" varchar(255),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE sys_depart_role IS '部门角色表';

COMMENT ON COLUMN sys_depart_role."depart_id" IS '部门id';

COMMENT ON COLUMN sys_depart_role."role_name" IS '部门角色名称';

COMMENT ON COLUMN sys_depart_role."role_code" IS '部门角色编码';

COMMENT ON COLUMN sys_depart_role."description" IS '描述';

COMMENT ON COLUMN sys_depart_role."create_by" IS '创建人';

COMMENT ON COLUMN sys_depart_role."create_time" IS '创建时间';

COMMENT ON COLUMN sys_depart_role."update_by" IS '更新人';

COMMENT ON COLUMN sys_depart_role."update_time" IS '更新时间';

CREATE TABLE IF NOT EXISTS sys_depart_role_permission (
  "id" varchar(32) NOT NULL,
  "depart_id" varchar(32),
  "role_id" varchar(32),
  "permission_id" varchar(32),
  "data_rule_ids" varchar(1000),
  "operate_date" timestamp,
  "operate_ip" varchar(20),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sdrp_role_per_id ON sys_depart_role_permission ("role_id", "permission_id");

CREATE INDEX IF NOT EXISTS idx_sdrp_role_id ON sys_depart_role_permission ("role_id");

CREATE INDEX IF NOT EXISTS idx_sdrp_per_id ON sys_depart_role_permission ("permission_id");

COMMENT ON TABLE sys_depart_role_permission IS '部门角色权限表';

COMMENT ON COLUMN sys_depart_role_permission."depart_id" IS '部门id';

COMMENT ON COLUMN sys_depart_role_permission."role_id" IS '角色id';

COMMENT ON COLUMN sys_depart_role_permission."permission_id" IS '权限id';

COMMENT ON COLUMN sys_depart_role_permission."data_rule_ids" IS '数据权限ids';

COMMENT ON COLUMN sys_depart_role_permission."operate_date" IS '操作时间';

COMMENT ON COLUMN sys_depart_role_permission."operate_ip" IS '操作ip';

CREATE TABLE IF NOT EXISTS sys_depart_role_user (
  "id" varchar(32) NOT NULL,
  "user_id" varchar(32),
  "drole_id" varchar(32),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sdr_user_id ON sys_depart_role_user ("user_id");

CREATE INDEX IF NOT EXISTS idx_sdr_role_id ON sys_depart_role_user ("drole_id");

COMMENT ON TABLE sys_depart_role_user IS '部门角色用户表';

COMMENT ON COLUMN sys_depart_role_user."id" IS '主键id';

COMMENT ON COLUMN sys_depart_role_user."user_id" IS '用户id';

COMMENT ON COLUMN sys_depart_role_user."drole_id" IS '角色id';

CREATE TABLE IF NOT EXISTS sys_dict (
  "id" varchar(32) NOT NULL,
  "dict_name" varchar(100) NOT NULL,
  "dict_code" varchar(100) NOT NULL,
  "description" varchar(255),
  "del_flag" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "type" integer DEFAULT 0,
  "tenant_id" integer DEFAULT 0,
  "low_app_id" varchar(32),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_dict_code ON sys_dict ("dict_code");

CREATE INDEX IF NOT EXISTS uk_sd_tenant_id ON sys_dict ("tenant_id");

COMMENT ON COLUMN sys_dict."dict_name" IS '字典名称';

COMMENT ON COLUMN sys_dict."dict_code" IS '字典编码';

COMMENT ON COLUMN sys_dict."description" IS '描述';

COMMENT ON COLUMN sys_dict."del_flag" IS '删除状态';

COMMENT ON COLUMN sys_dict."create_by" IS '创建人';

COMMENT ON COLUMN sys_dict."create_time" IS '创建时间';

COMMENT ON COLUMN sys_dict."update_by" IS '更新人';

COMMENT ON COLUMN sys_dict."update_time" IS '更新时间';

COMMENT ON COLUMN sys_dict."type" IS '字典类型0为string,1为number';

COMMENT ON COLUMN sys_dict."tenant_id" IS '租户ID';

COMMENT ON COLUMN sys_dict."low_app_id" IS '低代码应用ID';

CREATE TABLE IF NOT EXISTS sys_dict_item (
  "id" varchar(32) NOT NULL,
  "dict_id" varchar(32),
  "item_text" varchar(100) NOT NULL,
  "item_value" varchar(100) NOT NULL,
  "item_color" varchar(10),
  "description" varchar(255),
  "sort_order" integer,
  "status" integer,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sditem_role_dict_id ON sys_dict_item ("dict_id");

CREATE INDEX IF NOT EXISTS idx_sditem_role_sort_order ON sys_dict_item ("sort_order");

CREATE INDEX IF NOT EXISTS idx_sditem_status ON sys_dict_item ("status");

CREATE INDEX IF NOT EXISTS idx_sditem_dict_val ON sys_dict_item ("dict_id", "item_value");

COMMENT ON COLUMN sys_dict_item."dict_id" IS '字典id';

COMMENT ON COLUMN sys_dict_item."item_text" IS '字典项文本';

COMMENT ON COLUMN sys_dict_item."item_value" IS '字典项值';

COMMENT ON COLUMN sys_dict_item."item_color" IS '字典项颜色';

COMMENT ON COLUMN sys_dict_item."description" IS '描述';

COMMENT ON COLUMN sys_dict_item."sort_order" IS '排序';

COMMENT ON COLUMN sys_dict_item."status" IS '状态（1启用 0不启用）';

CREATE TABLE IF NOT EXISTS sys_files (
  "id" varchar(32) NOT NULL,
  "file_name" varchar(255),
  "url" varchar(1000),
  "file_type" varchar(20),
  "store_type" varchar(20),
  "parent_id" varchar(32),
  "tenant_id" varchar(100),
  "file_size" double precision,
  "iz_folder" varchar(2),
  "iz_root_folder" varchar(2),
  "iz_star" varchar(2),
  "down_count" integer,
  "read_count" integer,
  "share_url" varchar(255),
  "share_perms" varchar(2),
  "enable_down" varchar(2),
  "enable_updat" varchar(2),
  "del_flag" varchar(2),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS index_tenant_id ON sys_files ("tenant_id");

CREATE INDEX IF NOT EXISTS index_del_flag ON sys_files ("del_flag");

COMMENT ON TABLE sys_files IS '知识库-文档管理';

COMMENT ON COLUMN sys_files."id" IS '主键id';

COMMENT ON COLUMN sys_files."file_name" IS '文件名称';

COMMENT ON COLUMN sys_files."url" IS '文件地址';

COMMENT ON COLUMN sys_files."file_type" IS '文档类型（folder:文件夹 excel:excel doc:word ppt:ppt image:图片  archive:其他文档 video:视频 pdf:pdf）';

COMMENT ON COLUMN sys_files."store_type" IS '文件上传类型(temp/本地上传(临时文件) manage/知识库)';

COMMENT ON COLUMN sys_files."parent_id" IS '父级id';

COMMENT ON COLUMN sys_files."tenant_id" IS '租户id';

COMMENT ON COLUMN sys_files."file_size" IS '文件大小（kb）';

COMMENT ON COLUMN sys_files."iz_folder" IS '是否文件夹(1：是  0：否)';

COMMENT ON COLUMN sys_files."iz_root_folder" IS '是否为1级文件夹，允许为空 (1：是 )';

COMMENT ON COLUMN sys_files."iz_star" IS '是否标星(1：是  0：否)';

COMMENT ON COLUMN sys_files."down_count" IS '下载次数';

COMMENT ON COLUMN sys_files."read_count" IS '阅读次数';

COMMENT ON COLUMN sys_files."share_url" IS '分享链接';

COMMENT ON COLUMN sys_files."share_perms" IS '分享权限(1.关闭分享 2.允许所有联系人查看 3.允许任何人查看)';

COMMENT ON COLUMN sys_files."enable_down" IS '是否允许下载(1：是  0：否)';

COMMENT ON COLUMN sys_files."enable_updat" IS '是否允许修改(1：是  0：否)';

COMMENT ON COLUMN sys_files."del_flag" IS '删除状态(0-正常,1-删除至回收站)';

COMMENT ON COLUMN sys_files."create_by" IS '创建人登录名称';

COMMENT ON COLUMN sys_files."create_time" IS '创建日期';

COMMENT ON COLUMN sys_files."update_by" IS '更新人登录名称';

COMMENT ON COLUMN sys_files."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS sys_fill_rule (
  "id" varchar(32) NOT NULL,
  "rule_name" varchar(100),
  "rule_code" varchar(100),
  "rule_class" varchar(100),
  "rule_params" varchar(200),
  "update_by" varchar(32),
  "update_time" timestamp,
  "create_by" varchar(32),
  "create_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_sfr_rule_code ON sys_fill_rule ("rule_code");

COMMENT ON COLUMN sys_fill_rule."id" IS '主键ID';

COMMENT ON COLUMN sys_fill_rule."rule_name" IS '规则名称';

COMMENT ON COLUMN sys_fill_rule."rule_code" IS '规则Code';

COMMENT ON COLUMN sys_fill_rule."rule_class" IS '规则实现类';

COMMENT ON COLUMN sys_fill_rule."rule_params" IS '规则参数';

COMMENT ON COLUMN sys_fill_rule."update_by" IS '修改人';

COMMENT ON COLUMN sys_fill_rule."update_time" IS '修改时间';

COMMENT ON COLUMN sys_fill_rule."create_by" IS '创建人';

COMMENT ON COLUMN sys_fill_rule."create_time" IS '创建时间';

CREATE TABLE IF NOT EXISTS sys_form_file (
  "id" varchar(32) NOT NULL,
  "table_name" varchar(50) NOT NULL,
  "table_data_id" varchar(32) NOT NULL,
  "file_id" varchar(32),
  "file_type" varchar(20),
  "create_by" varchar(32),
  "create_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_table_form ON sys_form_file ("table_name", "table_data_id");

CREATE INDEX IF NOT EXISTS index_file_id ON sys_form_file ("file_id");

COMMENT ON COLUMN sys_form_file."table_name" IS '表名';

COMMENT ON COLUMN sys_form_file."table_data_id" IS '数据id';

COMMENT ON COLUMN sys_form_file."file_id" IS '关联文件id';

COMMENT ON COLUMN sys_form_file."file_type" IS '文件类型(text:文本, excel:excel doc:word ppt:ppt image:图片  archive:其他文档 video:视频 pdf:pdf）)';

COMMENT ON COLUMN sys_form_file."create_by" IS '创建人登录名称';

COMMENT ON COLUMN sys_form_file."create_time" IS '创建日期';

CREATE TABLE IF NOT EXISTS sys_gateway_route (
  "id" varchar(36) NOT NULL,
  "router_id" varchar(50),
  "name" varchar(64),
  "uri" varchar(32),
  "predicates" text,
  "filters" text,
  "retryable" integer,
  "strip_prefix" integer,
  "persistable" integer,
  "show_api" integer,
  "status" integer,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "del_flag" integer,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN sys_gateway_route."router_id" IS '路由ID';

COMMENT ON COLUMN sys_gateway_route."name" IS '服务名';

COMMENT ON COLUMN sys_gateway_route."uri" IS '服务地址';

COMMENT ON COLUMN sys_gateway_route."predicates" IS '断言';

COMMENT ON COLUMN sys_gateway_route."filters" IS '过滤器';

COMMENT ON COLUMN sys_gateway_route."retryable" IS '是否重试:0-否 1-是';

COMMENT ON COLUMN sys_gateway_route."strip_prefix" IS '是否忽略前缀0-否 1-是';

COMMENT ON COLUMN sys_gateway_route."persistable" IS '是否为保留数据:0-否 1-是';

COMMENT ON COLUMN sys_gateway_route."show_api" IS '是否在接口文档中展示:0-否 1-是';

COMMENT ON COLUMN sys_gateway_route."status" IS '状态:0-无效 1-有效';

COMMENT ON COLUMN sys_gateway_route."create_by" IS '创建人';

COMMENT ON COLUMN sys_gateway_route."create_time" IS '创建日期';

COMMENT ON COLUMN sys_gateway_route."update_by" IS '更新人';

COMMENT ON COLUMN sys_gateway_route."update_time" IS '更新日期';

COMMENT ON COLUMN sys_gateway_route."sys_org_code" IS '所属部门';

COMMENT ON COLUMN sys_gateway_route."del_flag" IS '删除状态';

CREATE TABLE IF NOT EXISTS sys_log (
  "id" varchar(32) NOT NULL,
  "log_type" integer,
  "log_content" text,
  "operate_type" integer,
  "userid" varchar(32),
  "username" varchar(100),
  "ip" varchar(100),
  "method" varchar(1000),
  "request_url" varchar(255),
  "request_param" text,
  "request_type" varchar(10),
  "cost_time" bigint,
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer,
  "client_type" varchar(5),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sl_userid ON sys_log ("userid");

CREATE INDEX IF NOT EXISTS idx_sl_log_type ON sys_log ("log_type");

CREATE INDEX IF NOT EXISTS idx_sl_operate_type ON sys_log ("operate_type");

CREATE INDEX IF NOT EXISTS idx_sl_create_time ON sys_log ("create_time");

COMMENT ON TABLE sys_log IS '系统日志表';

COMMENT ON COLUMN sys_log."log_type" IS '日志类型（1登录日志，2操作日志, 3.租户操作日志）';

COMMENT ON COLUMN sys_log."log_content" IS '日志内容';

COMMENT ON COLUMN sys_log."operate_type" IS '操作类型';

COMMENT ON COLUMN sys_log."userid" IS '操作用户账号';

COMMENT ON COLUMN sys_log."username" IS '操作用户名称';

COMMENT ON COLUMN sys_log."ip" IS 'IP';

COMMENT ON COLUMN sys_log."method" IS '请求java方法';

COMMENT ON COLUMN sys_log."request_url" IS '请求路径';

COMMENT ON COLUMN sys_log."request_param" IS '请求参数';

COMMENT ON COLUMN sys_log."request_type" IS '请求类型';

COMMENT ON COLUMN sys_log."cost_time" IS '耗时';

COMMENT ON COLUMN sys_log."create_by" IS '创建人';

COMMENT ON COLUMN sys_log."create_time" IS '创建时间';

COMMENT ON COLUMN sys_log."update_by" IS '更新人';

COMMENT ON COLUMN sys_log."update_time" IS '更新时间';

COMMENT ON COLUMN sys_log."tenant_id" IS '租户ID';

COMMENT ON COLUMN sys_log."client_type" IS '客户端类型 pc:电脑端 app:手机端 h5:移动网页端';

CREATE TABLE IF NOT EXISTS sys_permission (
  "id" varchar(32) NOT NULL,
  "parent_id" varchar(32),
  "name" varchar(255),
  "url" varchar(255),
  "component" varchar(255),
  "is_route" smallint DEFAULT 1,
  "component_name" varchar(255),
  "redirect" varchar(255),
  "menu_type" integer,
  "perms" varchar(255),
  "perms_type" varchar(10) DEFAULT '0',
  "sort_no" double precision,
  "always_show" smallint,
  "icon" varchar(255),
  "is_leaf" smallint,
  "keep_alive" smallint,
  "hidden" smallint DEFAULT 0,
  "hide_tab" smallint,
  "description" varchar(255),
  "create_by" varchar(255),
  "create_time" timestamp,
  "update_by" varchar(255),
  "update_time" timestamp,
  "del_flag" integer DEFAULT 0,
  "rule_flag" integer DEFAULT 0,
  "status" varchar(2),
  "internal_or_external" smallint,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS index_menu_type ON sys_permission ("menu_type");

CREATE INDEX IF NOT EXISTS index_menu_hidden ON sys_permission ("hidden");

CREATE INDEX IF NOT EXISTS index_menu_status ON sys_permission ("status");

CREATE INDEX IF NOT EXISTS index_menu_del_flag ON sys_permission ("del_flag");

CREATE INDEX IF NOT EXISTS index_menu_url ON sys_permission ("url");

CREATE INDEX IF NOT EXISTS index_menu_sort_no ON sys_permission ("sort_no");

COMMENT ON TABLE sys_permission IS '菜单权限表';

COMMENT ON COLUMN sys_permission."id" IS '主键id';

COMMENT ON COLUMN sys_permission."parent_id" IS '父id';

COMMENT ON COLUMN sys_permission."name" IS '菜单标题';

COMMENT ON COLUMN sys_permission."url" IS '路径';

COMMENT ON COLUMN sys_permission."component" IS '组件';

COMMENT ON COLUMN sys_permission."is_route" IS '是否路由菜单: 0:不是  1:是（默认值1）';

COMMENT ON COLUMN sys_permission."component_name" IS '组件名字';

COMMENT ON COLUMN sys_permission."redirect" IS '一级菜单跳转地址';

COMMENT ON COLUMN sys_permission."menu_type" IS '菜单类型(0:一级菜单; 1:子菜单:2:按钮权限)';

COMMENT ON COLUMN sys_permission."perms" IS '菜单权限编码';

COMMENT ON COLUMN sys_permission."perms_type" IS '权限策略1显示2禁用';

COMMENT ON COLUMN sys_permission."sort_no" IS '菜单排序';

COMMENT ON COLUMN sys_permission."always_show" IS '聚合子路由: 1是0否';

COMMENT ON COLUMN sys_permission."icon" IS '菜单图标';

COMMENT ON COLUMN sys_permission."is_leaf" IS '是否叶子节点:    1是0否';

COMMENT ON COLUMN sys_permission."keep_alive" IS '是否缓存该页面:    1:是   0:不是';

COMMENT ON COLUMN sys_permission."hidden" IS '是否隐藏路由: 0否,1是';

COMMENT ON COLUMN sys_permission."hide_tab" IS '是否隐藏tab: 0否,1是';

COMMENT ON COLUMN sys_permission."description" IS '描述';

COMMENT ON COLUMN sys_permission."create_by" IS '创建人';

COMMENT ON COLUMN sys_permission."create_time" IS '创建时间';

COMMENT ON COLUMN sys_permission."update_by" IS '更新人';

COMMENT ON COLUMN sys_permission."update_time" IS '更新时间';

COMMENT ON COLUMN sys_permission."del_flag" IS '删除状态 0正常 1已删除';

COMMENT ON COLUMN sys_permission."rule_flag" IS '是否添加数据权限1是0否';

COMMENT ON COLUMN sys_permission."status" IS '按钮权限状态(0无效1有效)';

COMMENT ON COLUMN sys_permission."internal_or_external" IS '外链菜单打开方式 0/内部打开 1/外部打开';

CREATE TABLE IF NOT EXISTS sys_permission_data_rule (
  "id" varchar(32) NOT NULL,
  "permission_id" varchar(32),
  "rule_name" varchar(50),
  "rule_column" varchar(50),
  "rule_conditions" varchar(50),
  "rule_value" varchar(300),
  "status" varchar(3),
  "create_time" timestamp,
  "create_by" varchar(32),
  "update_time" timestamp,
  "update_by" varchar(32),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_spdr_permission_id ON sys_permission_data_rule ("permission_id");

COMMENT ON COLUMN sys_permission_data_rule."id" IS 'ID';

COMMENT ON COLUMN sys_permission_data_rule."permission_id" IS '菜单ID';

COMMENT ON COLUMN sys_permission_data_rule."rule_name" IS '规则名称';

COMMENT ON COLUMN sys_permission_data_rule."rule_column" IS '字段';

COMMENT ON COLUMN sys_permission_data_rule."rule_conditions" IS '条件';

COMMENT ON COLUMN sys_permission_data_rule."rule_value" IS '规则值';

COMMENT ON COLUMN sys_permission_data_rule."status" IS '权限有效状态1有0否';

COMMENT ON COLUMN sys_permission_data_rule."create_time" IS '创建时间';

COMMENT ON COLUMN sys_permission_data_rule."update_time" IS '修改时间';

COMMENT ON COLUMN sys_permission_data_rule."update_by" IS '修改人';

CREATE TABLE IF NOT EXISTS sys_position (
  "id" varchar(32) NOT NULL,
  "code" varchar(100),
  "name" varchar(100),
  "post_level" integer,
  "company_id" varchar(255),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(50),
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_code ON sys_position ("code");

COMMENT ON TABLE sys_position IS '职务级别';

COMMENT ON COLUMN sys_position."code" IS '职务编码';

COMMENT ON COLUMN sys_position."name" IS '职务级别名称';

COMMENT ON COLUMN sys_position."post_level" IS '职务等级';

COMMENT ON COLUMN sys_position."company_id" IS '公司id';

COMMENT ON COLUMN sys_position."create_by" IS '创建人';

COMMENT ON COLUMN sys_position."create_time" IS '创建时间';

COMMENT ON COLUMN sys_position."update_by" IS '修改人';

COMMENT ON COLUMN sys_position."update_time" IS '修改时间';

COMMENT ON COLUMN sys_position."sys_org_code" IS '组织机构编码';

COMMENT ON COLUMN sys_position."tenant_id" IS '租户ID';

CREATE TABLE IF NOT EXISTS sys_quartz_job (
  "id" varchar(32) NOT NULL,
  "create_by" varchar(32),
  "create_time" timestamp,
  "del_flag" integer,
  "update_by" varchar(32),
  "update_time" timestamp,
  "job_class_name" varchar(255),
  "cron_expression" varchar(255),
  "parameter" varchar(255),
  "description" varchar(255),
  "status" integer,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN sys_quartz_job."create_by" IS '创建人';

COMMENT ON COLUMN sys_quartz_job."create_time" IS '创建时间';

COMMENT ON COLUMN sys_quartz_job."del_flag" IS '删除状态';

COMMENT ON COLUMN sys_quartz_job."update_by" IS '修改人';

COMMENT ON COLUMN sys_quartz_job."update_time" IS '修改时间';

COMMENT ON COLUMN sys_quartz_job."job_class_name" IS '任务类名';

COMMENT ON COLUMN sys_quartz_job."cron_expression" IS 'cron表达式';

COMMENT ON COLUMN sys_quartz_job."parameter" IS '参数';

COMMENT ON COLUMN sys_quartz_job."description" IS '描述';

COMMENT ON COLUMN sys_quartz_job."status" IS '状态 0正常 -1停止';

CREATE TABLE IF NOT EXISTS sys_role (
  "id" varchar(32) NOT NULL,
  "role_name" varchar(200),
  "role_code" varchar(100) NOT NULL,
  "description" varchar(255),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_sys_role_role_code ON sys_role ("role_code");

CREATE INDEX IF NOT EXISTS idx_sysrole_tenant_id ON sys_role ("tenant_id");

COMMENT ON TABLE sys_role IS '角色表';

COMMENT ON COLUMN sys_role."id" IS '主键id';

COMMENT ON COLUMN sys_role."role_name" IS '角色名称';

COMMENT ON COLUMN sys_role."role_code" IS '角色编码';

COMMENT ON COLUMN sys_role."description" IS '描述';

COMMENT ON COLUMN sys_role."create_by" IS '创建人';

COMMENT ON COLUMN sys_role."create_time" IS '创建时间';

COMMENT ON COLUMN sys_role."update_by" IS '更新人';

COMMENT ON COLUMN sys_role."update_time" IS '更新时间';

COMMENT ON COLUMN sys_role."tenant_id" IS '租户ID';

CREATE TABLE IF NOT EXISTS sys_role_index (
  "id" varchar(32) NOT NULL,
  "role_code" varchar(50),
  "url" varchar(100),
  "component" varchar(255),
  "is_route" smallint DEFAULT 1,
  "priority" integer DEFAULT 0,
  "status" varchar(2) DEFAULT '0',
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "relation_type" varchar(20),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sri_role_code ON sys_role_index ("role_code");

CREATE INDEX IF NOT EXISTS idx_sri_status ON sys_role_index ("status");

CREATE INDEX IF NOT EXISTS idx_sri_priority ON sys_role_index ("priority");

COMMENT ON TABLE sys_role_index IS '角色首页表';

COMMENT ON COLUMN sys_role_index."role_code" IS '角色编码';

COMMENT ON COLUMN sys_role_index."url" IS '路由地址';

COMMENT ON COLUMN sys_role_index."component" IS '组件';

COMMENT ON COLUMN sys_role_index."is_route" IS '是否路由菜单: 0:不是  1:是（默认值1）';

COMMENT ON COLUMN sys_role_index."priority" IS '优先级';

COMMENT ON COLUMN sys_role_index."status" IS '状态0:无效 1:有效';

COMMENT ON COLUMN sys_role_index."create_by" IS '创建人登录名称';

COMMENT ON COLUMN sys_role_index."create_time" IS '创建日期';

COMMENT ON COLUMN sys_role_index."update_by" IS '更新人登录名称';

COMMENT ON COLUMN sys_role_index."update_time" IS '更新日期';

COMMENT ON COLUMN sys_role_index."sys_org_code" IS '所属部门';

COMMENT ON COLUMN sys_role_index."relation_type" IS '关联关系(ROLE:角色 USER:用户)';

CREATE TABLE IF NOT EXISTS sys_role_permission (
  "id" varchar(32) NOT NULL,
  "role_id" varchar(32),
  "permission_id" varchar(32),
  "data_rule_ids" varchar(1000),
  "operate_date" timestamp,
  "operate_ip" varchar(100),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_srp_role_per_id ON sys_role_permission ("role_id", "permission_id");

CREATE INDEX IF NOT EXISTS idx_srp_role_id ON sys_role_permission ("role_id");

CREATE INDEX IF NOT EXISTS idx_srp_permission_id ON sys_role_permission ("permission_id");

COMMENT ON TABLE sys_role_permission IS '角色权限表';

COMMENT ON COLUMN sys_role_permission."role_id" IS '角色id';

COMMENT ON COLUMN sys_role_permission."permission_id" IS '权限id';

COMMENT ON COLUMN sys_role_permission."data_rule_ids" IS '数据权限ids';

COMMENT ON COLUMN sys_role_permission."operate_date" IS '操作时间';

COMMENT ON COLUMN sys_role_permission."operate_ip" IS '操作ip';

CREATE TABLE IF NOT EXISTS sys_sms (
  "id" varchar(32) NOT NULL,
  "es_title" varchar(100),
  "es_type" varchar(50),
  "es_receiver" varchar(50),
  "es_param" varchar(1000),
  "es_content" text,
  "es_send_time" timestamp,
  "es_send_status" varchar(1),
  "es_send_num" integer,
  "es_result" varchar(255),
  "remark" varchar(500),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_ss_es_type ON sys_sms ("es_type");

CREATE INDEX IF NOT EXISTS idx_ss_es_receiver ON sys_sms ("es_receiver");

CREATE INDEX IF NOT EXISTS idx_ss_es_send_time ON sys_sms ("es_send_time");

CREATE INDEX IF NOT EXISTS idx_ss_es_send_status ON sys_sms ("es_send_status");

COMMENT ON COLUMN sys_sms."id" IS 'ID';

COMMENT ON COLUMN sys_sms."es_title" IS '消息标题';

COMMENT ON COLUMN sys_sms."es_type" IS '发送方式：参考枚举MessageTypeEnum';

COMMENT ON COLUMN sys_sms."es_receiver" IS '接收人';

COMMENT ON COLUMN sys_sms."es_param" IS '发送所需参数Json格式';

COMMENT ON COLUMN sys_sms."es_content" IS '推送内容';

COMMENT ON COLUMN sys_sms."es_send_time" IS '推送时间';

COMMENT ON COLUMN sys_sms."es_send_status" IS '推送状态 0未推送 1推送成功 2推送失败 -1失败不再发送';

COMMENT ON COLUMN sys_sms."es_send_num" IS '发送次数 超过5次不再发送';

COMMENT ON COLUMN sys_sms."es_result" IS '推送失败原因';

COMMENT ON COLUMN sys_sms."remark" IS '备注';

COMMENT ON COLUMN sys_sms."create_by" IS '创建人登录名称';

COMMENT ON COLUMN sys_sms."create_time" IS '创建日期';

COMMENT ON COLUMN sys_sms."update_by" IS '更新人登录名称';

COMMENT ON COLUMN sys_sms."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS sys_sms_template (
  "id" varchar(32) NOT NULL,
  "template_name" varchar(50),
  "template_code" varchar(32) NOT NULL,
  "template_type" varchar(1) NOT NULL,
  "template_category" varchar(10),
  "template_content" varchar(1000) NOT NULL,
  "template_test_json" varchar(1000),
  "create_time" timestamp,
  "create_by" varchar(32),
  "update_time" timestamp,
  "update_by" varchar(32),
  "use_status" varchar(1),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_sst_template_code ON sys_sms_template ("template_code");

COMMENT ON COLUMN sys_sms_template."id" IS '主键';

COMMENT ON COLUMN sys_sms_template."template_name" IS '模板标题';

COMMENT ON COLUMN sys_sms_template."template_code" IS '模板CODE';

COMMENT ON COLUMN sys_sms_template."template_type" IS '模板类型：1短信 2邮件 3微信';

COMMENT ON COLUMN sys_sms_template."template_category" IS '模版分类：notice通知公告 other其他';

COMMENT ON COLUMN sys_sms_template."template_content" IS '模板内容';

COMMENT ON COLUMN sys_sms_template."template_test_json" IS '模板测试json';

COMMENT ON COLUMN sys_sms_template."create_time" IS '创建日期';

COMMENT ON COLUMN sys_sms_template."create_by" IS '创建人登录名称';

COMMENT ON COLUMN sys_sms_template."update_time" IS '更新日期';

COMMENT ON COLUMN sys_sms_template."update_by" IS '更新人登录名称';

COMMENT ON COLUMN sys_sms_template."use_status" IS '是否使用中 1是0否';

CREATE TABLE IF NOT EXISTS sys_table_white_list (
  "id" varchar(32) NOT NULL,
  "table_name" varchar(100),
  "field_name" varchar(200),
  "status" varchar(10) DEFAULT '1',
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_sys_table_white_list_table_name ON sys_table_white_list ("table_name");

COMMENT ON TABLE sys_table_white_list IS '系统表白名单';

COMMENT ON COLUMN sys_table_white_list."id" IS '主键id';

COMMENT ON COLUMN sys_table_white_list."table_name" IS '允许的表名';

COMMENT ON COLUMN sys_table_white_list."field_name" IS '允许的字段名，多个用逗号分割';

COMMENT ON COLUMN sys_table_white_list."status" IS '状态，1=启用，0=禁用';

COMMENT ON COLUMN sys_table_white_list."create_by" IS '创建人';

COMMENT ON COLUMN sys_table_white_list."create_time" IS '创建时间';

COMMENT ON COLUMN sys_table_white_list."update_by" IS '更新人';

COMMENT ON COLUMN sys_table_white_list."update_time" IS '更新时间';

CREATE TABLE IF NOT EXISTS sys_tenant (
  "id" integer NOT NULL,
  "name" varchar(100),
  "create_time" timestamp,
  "create_by" varchar(100),
  "begin_date" timestamp,
  "end_date" timestamp,
  "status" integer,
  "trade" varchar(10),
  "company_size" varchar(10),
  "company_address" varchar(100),
  "company_logo" varchar(200),
  "house_number" varchar(10),
  "work_place" varchar(100),
  "secondary_domain" varchar(50),
  "login_bkgd_img" varchar(200),
  "position" varchar(10),
  "department" varchar(10),
  "del_flag" smallint DEFAULT 0,
  "update_by" varchar(32),
  "update_time" timestamp,
  "apply_status" integer,
  PRIMARY KEY ("id")
);

COMMENT ON TABLE sys_tenant IS '多租户信息表';

COMMENT ON COLUMN sys_tenant."id" IS '租户编码';

COMMENT ON COLUMN sys_tenant."name" IS '租户名称';

COMMENT ON COLUMN sys_tenant."create_time" IS '创建时间';

COMMENT ON COLUMN sys_tenant."create_by" IS '创建人';

COMMENT ON COLUMN sys_tenant."begin_date" IS '开始时间';

COMMENT ON COLUMN sys_tenant."end_date" IS '结束时间';

COMMENT ON COLUMN sys_tenant."status" IS '状态 1正常 0冻结';

COMMENT ON COLUMN sys_tenant."trade" IS '所属行业';

COMMENT ON COLUMN sys_tenant."company_size" IS '公司规模';

COMMENT ON COLUMN sys_tenant."company_address" IS '公司地址';

COMMENT ON COLUMN sys_tenant."company_logo" IS '公司logo';

COMMENT ON COLUMN sys_tenant."house_number" IS '门牌号';

COMMENT ON COLUMN sys_tenant."work_place" IS '工作地点';

COMMENT ON COLUMN sys_tenant."secondary_domain" IS '二级域名';

COMMENT ON COLUMN sys_tenant."login_bkgd_img" IS '登录背景图片';

COMMENT ON COLUMN sys_tenant."position" IS '职级';

COMMENT ON COLUMN sys_tenant."department" IS '部门';

COMMENT ON COLUMN sys_tenant."del_flag" IS '删除状态(0-正常,1-已删除)';

COMMENT ON COLUMN sys_tenant."update_by" IS '更新人';

COMMENT ON COLUMN sys_tenant."update_time" IS '更新时间';

COMMENT ON COLUMN sys_tenant."apply_status" IS '允许申请管理员 1允许 0不允许';

CREATE TABLE IF NOT EXISTS sys_tenant_pack (
  "id" varchar(32) NOT NULL,
  "tenant_id" integer,
  "pack_name" varchar(20),
  "status" varchar(1),
  "remarks" varchar(100),
  "create_by" varchar(32),
  "create_time" date,
  "update_by" varchar(32),
  "update_time" date,
  "pack_code" varchar(50),
  "pack_type" varchar(10) DEFAULT 'custom',
  "iz_sysn" varchar(1),
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx__stp_tenant_id_pack_code ON sys_tenant_pack ("tenant_id", "pack_code");

COMMENT ON TABLE sys_tenant_pack IS '租户产品包';

COMMENT ON COLUMN sys_tenant_pack."id" IS '主键id';

COMMENT ON COLUMN sys_tenant_pack."tenant_id" IS '租户id';

COMMENT ON COLUMN sys_tenant_pack."pack_name" IS '产品包名';

COMMENT ON COLUMN sys_tenant_pack."status" IS '开启状态(0 未开启 1开启)';

COMMENT ON COLUMN sys_tenant_pack."remarks" IS '备注';

COMMENT ON COLUMN sys_tenant_pack."create_by" IS '创建人';

COMMENT ON COLUMN sys_tenant_pack."create_time" IS '创建时间';

COMMENT ON COLUMN sys_tenant_pack."update_by" IS '更新人';

COMMENT ON COLUMN sys_tenant_pack."update_time" IS '更新时间';

COMMENT ON COLUMN sys_tenant_pack."pack_code" IS '编码,默认添加的三个管理员需要设置编码';

COMMENT ON COLUMN sys_tenant_pack."pack_type" IS '产品包类型(default 默认产品包 custom 自定义产品包)';

COMMENT ON COLUMN sys_tenant_pack."iz_sysn" IS '自动分配给用户(0否 1是)';

CREATE TABLE IF NOT EXISTS sys_tenant_pack_perms (
  "id" varchar(32) NOT NULL,
  "pack_id" varchar(32),
  "permission_id" varchar(32),
  "create_by" varchar(32),
  "create_time" date,
  "update_by" varchar(32),
  "update_time" date,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_stpp_pack_id ON sys_tenant_pack_perms ("pack_id");

COMMENT ON TABLE sys_tenant_pack_perms IS '租户产品包和菜单关系表';

COMMENT ON COLUMN sys_tenant_pack_perms."id" IS '主键编号';

COMMENT ON COLUMN sys_tenant_pack_perms."pack_id" IS '租户产品包名称';

COMMENT ON COLUMN sys_tenant_pack_perms."permission_id" IS '菜单id';

COMMENT ON COLUMN sys_tenant_pack_perms."create_by" IS '创建人';

COMMENT ON COLUMN sys_tenant_pack_perms."create_time" IS '创建时间';

COMMENT ON COLUMN sys_tenant_pack_perms."update_by" IS '更新人';

COMMENT ON COLUMN sys_tenant_pack_perms."update_time" IS '更新时间';

CREATE TABLE IF NOT EXISTS sys_tenant_pack_user (
  "id" varchar(32) NOT NULL,
  "pack_id" varchar(32),
  "user_id" varchar(32),
  "tenant_id" integer,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "status" integer,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_tpu_pack_id ON sys_tenant_pack_user ("pack_id");

CREATE INDEX IF NOT EXISTS idx_tpu_user_id ON sys_tenant_pack_user ("user_id");

CREATE INDEX IF NOT EXISTS idx_tpu_tenant_id ON sys_tenant_pack_user ("tenant_id");

CREATE INDEX IF NOT EXISTS idx_tpu_status ON sys_tenant_pack_user ("status");

COMMENT ON TABLE sys_tenant_pack_user IS '租户套餐人员表';

COMMENT ON COLUMN sys_tenant_pack_user."pack_id" IS '租户产品包ID';

COMMENT ON COLUMN sys_tenant_pack_user."user_id" IS '用户ID';

COMMENT ON COLUMN sys_tenant_pack_user."tenant_id" IS '租户ID';

COMMENT ON COLUMN sys_tenant_pack_user."create_by" IS '创建人';

COMMENT ON COLUMN sys_tenant_pack_user."create_time" IS '创建时间';

COMMENT ON COLUMN sys_tenant_pack_user."update_by" IS '更新人';

COMMENT ON COLUMN sys_tenant_pack_user."update_time" IS '更新时间';

COMMENT ON COLUMN sys_tenant_pack_user."status" IS '状态 正常状态1 申请状态0';

CREATE TABLE IF NOT EXISTS sys_third_account (
  "id" varchar(32) NOT NULL,
  "sys_user_id" varchar(32),
  "avatar" varchar(255),
  "status" smallint,
  "del_flag" smallint,
  "realname" varchar(100),
  "tenant_id" integer DEFAULT 0,
  "third_user_uuid" varchar(100),
  "third_user_id" varchar(100),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "third_type" varchar(50),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_stat_third_type_user_id ON sys_third_account ("third_type", "third_user_id");

CREATE UNIQUE INDEX IF NOT EXISTS uniq_sta_third_user_id_third_type ON sys_third_account ("third_user_id", "third_type", "tenant_id");

CREATE UNIQUE INDEX IF NOT EXISTS uniq_sta_third_user_uuid_third_type ON sys_third_account ("third_user_uuid", "third_type", "tenant_id");

CREATE INDEX IF NOT EXISTS idx_sta_sys_user_id_third_type ON sys_third_account ("sys_user_id", "third_type");

COMMENT ON COLUMN sys_third_account."id" IS '编号';

COMMENT ON COLUMN sys_third_account."sys_user_id" IS '第三方登录id';

COMMENT ON COLUMN sys_third_account."avatar" IS '头像';

COMMENT ON COLUMN sys_third_account."status" IS '状态(1-正常,2-冻结)';

COMMENT ON COLUMN sys_third_account."del_flag" IS '删除状态(0-正常,1-已删除)';

COMMENT ON COLUMN sys_third_account."realname" IS '真实姓名';

COMMENT ON COLUMN sys_third_account."tenant_id" IS '租户id';

COMMENT ON COLUMN sys_third_account."third_user_uuid" IS '第三方账号';

COMMENT ON COLUMN sys_third_account."third_user_id" IS '第三方app用户账号';

COMMENT ON COLUMN sys_third_account."create_by" IS '创建人登录名称';

COMMENT ON COLUMN sys_third_account."create_time" IS '创建日期';

COMMENT ON COLUMN sys_third_account."update_by" IS '更新人登录名称';

COMMENT ON COLUMN sys_third_account."update_time" IS '更新日期';

COMMENT ON COLUMN sys_third_account."third_type" IS '登录来源';

CREATE TABLE IF NOT EXISTS sys_third_app_config (
  "id" varchar(32) NOT NULL,
  "tenant_id" integer NOT NULL DEFAULT 0,
  "agent_id" varchar(20),
  "client_id" varchar(50),
  "client_secret" varchar(100),
  "corp_id" varchar(100),
  "third_type" varchar(20),
  "status" integer DEFAULT 1,
  "create_time" timestamp,
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_stac_tenant_id ON sys_third_app_config ("tenant_id");

CREATE INDEX IF NOT EXISTS idx_stac_third_type ON sys_third_app_config ("third_type");

COMMENT ON TABLE sys_third_app_config IS '租户第三方配置表';

COMMENT ON COLUMN sys_third_app_config."tenant_id" IS '租户id';

COMMENT ON COLUMN sys_third_app_config."agent_id" IS '钉钉/企业微信应用id';

COMMENT ON COLUMN sys_third_app_config."client_id" IS '钉钉/企业微信 应用id';

COMMENT ON COLUMN sys_third_app_config."client_secret" IS '钉钉/企业微信应用id对应的秘钥';

COMMENT ON COLUMN sys_third_app_config."corp_id" IS '钉钉企业id';

COMMENT ON COLUMN sys_third_app_config."third_type" IS '第三方类别(dingtalk 钉钉 wechat_enterprise 企业微信)';

COMMENT ON COLUMN sys_third_app_config."status" IS '是否启用(0-否,1-是)';

COMMENT ON COLUMN sys_third_app_config."create_time" IS '创建时间';

COMMENT ON COLUMN sys_third_app_config."update_time" IS '更新时间';

CREATE TABLE IF NOT EXISTS sys_ugroup (
  "id" varchar(32) NOT NULL,
  "group_name" varchar(200),
  "description" varchar(255),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "tenant_id" integer,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_su_tenant_id ON sys_ugroup ("tenant_id");

COMMENT ON TABLE sys_ugroup IS '用户组表';

COMMENT ON COLUMN sys_ugroup."id" IS '主键id';

COMMENT ON COLUMN sys_ugroup."group_name" IS '用户组名称';

COMMENT ON COLUMN sys_ugroup."description" IS '描述';

COMMENT ON COLUMN sys_ugroup."create_by" IS '创建人';

COMMENT ON COLUMN sys_ugroup."create_time" IS '创建时间';

COMMENT ON COLUMN sys_ugroup."update_by" IS '更新人';

COMMENT ON COLUMN sys_ugroup."update_time" IS '更新时间';

COMMENT ON COLUMN sys_ugroup."tenant_id" IS '租户ID';

CREATE TABLE IF NOT EXISTS sys_ugroup_user (
  "id" varchar(32) NOT NULL,
  "user_id" varchar(32),
  "group_id" varchar(32),
  "tenant_id" integer,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_suu_user_id ON sys_ugroup_user ("user_id");

CREATE INDEX IF NOT EXISTS idx_suu_group_id ON sys_ugroup_user ("group_id");

CREATE INDEX IF NOT EXISTS idx_suu_user_role_id ON sys_ugroup_user ("user_id", "group_id");

COMMENT ON TABLE sys_ugroup_user IS '用户组关系表';

COMMENT ON COLUMN sys_ugroup_user."id" IS '主键id';

COMMENT ON COLUMN sys_ugroup_user."user_id" IS '用户id';

COMMENT ON COLUMN sys_ugroup_user."group_id" IS '用户组id';

COMMENT ON COLUMN sys_ugroup_user."tenant_id" IS '租户ID';

CREATE TABLE IF NOT EXISTS sys_user (
  "id" varchar(32) NOT NULL,
  "username" varchar(100),
  "realname" varchar(100),
  "password" varchar(255),
  "salt" varchar(45),
  "avatar" varchar(255),
  "birthday" date,
  "sex" smallint,
  "email" varchar(45),
  "phone" varchar(45),
  "org_code" varchar(64),
  "status" smallint,
  "del_flag" smallint,
  "third_id" varchar(100),
  "third_type" varchar(100),
  "activiti_sync" smallint,
  "work_no" varchar(100),
  "telephone" varchar(45),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  "user_identity" smallint,
  "depart_ids" varchar(1000),
  "client_id" varchar(64),
  "login_tenant_id" integer,
  "bpm_status" varchar(2),
  "sign_enable" smallint,
  "sign" varchar(500),
  "main_dep_post_id" varchar(32),
  "position_type" varchar(32),
  "last_pwd_update_time" timestamp,
  "sort" integer,
  "iz_hide_contact" varchar(1),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS uniq_sys_user_work_no ON sys_user ("work_no");

CREATE UNIQUE INDEX IF NOT EXISTS uniq_sys_user_username ON sys_user ("username");

CREATE UNIQUE INDEX IF NOT EXISTS uniq_sys_user_phone ON sys_user ("phone");

CREATE UNIQUE INDEX IF NOT EXISTS uniq_sys_user_email ON sys_user ("email");

CREATE INDEX IF NOT EXISTS idx_su_status ON sys_user ("status");

CREATE INDEX IF NOT EXISTS idx_su_del_flag ON sys_user ("del_flag");

CREATE INDEX IF NOT EXISTS idx_su_del_username ON sys_user ("username", "del_flag");

CREATE INDEX IF NOT EXISTS idx_su_main_dep_post_id ON sys_user ("main_dep_post_id");

COMMENT ON TABLE sys_user IS '用户表';

COMMENT ON COLUMN sys_user."id" IS '主键id';

COMMENT ON COLUMN sys_user."username" IS '登录账号';

COMMENT ON COLUMN sys_user."realname" IS '真实姓名';

COMMENT ON COLUMN sys_user."password" IS '密码';

COMMENT ON COLUMN sys_user."salt" IS 'md5密码盐';

COMMENT ON COLUMN sys_user."avatar" IS '头像';

COMMENT ON COLUMN sys_user."birthday" IS '生日';

COMMENT ON COLUMN sys_user."sex" IS '性别(0-默认未知,1-男,2-女)';

COMMENT ON COLUMN sys_user."email" IS '电子邮件';

COMMENT ON COLUMN sys_user."phone" IS '电话';

COMMENT ON COLUMN sys_user."org_code" IS '登录会话的机构编码';

COMMENT ON COLUMN sys_user."status" IS '性别(1-正常,2-冻结)';

COMMENT ON COLUMN sys_user."del_flag" IS '删除状态(0-正常,1-已删除)';

COMMENT ON COLUMN sys_user."third_id" IS '第三方登录的唯一标识';

COMMENT ON COLUMN sys_user."third_type" IS '第三方类型';

COMMENT ON COLUMN sys_user."activiti_sync" IS '同步工作流引擎(1-同步,0-不同步)';

COMMENT ON COLUMN sys_user."work_no" IS '工号，唯一键';

COMMENT ON COLUMN sys_user."telephone" IS '座机号';

COMMENT ON COLUMN sys_user."create_by" IS '创建人';

COMMENT ON COLUMN sys_user."create_time" IS '创建时间';

COMMENT ON COLUMN sys_user."update_by" IS '更新人';

COMMENT ON COLUMN sys_user."update_time" IS '更新时间';

COMMENT ON COLUMN sys_user."user_identity" IS '身份（1普通成员 2上级）';

COMMENT ON COLUMN sys_user."depart_ids" IS '负责部门';

COMMENT ON COLUMN sys_user."client_id" IS '设备ID';

COMMENT ON COLUMN sys_user."login_tenant_id" IS '上次登录选择租户ID';

COMMENT ON COLUMN sys_user."bpm_status" IS '流程入职离职状态';

COMMENT ON COLUMN sys_user."sign_enable" IS '是否启用个性签名（0 否 1是）';

COMMENT ON COLUMN sys_user."sign" IS '个性签名';

COMMENT ON COLUMN sys_user."main_dep_post_id" IS '主岗位（部门岗位id）';

COMMENT ON COLUMN sys_user."position_type" IS '职务(字典)';

COMMENT ON COLUMN sys_user."last_pwd_update_time" IS '上一次修改密码的时间';

COMMENT ON COLUMN sys_user."sort" IS '排序';

COMMENT ON COLUMN sys_user."iz_hide_contact" IS '是否隐藏联系方式（0 否 1是）';

CREATE TABLE IF NOT EXISTS sys_user_dep_post (
  "id" varchar(32) NOT NULL,
  "user_id" varchar(32),
  "dep_id" varchar(32),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sudp_user_id ON sys_user_dep_post ("user_id");

CREATE INDEX IF NOT EXISTS idx_sudp_dep_id ON sys_user_dep_post ("dep_id");

CREATE INDEX IF NOT EXISTS idx_sudp_user_dep_id ON sys_user_dep_post ("user_id", "dep_id");

COMMENT ON COLUMN sys_user_dep_post."id" IS '主键';

COMMENT ON COLUMN sys_user_dep_post."user_id" IS '用户id';

COMMENT ON COLUMN sys_user_dep_post."dep_id" IS '部门岗位id';

COMMENT ON COLUMN sys_user_dep_post."create_by" IS '创建人';

COMMENT ON COLUMN sys_user_dep_post."create_time" IS '创建时间';

COMMENT ON COLUMN sys_user_dep_post."update_by" IS '更新人';

COMMENT ON COLUMN sys_user_dep_post."update_time" IS '更新时间';

CREATE TABLE IF NOT EXISTS sys_user_depart (
  "id" varchar(32) NOT NULL,
  "user_id" varchar(32),
  "dep_id" varchar(32),
  PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_sud_user_dep_id ON sys_user_depart ("user_id", "dep_id");

CREATE INDEX IF NOT EXISTS idx_sud_user_id ON sys_user_depart ("user_id");

CREATE INDEX IF NOT EXISTS idx_sud_dep_id ON sys_user_depart ("dep_id");

COMMENT ON COLUMN sys_user_depart."id" IS 'id';

COMMENT ON COLUMN sys_user_depart."user_id" IS '用户id';

COMMENT ON COLUMN sys_user_depart."dep_id" IS '部门id';

CREATE TABLE IF NOT EXISTS sys_user_position (
  "id" varchar(32) NOT NULL,
  "user_id" varchar(32),
  "position_id" varchar(32),
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sup_user_id ON sys_user_position ("user_id");

CREATE INDEX IF NOT EXISTS idx_sup_position_id ON sys_user_position ("position_id");

CREATE INDEX IF NOT EXISTS idx_sup_user_position_id ON sys_user_position ("user_id", "position_id");

COMMENT ON COLUMN sys_user_position."id" IS '主键';

COMMENT ON COLUMN sys_user_position."user_id" IS '用户id';

COMMENT ON COLUMN sys_user_position."position_id" IS '职位id';

COMMENT ON COLUMN sys_user_position."create_by" IS '创建人';

COMMENT ON COLUMN sys_user_position."create_time" IS '创建时间';

COMMENT ON COLUMN sys_user_position."update_by" IS '修改人';

COMMENT ON COLUMN sys_user_position."update_time" IS '修改时间';

CREATE TABLE IF NOT EXISTS sys_user_role (
  "id" varchar(32) NOT NULL,
  "user_id" varchar(32),
  "role_id" varchar(32),
  "tenant_id" integer DEFAULT 0,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sur_user_id ON sys_user_role ("user_id");

CREATE INDEX IF NOT EXISTS idx_sur_role_id ON sys_user_role ("role_id");

CREATE INDEX IF NOT EXISTS idx_sur_user_role_id ON sys_user_role ("user_id", "role_id");

COMMENT ON TABLE sys_user_role IS '用户角色表';

COMMENT ON COLUMN sys_user_role."id" IS '主键id';

COMMENT ON COLUMN sys_user_role."user_id" IS '用户id';

COMMENT ON COLUMN sys_user_role."role_id" IS '角色id';

COMMENT ON COLUMN sys_user_role."tenant_id" IS '租户ID';

CREATE TABLE IF NOT EXISTS sys_user_tenant (
  "id" varchar(32) NOT NULL,
  "user_id" varchar(32),
  "tenant_id" integer,
  "status" varchar(1),
  "create_by" varchar(32),
  "create_time" timestamp,
  "update_by" varchar(32),
  "update_time" timestamp,
  PRIMARY KEY ("id")
);

CREATE INDEX IF NOT EXISTS idx_sut_user_id ON sys_user_tenant ("user_id");

CREATE INDEX IF NOT EXISTS idx_sut_tenant_id ON sys_user_tenant ("tenant_id");

CREATE INDEX IF NOT EXISTS idx_sut_user_rel_tenant ON sys_user_tenant ("user_id", "tenant_id");

CREATE INDEX IF NOT EXISTS idx_sut_status ON sys_user_tenant ("status");

CREATE INDEX IF NOT EXISTS idx_sut_userid_status ON sys_user_tenant ("user_id", "status");

COMMENT ON TABLE sys_user_tenant IS '用户租户关系表';

COMMENT ON COLUMN sys_user_tenant."id" IS '主键id';

COMMENT ON COLUMN sys_user_tenant."user_id" IS '用户id';

COMMENT ON COLUMN sys_user_tenant."tenant_id" IS '租户id';

COMMENT ON COLUMN sys_user_tenant."status" IS '状态(1 正常 2 离职 3 待审核 4 拒绝 5 邀请加入)';

COMMENT ON COLUMN sys_user_tenant."create_by" IS '创建人登录名称';

COMMENT ON COLUMN sys_user_tenant."create_time" IS '创建日期';

COMMENT ON COLUMN sys_user_tenant."update_by" IS '更新人登录名称';

COMMENT ON COLUMN sys_user_tenant."update_time" IS '更新日期';

CREATE TABLE IF NOT EXISTS test_demo (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "name" varchar(200),
  "sex" varchar(32),
  "age" integer,
  "descc" varchar(500),
  "birthday" timestamp,
  "user_code" varchar(32),
  "file_kk" varchar(500),
  "top_pic" varchar(500),
  "chegnshi" varchar(300),
  "ceck" varchar(32),
  "xiamuti" varchar(100),
  "search_sel" varchar(100),
  "pop" varchar(32),
  "sel_table" varchar(32),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_demo."id" IS '主键';

COMMENT ON COLUMN test_demo."create_by" IS '创建人登录名称';

COMMENT ON COLUMN test_demo."create_time" IS '创建日期';

COMMENT ON COLUMN test_demo."update_by" IS '更新人登录名称';

COMMENT ON COLUMN test_demo."update_time" IS '更新日期';

COMMENT ON COLUMN test_demo."name" IS '用户名';

COMMENT ON COLUMN test_demo."sex" IS '性别';

COMMENT ON COLUMN test_demo."age" IS '年龄';

COMMENT ON COLUMN test_demo."descc" IS '描述';

COMMENT ON COLUMN test_demo."birthday" IS '生日';

COMMENT ON COLUMN test_demo."user_code" IS '用户编码';

COMMENT ON COLUMN test_demo."file_kk" IS '附件';

COMMENT ON COLUMN test_demo."top_pic" IS '头像';

COMMENT ON COLUMN test_demo."chegnshi" IS '城市';

COMMENT ON COLUMN test_demo."ceck" IS 'checkbox';

COMMENT ON COLUMN test_demo."xiamuti" IS '下拉多选';

COMMENT ON COLUMN test_demo."search_sel" IS '搜索下拉';

COMMENT ON COLUMN test_demo."pop" IS '弹窗';

COMMENT ON COLUMN test_demo."sel_table" IS '下拉字典表';

CREATE TABLE IF NOT EXISTS test_enhance_select (
  "id" varchar(36) NOT NULL,
  "province" varchar(100),
  "city" varchar(100),
  "area" varchar(100),
  "create_time" timestamp,
  "create_by" varchar(50),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_enhance_select."province" IS '省份';

COMMENT ON COLUMN test_enhance_select."city" IS '市';

COMMENT ON COLUMN test_enhance_select."area" IS '区';

COMMENT ON COLUMN test_enhance_select."create_time" IS '创建日期';

COMMENT ON COLUMN test_enhance_select."create_by" IS '创建人';

CREATE TABLE IF NOT EXISTS test_note (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "name" varchar(32),
  "age" integer,
  "sex" varchar(32),
  "birthday" timestamp,
  "contents" varchar(500),
  "year" date,
  "sheng" varchar(32),
  "month" date,
  "begin_time" date,
  "long_ids" bigint,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_note."id" IS '主键';

COMMENT ON COLUMN test_note."create_by" IS '创建人';

COMMENT ON COLUMN test_note."create_time" IS '创建日期';

COMMENT ON COLUMN test_note."update_by" IS '更新人';

COMMENT ON COLUMN test_note."update_time" IS '更新日期';

COMMENT ON COLUMN test_note."sys_org_code" IS '所属部门';

COMMENT ON COLUMN test_note."name" IS '用户名';

COMMENT ON COLUMN test_note."age" IS '年龄';

COMMENT ON COLUMN test_note."sex" IS '性别';

COMMENT ON COLUMN test_note."birthday" IS '生日';

COMMENT ON COLUMN test_note."contents" IS '请假原因';

COMMENT ON COLUMN test_note."year" IS '年';

COMMENT ON COLUMN test_note."sheng" IS '地区';

COMMENT ON COLUMN test_note."month" IS '月';

COMMENT ON COLUMN test_note."begin_time" IS '开始时间';

COMMENT ON COLUMN test_note."long_ids" IS '长类型';

CREATE TABLE IF NOT EXISTS test_online_link (
  "id" varchar(32) NOT NULL,
  "pid" varchar(32),
  "name" varchar(255),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_online_link."pid" IS 'pid';

COMMENT ON COLUMN test_online_link."name" IS 'name';

CREATE TABLE IF NOT EXISTS test_order_customer (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "name" varchar(32),
  "sex" varchar(32),
  "age" integer,
  "birthday" date,
  "order_id" varchar(32),
  "address" varchar(300),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_order_customer."create_by" IS '创建人';

COMMENT ON COLUMN test_order_customer."create_time" IS '创建日期';

COMMENT ON COLUMN test_order_customer."update_by" IS '更新人';

COMMENT ON COLUMN test_order_customer."update_time" IS '更新日期';

COMMENT ON COLUMN test_order_customer."sys_org_code" IS '所属部门';

COMMENT ON COLUMN test_order_customer."name" IS '客户名字';

COMMENT ON COLUMN test_order_customer."sex" IS '性别';

COMMENT ON COLUMN test_order_customer."age" IS '年龄';

COMMENT ON COLUMN test_order_customer."birthday" IS '生日';

COMMENT ON COLUMN test_order_customer."order_id" IS '订单id';

COMMENT ON COLUMN test_order_customer."address" IS '地址';

CREATE TABLE IF NOT EXISTS test_order_main (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "order_code" varchar(32),
  "order_date" timestamp,
  "descc" varchar(100),
  "xiala" varchar(32),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_order_main."id" IS '主键';

COMMENT ON COLUMN test_order_main."create_by" IS '创建人';

COMMENT ON COLUMN test_order_main."create_time" IS '创建日期';

COMMENT ON COLUMN test_order_main."update_by" IS '更新人';

COMMENT ON COLUMN test_order_main."update_time" IS '更新日期';

COMMENT ON COLUMN test_order_main."order_code" IS '订单编码';

COMMENT ON COLUMN test_order_main."order_date" IS '下单时间';

COMMENT ON COLUMN test_order_main."descc" IS '描述';

COMMENT ON COLUMN test_order_main."xiala" IS '下拉多选';

CREATE TABLE IF NOT EXISTS test_order_product (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "product_name" varchar(32),
  "price" double precision,
  "num" integer,
  "descc" varchar(32),
  "order_fk_id" varchar(32) NOT NULL,
  "pro_type" varchar(32),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_order_product."id" IS '主键';

COMMENT ON COLUMN test_order_product."create_by" IS '创建人';

COMMENT ON COLUMN test_order_product."create_time" IS '创建日期';

COMMENT ON COLUMN test_order_product."update_by" IS '更新人';

COMMENT ON COLUMN test_order_product."update_time" IS '更新日期';

COMMENT ON COLUMN test_order_product."product_name" IS '产品名字';

COMMENT ON COLUMN test_order_product."price" IS '价格';

COMMENT ON COLUMN test_order_product."num" IS '数量';

COMMENT ON COLUMN test_order_product."descc" IS '描述';

COMMENT ON COLUMN test_order_product."order_fk_id" IS '订单外键ID';

COMMENT ON COLUMN test_order_product."pro_type" IS '产品类型';

CREATE TABLE IF NOT EXISTS test_person (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sex" varchar(32),
  "name" varchar(200),
  "content" text,
  "be_date" timestamp,
  "qj_days" integer,
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_person."create_by" IS '创建人';

COMMENT ON COLUMN test_person."create_time" IS '创建日期';

COMMENT ON COLUMN test_person."update_by" IS '更新人';

COMMENT ON COLUMN test_person."update_time" IS '更新日期';

COMMENT ON COLUMN test_person."sex" IS '性别';

COMMENT ON COLUMN test_person."name" IS '用户名';

COMMENT ON COLUMN test_person."content" IS '请假原因';

COMMENT ON COLUMN test_person."be_date" IS '请假时间';

COMMENT ON COLUMN test_person."qj_days" IS '请假天数';

CREATE TABLE IF NOT EXISTS test_shoptype_tree (
  "id" varchar(36) NOT NULL,
  "create_by" varchar(50),
  "create_time" timestamp,
  "update_by" varchar(50),
  "update_time" timestamp,
  "sys_org_code" varchar(64),
  "type_name" varchar(32),
  "pic" varchar(500),
  "pid" varchar(32),
  "has_child" varchar(3),
  PRIMARY KEY ("id")
);

COMMENT ON COLUMN test_shoptype_tree."id" IS '主键';

COMMENT ON COLUMN test_shoptype_tree."create_by" IS '创建人';

COMMENT ON COLUMN test_shoptype_tree."create_time" IS '创建日期';

COMMENT ON COLUMN test_shoptype_tree."update_by" IS '更新人';

COMMENT ON COLUMN test_shoptype_tree."update_time" IS '更新日期';

COMMENT ON COLUMN test_shoptype_tree."sys_org_code" IS '所属部门';

COMMENT ON COLUMN test_shoptype_tree."type_name" IS '商品分类';

COMMENT ON COLUMN test_shoptype_tree."pic" IS '分类图片';

COMMENT ON COLUMN test_shoptype_tree."pid" IS '父级节点';

COMMENT ON COLUMN test_shoptype_tree."has_child" IS '是否有子节点';

COMMIT;
