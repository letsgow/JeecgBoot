# 教材块 JSON 命令行导入

本工具仅面向 `application-dev.yml` 指定的开发环境，不启动 Web 应用和定时任务，不改动普通文档导入、输入块 JSON 或 graph 文件。命令行教材入口接受每个 lesson 一份的块 JSON，不接受原始 `.md`，也不生成 Markdown 投影；HTTP 上传入口兼容 `.md`，先转换为相同的块 JSON 再暂存。需要 Python 3、JDK 17/21 和已缓存项目依赖的 Maven。可通过 `JAVA_HOME` 指定 JDK；macOS 优先查找 21/17。

## 使用

在工作区根目录运行：

```bash
# 预检查：读取目标知识库和模型配置，解析资料，不建表、不写入、不调用模型
python3 jeecg-boot/import_textbook.py

# 实际导入：复用教材表，保存块 JSON 和图谱快照，构建向量，校验后发布版本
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

默认知识库是 `2110277173271003137`，资料为工作区的 `doc/blocks` 和 `doc/graph.json`。可以显式传入 `--knowledge-id`、`--blocks-dir`、`--graph` 和 `--config`；配置文件名必须是 `application-dev.yml`。目标知识库必须已存在，不能是个人记忆库。远端向量调用可能产生现有模型服务费用。

```bash
python3 jeecg-boot/import_textbook.py --knowledge-id 2110277173271003137 \
  --blocks-dir /path/to/lesson-json --graph /path/to/graph.json
```

`--markdown-dir` 已弃用，仅作为 `--blocks-dir` 的兼容别名并打印警告；它指向的目录也必须放课时块 JSON，不会启用旧 Markdown 解析。不能同时传这两个参数。文件名只用于展示，业务身份来自 JSON 的 `meta`；一个目录只能包含同一本教材的课时 JSON，图谱必须独立放在 `--graph` 指定的位置。

工具使用离线 Maven 构建，复用项目已经安装的依赖，不下载新依赖、不更新全局 Maven 配置；Maven 不在 PATH 时可复用本地已有的 Maven Wrapper 缓存。运行 classpath 直接读取本次 Maven 编译器的 `compilePath/testPath`，包含 reactor 输出和准确依赖版本，不依赖额外的 dependency 插件，也不混用所有本地 jar。`--self-test` 通过现有 `TextbookTestRunner` 和 JUnit Launcher 扫描教材包，失败、跳过、未执行均不算通过。

## 部署前的 MySQL 迁移

先备份 `airag_textbook_lesson/section/chunk/source` 并暂停教材上传、删除与构建，再在现有 MySQL 5.7/8.0 数据库执行：

```bash
mysql --default-character-set=utf8mb4 -h <MYSQL_HOST> -u <MYSQL_USER> -p <现有数据库名> \
  < jeecg-boot/db/textbook-block-json-migration.sql
