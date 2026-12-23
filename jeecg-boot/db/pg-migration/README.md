# JeecgBoot 迁移到 PostgreSQL 操作手册

把业务库从 MySQL 迁到 PostgreSQL 的完整流程。目标：业务库独立成一个 PG database，
与向量库（`jeecg_pgvector`）分开，共用同一个 PG 实例。

---

## 一、迁移前状态

| 项 | 现状 |
|---|---|
| 业务库 | MySQL 8.0，`39.108.227.95:3306/jeecg-boot` |
| 向量库 | PostgreSQL + pgvector，`jeecg_pgvector` |
| 建表脚本 | `jeecgboot-mysql-5.7.sql`（143 张表） |
| 额外表 | 5 张有 SQL 记录的（`airag_chat_history`、`airag_chat_retrieval`、`airag_chat_retrieval_chunk`、`airag_textbook_session`、`airag_textbook_message`）+ 9 张代码运行时建的 |
| Flyway | **已关闭**（`enabled: false`，且 dev 排除了自动配置），数据靠手工脚本管理 |

以下清单按仓库里的 SQL 和 Java 建表代码整理，不是现有 MySQL 库的结构快照。导入数据前应核对源库实际的表、列、键和默认值。

---

## 二、产物说明

| 文件 | 用途 |
|---|---|
| `convert_mysql_to_pg.py` | MySQL DDL → PG DDL 转换器（可复现，改规则重跑即可） |
| `01_schema.sql` | 由官方脚本转换出的 **143 张表** PG 建表语句（主键也会在 PG 中产生索引） |
| `02_extra_tables.sql` | 额外的 **5 张自定义表**（有 SQL 脚本记录的） |
| `03_textbook_runtime_tables.sql` | **9 张教材运行时表**（代码自动建的，SQL 脚本里没有） |
| `../textbook-content-pg-schema.sql` | **11 张教材内容/图谱/审核表** + `review_latest` 视图（建在业务库） |
| `04_move_textbook_content.sh` | 把这 11 张表从向量库搬到业务库的导出/导入/核对脚本 |
| `export_data.py` | 从现有 MySQL 导出业务数据（COPY 格式） |
| `application-datasource-postgresql.snippet.yml` | 切换数据源用的配置片段 |

### 教材内容表已从向量库迁到业务库

`textbook_books`、`content_documents`、`content_document_versions`、`graph_*`（5 张）、
`review_records`、`review_notices`、`book_review_assignments` 原先和向量表一起建在
`jeecg_pgvector`。它们属于业务数据，现已改为落在业务库（`jeecg_clean`），代码侧
`TextbookPgClient` 走 Spring 主数据源访问。迁移完成后向量库只剩 `embeddings` 系列表。

搬库步骤见 `04_move_textbook_content.sh` 文件头：export → schema → import → verify → drop。

### 建表脚本分三个文件的原因

项目里的表有三个来源，必须分开处理，否则会漏：

| 来源 | 数量 | 落地脚本 |
|---|---|---|
| 官方 `jeecgboot-mysql-5.7.sql` | 143 | `01_schema.sql` |
| 你自己的 Flyway 增量脚本 + `db/*.sql` 建的表 | 5 | `02_extra_tables.sql` |
| **代码里运行时建的表**（`TextbookImportService.createSchema()`） | 9 | `03_textbook_runtime_tables.sql` |

第三类最容易被忽略：这些表没有任何 `.sql` 文件记录，
是首次执行教材导入时由 Java 代码 `CREATE TABLE IF NOT EXISTS` 建出来的。
如果只用前两个脚本建库，这 9 张表要等到第一次导入教材才会出现，
迁移已有数据时会因为"表不存在"失败。

**总计：143 + 5 + 9 = 157 张表**

---

## 三、执行步骤

### 步骤 1：新建 PG 数据库

```bash
psql -h pgm-wz9f41sh9gtz7a0v7o.pg.rds.aliyuncs.com -U jeecg_pg -d postgres
```

```sql
CREATE DATABASE jeecg_boot WITH ENCODING 'UTF8' TEMPLATE template0;
```

> 向量库 `jeecg_pgvector` 完全不动。

### 步骤 2：建表

仅对已确认的新业务库执行，不要在向量库执行。若之前的建表事务失败并提示 `25P02`，在同一连接执行 `ROLLBACK;` 后再操作。每份脚本单独提交：失败的事务不会留下该事务前半段的表，先前成功提交的脚本不受影响。已有旧表时 `IF NOT EXISTS` 不会补主键、改列或修复历史结构，先核对差异，不要删库重试。

```bash
cd jeecg-boot/db/pg-migration

# PGHOST、PGUSER 预先指向正确的实例和账号；凭证不写入命令行。
psql -X -d jeecg_boot -v ON_ERROR_STOP=1 \
  -f 01_schema.sql -f 02_extra_tables.sql -f 03_textbook_runtime_tables.sql
```

验证：

```sql
SELECT count(*) FROM information_schema.tables
WHERE table_schema = 'public' AND table_type = 'BASE TABLE';
-- 期望：157（143 + 5 + 9）
```

表数只检查空库建表数量，不证明约束或数据已迁全。可在本目录运行 `python3 -B -m unittest -v test_convert_mysql_to_pg`，将 `01`、`02` 的列、主键及显式索引列序与仓库中的 MySQL 原文对照；该检查不包括外键。当前转换器没有输出源脚本的 Quartz 外键，使用定时任务前需单独核对。

### 步骤 3：导出 MySQL 数据

`export_data.py` 默认只导系统必需表，加 `--with-optional` 连业务数据一起导。

