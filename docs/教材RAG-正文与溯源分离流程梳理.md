# 教材 RAG：块 JSON 入口、版本存储、分片溯源与召回

> 更新日期：2026-11-20。依据当前项目代码和最新讨论重新整理。
>
> **本文只更新方案文档，没有修改 Java、前端、数据库或 HTML 文件，也没有执行迁移。**
>
> 最新方向：后续教材只提交块 JSON，不再向知识库提交 Markdown；一本教材有多个 lesson，知识库后续有多本教材。
>
> 标记约定：**【新增】**需要新加能力或字段；**【修改】**调整已有实现；**【保留】**沿用已有能力；**【建议】**尚需确认的设计。数据库新增项同时使用红色 HTML 标记，Markdown 阅读器不支持颜色时以文字标记为准。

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

| 数据库类型 | 现有表 | 存什么 | 最新变化 |
|---|---|---|---|
| MySQL，关系型，InnoDB | `airag_textbook_source` | 上传暂存内容与业务归属 | 【修改】textbook 分类存 lesson JSON；调整覆盖身份及教材过滤 |
| MySQL，关系型，InnoDB | `airag_textbook_lesson` | 每个正式版本的 lesson 原始快照 | <span style="color:#c62828">【新增】`blocks_json JSON`</span>；【修改】markdown 可空 |
| MySQL，关系型，InnoDB | `airag_textbook_section` | 章节树、标题、干净章节正文 | <span style="color:#c62828">【建议新增】`heading_block_id VARCHAR(128)`</span>；【修改】旧 Markdown 坐标可空 |
| MySQL，关系型，InnoDB | `airag_textbook_chunk` | 干净分片正文、分片范围 | <span style="color:#c62828">【新增】`source_refs JSON`</span> |
| MySQL，关系型，InnoDB | `airag_textbook_import` | 导入版本、状态、模型与向量表定位 | 【保留】表；【修改】指纹输入与块数据校验 |
| MySQL，关系型，InnoDB | `airag_textbook_binding` | 每本教材的活动版本绑定 | 【保留】`knowledge_id + textbook_id` 绑定 |
| MySQL，关系型，InnoDB | `airag_knowledge` / `airag_model` | 知识库、模型配置 | 【保留】 |
| MySQL，关系型，InnoDB | `airag_textbook_graph_entity` / `airag_textbook_graph_relation` / `airag_textbook_graph_link` | 版本化知识图谱及章节映射 | 【保留】现有表；【修改】来源匹配兼容性需审查 |
| PostgreSQL，关系型，pgvector 扩展 | `{base}_textbook_{modelKey12}_{dimension}` | 向量、干净文本、定位 Metadata | 【保留】动态表结构，不新增完整来源数组 |

**红色标记都是现有 MySQL 表中的拟新增字段，没有需要新建的数据库或 block 表。**

真实 MySQL schema 名取自当前连接配置；不能仅凭 Java 表定义认定某个部署环境的数据库名。真实 PG 表名通过 `airag_textbook_import.vector_table` 查询，不把上面的占位名当字面表名。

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

### 8.7 迁移 SQL 示例：尚未执行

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

第三条中的 heading_block_id 是建议项，应确认后再实施。还必须处理：

- source 旧文件名唯一键的替换与历史同 lesson 重复行审计。
- 多教材 graph 归属与唯一性；图谱行的 unit_id、lesson_id 为空时，MySQL 唯一键的 NULL 语义不能保证“一教材一图谱”。
- 建表 `createSchema()` 与旧库 ALTER 两条路径；`CREATE TABLE IF NOT EXISTS` 不会升级已有表。
- 现有 Java record 的原始 Markdown/不可空 int 字段、INSERT 参数和查询读取方式同步修改。
- MySQL 版本是否支持原生 JSON，线上已存在列/约束如何幂等迁移。

这次只整理文档，不运行 SQL，也不自动把历史 Markdown 转成块 JSON。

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

## 10. 召回时用了哪些库、查询哪些字段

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