```

脚本使用 `information_schema` 实现列与索引的幂等升级，不新增库或数据表，不修改 PG。DDL 会隐式提交，不能靠事务回滚整份脚本；遇到异常应修复原因后重跑。脚本先检查暂存身份：历史 graph 没有 `textbook_id` 时必须由操作员确认并补齐 19 位字符串 ID；同一 lesson 或教材 graph 存在重复记录时必须备份并人工确认保留记录，脚本不会自动删除或猜测归属。

升级后，lesson 保存 `blocks_json JSON`，旧 `markdown` 可空；section 的旧坐标可空并新增 `heading_block_id`；chunk 新增 `source_refs JSON`；section 和 graph_link 的锚点列统一为 `source_ref VARCHAR(128)`，接口、Java 模型与 PG Metadata 统一为 `ref`。迁移脚本仅修改存在的表，旧锚点列在新列不存在时幂等改名。source 按知识库、分类、教材、单元、课时唯一覆盖，graph 的单元/课时统一存空串确保 MySQL 唯一键生效。历史正式 Markdown、NULL `source_refs` 保留；旧暂存原始 Markdown 需重新通过 HTTP 上传 `.md` 或块 JSON，读取清单和详情时不会自动迁移历史内容。

HTTP 暂存接口的 `uploadGraph/list/clear/build` 支持可选 `textbookId`。省略图谱教材 ID 时必须能从图谱中推断唯一教材；构建仅在暂存只有一本教材时可省略，多教材时必须指定，且只读取该教材课时与图谱。

`POST /airag/textbook/source/uploadTextbook` 接受 `knowledgeId` 和单个 `file`（`.json` 或 `.md`）。Markdown 文件名必须为 `19位textbookId_19位unitId_19位lessonId.md`，开头以 `---` 包围的受限 frontmatter 只允许 `textbookId/unitId/lessonId`，三个值必须是匹配文件名的 19 位数字文本，可带单引号或双引号。上传后保留 `.md` 文件名，正文保存为 `schemaVersion: "1"` 的标准课时块 JSON；`data-hash` 移至块的 `ref`，标题 `ref` 继续参与图谱匹配。同一课时的 `.md` 与 `.json` 按业务身份相互覆盖。

`GET /airag/textbook/source/list?knowledgeId=<知识库ID>` 的每条记录新增 `contentFormat`：合法块 JSON 为 `blocks`（包括转换后的 `.md`），图谱为 `graph`，遗留原始 Markdown 为 `markdown`；清单不带正文。

`GET /airag/textbook/source/detail?knowledgeId=<知识库ID>&id=<暂存记录ID>` 按知识库归属读取暂存原文，返回 `id/category/filename/textbookId/unitId/lessonId/size/createTime/contentFormat/content`。`content` 为未经重新格式化的暂存字符串；新上传的 Markdown 对应转换后的 JSON，历史 Markdown 保留原文。`size` 延续清单的字符数口径。记录不存在或属于其他知识库时返回错误。

## 教材问答链路

教材问答是独立链路，不经过现有 AI 应用的对话流程，也不改动 `AiragChatService`。网页问答使用教材专用的会话和消息表；命令行单次问答不写会话历史。

### 意图分类

网页问答用大模型做语义分类（`TextbookSemanticIntentClassifier`），只依据**本轮问题**判断两件事：

- `category`：`LOCAL_FACT`、`CHAPTER`、`GLOBAL`、`GENERAL` 四选一。
- `contextDependent`：仅凭这一句能否独立理解问题（是否缺上文、是否含指代）。

分类请求不带历史、应用业务提示词、教材内容、检索结果和工具，只发一条分类规则加原始问题；沿用 `appId` 对应应用的 `modelId`，单次请求，温度 0、输出上限 128 tokens、超时 15 秒，不重试。因此每次提问会多消耗一次模型调用的 token，输入基本只有问题本身，输出只有两个字段。

`contextDependent` **目前只做传递**：不参与改写问题、路由或拼装回答提示词，也不控制历史是否注入。分类结果通过 SSE 的 `intent` 事件返回，调试面板会显示「依赖上下文：是/否/未知」。

分类失败（超时、请求出错、返回不是完整的单个 JSON 对象、枚举或布尔类型不合法）时返回 `status=failed`，`category` 与 `contextDependent` 均为 `null`，本轮**不附加路由提示**，继续原有回答链，不回退关键词规则。模型返回原文和异常细节不写入日志。

关键词规则分类（`TextbookIntentClassifier`）仍保留给命令行与固定检索路径使用，网页问答已不再调用它。

### 检索由模型自主决定

分类结果**只作为路由提示**写进消息，不决定走哪条检索路径。真正决定检索什么、检索几次的是模型自己：

| 工具 | 用途 |
| --- | --- |
| `searchByGraph` | 概念定义、知识点、关系或跨章节主题优先；图谱定位章节子树后语义召回，不足自动全局兜底 |
| `searchContent` | 按关键词/主题直接全库语义检索，或换关键词重试 |
| `getBookOutline` | 一次返回全书 Markdown 标题树，仅含标题与缩进，不带 ID 或正文 |
| `getChapterContent` | 不传 query 顺序读取整个章节子树；传 query 才在子树内语义召回 |
| `getChapterEntities` | 读取章节关联的知识图谱 |
| `findSectionByTitle` | 按标题/完整路径做归一化、精确或模糊匹配，返回候选与歧义标记 |

模型可以连续调用多个工具：查看 `getBookOutline` → 用 `findSectionByTitle` 按原始标题或「父标题 / 子标题」定位 → 用 `getChapterContent` 读取正文。分类只是建议，定位不到时可改用 `searchContent`，不把零召回当成教材中不存在该内容。

新目录工具没有原来40/60条或两层的限制，按数据库中的 `parent_id` 表达真实树深度，不用 Markdown 的 `##` 数量推断。只沿用教材已有编号，不把显示顺序编造成章号。旧 `listOutline` 查询及工具实现保留原行为，但不再注册到模型工具集中。

