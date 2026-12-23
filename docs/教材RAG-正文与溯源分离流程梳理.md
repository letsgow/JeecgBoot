# 教材 RAG：块 JSON 入口、版本存储、分片溯源与召回

> 更新日期：2026-12-02（2026-11-20 初稿梳理块 JSON 与溯源分离方案；2026-12-02 补充「教材资源管理」模块相关的 MySQL / PostgreSQL 数据库详细改动说明）。
>
> **本次编辑仅补充文档，不修改业务代码，也不直接执行线上数据库迁移。**块 JSON 迁移脚本（`jeecg-boot/db/textbook-block-json-migration.sql`）与教材资源管理脚本（`jeecg-boot/db/textbook-content-menu.sql`、`jeecg-boot/db/textbook-content-pg-schema.sql`）均已随代码提交在仓库中，下文依据现行源码与 SQL 脚本整理。
>
> 最新方向：后续教材只提交块 JSON，不再向知识库提交 Markdown；一本教材有多个 lesson，知识库后续有多本教材；同时「教材资源管理」将教材 Agent 管理、教材内容管理（思政/知识点/卡片/播客/单元图谱/全书图谱）与内容审核记录统一分组，并复用现有 PostgreSQL（pgvector）实例存储内容、图谱协同与审核数据。
>
> 标记约定：**【新增】**需要新加能力、表或字段；**【修改】**调整已有实现；**【保留】**沿用已有能力；**【建议】**尚需确认的设计。数据库新增项同时使用红色 HTML 标记，Markdown 阅读器不支持颜色时以文字标记为准。

## 1. 先明确最终方案

### 1.1 输入与存储单位

1. **唯一新入口是每个 lesson 一份 `meta + blocks` JSON。**不再设计 Markdown/JSON 双入口，也不先转 Markdown 再调用旧解析器。
2. **使用当前项目的 MySQL，不新建数据库。**正式 JSON 放在现有课时表 `airag_textbook_lesson` 的新增字段中。
3. **每个 lesson 的完整 JSON 存一行，不先拆成一行一个 block。**不是整本教材塞进一行，也不是多个教材共用一个大 JSON。
4. **原始块 JSON 是事实依据，section、chunk 和向量都是派生数据。**上传暂存与正式版本快照必须分开。
5. **MySQL 保存 JSON、干净正文和来源范围；PostgreSQL + pgvector 保存向量和回表定位信息。**不是所有数据都在 MySQL。
6. **块身份、块顺序、外部引用分开表达：`id`、`ordinal`、`ref`。**不要把顺序或引用编码进块 ID。
7. **Chunk 不等于 Block。**一个 Chunk 可以覆盖多个 Block，一个长 Block 也可以被切成多个 Chunk。
8. **召回后直接读取已经保存的 `sourceRefs`。**不用在召回正文中重新搜索 `{data-hash="…"}`，也不让模型猜来源。

### 1.2 最小改动不再是“只新增一列”

旧文档面向 Markdown 入口，曾提出只新增 `chunk.source_refs`；在块 JSON 唯一入口下，这已经不完整。

| 项目 | 最新方案 |
|---|---|
| 【新增】正式原始数据 | MySQL `airag_textbook_lesson.blocks_json JSON`，保存完整 lesson 对象 |
| 【新增】分片来源 | MySQL `airag_textbook_chunk.source_refs JSON`，保存块 ID 和块内范围 |
| 【修改】历史字段约束 | `lesson.markdown` 允许 NULL；新入口不生成 Markdown 填进去 |
| 【修改】章节原文坐标 | `section.start_offset/end_offset` 允许 NULL；新入口不再使用完整 Markdown 坐标 |
| 【建议新增】章节标题定位 | MySQL `airag_textbook_section.heading_block_id`，定位标题 Block |
| 【修改】入口与解析 | 校验块 JSON、按教材取 lesson、直接生成章节和分片 |
| 【修改】暂存业务身份 | 不再只按文件名覆盖；按知识库和教材/单元/课时身份保存 |
| 【修改】查询与包装 | 回表读取来源、返回 `lessonRecordId`，详情与 SSE 标识明确版本 |
| 【保留】向量存储 | PG 动态教材向量表，不新增完整 `sourceRefs` |

**不新增 block 表、不新增溯源表、不引入新的向量数据库，也不为了 JSON 入口新增 Markdown 解析依赖。**

### 1.3 当前已实现的链路与目标链路对照

| 位置 / 行为 | 当前页面教材链路 | 块 JSON 新链路 |
|---|---|---|
| 上传校验 | `.md` 文件，文件名与 frontmatter 三个 ID 一致 | 【修改】JSON meta、块 ID、type、顺序校验 |
| 构建读取 | 整个知识库的暂存；只允许其中一本教材，graph 必填 | 【修改】指定 textbookId 取其全部 lesson 与对应图谱 |
| 原始数据解析 | 暂存写临时 .md，再用 CommonMark 解析 | 【修改】直接解析有序 blocks，不生成 Markdown |
| 正式 lesson 原文 | `lesson.markdown` 保存 Markdown | 【新增】blocks_json 正式快照；旧 markdown 只保留历史 |
| MySQL section / chunk 正文 | 页面路径保留标题及 data-hash 标记；分片边界先按去标记文本计算，再映射原文 | 【修改】直接保存块派生干净正文 |
| 正式批量 Embedding / PG text | titlePath + 去标记正文，已经不包含 data-hash 标记 | 【保留目标】仍是干净文本，改为直接使用干净 Chunk |
| 模型维度探测 | 直接使用首个 chunk.content，可能仍接触标记 | 【修改输入】新 Chunk 本身干净，不再接触来源属性 |
| 召回回表 | PG chunkId → MySQL JOIN；返回的 dataHash 是章节标题引用，不是正文全部来源 | 【新增】sourceRefs + lessonRecordId；外部 ref 按需回查正式 JSON |
| 模型包装 | 工具侧去标记并精简为 titlePath/sectionId/content | 【保留】三个字段；新入口无需重复清洗 |

当前正式批量向量化已经去掉标记，不能把本方案描述成“首次避免标记进入向量库”。主要改动是换成块入口、保留版本化块事实，并把 MySQL 正文和完整来源关系真正分开。

## 2. 多教材、多课时的数据层级

```text
knowledgeId：知识库
├── textbookId A：教材 A
│   ├── unitId A1：单元
│   │   ├── lessonId A11：一份 meta + blocks JSON
│   │   │   ├── blocks：有序原始块，稳定 id，可选 ref
│   │   │   ├── sections：按标题层级生成的章节树
│   │   │   └── chunks：按章节正文切出的检索分片
│   │   └── lessonId A12：另一份 lesson JSON
│   └── unitId A2：另一个单元
└── textbookId B：教材 B，独立构建、独立发布版本
```

四种单位要区分：

| 单位 | 对象 | 用途 |
|---|---|---|
| 上传和原始快照单位 | lesson | 一份 JSON 对应一个课时 |
| 构建和发布单位 | textbook | 一次发布该教材完整的新版本 |
| 来源定位单位 | block | 来源 ID 与块内字符范围 |
| 向量检索单位 | chunk | 向量命中与 MySQL 回表 |

**教材、单元、课时的 ID 是身份，不是顺序。**lesson 内顺序由 `blocks` 数组定义；跨 lesson 的目录顺序需要教材目录提供，不能按上传先后或 ID 字符串推断。

【建议】目录未来提供 `unitOrdinal`、`lessonOrdinal` 或独立目录清单；具体入口尚需确认，本文不把它们当成当前必填字段。

## 3. 唯一入口：每个 lesson 一份块 JSON

### 3.1 JSON 契约示例

下面只示意用户提供的课时中“学习目标 → 知识目标 → 第一段”的转换，不是整个 lesson 的完整转换结果。

```json
{
  "schemaVersion": "1",
  "meta": {
    "textbookId": "8753330031725715456",
    "unitId": "7989331510455501875",
    "lessonId": "7989338958046234923"
  },
  "blocks": [
    {
      "id": "block-a",
      "ordinal": 0,
      "type": "h3",
      "text": "学习目标"
    },
    {
      "id": "block-b",
      "ordinal": 1,
      "type": "h4",
      "text": "知识目标",
      "ref": "fm-doc-id-84007d141f417731"
    },
    {
      "id": "block-c",
      "ordinal": 2,
      "type": "paragraph",
      "text": "熟悉航班运行流程和安全规定，了解乘务员的职责和工作要求；",
      "ref": "fm-doc-id-1599dc5ead16fe6c"
    }
  ]
}
```

旧 Markdown 标记 `{data-hash="fm-doc-id-84007d141f417731"}` 对应新字段 `ref`，不再作为 `text` 的一部分。旧 Markdown 仅用于理解来源，不再是新知识库入口。

### 3.2 每个字段是什么意思

| 字段 | 类型 | 要求 | 含义 |
|---|---|---|---|
| `schemaVersion` | String | 必填 | 块输入协议版本，不等于解析器版本或导入版本 |
| `meta` | Object | 必填 | 当前 lesson 的业务归属，不进入 Embedding 正文 |
| `meta.textbookId` | String | 必填 | 教材业务 ID |
| `meta.unitId` | String | 必填 | 单元业务 ID |
| `meta.lessonId` | String | 必填 | 课时业务 ID |
| `blocks` | Array | 必填 | 有序、扁平的原始块列表 |
| `blocks[].id` | String | 必填 | lesson 内唯一、跨重排稳定的块身份 |
| `blocks[].ordinal` | Integer | 可由后端补齐 | lesson 内从 0 开始的全局块序号，与数组位置一致 |
| `blocks[].type` | String | 必填 | 标题或正文类型，决定结构与文本组装规则 |
| `blocks[].text` | String | 必填 | 原始块文本，不混入 meta、ref 属性或结构性 Markdown 标记 |
| `blocks[].ref` | String | 可选 | 外部原文引用标记；不是内容摘要哈希，也不是主键 |

业务 ID 必须用字符串。示例中的 19 位 ID 超过 JavaScript 安全整数范围，不能先作为 Number 再转 String。当前旧代码校验三段 19 位 ID；新入口是否放宽长度需单独确认，不应在更换格式时顺带放宽。

`blocks[].id` 可使用上游稳定 ID 或 UUID；【建议】第一阶段限制为非空、最长 128 字符，并在 Java 中按精确字符串比较。不要每次上传都重新生成已有块的 ID。

### 3.3 `id`、`ordinal`、`ref` 不能混用

| 字段 | 示例 | 应保持什么 | 不能承担什么 |
|---|---|---|---|
| `id` | `block-c` | 原块身份；仅改文字或移动块时保持不变 | 不能表示顺序，不能用内容哈希代替 |
| `ordinal` | `2` | 当前版本中的阅读顺序 | 不能成为稳定身份，重排后会变化 |
| `ref` | `fm-doc-id-1599dc5ead16fe6c` | 外部原文的引用关系 | 不能作为唯一块 ID，也不保证内容变化后变化 |

为什么建议 `ref` 而不是 `dataHash`：这里保存的是来源引用，不是根据当前 `text` 计算的哈希。内容指纹另由导入流程计算。

用户示例 Markdown 中同一个“知识目标”标记会重复出现。因此 `ref` 不能唯一标识 lesson 内的某次出现；必须依靠两个不同的块 `id` 区分。

**不用把 ID 包成 `lessonId_0002_ref`。**完整来源上下文由系统字段组合：

```text
knowledgeId + importId + lessonRecordId + blockId + 块内范围
```

`knowledgeId` 用于归属校验；`importId + lessonRecordId` 定位正式快照；`blockId` 定位数组中的对象；范围定位块内文本。不同 lesson 可以出现相同 `blockId`，但同一个 lesson 内不能重复。

### 3.4 怎样保证块顺序不乱

1. `blocks` 数组是权威顺序；没有传 `ordinal` 时，后端按数组下标补齐。
2. 如果传了 `ordinal`，必须是从 0 开始、连续且与数组位置相同；冲突时拒绝，不静默排序。
3. 同一 lesson 内块 ID 重复时拒绝；不能把 ID 作为 Map 键后悄悄覆盖旧块。
4. 正式保存的是校验后的完整 JSON，包括补齐的 ordinal；不在保存时按 ID 或 ref 重新排列。
5. Java 处理用 `List`；为查找构建 `Map<blockId, Block>` 只是辅助索引，不能用 Map 遍历顺序替代数组顺序。
6. 块移动时只改变数组位置和 ordinal，不修改已有 id。

### 3.5 标题层级与正文类型

- `type: "h1"` 配 `text: "标题"`，不写成 `text: "# 标题"`；标题级别已经由 type 表达。
- `h1`～`h6` 与 `paragraph` 可作为第一阶段最小文本类型；扁平数组通过标题级别恢复章节树，不必嵌套 `children`。
- 允许以 h3 开始，例如上面的真实片段；父级用前面最近的较低级标题建立，缺少父级时作为根并记录规则。
- 无标题的前置正文不能丢弃；【建议】生成一个虚拟章节，`headingBlockId` 为 NULL。
- 图片、表格、列表、代码等类型必须先约定 schema 和向量化策略；不能把未知类型静默过滤后声称导入成功。
- 特别是用户示例有图片：若第一阶段只接受文本块，上游需明确转换为可检索描述，或先扩展图片协议；不能假设图片理解已经实现。

