# 教材 Markdown 命令行导入

本工具仅面向 `application-dev.yml` 指定的开发环境，不启动 Web 应用和定时任务，不改动普通文档导入、对话模型调用、原 Markdown 或 graph 文件。需要 Python 3、JDK 17/21 和已缓存项目依赖的 Maven。可通过 `JAVA_HOME` 指定 JDK；macOS 优先查找 21/17。

## 使用

在工作区根目录运行：

```bash
# 预检查：读取目标知识库和模型配置，解析资料，不建表、不写入、不调用模型
python3 jeecg-boot/import_textbook.py

# 实际导入：创建新增表，保存原文和图谱，构建向量，校验后发布版本
python3 jeecg-boot/import_textbook.py --apply

# 核对业务数据与向量数量
python3 jeecg-boot/import_textbook.py --verify

# 实际语义检索，返回正文、三个业务 ID、标题路径与引用位置
python3 jeecg-boot/import_textbook.py --query "大学生常见的心理问题有哪些？"

# 端到端问答：模型自主调用检索工具 → 远端对话模型，直接打印回答
python3 jeecg-boot/import_textbook.py --chat "孤僻的定义是什么" --app-id 2110623607551897602

# 章节问题：模型会先定位章节再读正文，--section 可用来提示当前阅读位置
python3 jeecg-boot/import_textbook.py --chat "这一章讲了什么" --app-id 2110623607551897602 --section <sectionId>

# 不访问数据库和远端模型的定向单元测试
python3 jeecg-boot/import_textbook.py --self-test
```

默认知识库是 `2110277173271003137`，资料为工作区的 `doc/markdown` 和 `doc/graph.json`。可以显式传入 `--knowledge-id`、`--markdown-dir`、`--graph` 和 `--config`；配置文件名必须是 `application-dev.yml`。目标知识库必须已存在，不能是个人记忆库。远端向量调用可能产生现有模型服务费用。

工具使用离线 Maven 构建，复用项目已经安装的依赖，不下载新依赖、不更新全局 Maven 配置。常规 Surefire 离线依赖缺失时，`--self-test` 通过已有 JUnit Launcher 执行同样的定向测试，不将未执行或报告异常当作通过。

## 教材问答链路

教材问答是独立链路，不经过现有 AI 应用的对话流程，不读写会话表，也不改动 `AiragChatService`。

### 意图分类

网页问答用大模型做语义分类（`TextbookSemanticIntentClassifier`），只依据**本轮问题**判断两件事：

- `category`：`LOCAL_FACT`、`CHAPTER`、`GLOBAL`、`GENERAL` 四选一。
- `contextDependent`：仅凭这一句能否独立理解问题（是否缺上文、是否含指代）。

分类请求不带历史、应用业务提示词、教材内容、检索结果和工具，只发一条分类规则加原始问题；沿用 `appId` 对应应用的 `modelId`，单次请求，温度 0、输出上限 128 tokens、超时 15 秒，不重试。因此每次提问会多消耗一次模型调用的 token，输入基本只有问题本身，输出只有两个字段。

`contextDependent` **目前只做传递**：不参与选择历史、改写问题、路由或拼装回答提示词，留给后续接入。分类结果通过 SSE 的 `intent` 事件返回，调试面板会显示「依赖上下文：是/否/未知」。

分类失败（超时、请求出错、返回不是完整的单个 JSON 对象、枚举或布尔类型不合法）时返回 `status=failed`，`category` 与 `contextDependent` 均为 `null`，本轮**不附加路由提示**，继续原有回答链，不回退关键词规则。模型返回原文和异常细节不写入日志。

关键词规则分类（`TextbookIntentClassifier`）仍保留给命令行与固定检索路径使用，网页问答已不再调用它。

### 检索由模型自主决定

分类结果**只作为路由提示**写进消息，不决定走哪条检索路径。真正决定检索什么、检索几次的是模型自己：

| 工具 | 用途 |
| --- | --- |
| `searchContent` | 按关键词/主题全库语义检索，最常用 |
| `listOutline` | 查看目录结构，不返回正文 |
| `getChapterContent` | 读取指定章节正文（自动按整棵子树召回） |
| `getChapterEntities` | 读取章节关联的知识图谱 |
| `findSectionByTitle` | 按章节标题或编号定位章节 |

模型可以连续调用多个工具：先用 `findSectionByTitle` 定位章节，再用 `getChapterContent` 读取正文；若定位不到就改用 `searchContent`。**因此分类不准确不再影响结果** —— 最坏情况只是模型多试一个工具。

工具执行失败或返回为空时，返回的是可读的说明文本而非异常，并明确告知「改用其他工具」「不要编造」，让模型有机会自行纠正。

每次工具调用都会通过 SSE 的 `tool` 事件下发（工具名、入参、分片标识），调试面板会展示完整的检索轨迹。

提示词两段并存：应用的业务提示词作为第一条 system 消息，教材防编造约束作为第二条。这样在页面上调整业务提示词不会破坏「只依据片段作答、图谱推断不算原文、检索不足要说明」这几条硬约束。应用未配提示词时只注入教材约束。

检索结果与图谱实体组装成上下文后交给对话模型。**对话模型与提示词来自 `appId` 指定的 AI 应用**：按 appId 读 `airag_app` 的 `model_id`、`prompt` 与 `metadata`（temperature/topP/maxTokens），再用 `AIChatHandler.chat(modelId, ...)` 调用。因此每本教材可以各自建一个应用独立调整模型和提示词，不需要改代码或 yml。向量模型取知识库绑定的 `qwen3.7-text-embedding`。