目录展示省略「任务目标、心理训练、项目描述、心书悦读、心随影动」这组确切栏目名，以及解析器生成的 level 0「导言」；省略栏目时提升其子标题，不丢掉子目录。过滤只作用于目录展示，不删除正文或禁用这些标题的定位/读取。

标题定位返回 `{candidates,matched,ambiguous,total,truncated}`，候选带 `sectionId/title/titlePath/lessonId/confidence/resolvedBy`。`confidence` 是匹配规则分数而非概率。重名或低置信时不得盲选第一项，须结合父路径及上下文消歧；即使候选列表被截短也保留歧义标记。没有原文章号时，不将「第三章」自动对应到第三个标题。

顺序读取直接使用 MySQL 保存的章节正文，而非重复重叠的向量分片，不调用 embedding/pgvector；返回 `content/sources/mode/coverage/offset/totalChars/returnedChars/charBudget/truncated`。每次正文最多12000个 UTF-16 字符，这是字符预算而非精确 token 数；`truncated=true` 时带 `nextOffset`，用同一 `sectionId`、该 `offset` 且不传 `query` 继续读取，超长单一叶节点也可续读。来源仅覆盖本页。续读页仍标记 `coverage=partial`，只有从0开始且一次完整返回才标记 `full`；将连续页合起来才能覆盖完整章节。

传 `query` 时返回 `mode=search`、`coverage=partial` 及相关 `hits`，仍限于所选子树，不支持非零 `offset`。章节总结/枚举必须用顺序正文，不能把相关片段当作全章。目录本身只支持结构性回答，不替代正文。

工具执行失败或返回为空时，返回的是可读的说明文本而非异常，并明确告知「改用其他工具」「不要编造」，让模型有机会自行纠正。

`searchByGraph` 先匹配最多10个实体及16条一跳关系，再把命中实体和邻居的关联章节展开为子树召回正文。图谱未命中、没有关联章节，或子树召回少于 `min(3, topK)` 时自动补查全库，按 `chunkId` 去重，子树命中在前并截取 `topK`。返回 `mode` 为 `graph_guided`、`graph_plus_global` 或 `global_fallback`，实体仅含 `name/description/sectionTitlePaths`、关系仅含 `source/relation/target`；图谱描述只作参考，正文以 `hits` 为准。

每次工具调用都会通过 SSE 的 `tool` 事件下发（工具名、入参、分片标识），调试面板会展示完整的检索轨迹。`searchContent`、带 `query` 的 `getChapterContent` 和 `searchByGraph` 均通过 `HitReporter` 上报完整原始命中，模型侧的 `hits` 仍只有 `titlePath/sectionId/content`；复用 `tool.hits` 标识和 `/airag/textbook/chunk` 的 `sourceRefs` 原块溯源，无需前端改动。