正文 `text` 应由上游提供干净文本。若误传结构性 `{data-hash="…"}`，应提示上游把标记移到 ref；不要后台静默清洗后丢失坐标。确需规范化 text 时，必须保留原 text 和位置映射。

## 4. 数据库类型、表名与新增位置

### 4.1 当前数据存储分工

| 数据库类型 | 所属模块 | 现有 / 新增表（或视图） | 存什么 | 最新变化 |
|---|---|---|---|---|
| MySQL，关系型，InnoDB | 教材 RAG | `airag_textbook_source` | 上传暂存内容与业务归属 | 【修改】textbook 分类存 lesson JSON；替换旧文件名唯一键为 `source_identity`，新增 `knowledge_textbook` 索引 |
| MySQL，关系型，InnoDB | 教材 RAG | `airag_textbook_lesson` | 每个正式版本的 lesson 原始快照 | <span style="color:#c62828">【新增】`blocks_json JSON`</span>；【修改】`markdown` 可空 |
| MySQL，关系型，InnoDB | 教材 RAG | `airag_textbook_section` | 章节树、标题、干净章节正文 | <span style="color:#c62828">【新增】`heading_block_id VARCHAR(128)`</span>；【修改】`data_hash` 重命名为 `source_ref`，旧 Markdown 坐标可空 |
| MySQL，关系型，InnoDB | 教材 RAG | `airag_textbook_chunk` | 干净分片正文、分片范围 | <span style="color:#c62828">【新增】`source_refs JSON`</span> |
| MySQL，关系型，InnoDB | 教材 RAG | `airag_textbook_import` | 导入版本、状态、模型与向量表定位 | 【保留】表；【修改】指纹输入与块数据校验 |
| MySQL，关系型，InnoDB | 教材 RAG | `airag_textbook_binding` | 每本教材的活动版本绑定 | 【保留】`knowledge_id + textbook_id` 绑定 |
| MySQL，关系型，InnoDB | 教材 RAG | `airag_knowledge` / `airag_model` | 知识库、模型配置 | 【保留】 |
| MySQL，关系型，InnoDB | 教材 RAG | `airag_textbook_graph_entity` / `airag_textbook_graph_relation` / `airag_textbook_graph_link` | RAG 版本化知识图谱及章节映射 | 【保留】表；【修改】`airag_textbook_graph_link.data_hash` 重命名为 `source_ref` |
| MySQL，关系型，InnoDB | 教材问答会话 | `airag_textbook_session` / `airag_textbook_message` | 教材 AI 多轮会话归属、轮次状态与消息历史 | 【保留】由 `V3.9.5_2__textbook_session_history.sql` 创建 |
| MySQL，关系型，InnoDB | 教材资源管理 | `sys_permission` / `sys_role_permission` / `sys_dict_item` | 「教材资源管理」一级菜单、子菜单归属、admin 授权及 `chatTextbook` 应用类型字典 | 【修改 / 新增数据】见第 10.2 节（`textbook-content-menu.sql` 与 `textbook-agent-menu.sql`） |
| PostgreSQL，pgvector 扩展 | 教材 RAG | `{base}_textbook_{modelKey12}_{dimension}` | 向量、干净文本、定位 Metadata | 【保留】动态表结构，不新增完整来源数组 |
| PostgreSQL（复用同 PG 实例，`public` schema） | 教材资源管理 | <span style="color:#c62828">`textbook_books` / `content_documents` / `content_document_versions`</span> | 教材目录与播客元数据、五类衍生内容（思政/KP/卡片/单元图谱/播客）及历史版本快照 | <span style="color:#c62828">【新增 3 张表】</span>支持乐观锁与回滚，详见第 10.4 节 |
| PostgreSQL（复用同 PG 实例，`public` schema） | 教材资源管理 | <span style="color:#c62828">`graph_entities` / `graph_relations` / `graph_meta` / `graph_ops` / `graph_snapshots`</span> | 教材在线知识图谱行级编辑、多人协同乐观锁、变更审计与整书命名快照 | <span style="color:#c62828">【新增 5 张表】</span>与 MySQL RAG 图谱表相互独立，详见第 10.5 节 |
| PostgreSQL（复用同 PG 实例，`public` schema） | 教材资源管理 | <span style="color:#c62828">`review_records` / `review_latest`（视图） / `review_notices` / `book_review_assignments`</span> | 衍生内容审核记录、最新审核结论视图、复审通知与审核/图谱编辑分工 | <span style="color:#c62828">【新增 3 张表 + 1 个视图】</span>只追加可审计，详见第 10.6 节 |

**存储范围说明：**

- **教材 RAG 块 JSON 链路**：只在现有 MySQL 教材表上新增列与调整索引，不新建数据库，也不新建独立的 `block` 表或溯源表。
- **教材资源管理模块**：不新增独立数据库中间件，直接在现有 `jeecg.ai-rag.embed-store.*` 指向的 PostgreSQL 实例（本地默认 `jeecg_pgvector`）的 `public` schema 下新建 **11 张业务表 + 1 个视图**，并在 MySQL 的 Jeecg 系统表中补充菜单、角色授权与字典项数据。

真实 MySQL schema 名取自当前连接配置；不能仅凭 Java 表定义认定某个部署环境的数据库名。真实 PG 向量表名通过 `airag_textbook_import.vector_table` 查询，不把上面的占位名当字面表名；教材资源管理 PG 表固定建在 `public` schema 下。

### 4.2 这样合理吗

在项目已经采用 MySQL + PG 的情况下合理：

- MySQL 承载业务事实、归属、版本和溯源，PG 承载向量距离计算。
- 完整 JSON 按 lesson 存储，与上游上传和正式快照粒度一致。
- 当前召回本来就回 MySQL，因此不必在 PG 再复制完整 `sourceRefs`。
- 同一份内容分别以原始 JSON、章节正文、分片正文、向量文本存在，是“原始事实 + 可重建索引”，不是要求各份都独立编辑。

注意代价：保存历史版本会增加容量；更新一块也会生成该教材新版本；来源详情读取整个 lesson JSON。这些在最小方案中可以接受，但需设置文件大小、块数、版本保留与构建任务限制。

## 5. 为什么先按 lesson 整存 JSON，不拆 block 表

| 方案 | 优点 | 代价 | 本次选择 |
|---|---|---|---|
| 每本教材一个巨大 JSON | 输入包装简单 | 局部上传、版本定位、来源回查粒度过大 | 不选 |
| 每个 lesson 一行完整 JSON | 改动小，数组顺序原生保留，快照可回查 | 单块修改需更新整份 lesson，按块查询需应用解析 | **选择** |
| 每个 block 一行 | 单块更新、SQL 查询与并发编辑方便 | 新表、版本关系、排序约束和同步逻辑增加 | 暂不选 |

正式字段名虽然叫 `blocks_json`，内容保存完整 `{schemaVersion, meta, blocks}` 对象，不只是裸 blocks 数组。这样回查时有完整上下文。

MySQL 原生 JSON 保留字段值、结构和数组顺序，**不保证保存文件字节、空白、对象键书写顺序**。这里的“原始快照”是数据语义快照；若要字节级归档或原文件签名，需要另行保存上传原始字节，不与当前最小方案混淆。

【建议】只有出现以下需求时再考虑 `airag_textbook_block`：大量直接 SQL 按块过滤、频繁单块编辑、多人并发改块、lesson JSON 过大，或明确需要块级增量索引。它是未来优化，不是现在的前置条件。

## 6. 用到哪些库，各自做什么

| 库 / 项目组件 | 在新链路中的作用 | 变化 |
|---|---|---|
| Spring MVC、`MultipartFile` / 请求 DTO | 接收 lesson JSON 文件或请求体 | 【修改】上传协议；可以保留 `.json` 文件上传实现最小入口 |
| Java UTF-8 读取 | 把上传字节读成字符串 | 【保留】文件入口能力 |
| 现有 Fastjson / Fastjson2 | JSON 解析、DTO 转换、序列化、sourceRefs 数组包装 | 【保留】按各调用点现有版本使用，不混用不兼容类型 |
| Java `List`、`Map`、`String` | 保序、查块、章节堆栈、字符串范围计算 | 【新增逻辑】不是新增依赖 |
| 项目现有指纹 / 摘要工具 | 计算规范化输入与解析规则的版本指纹 | 【修改】不再根据 Markdown 输入构建指纹 |
| Java JDBC / MySQL 驱动 | `PreparedStatement` 写入与查询教材业务表 | 【保留】本链路不是 MyBatis-Plus Mapper |
| `AiModelFactory`、`EmbeddingHandler` | 根据现有模型配置创建向量模型 | 【保留】 |
| LangChain4j `EmbeddingModel` | 文档批量向量化、问题向量化、维度探测 | 【保留】输入改为块派生干净文本 |
| LangChain4j `TextSegment` / `Metadata` | 组装向量文本和独立定位字段 | 【保留】不把 ref 当正文 |
| LangChain4j `EmbeddingSearchRequest` / Metadata Filter | 查询向量、候选数、分数下限、版本/章节过滤 | 【保留】 |
| LangChain4j `PgVectorEmbeddingStore` | PG 向量写入与检索 | 【保留】 |
| PostgreSQL pgvector | `vector(D)` 存储、余弦距离计算 | 【保留】 |
| Spring `SseEmitter` | 流式聊天与工具事件 | 【保留】事件类型；调整轻量命中标识 |
| Jeecg `Result<T>` | 上传、构建、详情等普通 HTTP 包装 | 【保留】 |

**新教材入口不需要 CommonMark、frontmatter/YAML 解析或标记提取正则。**已有 CommonMark 等依赖可能仍被历史 CLI 或其他功能使用，不能在本文中直接认定可以删除整个项目依赖。

## 7. 从 JSON 入口到正式入库：逐步流程

```mermaid
flowchart TD
    A[每个 lesson 一份 meta + blocks JSON] --> B[校验身份、类型、块 ID 和顺序]
    B --> C[MySQL source 暂存 JSON：修改覆盖身份]
    C --> D[按 textbookId 读取全部 lesson 与对应图谱]
    D --> E[直接解析 blocks：不生成 Markdown]
    E --> F[章节树 + 干净正文 + 块范围映射]
    F --> G[按章节分片 + SourceRef 数组：新增]
    G --> H[指纹检查、模型维度探测]
    H --> I[MySQL BUILDING 版本与 lesson JSON 快照：新增]
    I --> J[EmbeddingModel 批量向量化]
    J --> K[PG vector + text + metadata]
    K --> L[数量、正文、来源及图谱校验]
    L --> M[MySQL COMPLETE + 切换该教材 binding]
    L --> N[失败：不切换旧活动版本]
    style I stroke:#c62828,color:#c62828
    style G stroke:#c62828,color:#c62828
```

### 步骤 1：解析并校验输入【修改】

解析 `schemaVersion`、meta 和 blocks，验证协议版本、业务 ID、类型、块 ID 唯一性、顺序与文本限制。

【建议】最小改造继续复用上传接口的文件形式，扩展名改为 `.json`；也可以以后新增 JSON 请求 DTO。无论哪种 HTTP 包装，正文语义都是同一个 lesson JSON，不是两种数据入口。

文件名只做展示，不再承担业务身份；身份来自 meta。若请求参数也带 textbookId，必须与 meta 一致。不要继续要求 `19位ID_19位ID_19位ID.md`，也不要通过文件名推断 lesson 归属。

### 步骤 2：写 MySQL 暂存【修改】

复用 `airag_textbook_source`：

- `category = textbook` 时，`content LONGTEXT` 保存校验后的完整 lesson JSON。
- 三个业务 ID 单独保存，方便按教材取源，不需要在 SQL 中解析 LONGTEXT。
- `filename` 只用于展示，不能决定“同一课时”。
- 重复上传同一业务 lesson 替换暂存记录；不能覆盖已发布 `lesson.blocks_json`。

当前唯一键是 `(knowledge_id, category, filename)`。新覆盖身份建议为 `(knowledge_id, category, textbook_id, unit_id, lesson_id)`；具体迁移需先排查历史重复数据，再替换旧文件名唯一约束。不能只改 Java UPSERT 而保留冲突的旧键。

图谱仍是独立 `category = graph`，不是把 lesson JSON 当 graph.json。

### 步骤 3：按教材聚合构建【修改】

构建请求需要明确目标 textbookId。仅取该知识库、该教材的全部 lesson 暂存内容：

```sql
SELECT id, filename, textbook_id, unit_id, lesson_id, content
FROM airag_textbook_source
WHERE knowledge_id = ?
  AND category = 'textbook'
  AND textbook_id = ?;
```

这只是取源，SQL 返回顺序不能当教材目录顺序；构建再根据已约定的目录规则排序。一次 Bundle 仍只对应一本教材。

当前 `buildFromSources()` 读取整个知识库，发现多本教材就拒绝，并要求一份 graph。新方案必须改为按教材取源及图谱，不能把当前代码描述成已经支持多教材暂存构建。

当前图谱暂存是一知识库一份，上传时会清除该知识库其他图谱；后续多教材也必须改成按教材保存和查询。**是否取消图谱必填尚未确认，本文不擅自取消。**