多轮追问由前端回传历史（`history` 字段），后端不保存会话；历史只保留最近 10 条，避免上下文无限增长。

注意：`airag_app.model_id` 必须指向**已激活**的 LLM 记录。若模型未激活，`AIChatHandler.chat` 会静默回退到 yml 默认模型并报 `Model not exist`。

### 调试接口

```
POST /airag/textbook/chat
Content-Type: application/json

{"question":"孤僻的定义是什么","knowledgeId":"2110277173271003137","appId":"2110623607551897602","sectionId":"可选"}
```

SSE 事件：`intent`（语义分类结果）、`tool`（工具调用轨迹）、`message`（回答片段）、`done`（完成）、`error`（错误）。

`intent` 形如 `{"category":"CHAPTER","contextDependent":false,"status":"success","reason":"大模型语义分类"}`；分类失败时为 `{"category":null,"contextDependent":null,"status":"failed","reason":"分类请求失败"}`，失败原因只说明结构问题，不回传模型原文。

`intent` 只是分类器给出的建议，模型可以忽略；实际检索过程看 `tool` 事件。`contextDependent` 暂不参与任何处理。

`tool` 事件里**只带分片标识**（chunkId、sectionId、titlePath、lessonId、dataHash、score），不带正文，
避免 SSE 事件过大。检索失败或返回为空时改为带 `resultPreview` 文本，便于直接看到原因。

### 按分片 ID 查询详情

```
GET /airag/textbook/chunk?knowledgeId=2110277173271003137&chunkId=<chunkId>
```

返回分片正文、所属章节（标题、标题路径、层级、锚点）、课时与文件、以及在原文中的偏移量。
调试面板展开某条分片时才调用本接口，因此正文不会进入 SSE 事件。

```bash
curl -N -X POST http://localhost:5090/jeecg-boot/airag/textbook/chat \
  -H "Content-Type: application/json" \
  -d '{"question":"孤僻的定义是什么","knowledgeId":"2110277173271003137","appId":"2110623607551897602"}'

curl "http://localhost:5090/jeecg-boot/airag/textbook/chunk?knowledgeId=2110277173271003137&chunkId=<chunkId>"
```

接口当前使用 `@IgnoreAuth` 免登录，仅用于开发调试，上线前必须补鉴权。

## 新增结构

所有数据写入新增的 `airag_textbook_*` 表：

- `import`：内容版本、模型身份、索引表、状态、完整原始 graph 与警告。
- `binding`：知识库与教材的当前可用版本。
- `lesson`：课时原始 Markdown、文件名、原值字符串 `textbook_id/unit_id/lesson_id`。
- `section`：标题层级、原始 `data_hash`、父节点、顺序、正文范围和路径。
- `chunk`：标题范围内的检索正文与位置。
- `graph_entity/relation/link`：原实体、关系及有效/失效/歧义/无锚点的正文映射。

向量仍使用现有 pgvector 数据库、凭证和知识库向量模型，但表名为 `原基础表名_textbook_模型身份摘要_维度`，不混入普通文档向量。模型创建复用 `AiModelFactory` 和现有 `EmbeddingHandler.buildModelOptions`。索引先完成，再原子切换 MySQL 中的可用版本；失败版本不会被本工具检索。同一知识库用 MySQL 命名锁避免并发导入。

## 解析与关联约定

- 单次处理一本教材，每个 MD 的文件名与 frontmatter 三个 19 位业务 ID 必须一致。ID 按字符串保存，不能经过浮点数。
- 用现有 CommonMark 解析标题，并兼容 `扩展阅读 ### 标题 {data-hash="..."}`；代码块中的标题不计入目录。
- 原文完整保存；frontmatter 不向量化。首个标题之前的正文保存为导言。标题节点只索引自身正文，不重复索引子节点内容。
- 正文分片最大 1,000 个 UTF-16 单位，尽量按段落切分，约 100 单位重叠，不跨标题边界，不截断代理对。章节位置相对原 Markdown；分片位置相对标题节点正文。
- `data-hash` 不是全局主键。跨课时复用正常；同课时重复时保留全部标题和原 hash，内部 ID 区分出现次数，图谱无法唯一定位时标记歧义。
- graph 原文和所有实体/关系保留。失效锚点不补造，不恢复已删除业务记录；`editorial_inference` 不当作教材原文，图谱目前不参与向量检索扩展。
- 无锚点标题有内部 ID，但不伪造原有 `data-hash`。图片引用保留，不上传实际图片、不执行 OCR。

## 重复导入与限制

内容、解析版本与模型身份均未变化且已有可用版本时，重复 `--apply` 跳过内容写入和远端向量调用。重新导入生成新版本，历史和失败版本保留，不自动执行破坏性清理。失败版本可能留有部分向量，但不会成为可检索版本。

本阶段跑通的是 **教材解析 → 新数据结构入库 → 独立向量索引 → 模型自主工具检索 → 远端对话模型**，命令行与 SSE 接口两条入口共用同一套工具集与消息组装。新数据暂不显示在现有普通文档页面，也不会自动进入旧 AI 应用的普通检索。页面导入、多轮会话持久化、技能系统、笔记、选中段落以及知识库删除/重建的生命周期接入尚未实现。除上述调试接口外，暂不开放其他公网接口；未来页面接入时仍需继承既有权限和数据访问边界。

当前保留三个 MySQL 业务 ID，但不重新创建业务教材/单元/课时，也不验证对应业务记录是否被删除。普通知识库的删除和更换模型不会自动处理这些新增表；不要用旧页面删除此知识库来清理教材。更换模型后，教材检索会拒绝使用不同模型的旧索引，须重新导入。