`tool` 事件始终附带结构化 `step`：`action` 为中文步骤名称，`summary` 概括本步的实体/关系/分片数量、候选章节或顺序读取字符数；可选 `mode` 标识召回/读取方式，`entities`、`relations` 各最多 8 条，去重后的 `sections` 标题路径最多 6 条。工具失败、空召回或返回非 JSON 文本时仍有摘要，原有工具事件字段保持兼容。

`done.citations` 汇总本轮全部工具上报的分片，按 `importId + ":" + chunkId` 去重、保留最高 `score`，再按分数降序取前 8 条；没有命中时为 `[]`，重放已完成请求时从保存的工具轨迹恢复。每项只含 `importId/chunkId/sectionId/lessonRecordId/textbookId/lessonId/titlePath/ref/score`，可使用 `chunkId` 与 `importId` 调用 `/airag/textbook/chunk` 获取正文及 `sourceRefs` 原块高亮。

提示词两段并存：应用的业务提示词作为第一条 system 消息，教材防编造约束作为第二条。这样在页面上调整业务提示词不会破坏「只依据片段作答、图谱推断不算原文、检索不足要说明」这几条硬约束。应用未配提示词时只注入教材约束。

检索结果与图谱实体组装成上下文后交给对话模型。**对话模型与提示词来自 `appId` 指定的 AI 应用**：按 appId 读 `airag_app` 的 `model_id`、`prompt` 与 `metadata`（temperature/topP/maxTokens），再用 `AIChatHandler.chat(modelId, ...)` 调用。因此每本教材可以各自建一个应用独立调整模型和提示词，不需要改代码或 yml。向量模型取知识库绑定的 `qwen3.7-text-embedding`。

网页多轮上下文由**后端会话记录**提供：在应用提示词、教材约束之后，按时间顺序加入同一会话最近最多 4 轮完整成功问答，最后加入本轮问题。历史问答合计上限为 12,000 个 Java 字符（UTF-16 代码单元，不是 token）；超限时整轮舍弃较旧记录，不截断问答。如果最新一轮本身超过上限，则本次不带历史，避免把更旧内容误当作紧邻上下文。该上限只约束历史，不代表整个模型请求的 token 上限。会话服务现有缓存仍保留最多 5 轮候选，发送前再裁剪。本轮、失败、中断及未完成轮次不进入上下文；幂等重放不再次调用模型。`contextDependent` 不控制历史是否注入。

历史仅帮助理解追问，教材事实仍须由本轮工具检索提供依据。前端不传 `history`，多余字段直接忽略；追问须传回 `sessionId`，恢复同一会话可续聊，新建会话从空历史开始。MySQL 仍保存全部轮次用于分页恢复，命令行单次问答不带会话上下文。

注意：`airag_app.model_id` 必须指向**已激活**的 LLM 记录。若模型未激活，`AIChatHandler.chat` 会静默回退到 yml 默认模型并报 `Model not exist`。

### 教材问答接口

网页使用 `POST /airag/textbook/chat`（原 `/chat/simple`），仅返回 `session`、`message`、`done`、`error`。调试面板使用 `POST /airag/textbook/chat/complete`，额外返回 `intent` 和 `tool`。两个接口的参数、检索、会话、引用和重放逻辑相同。

```
POST /airag/textbook/chat
Authorization: Bearer <学习令牌>
Content-Type: application/json

{"userId":"business-user-001","requestId":"question-001","question":"孤僻的定义是什么","knowledgeId":"2110277173271003137","appId":"2110623607551897602","sectionId":"可选"}
```

两个接口均可在请求体顶层增加 `input`，按百炼的 `input.biz_params` 传本轮变量。只要该对象有键（值可以为空，也不要求模板引用），就可以省略 `question`，或传 `null`、空串、纯空白。没有问题且没有变量键时返回 SSE 错误 `40001`，不开启轮次。仅传变量时跳过意图分类，不发 `intent` 事件；末条用户消息为空文本，不补任务句。历史接口返回 `question: ""`，调试界面和后续对话的历史上下文用「仅使用提示词变量」标记这一轮，保留回答，不回填变量。