### 步骤 4：直接从 blocks 生成章节【新增解析逻辑】

按数组顺序遍历，不写临时 Markdown：

1. 遇到 h1～h6：生成 section，按标题级别更新章节堆栈。
2. 标题 ID 用原块 id 定位；【建议】保存到 `heading_block_id`。
3. 普通块加入当前 section 的直接正文；不把所有子章节正文再复制进父章节。
4. 生成 `title`、`level`、`parentId`、`ordinal`、`titlePath`，保留现有章节树与工具使用方式。
5. 页面当前会把标题文本纳入章节正文；【建议】新块入口继续纳入干净标题文本，并为它生成真实的块来源范围。是否保留这条规则要固定到解析器版本。

没有标题的前置正文生成虚拟 section，而不是丢弃。标题路径是检索辅助上下文，不等于 Chunk 的原文来源；祖先标题不能仅因出现在 titlePath 就伪造为 Chunk 来源。

### 步骤 5：组装干净章节文本并建立范围映射【新增】

最小实现直接拼接块 text，块间使用固定分隔符，例如两个换行：

```text
section.content = 标题块.text + "\n\n" + 正文块.text + ...
```

同时在内存记录：

| 内存字段 | 作用 |
|---|---|
| `blockId` | 对应原 blocks 中的 id |
| `sectionStart` / `sectionEnd` | 该块文本在干净 section.content 中的范围 |
| 原块 text | 计算块内偏移、回查校验的依据 |

这张“块范围映射”是构建时的内存数据，不需要新数据库表。块之间的两个换行是合成分隔符，没有原始 Block 来源，不能伪造 SourceRef。

**建议第一阶段不对块 text 做额外 trim、换行替换或格式改写。**这样章节坐标与块内坐标只差一个平移量。若做规范化，则要额外建立干净文本到原块 text 的位置映射，不能直接套下面的平移公式。

### 步骤 6：分片并生成来源数组【修改】

沿用当前按章节、段落边界分片的方向：默认目标大小 1000，overlap 100，长度按 Java UTF-16 字符计算，**不是 token 数**。切片不得切开 UTF-16 代理对。

Chunk 保存 `section.content.substring(chunkStart, chunkEnd)`，正文不带 ref。对于每个与 Chunk 范围相交的块：

```text
intersectionStart = max(chunkStart, blockSectionStart)
intersectionEnd   = min(chunkEnd, blockSectionEnd)

当 intersectionStart < intersectionEnd 时：
source.startOffset = intersectionStart - blockSectionStart
source.endOffset   = intersectionEnd - blockSectionStart
```

上式适用于块 text 原样拼接；规范化场景先映射回原块 text。

【新增】来源对象只存最小定位字段：

```json
[
  { "blockId": "block-b", "startOffset": 0, "endOffset": 4 },
  { "blockId": "block-c", "startOffset": 0, "endOffset": 28 }
]
```

这个示例假设 Chunk 包含“知识目标”标题和上述整段正文；具体实际切片以分片规则为准。

| SourceRef 字段 | 含义 |
|---|---|
| `blockId` | 所属 lesson JSON 中的块 id |
| `startOffset` | 原块 text 内的起始 UTF-16 下标，包含 |
| `endOffset` | 原块 text 内的结束 UTF-16 下标，不包含 |

规则：`0 <= startOffset < endOffset <= block.text.length()`；引用数组按 Chunk 中的阅读顺序排列。

SourceRef 不重复保存 ref：需要外部标记时，用 blockId 到对应正式 JSON 读取该块的 ref。这样来源事实只维护一份。即使 block 没有 ref，也必须保留 SourceRef，因为它仍然有内部来源。

有 overlap 时，相邻 Chunk 引用同一块的重叠范围是正常的；同 ref 的两个不同块也必须保留不同 blockId。不要按 ref 去重。

### 步骤 7：检查指纹并创建 MySQL 正式版本【修改】

【修改】指纹输入包含：schemaVersion、解析/分片规则版本、规范化 JSON 的字段值与数组顺序、该教材全部 lesson、目录规则以及对应 graph。

对象键顺序和 JSON 缩进不应导致语义相同的数据重复重建；但块顺序、id、ref、text 或分片规则变化必须反映在指纹中。JSON 规范化规则需要明确，不能简单对上传字符串做摘要后声称实现了语义去重。

仍按教材检查活动版本的 content_hash 和 model_key。输入与规则均未变化时可 `SKIPPED_UNCHANGED`。

沿用当前顺序：先模型维度探测，再在 MySQL 事务中创建 BUILDING 版本、保存正式 lesson JSON、section、chunk 和图谱；提交后再写 PG。探测输入也是干净 chunk.content。

正式 lesson JSON 是不可被暂存上传覆盖的版本快照；每次教材重建形成新的 importId。

### 步骤 8：文档向量化，写 PostgreSQL【保留主体】

使用 LangChain4j：

```text
TextSegment.text = section.titlePath + "\n\n" + chunk.content
TextSegment.metadata = importId、chunkId、sectionId 等独立字段
EmbeddingModel.embedAll(segments)
PgVectorEmbeddingStore.addAll(embeddingIds, vectors, segments)
```

meta、blockId、ref、sourceRefs 不进入 Embedding 正文。当前每批 16 个 Chunk，向量数和维度必须一致；embeddingId 由 importId 与 chunkId 生成。

新 Chunk 已经是干净文本，不再需要为新入口反复执行 stripDataHash。历史路径是否保留该函数另行审查，不能把来源分离建立在召回时再清洗上。

### 步骤 9：校验与发布【修改校验，保留发布】

新数据不再用 `lesson.markdown.substring()` 校验 section，因为没有 Markdown 原文坐标。

新的校验至少包括：

- 从 blocks 按固定规则重建 section.content，与数据库相等。
- 用 chunk.start/end 从 section.content 截取，与 chunk.content 相等。
- SourceRef 的 blockId 存在、属于该 lesson、范围合法、顺序与映射一致。
- 除合成分隔符外，Chunk 的原文文本都应有对应来源范围；不能只检查 ref 是否存在。
- MySQL Chunk 数量与该 importId 的 PG 向量数量一致。
- 图谱的正文匹配规则适配新 ref/block 身份；不能沿用旧 data_hash 相等校验后当成新规则已完成。

成功后，在 MySQL 事务里将 state 改为 COMPLETE，并切换该 `knowledgeId + textbookId` 的 binding。失败不切换旧活动版本；已经创建的版本按现有逻辑标记 FAILED。

MySQL 与 PG 不是一个跨库事务。BUILDING/COMPLETE/FAILED 加绑定切换是发布隔离机制，不等于失败时自动撤销全部 PG 写入；失败和历史版本清理属于后续运维策略。

## 8. MySQL 逐表字段字典与迁移注意

### 8.1 `airag_textbook_source`：上传暂存

| 字段 | 当前类型 | 新含义 / 变化 |
|---|---|---|
| `id` | VARCHAR(36)，主键 | 暂存记录 ID，不是 blockId |
| `knowledge_id` / `tenant_id` | VARCHAR(32) | 知识库与租户归属 |
| `category` | VARCHAR(16) | textbook 正文或 graph 图谱分类 |
| `filename` | VARCHAR(255) | 上传展示名称；【修改】不再作为 lesson 身份 |
| `textbook_id` / `unit_id` / `lesson_id` | VARCHAR(32) | meta 中的业务 ID，用于按教材取源 |
| `content` | LONGTEXT | 【修改】textbook 分类保存完整 lesson JSON；graph 分类仍保存图谱 JSON |
| `create_by` / `create_time` | VARCHAR(32) / TIMESTAMP | 上传人、记录创建时间；当前重传更新不等于已有独立更新时间字段 |

不新增 source_format，因为新正文入口只有一种；category 区分正文和图谱，不区分 Markdown/JSON 双格式。

### 8.2 `airag_textbook_import`：教材导入版本

| 字段 | 类型 | 含义 |
|---|---|---|
| `id` | VARCHAR(36)，主键 | importId，正式版本身份 |
| `knowledge_id` / `textbook_id` / `tenant_id` | VARCHAR(32) | 归属知识库、教材、租户 |
| `content_hash` | CHAR(64) | 整本教材本次输入及解析规则的指纹；不是 ref |
| `model_key` | CHAR(64) | 模型身份指纹，不保存调用密钥 |
| `vector_table` | VARCHAR(63) | PG 真实向量表名 |
| `dimension` | INT | 当前模型向量维度 |
| `state` | VARCHAR(16) | BUILDING / COMPLETE / FAILED |
| `graph_json` | LONGTEXT | 正式版本图谱；当前 NOT NULL，不能擅自取消图谱要求 |
| `warnings_json` | LONGTEXT | 解析警告 JSON |
| `created_at` | TIMESTAMP | 版本创建时间 |

### 8.3 `airag_textbook_binding`：每本教材的活动版本

| 字段 | 类型 | 含义 |
|---|---|---|
| `knowledge_id` | VARCHAR(32) | 知识库 |
| `textbook_id` | VARCHAR(32) | 教材 |
| `active_import_id` | VARCHAR(36) | 该教材当前已发布版本 |

主键 `(knowledge_id, textbook_id)`；教材 A 重建只切换 A 的绑定，不应影响教材 B。

### 8.4 `airag_textbook_lesson`：正式 JSON 快照

| 字段 | 类型 | 含义 / 变化 |
|---|---|---|
| `import_id` | VARCHAR(36) | 正式导入版本 |
| `id` | VARCHAR(36) | lessonRecordId，库内课时记录 ID，不等于业务 lessonId |
| `textbook_id` / `unit_id` / `lesson_id` | VARCHAR(32) | 业务归属 |
| `filename` | VARCHAR(255) | 源文件展示名称；未来请求体入口可生成展示值，不能直接忽略当前 NOT NULL |
| `markdown` | LONGTEXT | 历史数据保留；【修改】允许 NULL，新块入口不写 Markdown |
| <span style="color:#c62828">`blocks_json`</span> | <span style="color:#c62828">JSON</span> | <span style="color:#c62828">【新增】完整 `{schemaVersion, meta, blocks}`，新版本必有值</span> |

主键 `(import_id, id)`；已有业务唯一键 `(import_id, textbook_id, unit_id, lesson_id)` 保留。

数据库允许 blocks_json 为 NULL 是为了兼容历史行，不意味着新入口可以漏存 JSON。不能用空字符串伪装 Markdown 原文，也不必保留双格式 sourceContent 字段。

### 8.5 `airag_textbook_section`：章节树和干净章节文本

| 字段 | 类型 | 含义 / 变化 |
|---|---|---|
| `import_id` / `id` | VARCHAR(36) | 版本与 sectionId |
| `lesson_record_id` | VARCHAR(36) | 关联正式 lesson.id |
| `data_hash` | VARCHAR(128) | 历史章节标题引用；新 API 不再用 dataHash 命名，旧图谱兼容策略待定 |
| <span style="color:#c62828">`heading_block_id`</span> | <span style="color:#c62828">VARCHAR(128)</span> | <span style="color:#c62828">【建议新增】标题块 id，虚拟章节为 NULL</span> |
| `title` / `level` / `parent_id` | TEXT / INT / VARCHAR(36) | 干净标题、标题级别、父章节 |
| `ordinal` | INT | lesson 内章节顺序，从 0 开始，不等于 block.ordinal |
| `start_offset` / `end_offset` | INT | 【修改】旧版本继续表示完整 Markdown 范围；新版本为 NULL |
| `content` | LONGTEXT | 【修改】直接从块组装的干净章节文本，不含 ref 属性 |
| `title_path` | TEXT | 完整标题路径，用于检索上下文和展示 |

主键 `(import_id, id)`，查询索引 `(import_id, lesson_record_id)`。

**不要把 section.start/end 改成整个 JSON 字符串的位置。**JSON 序列化格式会变化，而且无法准确表达多个块构成的章节；新来源依靠块身份和范围。

### 8.6 `airag_textbook_chunk`：检索分片和独立来源

| 字段 | 类型 | 含义 / 变化 |
|---|---|---|
| `import_id` / `id` | VARCHAR(36) | 版本与 chunkId |
| `section_id` | VARCHAR(36) | 所属章节 |
| `ordinal` | INT | section 内分片顺序，从 0 开始 |
| `start_offset` / `end_offset` | INT | 干净 section.content 内的 `[start,end)`；与 SourceRef 的块内范围不是同一坐标系 |
| `content` | TEXT | 【修改】干净正文，精确等于章节范围截取 |
| <span style="color:#c62828">`source_refs`</span> | <span style="color:#c62828">JSON</span> | <span style="color:#c62828">【新增】有序 SourceRef 数组，最小对象为 blockId/startOffset/endOffset</span> |

主键 `(import_id, id)`，查询索引 `(import_id, section_id)`。Chunk 的 ID 仍是内部检索身份，不等于任何 blockId。

历史 source_refs 为 NULL 表示尚无新来源契约；不能包装为 `[]` 后声称旧数据已完成来源迁移。新有效 Chunk 应有可校验的来源，不能仅含合成分隔符。

### 8.7 迁移 SQL 示例与已落地脚本说明