```bash
# 先安装驱动
python3 -m venv /tmp/pgmig_venv
/tmp/pgmig_venv/bin/pip install pymysql

# 只导系统配置（用户/角色/菜单/字典/部门/AI 配置）
/tmp/pgmig_venv/bin/python export_data.py 03_data_core.sql

# 或：连业务数据（对话历史、教材、附件、公告）一起导
/tmp/pgmig_venv/bin/python export_data.py 03_data_all.sql --with-optional
```

脚本会打印每张表的行数，便于核对。

> 修改脚本顶部的 `MYSQL_CONFIG` 为你的实际账号密码。

### 步骤 4：导入 PG

```bash
psql -h <host> -U <user> -d jeecg_boot -v ON_ERROR_STOP=1 -f 03_data_core.sql
```

验证：

```sql
SELECT count(*) FROM sys_user;
SELECT count(*) FROM sys_permission;
SELECT count(*) FROM sys_dict_item;
SELECT count(*) FROM airag_app;
```

与 MySQL 侧数字对比，一致才算成功。

### 步骤 5：切换数据源

把 `application-datasource-postgresql.snippet.yml` 里的 `spring.datasource` 段
替换到 `jeecg-module-system/jeecg-system-start/src/main/resources/application-dev.yml`。

**必须保留 `stringtype=unspecified`**，否则大量类型转换报错。

### 步骤 6：启动验证

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
cd jeecg-boot/jeecg-module-system/jeecg-system-start
mvn spring-boot:run
```

---

## 四、已完成/未完成清单

### ✅ 已完成

- DDL 转换器（143 张表，零警告）+ 5 张自定义表 + 9 张运行时表，共 **157 张**
- 数据导出脚本（COPY 格式，自动转义）
- 数据源配置片段
- **代码方言适配**：`TextbookImportService.java`
  - `GET_LOCK` / `RELEASE_LOCK` → PG 咨询锁 `pg_try_advisory_lock`
  - `ON DUPLICATE KEY UPDATE ... VALUES()` → `ON CONFLICT ... EXCLUDED`
  - `information_schema.statistics` → `pg_indexes`
  - 建表 DDL 双向言分支（`LONGTEXT`→`text`、`JSON`→`jsonb`、`AUTO_INCREMENT`→`IDENTITY`）
  - 与 MySQL 共存：按连接元数据自动探测，**同一份代码可跑两种库**
- 编译验证通过（JDK 17）

### ⬜ 需要你在本地执行

- [ ] 新建 PG database
- [ ] 执行 `01_schema.sql` + `02_extra_tables.sql` + `03_textbook_runtime_tables.sql`
- [ ] 运行 `export_data.py` 导出数据
- [ ] 执行数据导入
- [ ] 切换配置并启动验证

> 数据导出与导入必须在**能访问数据库的机器**上做，沙箱环境无外网权限。

---

## 五、回归测试重点

| 功能 | 关注点 |
|---|---|
| 登录 / 用户管理 | `sys_user` 主键、`del_flag` 状态 |
| 菜单 / 按钮权限 | `sys_permission` 树形、`sys_role_permission` |
| 字典翻译 | `sys_dict` / `sys_dict_item`，PG 下大小写 |
| 部门 / 角色 | `sys_depart` 树形、`sys_depart_role_*` |
| AI 应用 / 知识库 | `airag_app`、`airag_knowledge` |
| 教材导入 | 重点！`TextbookImportService` 的建表、锁、upsert 全走 PG 分支 |
| 对话历史 | `airag_chat_history` |
| 文件上传 | `oss_file` 的 blob 字段（已转成 `bytea`） |
| 定时任务 | Quartz `qrtz_*` 表，若启用需换 PG 版建表脚本 |

---

## 六、注意事项

0. **转换器已修复的三个坑（如果你自己改脚本，注意别退回去）**

   | 现象 | 原因 | 处理 |
   |---|---|---|
   | `cannot use column reference in DEFAULT expression` | MySQL 的 `DEFAULT NULL COMMENT '...'` 剥离注释后残留 `COMMENT` 被当成默认值 | 默认值只接受字符串/数字/`CURRENT_TIMESTAMP`，其余一律丢弃 |
   | 索引列名变成 `source_comment(320` | MySQL 前缀索引 `` `col`(320) `` 让正则 `\(([^)]*)\)` 提前截断 | 改用括号配平的 `extract_parenthesized()` |
   | Quartz 表列名全大写导致查询找不到列 | PG 把未加引号标识符折叠成小写，`"SCHED_NAME"` 与 `sched_name` 是两个列 | 所有标识符统一转小写输出 |

1. **`tinyint(1)` 转成了 `smallint`，不是 `boolean`**
  因为 JeecgBoot 实体里这些字段普遍是 `Integer`。若用 `boolean`，
  MyBatis 映射会抛类型异常。

2. **`ON UPDATE CURRENT_TIMESTAMP` 已丢弃**
   PG 没有这个语法，只有 2 处（`airag_ext_data`、`airag_prompts` 的 `update_time`）。
   框架里 `update_time` 基本由代码写入，影响很小。若要严格保证，
   需另加触发器（本项目暂无此需求）。

3. **Quartz 表**
   `qrtz_*` 系列是官方脚本带的 MySQL 版。若项目启用了定时任务持久化，
   需从 Quartz 官方发行包换成 PG 建表脚本。

4. **Flyway 保持关闭**
   当前 `flyway-core` 版本是 7.15.0，与 Spring Boot 4 不兼容，
   dev 里已排除自动配置。迁移后继续保持关闭，手工管理 DDL。

5. **向量表不动**
   向量库是独立连接（`jeecg.ai-rag.embed-store`），
   仍是 `jeecg_pgvector` 库的 `embeddings` 表，与业务库完全解耦。