例如，应用提示词写 `本轮关注：${kp_list}`，请求中加入以下字段后，模型收到 `本轮关注：["函数","极限"]`：

```json
{"input":{"biz_params":{"kp_list":["函数","极限"]}}}
```

变量名以字母（含中文）或下划线开头，后续可含数字，区分大小写。仅替换应用提示词中的占位符，不递归展开。字符串原样插入，其他非空值转为 JSON，缺失或 `null` 替换为空串。客户端值不可信，不用于权限判断。变量不跨轮继承；更改变量重新提问请使用新 `requestId`，原请求重放不会重新生成。

首次提问可直接调用 `/chat`：`sessionId` 省略、`null`、空串或纯空白时，服务端生成新 ID，在同一事务内创建会话并保存首轮问题。事务提交后、模型生成前，先发送 `session` 事件，例如：

```text
event:session
data:{"sessionId":"服务端生成的会话ID","turnId":"question-001","turnIndex":1}
```

调用方保存该 `sessionId`，后续追问传回它，刷新时用它和 `userId` 查询历史。显式传入非空 ID 时，会话必须已存在；未知、已删除或不属于该用户的 ID 返回 `40401`，不会自动创建。需要使用自定义 ID 时，仍通过下节的 `session/open` 创建。

完整接口 `/chat/complete` 的 SSE 事件：`session`（sessionId、turnId、turnIndex）、`intent`（语义分类结果）、`tool`（工具调用轨迹）、`message`（回答片段）、`done`（生成完成）、`error`（错误）。`requestId` 是同一会话内的提问幂等标识，新的问题使用新值，重试须同时复用 `sessionId` 和 `requestId`；省略 `requestId` 时服务端生成。

**首次响应丢失的处理**：每次空 `sessionId` 请求都会创建新会话，即使 `requestId` 相同也不会跨会话去重。需要首轮可幂等重试时，先通过 `session/open` 取得并保存会话 ID，再用固定的 `sessionId + requestId` 调用 `/chat`；自定义 ID 还可用于幂等重试 `session/open`。

`done` 的 `persist=saved` 表示回答事务已提交，`persist=failed` 表示回答未确认保存。`done/error` 的 `answer` 是最终正文，应替换流式累计值，保证恢复前后内容一致。失败事件可携带 `persist=saved`，表示失败状态和部分正文已保存；只有 `done` 且 `status=ok` 才表示生成成功。

`intent` 形如 `{"category":"CHAPTER","contextDependent":false,"status":"success","reason":"大模型语义分类"}`；分类失败时为 `{"category":null,"contextDependent":null,"status":"failed","reason":"分类请求失败"}`，失败原因只说明结构问题，不回传模型原文。

`intent` 只是分类器给出的建议，模型可以忽略；实际检索过程看 `tool` 事件。`contextDependent` 暂不参与任何处理。

`tool` 事件里**只带分片标识**（importId、chunkId、sectionId、titlePath、lessonRecordId、textbookId、lessonId、ref、score），不带正文或完整来源数组，
避免 SSE 事件过大。检索失败或返回为空时改为带 `resultPreview` 文本，便于直接看到原因。

### 按分片 ID 查询详情

```
GET /airag/textbook/chunk?knowledgeId=2110277173271003137&chunkId=<chunkId>
GET /airag/textbook/chunk?knowledgeId=2110277173271003137&chunkId=<chunkId>&importId=<importId>
```