以下只覆盖正文存储的列与可空约束，**不是一份可直接上线的完整迁移脚本**：

```sql
ALTER TABLE airag_textbook_lesson
    ADD COLUMN blocks_json JSON NULL,
    MODIFY COLUMN markdown LONGTEXT NULL;

ALTER TABLE airag_textbook_chunk
    ADD COLUMN source_refs JSON NULL;

ALTER TABLE airag_textbook_section
    ADD COLUMN heading_block_id VARCHAR(128) NULL,
    MODIFY COLUMN start_offset INT NULL,
    MODIFY COLUMN end_offset INT NULL;
```

实际已落地的完整幂等迁移脚本位于 `jeecg-boot/db/textbook-block-json-migration.sql`（通过存储过程 `migrate_textbook_block_json()` 实现，适用于 MySQL 5.7 / 8.0）。除上述列改动外，脚本还落地了以下结构升级与前置审计：

- **前置数据审计（阻断式）**：校验 `airag_textbook_source` 的 `category`、`textbook_id`/`unit_id`/`lesson_id`（19 位数字字符串）及同业务身份重复记录，校验已有 `blocks_json`/`source_refs` 列类型必须为 `json`，校验已有 `source_identity` 索引定义兼容性；异常时 `SIGNAL SQLSTATE '45000'` 终止，不自动删除历史记录。
- **字段重命名**：`airag_textbook_section.data_hash` 与 `airag_textbook_graph_link.data_hash` 均通过 `CHANGE COLUMN` 重命名为 `source_ref VARCHAR(128) NULL`。
- **暂存表约束与索引重构**：将 `airag_textbook_source` 中 `category = 'graph'` 行的 `unit_id`/`lesson_id` 归一化为空串 `''`；将 `textbook_id` 设为 `NOT NULL`、`unit_id`/`lesson_id` 设为 `NOT NULL DEFAULT ''`；删除旧文件名唯一索引 `source_file`；新增唯一索引 `source_identity (knowledge_id, category, textbook_id, unit_id, lesson_id)` 与查询索引 `knowledge_textbook (knowledge_id, textbook_id, category)`。
- **双路径同步**：`TextbookImportService.createSchema()` 已同步更新为新表结构，且在检测到旧库残留 `source_file` 索引时直接抛出异常提示先备份并执行迁移脚本。

上述脚本不会自动将历史 Markdown 转换为块 JSON，历史行的 `blocks_json` / `source_refs` 保持 `NULL`。

## 9. PostgreSQL 向量表与 Metadata

### 9.1 动态表名与真实列【保留】

命名规则：`配置基础表名 + "_textbook_" + modelKey前12位 + "_" + dimension`。同模型、同维度的多个教材版本可以在同一表中，通过 metadata.importId 区分，不是每个 lesson 一张表。

| PG 列 | 类型 | 含义 |
|---|---|---|
| `embedding_id` | UUID，主键 | 向量记录身份 |
| `embedding` | vector(D) | 参与距离计算的向量 |
| `text` | TEXT，可空 | TextSegment 文本，即标题路径 + 干净分片正文 |
| `metadata` | JSON，可空 | LangChain4j 默认组合 JSON，用于过滤和回表 |

Metadata 键不是独立 PG 列。本文不新增 PG source_refs，也不引入单独的块向量索引。

### 9.2 Metadata 字段

| 键 | 用途 / 变化 |
|---|---|
| `knowledgeId` | 知识库归属 |
| `importId` | 版本过滤，排除未发布和旧版本 |
| `textbookId` / `unitId` / `lessonId` | 业务归属 |
| `sectionId` | 限定章节检索 |
| `chunkId` | 回 MySQL 的关键字段 |
| `titlePath` | 标题路径 |
| `modelKey` | 模型身份一致性 |
| `startOffset` / `endOffset` | 【修改语义】与新 Chunk 一致，为干净章节坐标 |
| `dataHash` | 历史可选字段；新块入口不把 blockId 填进这个键，是否保留旧图谱兼容值需确认 |

新来源回查只需 importId + chunkId 回表，lessonRecordId 从 MySQL JOIN 取得，不必为了来源额外增加 PG metadata 字段。

## 10. 教材资源管理相关数据库详细改动说明

在块 JSON RAG 链路之外，「教材资源管理」模块统一收口了 **教材 Agent 管理**、**教材内容管理**（思政 / 知识点 KP / 知识卡片 / 播客 / 单元图谱 / 全书知识图谱）、**内容审核记录** 以及独立全屏用户端（`/textbook-portal`）。该模块涉及 **MySQL 平台系统表数据改动** 与 **PostgreSQL 业务表及视图新建** 两部分。

### 10.1 改动总览与双库架构分工

```mermaid
flowchart TB
    subgraph FE["前端入口"]
        M1["管理端：教材资源管理分组\n(教材Agent管理 / 教材内容管理 / 内容审核记录)"]
        M2["独立全屏用户端：/textbook-portal\n(工作台 / 思政 / KP / 播客 / 卡片 / 2D·3D图谱 / 审核)"]
    end

    subgraph BE["后端控制器 (org.jeecg.modules.airag.textbook.content)"]
        C1["TextbookContentController\n/airag/textbook/content/*"]
        C2["TextbookGraphController\n/airag/textbook/graph/*"]
        C3["TextbookReviewController\n/airag/textbook/review/*"]
        PGC["TextbookPgClient\n复用 jeecg.ai-rag.embed-store.* JDBC"]
    end

    subgraph MYSQL["MySQL 主库 (jeecg-boot)"]
        T_SYS["sys_permission / sys_role_permission / sys_dict_item\n菜单分组、权限授权、chatTextbook 字典"]
        T_RAG["airag_textbook_*\nRAG 原文快照、章节分片、版本绑定、会话历史"]
    end

    subgraph PG["PostgreSQL 实例 (复用 jeecg_pgvector)"]
        PG_VEC["动态向量表\n{base}_textbook_{modelKey12}_{dim}"]
        PG_CONT["内容域 (3 张表)\ntextbook_books / content_documents / content_document_versions"]
        PG_GRAPH["图谱协同域 (5 张表)\ngraph_entities / graph_relations / graph_meta / graph_ops / graph_snapshots"]
        PG_REV["审核域 (3 张表 + 1 视图)\nreview_records / review_latest / review_notices / book_review_assignments"]
    end

    M1 --> T_SYS
    M1 --> C1 & C2 & C3
    M2 --> C1 & C2 & C3
    C1 & C2 & C3 --> PGC
    PGC --> PG_CONT & PG_GRAPH & PG_REV
    style PG_CONT stroke:#c62828,color:#c62828
    style PG_GRAPH stroke:#c62828,color:#c62828
    style PG_REV stroke:#c62828,color:#c62828
```

| 数据库 | 对应脚本 | 改动性质 | 涉及对象 | 说明 |
|---|---|---|---|---|
| MySQL（业务主库） | `jeecg-boot/db/textbook-content-menu.sql` | 【新增 / 修改 / 删除数据】 | `sys_permission`、`sys_role_permission` | 新建「教材资源管理」一级目录，归并「教材Agent管理」，新增「教材内容管理」「内容审核记录」，移除旧用户端菜单项并授权 `admin` |
| MySQL（业务主库） | `jeecg-boot/db/textbook-agent-menu.sql` | 【前置数据】 | `sys_dict_item`、`sys_permission` | 在 `ai_app_type` 新增 `chatTextbook`（教材配置），初始创建「教材Agent管理」菜单 |
| MySQL（业务主库） | `jeecg-boot/db/textbook-block-json-migration.sql` | 【结构迁移】 | `airag_textbook_lesson/section/chunk/graph_link/source` | RAG 块 JSON 列新增、`data_hash -> source_ref` 重命名、暂存表唯一键替换（详见第 8.7 节） |
| MySQL（业务主库） | `flyway/sql/mysql/V3.9.5_2__textbook_session_history.sql` | 【前置建表】 | `airag_textbook_session`、`airag_textbook_message` | 教材 AI 多轮问答会话与消息历史表（Flyway 默认关闭，需手动执行） |
| PostgreSQL（`jeecg_pgvector`，`public` schema） | `jeecg-boot/db/textbook-content-pg-schema.sql` | <span style="color:#c62828">【新增 11 张表 + 1 视图】</span> | `textbook_books`、`content_documents`、`content_document_versions`、`graph_entities`、`graph_relations`、`graph_meta`、`graph_ops`、`graph_snapshots`、`review_records`、`review_latest`（VIEW）、`review_notices`、`book_review_assignments` | 复用现有 pgvector 实例，零新增中间件与数据源配置，承载内容管理、在线图谱协同编辑与审核流 |

### 10.2 MySQL 改动：菜单分组、权限授权与前置数据

#### 10.2.1 `textbook-content-menu.sql` 菜单与权限明细（幂等）

脚本位于 `jeecg-boot/db/textbook-content-menu.sql`，使用 `SET NAMES utf8mb4`、`ON DUPLICATE KEY UPDATE` 与 `INSERT IGNORE`，支持重复执行。

1. **`sys_permission` 改动明细：**

| 菜单 ID | 操作 | `parent_id` | 菜单名称 | `url` / `component` | `menu_type` / `is_leaf` | `sort_no` | 图标与说明 |
|---|---|---|---|---|---|---|---|
| <span style="color:#c62828">`1900000000000000009`</span> | 【新增】 | `''`（一级目录） | 教材资源管理 | `/textbook` → `layouts/default/index` | `0` / `0` | `3.00` | `ant-design:book-twotone`；教材相关管理端页面统一分组 |
| `1900000000000000002` | 【修改】 | 由 `1892553163993931777`（AI大模型）改为 `1900000000000000009` | 教材Agent管理 | `/super/airag/aitextbook/AiTextbookList` | `1` / `1` | 由 `6.00` 改为 `1.00` | 归入「教材资源管理」分组并恢复 `del_flag=0, status=1` |
| <span style="color:#c62828">`1900000000000000010`</span> | 【新增】 | `1900000000000000009` | 教材内容管理 | `/super/airag/aitextbook/portal/TextbookContentAdmin` | `1` / `1` | `2.00` | `ant-design:cloud-upload-outlined`；思政/KP/播客/知识卡片/图谱上传与版本管理 |
| <span style="color:#c62828">`1900000000000000012`</span> | 【新增】 | `1900000000000000009` | 内容审核记录 | `/super/airag/aitextbook/portal/TextbookReviewAdmin` | `1` / `1` | `3.00` | `ant-design:audit-outlined`；思政/KP/播客/知识卡片审核记录与复审通知 |
| `1900000000000000011` | 【删除】 | — | （旧用户端后台菜单项） | — | — | — | 已迁移至独立全屏路由 `/textbook-portal`，不再挂在管理端侧边栏；同步删除对应 `sys_role_permission` |

2. **`sys_role_permission` 改动明细：**

| 记录 ID | 操作 | `role_id` | `permission_id` | 对应菜单 |
|---|---|---|---|---|
| <span style="color:#c62828">`1900000000000000109`</span> | 【新增】`INSERT IGNORE` | `f6817f48af4fb3af11b9e8bf182f618b`（admin） | `1900000000000000009` | 教材资源管理 |
| <span style="color:#c62828">`1900000000000000110`</span> | 【新增】`INSERT IGNORE` | `f6817f48af4fb3af11b9e8bf182f618b`（admin） | `1900000000000000010` | 教材内容管理 |
| <span style="color:#c62828">`1900000000000000112`</span> | 【新增】`INSERT IGNORE` | `f6817f48af4fb3af11b9e8bf182f618b`（admin） | `1900000000000000012` | 内容审核记录 |
| （所有匹配行） | 【删除】 | 任意角色 | `1900000000000000011` | 清理已移除旧菜单的角色授权 |

> 注意：脚本仅自动授予默认 `admin` 角色（`f6817f48af4fb3af11b9e8bf182f618b`）；其他业务角色（如审核员、内容编辑）需要在系统「角色管理」中按需勾选授权。

#### 10.2.2 前置 `textbook-agent-menu.sql` 数据明细（非幂等）

脚本位于 `jeecg-boot/db/textbook-agent-menu.sql`，需先于 `textbook-content-menu.sql` 执行（若库中尚未初始化）：

- **`sys_dict_item`**：在现有 `ai_app_type` 字典（`dict_id = '1894701158027554818'`）下新增一条字典项（`id = '1900000000000000001'`，`item_text = '教材配置'`，`item_value = 'chatTextbook'`，`sort_order = 3`，`status = 1`），用于将教材 Agent 与普通 AI 应用区分开。
- **`sys_permission`**：创建 `1900000000000000002`（`教材Agent管理`）；该脚本为纯 `INSERT`，重复执行会因主键冲突失败，需先检查是否已存在。

### 10.3 PostgreSQL 改动：连接复用与建表策略

教材内容管理、在线图谱编辑与审核流全部建在现有 PostgreSQL 实例的 `public` schema 下，脚本为 `jeecg-boot/db/textbook-content-pg-schema.sql`：

