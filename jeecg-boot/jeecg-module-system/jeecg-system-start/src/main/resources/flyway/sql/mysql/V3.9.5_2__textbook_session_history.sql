-- 教材 AI 会话历史：会话表保存归属、进行中轮次与统计，消息表保存每轮问答。
-- 会话 ID 由业务侧自定义传入（也可由服务端生成），因此主键不使用自增。
-- 所有 ID 列一律 utf8mb4_bin：ID 是业务字符串，大小写敏感，避免 Java、缓存、SQL 三处对同一 ID 产生歧义。
-- 时间列用 datetime(3)：轮次截止时间要与 NOW(3) 比较，秒级精度会让存活时间判断不准。
-- 消息表用 (session_id, turn_id, role) 唯一键保证请求幂等；轮次/消息序号另设唯一键保证顺序，
-- 工具调用轨迹写进 metadata_json，不额外占轮次。
-- 两张表建在连接的默认库里（jeecg-boot），和平台基础表同库，因此表名不带任何库名前缀：
-- 应用账号本来就有 jeecg-boot 库的权限，不需要额外建库，也不需要额外授权。
--
-- 本项目的 Flyway 默认关闭（application-dev.yml 里 spring.flyway.enabled=false，且排除了
-- FlywayAutoConfiguration），这份脚本不会自动执行，需要手工到 MySQL 里跑：
-- 直接连到 jeecg-boot 库执行下面两条建表语句即可。

CREATE TABLE IF NOT EXISTS `airag_textbook_session` (
  `id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '会话ID，业务侧自定义或服务端生成',
  `user_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '业务侧用户标识，参与归属匹配（内部调试入口只校验归属，不作为身份凭证）',
  `app_id` varchar(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '教材Agent应用ID',
  `knowledge_id` varchar(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '教材知识库ID',
  `title` varchar(200) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT '会话标题，默认取首轮问题',
  `turn_count` int NOT NULL DEFAULT 0 COMMENT '已开启的轮次数量，含失败轮次',
  `last_active_time` datetime(3) NULL DEFAULT NULL COMMENT '最后活跃时间',
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL DEFAULT 'active' COMMENT '会话状态：active进行中 / archived已归档',
  `active_turn_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NULL DEFAULT NULL COMMENT '正在进行中的轮次ID，为空表示没有进行中的轮次',
  `active_until` datetime(3) NULL DEFAULT NULL COMMENT '进行中轮次的截止时间，由数据库时间计算',
  `context_version` int NOT NULL DEFAULT 0 COMMENT '上下文快照版本，每次轮次收尾/超时收尾/删除 +1，Redis 缓存 key 带该版本',
  `del_flag` tinyint(1) NOT NULL DEFAULT 0 COMMENT '删除标记：0正常 1已删除（逻辑删除后消息保留）',
  `create_by` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT '创建人',
  `create_time` datetime(3) NULL DEFAULT NULL COMMENT '创建时间',
  `update_by` varchar(50) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL DEFAULT NULL COMMENT '更新人',
  `update_time` datetime(3) NULL DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_textbook_session_user` (`user_id`, `last_active_time`) USING BTREE,
  KEY `idx_textbook_session_knowledge` (`knowledge_id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci ROW_FORMAT = Dynamic COMMENT = '教材AI会话';

CREATE TABLE IF NOT EXISTS `airag_textbook_message` (
  `id` varchar(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '消息ID，服务端生成的雪花ID',
  `session_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '所属会话ID',
  `turn_id` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '轮次ID，即业务侧 requestId，同一轮的提问与回答共用',
  `turn_index` int NOT NULL COMMENT '会话内轮次序号，从1开始',
  `seq` int NOT NULL COMMENT '会话内消息序号：用户为2n-1，助手为2n',
  `role` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL COMMENT '角色：user / assistant',
  `content` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT '消息正文；超时补写的失败占位为空串',
  `status` varchar(16) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL DEFAULT 'completed' COMMENT '状态：completed完成 / failed失败 / aborted超时未完成由服务端收尾',
  `metadata_json` mediumtext CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NULL COMMENT '意图、工具调用轨迹与失败原因',
  `create_time` datetime(3) NULL DEFAULT NULL COMMENT '创建时间',
  `update_time` datetime(3) NULL DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_textbook_message_request` (`session_id`, `turn_id`, `role`) USING BTREE,
  UNIQUE KEY `uk_textbook_message_turn` (`session_id`, `turn_index`, `role`) USING BTREE,
  UNIQUE KEY `uk_textbook_message_seq` (`session_id`, `seq`) USING BTREE,
  KEY `idx_textbook_message_session` (`session_id`, `turn_index`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci ROW_FORMAT = Dynamic COMMENT = '教材AI会话消息';