返回版本、分片正文、所属章节（标题、标题路径、层级、锚点、headingBlockId）、lessonRecordId、三个业务 ID、文件名和 sourceRefs。分片 startOffset/endOffset 相对干净 section.content；sourceRefs 的范围相对对应原块 text，均为 UTF-16 `[startOffset,endOffset)`。新版本详情从正式 lesson.blocks_json 按 blockId 丰富 ref/type/text，不读取上传暂存。传 importId 时必须属于当前知识库且已 COMPLETE；省略时使用有效活动绑定。历史 Markdown 数据没有新来源契约，NULL 来源不表示已迁移。
调试面板展开某条分片时才调用本接口，因此正文不会进入 SSE 事件。模型工具仍仅收到 titlePath、sectionId、content 三个字段。

```bash
# 首次提问可直接省略 sessionId；保存返回的 session 事件中的新 ID
curl -N -X POST http://localhost:5090/jeecg-boot/airag/textbook/chat \
  -H "Content-Type: application/json" \
  -d '{"userId":"business-user-001","requestId":"question-001","question":"孤僻的定义是什么","knowledgeId":"2110277173271003137","appId":"2110623607551897602"}'

# 如需自定义 ID，则先创建，再用该 ID 提问
curl -X POST http://localhost:5090/jeecg-boot/airag/textbook/session/open \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"textbook-demo-001","userId":"business-user-001","knowledgeId":"2110277173271003137","appId":"2110623607551897602"}'

curl -N -X POST http://localhost:5090/jeecg-boot/airag/textbook/chat \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"textbook-demo-001","userId":"business-user-001","requestId":"question-001","question":"孤僻的定义是什么","knowledgeId":"2110277173271003137","appId":"2110623607551897602"}'

curl "http://localhost:5090/jeecg-boot/airag/textbook/chunk?knowledgeId=2110277173271003137&chunkId=<chunkId>"
```

接口当前使用 `@IgnoreAuth` 免登录，仅用于开发调试，上线前必须补鉴权。

### 会话历史、列表和逻辑删除

部署前在应用主 MySQL 数据源执行迁移：

`jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql/V3.9.5_2__textbook_session_history.sql`

当前 `application-dev.yml` 的 Flyway 默认关闭，需要由环境负责人按现有迁移流程应用此脚本；本次实现不会自动连接真实数据库建表。DDL 和会话 Mapper 使用 MySQL 方言。`sessionId/requestId` 为大小写敏感字符串，最多 64 个字符；除可选 ID 的空值表示服务端生成外，拒绝首尾空白和控制字符。

`userId` 现状：**可选且不做任何校验**（必填、字符集、长度、归属匹配一律交给接入层后续统一实现）。省略或传空串时按「不限制归属」处理——历史查询、删除、续聊都不比对用户，会话列表也不按用户过滤；此时新建会话的 `user_id` 落成空串（满足列的非空约束）。会话创建时带了 `userId`、且请求也带了不同值，仍会按「会话不存在」拒绝，避免已有会话被串号。

普通接口统一返回 `Result{success,code,message,result}`：

- `POST /airag/textbook/session/open`：请求 `{sessionId?,userId?,appId,knowledgeId}`。自定义 ID 不存在则创建；省略 ID 则生成；已有 ID 需同应用、同知识库才能打开（归属比对仅在两边 userId 都非空时执行）。
- `GET /airag/textbook/session/history?sessionId=...&userId=...&pageSize=20`：`userId` 可省略。返回 `{session,turns,total,hasMore,nextBeforeTurnIndex}`。`session` 带会话绑定信息；`turns` 升序排列，每项含 `turnId/turnIndex/question/answer/status/error/intent/tools/createTime`。继续加载更早消息时传 `beforeTurnIndex=nextBeforeTurnIndex`，每页最多 100 轮。
- `GET /airag/textbook/session/list?userId=...&appId=...&pageNo=1&pageSize=20`：`userId`、`appId` 均可省略；省略 `userId` 时返回全部会话。返回 `{records,total}`，按最近活跃时间排序。
- `POST /airag/textbook/session/delete`：请求 `{sessionId,userId?}`。只标记会话删除，消息保留；删除后拒绝历史查询和继续问答，旧会话 ID 不可复用。