- **连接复用**：`TextbookPgClient` 直接读取配置项 `jeecg.ai-rag.embed-store.{host,port,database,user,password}`（本地默认 `127.0.0.1:15432/jeecg_pgvector`），与 pgvector 向量存储共用同一个 PG 库，不新增数据库连接池或独立中间件。
- **访问方式**：三个控制器（`TextbookContentController`、`TextbookGraphController`、`TextbookReviewController`）统一通过 `TextbookPgClient.withConnection()` / `inTransaction()` 使用原生 JDBC + `PreparedStatement` 操作 PG，事务内失败自动回滚。
- **版本与扩展依赖**：使用了 PostgreSQL 13+ 内置函数 `gen_random_uuid()`（本地 `docker-compose.local.yml` 为 `pgvector/pgvector:pg16`）；不额外依赖 `pgcrypto` 或 `uuid-ossp`。
- **幂等性**：整份脚本包裹在 `begin; ... commit;` 中，全部 DDL 采用 `IF NOT EXISTS`、`ADD COLUMN IF NOT EXISTS`、`DROP CONSTRAINT IF EXISTS` + `ADD CONSTRAINT`、`CREATE OR REPLACE VIEW`，支持安全重复执行。

### 10.4 教材目录与课程衍生内容表（新增 3 张表）

由 `TextbookContentController`（`/airag/textbook/content/*`）读写，替代前端早期静态硬编码文件，并提供版本化编辑与回滚能力。

#### 10.4.1 <span style="color:#c62828">【新增】`public.textbook_books`</span>：教材目录与书籍级元数据

替代前端硬编码的 `books.json`、`catalog.json`、`podcasts.json`。

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `book_id` | `text` | `PRIMARY KEY`, `CHECK (book_id <> '')` | 教材 ID（接口校验 `^[A-Za-z0-9_-]{1,64}$`） |
| `title` | `text` | `NOT NULL DEFAULT ''` | 教材主标题（保存接口要求非空） |
| `subtitle` | `text` | `NOT NULL DEFAULT ''` | 教材副标题 |
| `description` | `text` | `NOT NULL DEFAULT ''` | 教材简介 |
| `cover` | `text` | `NOT NULL DEFAULT ''` | 封面资源路径；`UPSERT` 时若新值为空串则保留原库封面 |
| `author` | `text` | `NOT NULL DEFAULT ''` | 作者 / 编者 |
| `category` | `text` | `NOT NULL DEFAULT ''` | 教材分类 |
| `meta_json` | `jsonb` | `NOT NULL DEFAULT '{}'::jsonb` | 书籍扩展元信息 JSONB（保存时同步写入基础字段快照） |
| `catalog_json` | `jsonb` | `NOT NULL DEFAULT '[]'::jsonb` | 教材目录树 JSONB；局部更新未传 `catalog` 时保留原值 |
| `podcasts_json` | `jsonb` | `NOT NULL DEFAULT '[]'::jsonb` | 教材播客清单与音频元数据 JSONB；局部更新未传 `podcasts` 时保留原值 |
| `enabled` | `boolean` | `NOT NULL DEFAULT true` | 是否启用展示 |
| `updated_by` | `text` | 可空 | 最后修改人 ID（来自当前登录用户） |
| `updated_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 最后更新时间 |

#### 10.4.2 <span style="color:#c62828">【新增】`public.content_documents`</span>：五类课程衍生内容当前版本

统一承载思政、知识点、知识卡片、单元图谱与播客台词的最新生效版本。

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `book_id` | `text` | `NOT NULL`, `CHECK (book_id <> '')` | 所属教材 ID（联合主键第 1 列） |
| `type` | `text` | `NOT NULL`, `CHECK (type IN ('kp','ideology','card','unitGraph','podcast'))` | 内容类型（联合主键第 2 列，约束名 `content_documents_type_check`） |
| `doc_id` | `text` | `NOT NULL`, `CHECK (doc_id <> '')` | 文档标识，如课时/单元 ID（联合主键第 3 列，接口校验 `^[A-Za-z0-9_.-]{1,80}$`） |
| `payload` | `jsonb` | `NOT NULL` | 文档内容包装对象，统一格式 `{"text": "<正文或格式化JSON>"}`；`card`/`unitGraph`/`podcast` 写入前做 JSON 校验并格式化 |
| `status` | `text` | `NOT NULL DEFAULT 'approved'` | 文档状态标识 |
| `rev` | `bigint` | `NOT NULL DEFAULT 1` | 乐观锁版本号；首次写入为 `1`，每次更新/回滚/恢复递增 `+1` |
| `updated_by` | `text` | 可空 | 最后修改人 ID |
| `updated_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 最后修改时间 |
| `deleted_at` | `timestamptz` | 可空 | 软删除时间戳；`NULL` 为有效，删除后再次保存同一主键会重置为 `NULL` |

- **主键与索引**：
  - `PRIMARY KEY (book_id, type, doc_id)`
  - 部分索引 `content_documents_book_idx ON public.content_documents (book_id, type) WHERE deleted_at IS NULL`
- **并发与版本机制**：
  - 单份保存（`PUT /airag/textbook/content/file`）在事务内执行 `SELECT ... FOR UPDATE` 锁定目标行；若未传 `force=true` 且请求 `rev` 与当前 `rev` 不相等，直接返回业务码 `409`（`code: "CONFLICT"`）并附带 `currentRev` 与 `currentContent`，由前端决定刷新对比或强制覆盖。
  - 管理员批量导入（`POST /airag/textbook/content/batch`，单次上限 2000 份）在单事务内以 `force=true` 写入并自动归档旧版本。