## 11. 召回后怎样找到原块和外部 ref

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

## 12. 最后用什么包装、返回什么

### 12.1 服务层完整 Hit【修改】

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

### 12.2 给大模型：仍精简为三个字段【保留】

`TextbookToolBuilder.compactHitForTool()` 继续只给：

```json
{
  "titlePath": "学习目标 / 知识目标",
  "sectionId": "section-a",
  "content": "知识目标\n\n熟悉航班运行流程和安全规定，了解乘务员的职责和工作要求；"
}
```

当前正文最长 1200 字符，超长截断。模型不需要 blockId/ref/sourceRefs 原始快照，也不必在输入里携带重复标记。sectionId 保留用于章节下钻。

### 12.3 给前端：SSE 继续只带轻量标识【修改标识】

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

### 12.4 给前端：详情使用 Jeecg Result【修改】

当前 `GET /airag/textbook/chunk?knowledgeId=...&chunkId=...` 使用 `Result.OK(service.chunkDetail(chunkId))`。

拟扩展详情 result 包含：importId、chunkId、sectionId、lessonRecordId、业务 ID、标题、正文、章节范围、sourceRefs；【建议】按需回查并返回丰富来源列表。sourceRefs 必须是 JSON 数组，不是转义后的 JSON 字符串。

多教材与历史版本要额外注意：

- 当前 chunkDetail 使用 `activeRunId()` 选择活动版本，不能仅加返回字段就认定支持按指定教材/历史版本定位。
- 【建议】请求增加 importId，以 `knowledgeId + importId + chunkId` 定位并检查归属；活动版本访问仍要有明确约束。
- 若要重建后点击旧聊天的来源，必须明确允许历史 COMPLETE 版本并保留对应 lesson/chunk 数据；只在 SSE 中增加 importId 并不足够。
- 不设计新的“所有历史版本均可匿名访问”行为；现有入口的认证/租户边界需要在实施时审查，不能把归属 ID 当访问凭证。

## 13. 实施时需要修改哪些文件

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

## 14. 多教材的最小版本策略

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

## 15. 验证项与仍需确认的边界

### 15.1 应进入现有测试体系的验证项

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

### 15.2 尚需确认，不作为已经决定或实现的内容

- 图片、表格、列表等 Block 类型与可检索文本协议。
- 教材目录入口、unit/lesson 顺序以及完整 lesson 清单。
- heading_block_id 建议项和标题是否纳入 section.content 的固定规则。
- 图谱是否仍必填，外部 ref 与图谱 blockID 的最终匹配契约。
- 历史聊天访问旧版本来源的权限与数据保留周期。
- 文件/块数量限制、异步构建任务与失败索引清理。
- 当前 19 位业务 ID 校验是否保留。

本次仅修改方案文档，没有执行上述业务测试，也没有实施任何 SQL 或 JSON 数据导入。

## 16. 当前代码定位

路径为仓库相对路径，行号对应整理时版本；后续实施会移动：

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
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:859`：MySQL 建表定义，多个旧列为 NOT NULL。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:910`：PG 表名与 useIndex(false)。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:1008`：当前 source 按文件名暂存覆盖。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookImportService.java:1091`：当前全知识库取源、图谱必填、临时 .md 构建。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookToolBuilder.java:352`：模型工具三个字段的精简包装。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookToolBuilder.java:375`：SSE 命中标识包装。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookChatController.java:47`：聊天 SseEmitter。
- `jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag/src/main/java/org/jeecg/modules/airag/textbook/TextbookChatController.java:62`：分片详情 Result.OK。

## 17. 一句话总结

**每个 lesson 上传一份有序块 JSON，在现有 MySQL 保存版本化原始对象；直接按块生成干净章节与 Chunk，并把块内来源范围存到 chunk.source_refs；PG 只召回 chunkId，MySQL 回表取得正文与来源，必要时再查正式 lesson.blocks_json 找到原块和 ref。不生成 Markdown，不新建数据库，也不先拆 block 表。**