错误码：`40001` 参数不合法，`40401` 不存在/不归属/已删除，`40901` 知识库变更，`40902` 应用变更，`40903` 已有生成中轮次，`40904` 同一 requestId 对应不同问题。知识库变化固定返回“知识库已变更，请使用新的会话 ID”，不会改绑或覆盖旧会话。

调试面板填写业务用户 ID 后，可以输入会话 ID 恢复、显式新建、翻页查看历史和逻辑删除。面板仍先新建或恢复会话再发送问题；直接调用 `/chat` 的调用方可使用上述空 ID 自动建会话方式。恢复直接查询 history，不依赖会话是否在列表第一页。刷新所需标识保存在 URL query 和按应用隔离的 sessionStorage 中，消息正文始终从服务端读取。

存储与失败处理：

- 开始生成前，短事务保存问题并占用会话；结束时另一个短事务保存最终回答或失败状态。事务不跨模型调用。
- 同会话并发以 MySQL 会话行锁和进行中标识协调，不依赖 Redis 锁的 TTL；数据库不可用时不开始新的生成。
- 单轮有效期为 150 秒。超时、连接中断或失败进入失败路径；进程退出造成的未完成轮次，在下次打开、历史查询、提问或回调时检查并收尾。超时后迟到的回答不覆盖历史。远端 TokenStream 没有直接取消入口，已发出的模型请求可能继续运行；本地流进入终态后阻止后续工具调用，数据库拒绝已删除或已过期轮次的迟到写入。
- 会话服务仍保留带版本的最近 5 轮 Redis 快照（TTL 30 分钟，读写失败回源 MySQL），但问答链路已不再读取它：多轮记忆改由模型服务端维护。历史恢复、列表和删除也不以缓存为依据。
- 客户端只收到 token 但回答未确认保存时，刷新后可能只看到问题或失败状态；当前不逐 token 持久化。工具分片正文仍按需查询，不存入历史 metadata。

当前已明确采用受控内部免登录调试：`userId` 与归属校验均已临时放开（`userId` 可空、不校验格式，空值表示不限制归属），调用方本来也可以伪造该值，因此**不能据此向不可信调用者开放历史接口**。身份校验与归属策略由接入层后续统一实现；补上之后应恢复严格匹配，并同步收紧 `ownerMatches` 与 `PAGE_BY_USER_CONDITION`。

## 教材存储结构

复用现有 `airag_textbook_*` 表，不新增 block 或来源表：

- `import`：内容版本、模型身份、索引表、状态、完整原始 graph 与警告。
- `binding`：知识库与教材的当前可用版本。
- `lesson`：完整规范化课时 `blocks_json` 快照、文件名、原值字符串 `textbook_id/unit_id/lesson_id`；历史 Markdown 保留。
- `section`：标题层级、标题块 ref 对应的 `source_ref`、`heading_block_id`、父节点、顺序、干净正文和路径；新数据旧原文坐标为 NULL。
- `chunk`：章节内干净检索正文、章节范围与有序 `source_refs`。
- `source`：按教材隔离的课时 JSON 与必填图谱暂存，重传同业务身份覆盖而不按文件名重复保存。
- `graph_entity/relation/link`：原实体、关系及有效/失效/歧义/无锚点的正文映射。
- `session/message`：网页问答的会话归属、知识库绑定、轮次状态、全部问答正文和工具轨迹。

向量仍使用现有 pgvector 数据库、凭证和知识库向量模型，但表名为 `原基础表名_textbook_模型身份摘要_维度`，不混入普通文档向量。模型创建复用 `AiModelFactory` 和现有 `EmbeddingHandler.buildModelOptions`。索引先完成，再原子切换 MySQL 中的可用版本；失败版本不会被本工具检索。同一知识库用 MySQL 命名锁避免并发导入。