#### 10.4.3 <span style="color:#c62828">【新增】`public.content_document_versions`</span>：课程内容历史版本归档

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `id` | `bigserial` | `PRIMARY KEY` | 自增归档记录 ID |
| `book_id` | `text` | `NOT NULL` | 所属教材 ID |
| `type` | `text` | `NOT NULL` | 内容类型 |
| `doc_id` | `text` | `NOT NULL` | 文档 ID |
| `rev` | `bigint` | `NOT NULL` | 被归档的历史版本号 |
| `payload` | `jsonb` | `NOT NULL` | 该版本的 `{"text": "..."}` 快照 |
| `actor_id` | `text` | 可空 | 触发归档（执行覆盖/删除）的操作人 ID |
| `actor_name` | `text` | 可空 | 操作人姓名 |
| `created_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 归档时间 |

- **约束与索引**：
  - `UNIQUE (book_id, type, doc_id, rev)`（归档写入采用 `ON CONFLICT DO NOTHING` 防重）
  - `content_document_versions_doc_idx ON public.content_document_versions (book_id, type, doc_id, rev DESC)`
- **归档与回滚语义**：每次修改或逻辑删除 `content_documents` 前，同事务先把修改前的 `currentRev` 归档到此表；调用 `POST /airag/textbook/content/rollback` 时，读取指定历史 `rev` 正文，归档当前版本后以新版本号 `rev + 1` 写回主表，因此回滚本身不会抹掉历史，也可再次撤销。

### 10.5 在线知识图谱协同编辑与快照表（新增 5 张表）

由 `TextbookGraphController`（`/airag/textbook/graph/*`）读写，支撑 2D/3D 图谱浏览与在线编辑器（`editor.tpl`）的行级多人协同编辑。

#### 10.5.1 <span style="color:#c62828">【新增】`public.graph_entities`</span>：图谱行级实体节点

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `book_id` | `text` | `NOT NULL`, `CHECK (book_id <> '')` | 所属教材 ID（联合主键第 1 列） |
| `id` | `text` | `NOT NULL` | 实体节点 ID（联合主键第 2 列） |
| `payload` | `jsonb` | `NOT NULL` | 实体完整属性 JSONB（持久化前剥离运行态 `_rev`/`_seq`） |
| `unit_id` | `text` | 可空 | 冗余提取的单元 ID（兼容顶层 `unit_id` 及 `attributes` 中 `label='unitId'`） |
| `lesson_id` | `text` | 可空 | 冗余提取的课时 ID（兼容顶层 `lesson_id` 及 `attributes` 中 `label='lessonId'`） |
| `seq` | `double precision` | `NOT NULL DEFAULT 0` | 展示与加载顺序号 |
| `rev` | `bigint` | `NOT NULL DEFAULT 1` | 行级乐观锁版本号，每次变更/软删 `+1` |
| `updated_by` | `text` | 可空 | 最后修改人 ID |
| `updated_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 最后修改时间 |
| `deleted_at` | `timestamptz` | 可空 | 墓碑软删除时间；软删实体时同事务级联软删其所有关联关系边 |

- **主键与部分索引**：
  - `PRIMARY KEY (book_id, id)`
  - `graph_entities_book_idx ON public.graph_entities (book_id, seq) WHERE deleted_at IS NULL`
  - `graph_entities_unit_idx ON public.graph_entities (book_id, unit_id) WHERE deleted_at IS NULL`

#### 10.5.2 <span style="color:#c62828">【新增】`public.graph_relations`</span>：图谱行级边关系

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `book_id` | `text` | `NOT NULL`, `CHECK (book_id <> '')` | 所属教材 ID（联合主键第 1 列） |
| `id` | `text` | `NOT NULL` | 关系边 ID（联合主键第 2 列） |
| `payload` | `jsonb` | `NOT NULL` | 关系完整属性 JSONB |
| `source_id` | `text` | `NOT NULL` | 起点实体 ID |
| `target_id` | `text` | `NOT NULL` | 终点实体 ID |
| `seq` | `double precision` | `NOT NULL DEFAULT 0` | 顺序号 |
| `rev` | `bigint` | `NOT NULL DEFAULT 1` | 行级乐观锁版本号 |
| `updated_by` | `text` | 可空 | 最后修改人 ID |
| `updated_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 最后修改时间 |
| `deleted_at` | `timestamptz` | 可空 | 墓碑软删除时间 |

- **主键与部分索引**：
  - `PRIMARY KEY (book_id, id)`
  - `graph_relations_book_idx ON public.graph_relations (book_id, seq) WHERE deleted_at IS NULL`
  - `graph_relations_source_idx ON public.graph_relations (book_id, source_id) WHERE deleted_at IS NULL`
  - `graph_relations_target_idx ON public.graph_relations (book_id, target_id) WHERE deleted_at IS NULL`

#### 10.5.3 <span style="color:#c62828">【新增】`public.graph_meta`</span>：图谱文档级元信息与全局版本

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `book_id` | `text` | `PRIMARY KEY`, `CHECK (book_id <> '')` | 教材 ID（每本教材一行） |
| `metadata` | `jsonb` | `NOT NULL DEFAULT '{}'::jsonb` | 全书图谱级元信息（如样式、分组或统计字段） |
| `doc_version` | `bigint` | `NOT NULL DEFAULT 0` | 全书图谱单调递增版本号；每次协同保存、全量导入或快照恢复均 `+1` |
| `updated_by` | `text` | 可空 | 最后修改人 ID |
| `updated_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 最后修改时间 |

#### 10.5.4 <span style="color:#c62828">【新增】`public.graph_ops`</span>：图谱变更审计日志（只追加）

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `id` | `bigserial` | `PRIMARY KEY` | 自增操作日志 ID |
| `book_id` | `text` | `NOT NULL` | 所属教材 ID |
| `doc_version` | `bigint` | 可空 | 本次操作对应的 `graph_meta.doc_version` |
| `op` | `jsonb` | `NOT NULL` | 变更明细（行级 `entity.upsert`/`entity.delete`/`relation.upsert`/`relation.delete`，或整图 `save`/`import`/`restore:<label>`） |
| `actor_id` | `text` | 可空 | 操作人 ID |
| `actor_name` | `text` | 可空 | 操作人姓名 |
| `created_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 操作时间 |

- **索引**：`graph_ops_book_idx ON public.graph_ops (book_id, created_at DESC)`
- **多人协同冲突回滚**：`POST /airag/textbook/graph/save` 传入 `ops` 数组时，逐条按 `WHERE book_id = ? AND id = ? AND rev = ? AND deleted_at IS NULL` 更新或软删；只要存在任意 1 条行级版本冲突，即汇总全部冲突条目并抛出异常回滚整笔事务，返回 `code=409`（`GRAPH_EDIT_CONFLICT`），确保不会出现“部分写入 + 脏审计日志”。

#### 10.5.5 <span style="color:#c62828">【新增】`public.graph_snapshots`</span>：整书知识图谱命名快照

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `id` | `bigserial` | `PRIMARY KEY` | 自增快照 ID |
| `book_id` | `text` | `NOT NULL`, `CHECK (book_id <> '')` | 所属教材 ID |
| `label` | `text` | `NOT NULL`, `CHECK (label <> '')` | 快照标签；内置自动标签：`initial`（首次导入）、`pre-import`（重新导入前备份）、`pre-restore`（恢复前备份） |
| `graph` | `jsonb` | `NOT NULL` | 整书图谱完整快照（含 `metadata`、`entities`、`relations`） |
| `note` | `text` | 可空 | 快照备注说明 |
| `created_by` | `text` | 可空 | 创建人 ID |
| `created_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 创建 / 覆盖时间 |

- **约束与索引**：
  - `UNIQUE (book_id, label)`（同标签通过 `ON CONFLICT (book_id, label) DO UPDATE` 覆盖更新）
  - `graph_snapshots_book_idx ON public.graph_snapshots (book_id, created_at DESC)`

### 10.6 内容审核流、复审通知与审核分工（新增 3 张表 + 1 个视图）

由 `TextbookReviewController`（`/airag/textbook/review/*`）读写；审核记录与复审通知均遵循 **append-only（只追加、不覆盖修改）** 设计，所有历史天然构成审计轨迹。

#### 10.6.1 <span style="color:#c62828">【新增】`public.review_records`</span>：审核记录表（只追加）

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `id` | `uuid` | `PRIMARY KEY DEFAULT gen_random_uuid()` | 审核记录 UUID |
| `content_type` | `text` | `NOT NULL`, `CHECK (content_type IN ('card','podcast','ideology','kp'))` | 被审内容类型（约束名 `review_records_content_type_check`；不含 `unitGraph`） |
| `review_level` | `text` | `NOT NULL`, `CHECK (review_level IN ('lesson','global'))` | 审核层级：课时级或全书全局级 |
| `book_id` | `text` | `NOT NULL`, `CHECK (book_id <> '')` | 教材 ID |
| `unit_id` | `text` | `NOT NULL DEFAULT ''` | 单元 ID（`lesson` 级必填，`global` 级必须为空串 `''`） |
| `lesson_id` | `text` | `NOT NULL DEFAULT ''` | 课时 ID（`lesson` 级必填，`global` 级必须为空串 `''`） |
| `content_id` | `text` | `NOT NULL`, `CHECK (content_id <> '')` | 被审内容对象 ID |
| `content_title` | `text` | `NOT NULL`, `CHECK (content_title <> '')` | 被审内容标题快照 |
| `content_version` | `text` | `NOT NULL DEFAULT ''` | 审核时对应的内容版本标识 |
| `status` | `text` | `NOT NULL`, `CHECK (status IN ('approved','revision_required'))` | 审核结论：通过 / 退回修改 |
| `comment` | `text` | `NOT NULL DEFAULT ''` | 审核评语 |
| `suggestion` | `text` | `NOT NULL DEFAULT ''` | 修改建议（退回修改时必填） |
| `reviewer_id` | `text` | `NOT NULL`, `CHECK (reviewer_id <> '')` | 审核人 ID |
| `reviewer_name` | `text` | `NOT NULL DEFAULT ''` | 审核人姓名 |
| `reviewer_tag` | `text` | `NOT NULL DEFAULT ''` | 审核人分工标签 |
| `created_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 审核提交时间 |

- **表级 CHECK 约束**：
  - `review_revision_needs_suggestion`：`CHECK (status <> 'revision_required' OR suggestion <> '')`（退回修改必须填写修改建议）。
  - `review_level_targets`：`CHECK ((review_level = 'lesson' AND unit_id <> '' AND lesson_id <> '') OR (review_level = 'global' AND unit_id = '' AND lesson_id = ''))`（强制层级与单元/课时归属一致）。
- **索引（5 个）**：
  - `idx_review_target ON (book_id, content_type, review_level, content_id)`
  - `idx_review_created ON (created_at DESC)`
  - `idx_review_book_created ON (book_id, created_at DESC)`
  - `idx_review_reviewer_created ON (reviewer_id, created_at DESC)`
  - `idx_review_type_status ON (content_type, status, created_at DESC)`

#### 10.6.2 <span style="color:#c62828">【新增视图】`public.review_latest`</span>：各对象最新审核结论视图

通过 PostgreSQL 特有的 `SELECT DISTINCT ON` 实时聚合每条被审对象的最新一条审核记录，供课时角标、汇总条以及 `/airag/textbook/review/latest`、`/airag/textbook/review/summary` 查询：

```sql
CREATE OR REPLACE VIEW public.review_latest AS
SELECT DISTINCT ON (book_id, content_type, review_level, content_id)
       book_id, content_type, review_level, content_id,
       content_title, content_version, status, comment, suggestion,
       reviewer_id, reviewer_name, created_at, id,
       unit_id, lesson_id, reviewer_tag
FROM public.review_records
ORDER BY book_id, content_type, review_level, content_id, created_at DESC;
```

#### 10.6.3 <span style="color:#c62828">【新增】`public.review_notices`</span>：复审通知表（只追加）

当内容退回修改并由管理员修订完成后，发布复审通知提醒审核员复查。

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `id` | `uuid` | `PRIMARY KEY DEFAULT gen_random_uuid()` | 通知 UUID |
| `book_id` | `text` | `NOT NULL`, `CHECK (book_id <> '')` | 教材 ID |
| `content_type` | `text` | `NOT NULL`, `CHECK (content_type IN ('card','podcast','ideology','kp'))` | 内容类型（约束名 `review_notices_content_type_check`） |
| `content_id` | `text` | `NOT NULL`, `CHECK (content_id <> '')` | 内容对象 ID |
| `unit_id` | `text` | 可空 | 单元 ID |
| `lesson_id` | `text` | 可空 | 课时 ID |
| `kind` | `text` | `NOT NULL DEFAULT 'revised'`, `CHECK (kind IN ('revised'))` | 通知类型（当前固定为 `revised`） |
| `message` | `text` | `NOT NULL`, `CHECK (message <> '' AND char_length(message) <= 500)` | 修订处理说明（必填且不超过 500 字符） |
| `actor_id` | `text` | `NOT NULL`, `CHECK (actor_id <> '')` | 发布人 ID（仅管理员可发布） |
| `actor_name` | `text` | 可空 | 发布人姓名 |
| `resolved_record_id` | `uuid` | `REFERENCES public.review_records(id) ON DELETE SET NULL` | 关联的审核记录外键（记录删除时置空） |
| `created_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 发布时间 |

- **索引（2 个）**：
  - `review_notices_target_idx ON (book_id, content_type, content_id, created_at DESC)`
  - `review_notices_book_created_idx ON (book_id, created_at DESC)`

#### 10.6.4 <span style="color:#c62828">【新增】`public.book_review_assignments`</span>：审核与图谱编辑分工表

| 字段 | 类型 | 约束 / 默认值 | 含义与读写说明 |
|---|---|---|---|
| `id` | `bigserial` | `PRIMARY KEY` | 自增分工 ID |
| `book_id` | `text` | `NOT NULL`, `CHECK (book_id <> '')` | 教材 ID |
| `tag` | `text` | `NOT NULL`, `CHECK (tag <> '')` | 人员 / 分组标签 |
| `scope_type` | `text` | `NOT NULL DEFAULT 'book'`, `CHECK (scope_type IN ('book','unit','lesson'))` | 负责范围粒度：整书 / 单元 / 课时 |
| `scope_id` | `text` | `NOT NULL DEFAULT ''` | 范围目标 ID；`scope_type = 'book'` 时固定为空串 `''` |
| `role` | `text` | `NOT NULL DEFAULT 'reviewer'`, `CHECK (role IN ('reviewer','graph_editor'))` | 分工角色：内容审核员 / 图谱编辑员 |
| `created_at` | `timestamptz` | `NOT NULL DEFAULT now()` | 创建时间 |

- **约束与索引**：
  - `UNIQUE (book_id, tag, scope_type, scope_id, role)`
  - `book_review_assignments_tag_idx ON (tag, book_id)`
  - `book_review_assignments_book_idx ON (book_id, role)`
- **写入策略**：`PUT /airag/textbook/review/assignments` 在单事务内按 `(book_id, tag)` 执行 `DELETE` 后批量 `INSERT ... ON CONFLICT DO NOTHING` 全量覆盖。

### 10.7 教材资源管理表与 RAG 表的边界区分（重点防混淆）

这两组表服务于不同业务闭环，切勿混用或误认为重复建设：

| 对比维度 | 教材 RAG 表（MySQL `airag_textbook_*` + PG 动态向量表） | 教材资源管理表（PG `public.*` 11 表 + 1 视图） |
|---|---|---|
| 核心用途 | 教材正文块 JSON 解析、向量检索、分片溯源与 AI 问答工具调用 | 教材目录维护、五类衍生内容在线编辑/版本回滚、图谱 2D/3D 在线协同、审核流 |
| 教材标识列 | `textbook_id`（绑定到 `knowledge_id` 与版本 `import_id`） | `book_id`（直接作为业务分区键，不绑定 `knowledge_id`） |
| 知识图谱表 | MySQL `airag_textbook_graph_entity/relation/link` + `import.graph_json`：按 `import_id` 冻结的检索快照，用于 `searchByGraph` 映射到章节 `section_id` | PG `graph_entities/relations/meta/ops/snapshots`：行级在线可编辑主库，支持多人协同乐观锁、变更审计与快照恢复 |
| 正文存储 | `airag_textbook_lesson.blocks_json`（课时原始块 JSON，版本冻结） | `content_documents.payload`（思政/KP/卡片/播客/单元图谱衍生内容，行级乐观锁 + 历史版本表） |
| 数据流向 | 当前未自动双向同步：在线图谱编辑结果如需进入 RAG 问答，需导出/提交对应图谱 JSON 并触发该教材 RAG 重建 | 独立读写 PG，直接服务后台「教材内容管理」「内容审核记录」及前端 `/textbook-portal` |

### 10.8 数据库迁移与部署执行顺序及注意事项

由于项目默认关闭 Flyway（`spring.flyway.enabled: false`），且 `docker-compose.local.yml` 当前仅自动挂载到 `06-textbook-agent-menu.sql`（未自动挂载块 JSON 迁移、教材资源管理菜单与 PG 内容建表脚本），新环境初始化或老环境升级需按以下顺序手动执行：

1. **MySQL 业务主库（如 `jeecg-boot`）执行顺序**：
   - （如尚未执行过前置脚本）执行 `jeecg-boot/jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql/V3.9.5_2__textbook_session_history.sql`（建会话与消息表）。
   - （如尚未执行过前置脚本）检查 `sys_dict_item` / `sys_permission` 后执行 `jeecg-boot/db/textbook-agent-menu.sql`（非幂等）。
   - （若老库已有 `airag_textbook_*` 表）备份后暂停上传构建，执行 `jeecg-boot/db/textbook-block-json-migration.sql`（幂等；如有历史异常 ID 或重复暂存会阻断并提示人工处理）。
   - 执行 `jeecg-boot/db/textbook-content-menu.sql`（幂等，将「教材Agent管理」迁入「教材资源管理」并新增「教材内容管理」「内容审核记录」及 `admin` 授权）。
2. **PostgreSQL 向量与内容库（如 `jeecg_pgvector`）执行命令**：
   ```bash
   psql -U postgres -d jeecg_pgvector -v ON_ERROR_STOP=1 -f jeecg-boot/db/textbook-content-pg-schema.sql
   ```
   - 确保目标实例为 **PostgreSQL 13+** 且与后端 `jeecg.ai-rag.embed-store.*` 指向同一个库。
   - 脚本全部幂等，可重复执行；执行完成后可通过 `GET /airag/textbook/content/health`（无需登录，`@IgnoreAuth`）检查 PG 连通性。
3. **上线后核查要点**：
   - 管理端左侧菜单出现「教材资源管理」一级目录，下含「教材Agent管理」「教材内容管理」「内容审核记录」三项，且旧 `1900000000000000011` 菜单已移除。
   - 非 `admin` 角色若需进入管理端或审核页面，需在系统「角色管理」补齐对应菜单授权。
   - 若将历史静态数据迁移入库（如仓库中 `jeecg-boot/db/backups/aibook-cloud-pg-backup-20261126.json`），需在建表完成后通过管理端导入或专用导入脚本写入，切勿覆盖未备份的生产表。

## 11. 召回时用了哪些库、查询哪些字段

```mermaid
flowchart LR
    A[用户问题 / searchContent 工具] --> B[MySQL 知识库与模型配置]
    B --> C[MySQL binding + COMPLETE import]
    C --> D[EmbeddingModel 问题向量]
    D --> E[PG embedding 距离 + metadata 过滤]
    E --> F[命中 chunkId 与 score]
    F --> G[MySQL chunk + section + lesson JOIN]
    G --> H[新增 sourceRefs + lessonRecordId]
    H --> I[排序、去重、有效性过滤]
    I --> J[模型精简文本 / 前端轻量标识]
    J --> K[按需详情：正式 lesson JSON 中定位 block 和 ref]
    style H stroke:#c62828,color:#c62828
    style K stroke:#c62828,color:#c62828
```

### 步骤 1：工具或服务接收 query【保留】

当前模型 `searchContent` 调用 `service.search(query, null, 8)`；普通服务 topK 默认 5，最多 50；query 长度 1～2000。本次不新增独立 HTTP 搜索接口。

### 步骤 2：MySQL 加载知识库与模型【保留】

现有 JDBC 查询：

```sql
SELECT name, embed_id, tenant_id, type
FROM airag_knowledge
WHERE id = ?;

SELECT id, provider, model_name, base_url,
       credential, model_type, activate_flag
FROM airag_model
WHERE id = ?;
```

name/type 用于知识库信息与类型校验；embed_id 选择向量模型；tenant_id 表示归属。模型 provider/model_name/base_url/credential 用于调用，model_type 与 activate_flag 用于检查模型类型和启用状态。凭据只在后端使用，不返回前端或进入向量 Metadata。

### 步骤 3：MySQL 取全部有效教材版本【保留】

```sql
SELECT i.id, i.vector_table, i.dimension, i.model_key
FROM airag_textbook_binding b
JOIN airag_textbook_import i ON i.id = b.active_import_id
WHERE b.knowledge_id = ?
  AND i.state = 'COMPLETE';
```

取得各教材的 importId、PG 表名、维度和模型身份。当前搜索已经遍历知识库中的有效教材绑定；主要缺口在上传构建端，而不是该版本遍历机制。

### 步骤 4：LangChain4j 生成问题向量【保留】

`EmbeddingModel.embed(query)` 只对本次问题向量化一次，再用于各有效版本。检查当前 modelKey 与版本一致，向量长度等于 dimension；模型变了应重建，不能只因维度相同就复用索引。

### 步骤 5：LangChain4j 查询 PG 向量【保留】

`EmbeddingSearchRequest` 参数：

```text
queryEmbedding = 问题向量
maxResults     = min(topK × 3, 150)
minScore       = 0.5
filter         = metadata.importId == 当前有效版本
可选追加       = metadata.sectionId IN 限定章节集合
```

PG 查询 embedding 的余弦距离，用 metadata.importId 过滤版本、sectionId 过滤章节，再返回 `EmbeddingMatch<TextSegment>`。业务读取 `match.score()` 和 `match.embedded().metadata().getString("chunkId")`。

当前分数 `score = (1 + cosineSimilarity) / 2`，不是答案正确率。当前 `.useIndex(false)`，**不能说项目已经配置 HNSW/IVFFlat**；大规模向量索引优化不属于本次文档方案实施。

### 步骤 6：JDBC 用版本与 chunkId 回 MySQL【修改】

拟在当前 readHit JOIN 中增加 c.source_refs 和 l.id：

```sql
SELECT c.content, c.start_offset, c.end_offset, c.source_refs,
       s.id AS section_id, s.title_path,
       l.id AS lesson_record_id,
       l.textbook_id, l.unit_id, l.lesson_id, l.filename
FROM airag_textbook_chunk c
JOIN airag_textbook_section s
  ON s.import_id = c.import_id AND s.id = c.section_id
JOIN airag_textbook_lesson l
  ON l.import_id = s.import_id AND l.id = s.lesson_record_id
WHERE c.import_id = ? AND c.id = ?;
```

| 表与字段 | 用途 |
|---|---|
| chunk.content、start/end | 干净正文与干净章节位置 |
| chunk.source_refs | 【新增】块来源数组，JSON 解析成数组再返回 |
| section.id、title_path | 章节定位与标题展示 |
| lesson.id | 【新增返回】正式快照课时记录定位 |
| lesson.textbook/unit/lesson_id | 业务归属 |
| lesson.filename | 来源文件展示名称 |

上述是新块入口查询示意，旧 API 的 dataHash 可按兼容约定另行保留。正常召回不读取完整 blocks_json，不查 ref，也不重新扫描标记。ref 的读取延后到按需来源详情。

### 步骤 7：排序、去重、过滤【保留】

沿用按 score 降序，再按“标题路径 + 正文”去重，过滤无效短正文，最终截取 topK。当前逐候选回表，本次不顺带改成批量 SQL。

同文去重只保留最高分那条的来源，不代表聚合了其他教材/课时全部同文来源。若产品要求展示所有同文出处，应另行扩展去重聚合契约。

## 12. 召回后怎样找到原块和外部 ref

SourceRef 已经告诉前端/服务端“哪个块、块内哪一段”；不需要在召回 content 里找标记。

来源详情的逻辑：

1. 从 Hit 取得 importId、lessonRecordId、sourceRefs。
2. 校验 importId 属于当前 knowledgeId 以及用户可访问的范围。
3. 查询正式 `lesson.blocks_json`，不能读可被重传覆盖的 source.content。
4. 解析 blocks，按 blockId 找对应对象。
5. 取 block.ref 用于外部原文跳转，取 block.text 和 `[startOffset,endOffset)` 用于高亮。

```sql
SELECT l.blocks_json
FROM airag_textbook_lesson l
JOIN airag_textbook_import i ON i.id = l.import_id
WHERE i.knowledge_id = ?
  AND i.id = ?
  AND l.id = ?
  AND i.state = 'COMPLETE';
```

该 SQL 是正式快照来源回查示意，不是已新增的接口；需要访问活动版本还是允许历史 COMPLETE 版本，必须根据最终详情权限契约补充条件。

【建议】复用分片详情接口按需丰富来源，而不是立即新增块查询接口。丰富后的某个来源可呈现为：

```json
{
  "blockId": "block-c",
  "startOffset": 0,
  "endOffset": 28,
  "ref": "fm-doc-id-1599dc5ead16fe6c",
  "type": "paragraph",
  "text": "熟悉航班运行流程和安全规定，了解乘务员的职责和工作要求；"
}
```

其中 ref/type/text 是回查时从正式 blocks_json 取出的展示数据，不是必须重复存进 chunk.source_refs 的字段。

UTF-16 范围是 Java/JavaScript 字符串下标，不是 UTF-8 字节数，也不是 Unicode 码点数。服务端与前端必须使用一致契约，并校验不切开 Emoji 的代理对；不能直接把该范围用于文件字节切片。

**分片来源不等于模型回答逐句来源。**模型可能综合多个 Chunk，本方案确保检索片段可回查，不自动保证模型每个生成句子与某个块精确一一对应。

## 13. 最后用什么包装、返回什么

### 13.1 服务层完整 Hit【修改】

现有 `Map<String,Object>` 包装可以保留，拟新增 lessonRecordId 和 sourceRefs；下面使用符号化内部 ID 示意，真实内部 ID 仍按现有生成规则：

```json
{
  "score": 0.83,
  "importId": "import-version-a",
  "chunkId": "chunk-a",
  "sectionId": "section-a",
  "lessonRecordId": "lesson-record-a",
  "textbookId": "8753330031725715456",
  "unitId": "7989331510455501875",
  "lessonId": "7989338958046234923",
  "filename": "7989338958046234923.json",
  "titlePath": "学习目标 / 知识目标",
  "startOffset": 0,
  "endOffset": 34,
  "content": "知识目标\n\n熟悉航班运行流程和安全规定，了解乘务员的职责和工作要求；",
  "sourceRefs": [
    { "blockId": "block-b", "startOffset": 0, "endOffset": 4 },
    { "blockId": "block-c", "startOffset": 0, "endOffset": 28 }
  ]
}
```

顶层 start/end 是 section.content 坐标，sourceRefs 内 start/end 是各自 block.text 坐标。示例 Chunk 长度为 34，其中两个换行没有块来源。

### 13.2 给大模型：仍精简为三个字段【保留】

`TextbookToolBuilder.compactHitForTool()` 继续只给：

```json
{
  "titlePath": "学习目标 / 知识目标",
  "sectionId": "section-a",
  "content": "知识目标\n\n熟悉航班运行流程和安全规定，了解乘务员的职责和工作要求；"
}
```

当前正文最长 1200 字符，超长截断。模型不需要 blockId/ref/sourceRefs 原始快照，也不必在输入里携带重复标记。sectionId 保留用于章节下钻。

### 13.3 给前端：SSE 继续只带轻量标识【修改标识】

`POST /airag/textbook/chat` 通过 `SseEmitter` 返回 session、message、done、error。调试接口 `POST /airag/textbook/chat/complete` 额外返回 intent 和 tool。

【建议】tool 事件的命中标识增加 importId、lessonRecordId、教材归属；新标识不用单个 dataHash 代替完整来源，也不携带整份 JSON 和全部正文：

```json
{
  "importId": "import-version-a",
  "chunkId": "chunk-a",
  "sectionId": "section-a",
  "lessonRecordId": "lesson-record-a",
  "textbookId": "8753330031725715456",
  "lessonId": "7989338958046234923",
  "titlePath": "学习目标 / 知识目标",
  "score": 0.83
}
```

这是 tool 事件中单个命中对象的示意，不是完整 SSE 事件包装。来源正文由详情按需拉取。

### 13.4 给前端：详情使用 Jeecg Result【修改】

当前 `GET /airag/textbook/chunk?knowledgeId=...&chunkId=...` 使用 `Result.OK(service.chunkDetail(chunkId))`。

拟扩展详情 result 包含：importId、chunkId、sectionId、lessonRecordId、业务 ID、标题、正文、章节范围、sourceRefs；【建议】按需回查并返回丰富来源列表。sourceRefs 必须是 JSON 数组，不是转义后的 JSON 字符串。

多教材与历史版本要额外注意：

- 当前 chunkDetail 使用 `activeRunId()` 选择活动版本，不能仅加返回字段就认定支持按指定教材/历史版本定位。
- 【建议】请求增加 importId，以 `knowledgeId + importId + chunkId` 定位并检查归属；活动版本访问仍要有明确约束。
- 若要重建后点击旧聊天的来源，必须明确允许历史 COMPLETE 版本并保留对应 lesson/chunk 数据；只在 SSE 中增加 importId 并不足够。
- 不设计新的“所有历史版本均可匿名访问”行为；现有入口的认证/租户边界需要在实施时审查，不能把归属 ID 当访问凭证。

## 14. 实施时需要修改哪些文件

以下是**计划清单，不是本次已修改文件**：

| 位置 | 需要调整什么 |
|---|---|
| `TextbookSourceInput` | 【修改】不再说明固定 Markdown；新增或调整 lesson JSON 的输入 DTO |
| `TextbookSourceController` | 【修改】接收 .json；build 明确 textbookId；图谱上传与列表按教材归属 |
| `saveTextbookSources()` / 文件校验 | 【修改】解析 meta + blocks，替换 `.md`/frontmatter/文件名身份校验 |
| 暂存 source 唯一键与 UPSERT | 【修改】按业务 lesson 身份覆盖，不能继续只靠文件名 |
| `buildFromSources()` / `sourceRows()` | 【修改】按教材读取 JSON，取消临时 .md 投影流程 |
| `TextbookParser` 或独立块解析组件 | 【新增逻辑】块校验、章节堆栈、文本组装及块范围映射 |
| Lesson / Section / Chunk 数据结构 | 【修改】JSON 快照、可空旧坐标；【新增】SourceRef 列表；【建议】headingBlockId |
| parser VERSION / 指纹 | 【修改】新的输入、顺序与解析规则纳入指纹，避免跳过重建 |
| 数据库迁移 / `createSchema()` | 【新增】blocks_json、source_refs；【建议新增】heading_block_id；【修改】旧列约束与暂存索引 |
| `saveBundle()` | 【修改】保存完整正式 JSON、干净正文、来源数组 |
| `importBundle()` | 【修改】块派生 TextSegment 输入、兼容 Metadata 与新版本数据；保留发布隔离 |
| `verifyContent()` | 【修改】从块重建校验，不再依赖 Markdown substring；来源范围和图谱规则同步审查 |
| `readHit()` | 【修改】新增 source_refs 与 lessonRecordId 查询及返回 |
| `chunkDetail()` / 详情 Controller | 【修改】正文来源；【建议】显式 importId 定位、历史访问与归属校验 |
| `identifyHit()` | 【修改】新来源标识；【建议】增加版本和课时快照定位 |
| 图谱解析与映射 | 【修改】多教材取源，ref 或 blockID 匹配契约，旧 data_hash 依赖兼容 |
| 教材上传页面 | 【修改】入口说明、.json 接受规则、教材级构建选择；实际页面文件需实施时定位 |
| 现有测试 | 【修改 / 新增】JSON 入口、顺序、映射、版本、召回与包装验证 |

图谱表先保留不等于图谱逻辑无需变化。当前 matched 校验使用 `graph_link.data_hash <=> section.data_hash`：可以短期适配外部 ref，也可以后续把图谱输入升级为块 ID，但需处理重复 ref 和作用域，不能无条件把 blockId 填进 data_hash。

## 15. 多教材的最小版本策略

**第一阶段继续教材级全量重建，不承诺 lesson/block 级增量向量更新。**

例如教材 A 有 20 个 lesson，修改其中 1 个：

1. 上传该 lesson 的新 JSON 到暂存，同一业务身份覆盖。
2. 构建教材 A 时，读取 A 的全部 20 个 lesson 暂存快照。
3. 为 A 创建新 importId，保存全部 lesson/section/chunk，构建该版本向量。
4. 校验成功后仅切换 A 的活动绑定；B 的已发布数据不变。
5. A 的旧正式版本仍与旧聊天来源对应，不被此次上传覆盖。

构建必须锁定本次输入快照；不能在读取一半 lesson 后混入并发上传的新内容。可以复用现有构建锁并明确上传互斥，或在一致性读取中取完整输入；选择方式需实施时确定。

暂存的范围也要明确：

- 单 lesson 重传是局部覆盖，不代表删除没有上传的其他 lesson。
- 构建时取到的全部 lesson 必须符合本教材完整清单，不能只因存在一个 JSON 就当完整教材。
- 【待确认】删除 lesson 是显式删除暂存再全量构建，还是由教材完整清单定义；不要自动根据“这次没上传”删除。
- 【待确认】清空某教材暂存是否应有 textbookId 范围，避免当前按知识库/category 清空误删其他教材来源。

这些属于多教材流程必要边界，不通过增加 blocks_json 字段自动获得。

## 16. 验证项与仍需确认的边界

### 16.1 应进入现有测试体系的验证项

1. JSON meta 业务 ID 是字符串；未知 schema、非法 type、块 ID 重复、ordinal 冲突拒绝。
2. 重排保留块 ID；规范化 JSON 保留数组顺序；换文件名不造成同 lesson 重复。
3. 同一 ref 重复出现、同一 blockId 出现在不同 lesson 时，来源仍准确。
4. 一 Chunk 多 Block、长 Block 多 Chunk、overlap 来源范围均正确。
5. 分隔符无伪造来源；无 ref 的块仍有内部来源；无标题正文不丢失。
6. Emoji、CRLF、空文本边界与 UTF-16 代理对处理一致；如改 text，则位置映射有测试。
7. section/chunk 干净正文可重建；SourceRef 的文本与块内范围严格一致。
8. 新版本保存 blocks_json，markdown 和旧章节坐标可空；旧 source_refs NULL 不误报为已迁移。
9. 同知识库两本教材可暂存，按教材构建与图谱匹配不串教材。
10. 指纹包含块顺序、引用和规则版本；仅缩进/对象键顺序变化不触发无意义重建。
11. 失败不切换活动版本，向量数与 Chunk 数一致；并发上传不能污染本次快照。
12. readHit / chunkDetail 返回数组；模型工具仍只传三个字段，SSE 保持轻量。
13. 指定版本详情校验知识库和教材归属；历史来源回查使用正式 JSON 而非暂存。
14. 图谱旧 data_hash 依赖与重复 ref 的 matched/ambiguous 行为有明确测试。

### 16.2 尚需确认，不作为已经决定或实现的内容

- 图片、表格、列表等 Block 类型与可检索文本协议。
- 教材目录入口、unit/lesson 顺序以及完整 lesson 清单。
- heading_block_id 建议项和标题是否纳入 section.content 的固定规则。
- 图谱是否仍必填，外部 ref 与图谱 blockID 的最终匹配契约。
- 历史聊天访问旧版本来源的权限与数据保留周期。
- 文件/块数量限制、异步构建任务与失败索引清理。
- 当前 19 位业务 ID 校验是否保留。

本次仅修改方案文档，没有执行上述业务测试，也没有实施任何 SQL 或 JSON 数据导入。

## 17. 当前代码定位

### 17.1 教材 RAG 块 JSON 与溯源链路

路径为仓库相对路径，行号对应初稿整理时版本；后续实施会移动：

- `jeecg-boot/db/textbook-block-json-migration.sql`：MySQL 教材块 JSON 幂等迁移脚本（新增 `blocks_json`/`source_refs`/`heading_block_id`、`data_hash -> source_ref` 重命名、`source_identity` 与 `knowledge_textbook` 索引）。
- `jeecg-boot/jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql/V3.9.5_2__textbook_session_history.sql`：教材 AI 会话与消息历史表建表脚本（`airag_textbook_session` / `airag_textbook_message`）。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookSourceInput.java:1`：当前文件名 + Markdown 文本入口。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookSourceController.java:44`：上传教材入口，构建接口在同文件。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookParser.java:49`：parser-v3、1000/100 分片参数与 Markdown 结构。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookParser.java:164`：受限 meta 解析。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookParser.java:207`：CommonMark 标题解析。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookParser.java:359`：现有分片逻辑。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:206`：导入、维度探测、BUILDING 到发布。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:251`：Metadata、TextSegment 与批量 Embedding。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:307`：saveBundle 业务数据保存。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:385`：当前 Markdown substring 与图谱 data_hash 校验。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:532`：向量召回、回表、排序去重。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:791`：当前仅活动版本的分片详情。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:830`：readHit JOIN 查询。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:1149`：MySQL `createSchema()` 建表定义及旧 `source_file` 索引阻断检查。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:1206`：PG 表名生成与 `useIndex(false)`。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookToolBuilder.java:352`：模型工具三个字段的精简包装。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookToolBuilder.java:375`：SSE 命中标识包装。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookChatController.java:47`：聊天 SseEmitter。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookChatController.java:62`：分片详情 Result.OK。

### 17.2 教材资源管理数据库脚本与核心代码

- `jeecg-boot/db/textbook-agent-menu.sql`：MySQL 前置脚本，新增 `chatTextbook` 应用类型字典项与「教材Agent管理」菜单。
- `jeecg-boot/db/textbook-content-menu.sql`：MySQL 幂等菜单脚本，创建「教材资源管理」一级分组、迁移「教材Agent管理」、新增「教材内容管理」「内容审核记录」、移除旧菜单 `1900000000000000011` 并授予 `admin` 权限。
- `jeecg-boot/db/textbook-content-pg-schema.sql`：PostgreSQL 幂等建表脚本，在 `public` schema 创建 11 张表 + `review_latest` 视图及全部约束和索引。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/content/TextbookPgClient.java`：PG 连接器，复用 `jeecg.ai-rag.embed-store.*` 配置并提供事务封装与当前操作人解析。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/content/TextbookContentController.java`：教材元数据（`textbook_books`）与五类衍生内容（`content_documents` / `content_document_versions`）管理、乐观锁保存、批量导入与历史回滚接口。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/content/TextbookGraphController.java`：知识图谱行级协同读写（`graph_entities` / `graph_relations` / `graph_meta`）、变更审计（`graph_ops`）与整书快照恢复（`graph_snapshots`）接口。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/content/TextbookReviewController.java`：审核记录（`review_records` / `review_latest`）、复审通知（`review_notices`）与审核分工（`book_review_assignments`）接口。
- `jeecgboot-vue3/src/views/super/airag/aitextbook/TextbookPortal.api.ts`：前端教材内容、图谱与审核 API 定义。
- `jeecgboot-vue3/src/views/super/airag/aitextbook/portal/TextbookContentAdmin.vue` / `TextbookReviewAdmin.vue`：管理端「教材内容管理」「内容审核记录」页面。

## 18. 一句话总结

**教材 RAG 链路按 lesson 上传有序块 JSON 并在现有 MySQL 保存版本化原始快照（`blocks_json`）与分片来源（`source_refs`），PG 向量表只负责召回 `chunkId`；「教材资源管理」则在 MySQL 统一分组菜单权限，并复用同一 PostgreSQL 实例新建 11 张业务表与 1 个视图承载教材目录、五类衍生内容版本归档、知识图谱行级协同编辑与只追加审核流，零新增数据库中间件。**

## 19. 数据库改动前后对照总表（修改前 vs 修改后）

| 数据库 | 模块 | 表 / 视图 | 修改前 | 修改后 | 对应脚本 / 代码 |
|---|---|---|---|---|---|
| MySQL | 教材 RAG | `airag_textbook_source` | `textbook_id`/`unit_id`/`lesson_id` 可空；`content` 存 Markdown；按唯一键 `source_file(knowledge_id, category, filename)` 覆盖，无教材级查询索引 | `textbook_id NOT NULL`，`unit_id`/`lesson_id NOT NULL DEFAULT ''`（`graph` 归一化为空串）；`content` 存完整 lesson 块 JSON；删除 `source_file`，<span style="color:#c62828">新增唯一键 `source_identity(knowledge_id, category, textbook_id, unit_id, lesson_id)` 与索引 `knowledge_textbook(knowledge_id, textbook_id, category)`</span> | `textbook-block-json-migration.sql`、`TextbookImportService` |
| MySQL | 教材 RAG | `airag_textbook_lesson` | 仅 `markdown LONGTEXT NOT NULL`，无块 JSON 字段 | `markdown` 改为 `LONGTEXT NULL`（兼容历史）；<span style="color:#c62828">新增 `blocks_json JSON NULL`</span> 保存正式版本完整 `{schemaVersion, meta, blocks}` | `textbook-block-json-migration.sql` |
| MySQL | 教材 RAG | `airag_textbook_section` | 含 `data_hash VARCHAR(128)`；`start_offset`/`end_offset` 为 `INT NOT NULL`；无 `heading_block_id`；`content` 含 `{data-hash}` 标记 | `data_hash` 重命名为 `source_ref VARCHAR(128) NULL`；<span style="color:#c62828">新增 `heading_block_id VARCHAR(128) NULL`</span>；`start_offset`/`end_offset` 改为 `INT NULL`；`content` 存块组装的干净正文 | `textbook-block-json-migration.sql` |
| MySQL | 教材 RAG | `airag_textbook_chunk` | 仅存分片正文与章节偏移，无独立分片来源字段 | <span style="color:#c62828">新增 `source_refs JSON NULL`</span> 保存有序 `{blockId, startOffset, endOffset}` 数组；`content` 存干净正文 | `textbook-block-json-migration.sql` |
| MySQL | 教材 RAG | `airag_textbook_graph_link` | 章节映射引用列名为 `data_hash VARCHAR(128)` | `data_hash` 重命名为 `source_ref VARCHAR(128) NULL` | `textbook-block-json-migration.sql` |
| MySQL | 教材 RAG | `airag_textbook_import` / `airag_textbook_binding` / `airag_textbook_graph_entity` / `airag_textbook_graph_relation` | 现有表结构 | 表结构保留不变（仅 `import.content_hash` 改为基于规范化块 JSON 与规则版本计算） | `TextbookImportService` |
| MySQL | 教材资源管理 | `sys_dict_item` | `ai_app_type` 字典中无教材配置类型 | 新增字典项 `1900000000000000001`（`item_text='教材配置'`，`item_value='chatTextbook'`，`sort_order=3`） | `textbook-agent-menu.sql` |
| MySQL | 教材资源管理 | `sys_permission` | 无「教材资源管理」一级目录；「教材Agent管理」（`...002`）挂在「AI大模型」下（`sort_no=6.00`）；无「教材内容管理」「内容审核记录」；存在旧菜单 `...011` | <span style="color:#c62828">新增一级目录 `...009`（教材资源管理）</span>；将 `...002`（教材Agent管理）迁入该分组（`sort_no=1.00`）；<span style="color:#c62828">新增二级菜单 `...010`（教材内容管理）与 `...012`（内容审核记录）</span>；删除旧菜单 `...011`（用户端独立至 `/textbook-portal`） | `textbook-content-menu.sql` |
| MySQL | 教材资源管理 | `sys_role_permission` | `admin` 角色无上述新菜单授权，可能残留旧菜单 `...011` 授权 | 删除 `permission_id='1900000000000000011'` 授权；<span style="color:#c62828">为 `admin` 角色新增 `...109`/`...110`/`...112` 三条菜单授权</span> | `textbook-content-menu.sql` |
| PostgreSQL | 教材 RAG | `{base}_textbook_{modelKey12}_{dimension}` | 仅存动态向量表（`embedding_id`/`embedding`/`text`/`metadata`），为 PG 实例中唯一教材类表 | 向量表结构保留不变；`metadata.startOffset/endOffset` 语义与干净章节坐标对齐 | `TextbookImportService` |
| PostgreSQL | 教材资源管理 | <span style="color:#c62828">`public.textbook_books`</span> | 无表（教材目录、播客清单由前端 `books.json`/`catalog.json`/`podcasts.json` 静态硬编码） | <span style="color:#c62828">新增表</span>，主键 `book_id`，统一存储基础元数据及 `meta_json`/`catalog_json`/`podcasts_json`（`jsonb`） | `textbook-content-pg-schema.sql`、`TextbookContentController` |
| PostgreSQL | 教材资源管理 | <span style="color:#c62828">`public.content_documents`、`public.content_document_versions`</span> | 无表（思政/KP/卡片/单元图谱/播客无统一库表存储、多人乐观锁与版本回滚） | <span style="color:#c62828">新增 2 张表</span>：当前生效表（联合主键 `(book_id, type, doc_id)`、`rev` 乐观锁、`deleted_at` 软删与部分索引）+ 历史归档表（修改/删除前自动存快照，支持版本对比与回滚） | `textbook-content-pg-schema.sql`、`TextbookContentController` |
| PostgreSQL | 教材资源管理 | <span style="color:#c62828">`public.graph_entities`、`public.graph_relations`、`public.graph_meta`、`public.graph_ops`、`public.graph_snapshots`</span> | 无在线图谱协同表（仅有 MySQL 按 `import_id` 冻结的 RAG 检索图谱快照） | <span style="color:#c62828">新增 5 张表</span>：行级节点与关系表（`rev` 乐观锁、软删及删点级联删边）、文档级 `doc_version`、append-only 审计日志 `graph_ops`、整书命名快照 `graph_snapshots`（`initial`/`pre-import`/`pre-restore`） | `textbook-content-pg-schema.sql`、`TextbookGraphController` |
| PostgreSQL | 教材资源管理 | <span style="color:#c62828">`public.review_records`、`public.review_latest`（视图）、`public.review_notices`、`public.book_review_assignments`</span> | 无内容审核流、复审通知与审核分工相关表及视图 | <span style="color:#c62828">新增 3 张表 + 1 个视图</span>：只追加审核记录表（含退回建议必填与层级归属 CHECK 约束）、最新审核结论视图（`DISTINCT ON`）、只追加复审通知表（外键引用 `review_records`）与分工表（`reviewer`/`graph_editor`） | `textbook-content-pg-schema.sql`、`TextbookReviewController` |