## 解析与关联约定

- 输入 `schemaVersion` 必须是字符串 `"1"`；`meta.textbookId/unitId/lessonId` 必须是 19 位数字字符串，不能经过浮点数。每个课时的 `blocks` 是权威有序数组。
- block 必须有 lesson 内唯一非空 id、合法 type 与字符串 text；ordinal 可省略并补齐，提供时必须等于数组下标，拒绝重复/冲突或未知类型。支持 h1～h6 及 paragraph/list_item/quote/code/table/callout 等明确类型，不将普通 code text 解析为标题。
- 标题 type 决定章节级别；与 type 一致的 `#` 前缀可兼容剥离，冲突拒绝。首个标题前的正文保存为虚拟导言；标题节点含干净标题与自身直接正文，不复制子节点正文。块间固定使用两个换行，合成分隔符不伪造来源。
- 正文分片目标 1,000 个 UTF-16 单位，尽量按段落切分，约 100 单位重叠，不跨标题边界，不截断代理对。chunk 是 section.content 的精确子串；一个 chunk 可以覆盖多块，一个长块也可拆为多 chunk，重叠来源范围正常保留。
- 外部引用只存 block.ref，不混入 text；误传 `{data-hash="..."}` 属性会拒绝。标题块 ref 写入 section.source_ref，block.id 写入 heading_block_id；正文块 ref 也参与图谱锚定。graph.json 的 attributes 同时接受 `label="ref"` 和旧 `label="data-hash"`，内部链接统一为 ref / source_ref。同章重复 ref 去重为同一个章节，标题 ref 优先于正文；没有标题匹配且命中不同章节时标记歧义。跨课时复用 ref 正常，不丢失块身份。块 JSON 的 matched 链接须保持合法课时业务身份，锚点等于标题 source_ref 或属于该章节块 ref；历史 Markdown 仍按迁移后的 source_ref 校验。
- 只有标题块、没有任何非标题正文块的章节保留在 section、目录树和图谱锚点中，但不生成 chunk，也不进入 PG 向量库。解析器版本为 `textbook-parser-v6`，已有相同输入会重建；正文校验只检查实际分片，不要求每个章节都有分片。
- graph 原文和所有实体/关系保留。失效锚点不补造，不恢复已删除业务记录；`editorial_inference` 不当作教材原文。图谱可引导向量召回的章节范围，但未命中或正文不足时自动全局兜底，不构成硬门禁。
- 解析器版本升级为 `textbook-parser-v5`，重新构建会生成新指纹，不会把旧版锚定结果视为未变化跳过。
- 无 ref 的块仍有内部 sourceRefs，不伪造外部锚点；未知类型拒绝，不静默跳过，也不执行图片 OCR。

## 重复导入与限制

内容、解析版本与模型身份均未变化且已有可用版本时，重复 `--apply` 跳过内容写入和远端向量调用。重新导入生成新版本，历史和失败版本保留，不自动执行破坏性清理。失败版本可能留有部分向量，但不会成为可检索版本。

本阶段跑通的是 **教材解析 → 新数据结构入库 → 独立向量索引 → 模型自主工具检索 → 远端对话模型**，命令行与 SSE 接口两条入口共用同一套工具集与消息组装。新数据暂不显示在现有普通文档页面，也不会自动进入旧 AI 应用的普通检索。网页多轮会话持久化见上节；技能系统、笔记、选中段落以及知识库删除/重建的生命周期接入尚未实现。除上述调试接口外，暂不开放其他公网接口；未来页面接入时仍需继承既有权限和数据访问边界。

当前保留三个 MySQL 业务 ID，但不重新创建业务教材/单元/课时，也不验证对应业务记录是否被删除。普通知识库的删除和更换模型不会自动处理这些新增表；不要用旧页面删除此知识库来清理教材。更换模型后，教材检索会拒绝使用不同模型的旧索引，须重新导入。
