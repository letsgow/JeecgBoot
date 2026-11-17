# mianyang 聊天接口接入文档（供 AI 前端接入使用）

读者：负责在另一个前端项目中接入本后端聊天能力的 AI 编码助手。

范围：只涉及两个 HTTP 接口。

地址约定：本文只声明接口路径，不声明 host、协议和 context-path。所有路径都相对于后端 API 根地址，根地址由接入方在环境变量中配置，禁止在代码或文档中写死具体域名。

字段与行为依据：

- `MianyangChatController`（两个入口及其错误处理）
- `ChatSendParams`（请求体字段）
- `ChatCompletionResult`（非流式返回体）
- `EventData` / `EventMessageData` / `EventFlowData` / `EventFlowNodeData`（SSE 事件结构）
- `AiragChatServiceImpl`（会话、限流、SSE 生成路径）

---

## 0. 接入任务清单（先看这段）

接入方需要实现两件事，不需要实现平台登录、用户体系、请求签名：

1. **流式正文**：`POST /airag/chat/mianyang/send`，返回 `text/event-stream`，前端边收边渲染。
2. **非流式完整回答**：`POST /airag/chat/mianyang/completions`，返回 `application/json`，一次性拿到完整正文，可同时用于「推荐问题」这类第二个 AI 应用。

两个接口都免平台登录，但**匿名调用必须携带 `appId` + `shareToken`**。这不是可选项，缺任何一个都会被拒绝。

实现顺序建议：

1. 封装请求体类型和 `completions` 的非流式调用（最容易验证）。
2. 实现 SSE 分帧解析器，再接入 `send`。
3. 实现多轮会话状态（`conversationId` + `topicId` + 同一个浏览器 Session）。
4. 实现错误态、中断态、推荐问题的降级。

---

## 1. 接口清单

| 接口 | 方法 | 路径 | 请求体 | 响应形态 | 用途 |
| --- | --- | --- | --- | --- | --- |
| 流式对话 | `POST` | `/airag/chat/mianyang/send` | `application/json` | `text/event-stream`（SSE） | 面向用户的正文回答，逐字输出 |
| 非流式对话 | `POST` | `/airag/chat/mianyang/completions` | `application/json` | `application/json` | 一次性返回完整回答；也用于推荐问题应用 |

补充说明：

- 这两个路径由独立控制器提供，**不要**改用 `/airag/chat/send`、`/airag/chat/completions`（平台内部入口）或 `/airag/app/debug/completions`（后台调试入口，需要管理员登录，禁止在公开前端使用）。
- `send` 与 `completions` 复用同一套聊天服务：应用配置、模型、知识库、工具、会话缓存完全一致，只有「流式」和「非流式」的差别。
- `send` 的响应形态固定是 SSE，**不受**应用自身 `responseMode` 配置影响；`completions` 固定非流式。外部接入不需要读取或关心 `responseMode`。

---

## 2. 公共约定

### 2.1 请求头

| Header | 必填 | 说明 |
| --- | --- | --- |
| `Content-Type` | 是 | 固定 `application/json`，UTF-8 |
| `X-Access-Token` | 否 | 外部接入不需要。若项目已有平台 token 可以带；token 失效时服务端按匿名处理，仍然要求 `appId` + `shareToken` |

### 2.2 匿名访问条件（两个接口都一样）

外部前端没有平台登录态，服务端按匿名处理，必须同时满足：

1. 传 `appId`，且该应用状态为**已发布**；
2. 传该应用对应的 `shareToken`。

拒绝时返回的错误文案是固定两条，前端按文案做兜底即可：

| 文案 | 触发条件 |
| --- | --- |
| `请通过分享链接访问` | 未传 `appId`，或未传 `shareToken` |
| `分享链接无效或已取消发布` | 应用不存在、未发布、已取消发布，或令牌不匹配 |

`shareToken` 与 `appId` 一一绑定，A 应用的令牌不能访问 B 应用；应用取消发布会清空旧令牌，重新发布会生成新令牌，需要同步更新前端配置。

正文应用和推荐应用要分别发布，各自使用自己的 `appId` + `shareToken`。

### 2.3 必须保持同一个浏览器 Session

服务端的会话缓存键由「登录用户名或浏览器 Session Id + sessionType + conversationId」组成。

因此：

- 匿名多轮对话**必须**让多次请求落在同一个 Session 上，即请求要带 Cookie。
- 浏览器 `fetch` 需要 `credentials: 'include'`（同源也建议显式写上）。
- 跨域部署时，服务端必须允许接入方 Origin 且允许携带凭据（`Access-Control-Allow-Credentials: true`，不能使用 `*`）。
- 若浏览器限制第三方 Cookie / SameSite，最稳妥的做法是用同源反向代理把后端路径代理到前端域名下。
- **只回传 `conversationId` + `topicId` 不足以恢复历史**，Session 变了等于新用户。

### 2.4 限流

两个接口共用同一份限流额度，按「Session 维度 + 客户端 IP 维度」分别计数，超限后：

- `send`：返回一个只包含 `ERROR` 事件的 SSE 响应；
- `completions`：返回 `success=false`、`code=500`，`message` 为 `发送消息过于频繁，请稍后再试`。

不要对同一个问题自动重试轰炸；一次提问如果要打「正文 + 推荐」两个请求，请评估额度是否够用。

### 2.5 统一响应包装（仅 `completions` 使用）

`completions` 使用平台统一包装，**业务失败时 HTTP 状态码通常也是 200**，不能只看 HTTP 状态：

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {},
  "timestamp": 1731302400000
}
```

判定规则：`success === true && code === 200 && result` 存在，才算成功。

`send` 不使用这个包装，它的错误通过 SSE 的 `ERROR` 事件传递，详见第 4 章。

### 2.6 字符编码

请求和响应都是 UTF-8。SSE 流中可能有中文多字节字符被网络分片切断，必须用流式解码器（`TextDecoder` 的 `stream: true`），不要逐 chunk 调用 `toString()`。

---

## 3. 请求体字段（两个接口共用）

请求体类型为 `ChatSendParams`：

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `content` | `string` | 是 | 用户本轮输入。为空会失败，文案 `至少发送一条消息` |
| `appId` | `string` | 是（匿名） | 应用 id，决定用哪个 AI 应用 |
| `shareToken` | `string` | 是（匿名） | 应用分享令牌 |
| `conversationId` | `string` | 否 | 会话 id。首轮不传；后续轮必须与 `topicId` 成对回传 |
| `topicId` | `string` | 否 | 话题 id。首轮不传；后续轮必须与 `conversationId` 成对回传 |
| `izSaveSession` | `boolean` | 否 | `false` 表示本轮不写入服务端会话缓存。默认不传即保存 |
| `saveHistory` | `integer` | 否 | 不传默认按 `1` 归档；显式传数字 `0` 关闭；`izSaveSession: false` 时不归档 |
| `images` | `string[]` | 否 | 图片地址数组，仅多模态应用需要 |
| `files` | `string[]` | 否 | 文件地址数组，仅支持文件的应用需要 |
| `flowInputs` | `object` | 否 | 工作流自定义入参，仅流程类应用需要 |
| `enableSearch` | `boolean` | 否 | 联网搜索开关，仅支持该能力的模型生效 |
| `enableThink` | `boolean` | 否 | 深度思考开关，仅推理模型生效 |
| `enableDraw` | `boolean` | 否 | 强制生图开关，普通问答不要传 |
| `drawModelId` | `string` | 否 | 生图模型 id，配合 `enableDraw` |
| `imageSize` / `imageUrl` | `string` | 否 | 生图兼容字段，普通问答不要传 |
| `sessionType` | `string` | 否 | 会话分组标记（门户场景用）。外部接入**不要传**；一旦传了，同一会话后续每轮都必须传相同值 |

字段规则：

- `conversationId` 与 `topicId` 必须成对回传。只传 `conversationId` 不传 `topicId`，服务端会生成新的 `topicId`，历史上下文不会带上，这是预期行为。
- 需要「新开一轮对话」时，两个字段都清空。
- `izSaveSession: false` 的轮次不写会话缓存，因此**该轮之后无法继续多轮上下文**。只在单轮调用场景使用（例如推荐问题）。
- 请求体中的其他未知字段会被忽略；`responseMode` 对这两个 mianyang 入口没有意义。`saveHistory` 不传时默认按数字 `1` 归档；显式传数字 `0` 关闭。只有数字 `1` 会开启归档，字符串 `"1"`、`true`、`1.0` 等非空值都按关闭处理，开关不会从上一轮继承。
- 后端可能因为应用配置返回 `请先选择模型`、`应用未返回有效回答，请检查应用配置` 等业务错误，属于配置问题，不是前端参数问题。

最小可用请求体：

```json
{
  "appId": "正文应用ID",
  "shareToken": "正文应用分享令牌",
  "content": "学校宿舍怎么样？"
}
```

### 3.1 MySQL 对话归档

`send` 和 `completions` 均支持现有异步归档。正文请求不传 `saveHistory` 时默认按 `"saveHistory": 1` 归档；
显式传数字 `0` 可关闭。推荐问题请求仍使用 `"izSaveSession": false`，不写会话缓存，也不写 MySQL 归档。

- 问题、回答、应用、会话标识、请求标识及终态保存在业务库的 `airag_chat_history`。
- 实际采集到的知识库检索和分片分别写入 `airag_chat_retrieval`、`airag_chat_retrieval_chunk`；未完整观测的检索按现有规则标记，不保证每条问答都有检索记录。
- 沿用服务端配置 `jeecg.airag.history.enabled`（默认 `true`）。显式 `izSaveSession: false` 或有效会话已关闭保存时，即使传 `saveHistory: 1` 也不归档。
- 归档通过独立 Redis Stream 队列异步入库，不改变原有 Redis 上下文、分享令牌校验、限流或响应协议；接口返回成功不代表归档已落库。入队或写库异常按现有机制记录告警、重试或进入死信队列。
- MySQL 8.0+ 部署前需确认上述三张表存在；建表脚本为 `jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql/V3.9.5_3__airag_chat_history.sql`。Flyway 开关按 profile：dev/prod 默认关闭，test/docker 开启；关闭时需手工到 `jeecg-boot` 库执行。脚本使用 `CREATE TABLE IF NOT EXISTS`，可重复执行，不包含 DROP。
- 可用响应中的 `requestId` 查询 `airag_chat_history.request_id` 核实归档结果。MySQL 归档不用于自动恢复多轮上下文，也不回填此前的 Redis 历史。

---

## 4. 接口一：流式对话 `POST /airag/chat/mianyang/send`

### 4.1 请求示例

```http
POST /airag/chat/mianyang/send
Content-Type: application/json
```

```json
{
  "appId": "正文应用ID",
  "shareToken": "正文应用分享令牌",
  "content": "学校宿舍怎么样？",
  "conversationId": "",
  "topicId": "",
  "saveHistory": 1
}
```

### 4.2 响应协议（SSE）

- 响应头 `Content-Type: text/event-stream`。
- 服务端每一帧的格式固定为：`data:` + 一个 JSON 对象 + 两个换行（`\n\n`）。
- **不使用 SSE 的 `event:` 字段**，事件类型在 JSON 的 `event` 属性里。
- 浏览器原生 `EventSource` 只能发 GET、不能带请求体，**不能用于本接口**；必须用 `fetch` 读取 `response.body` 流。
- 服务端不会主动超时（SSE 超时时间设为 0），但网络中断、网关超时或服务重启都可能让流提前结束。

帧示例：

```text
data: {"requestId":"r-1","flowId":null,"event":"INIT_REQUEST_ID","data":{"message":"","fromNodeId":null},"conversationId":"c-1","topicId":"t-1"}

data: {"requestId":"r-1","flowId":null,"event":"MESSAGE","data":{"message":"学生公寓为四人间，","fromNodeId":null},"conversationId":"c-1","topicId":"t-1"}

data: {"requestId":"r-1","flowId":null,"event":"MESSAGE_END","data":null,"conversationId":"c-1","topicId":"t-1"}

```

注意：`data` 为 `null`、其他字段为 `null` 都是正常情况，解析时不要假设字段一定存在。

### 4.3 事件对象结构

每个事件对象（`EventData`）：

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `event` | `string` | 事件类型，见 4.4 |
| `requestId` | `string` | 本次请求 id，用于停止、续接、排障 |
| `conversationId` | `string` | 会话 id，首轮由服务端生成 |
| `topicId` | `string` | 话题 id，首轮由服务端生成 |
| `flowId` | `string \| null` | 工作流 id，普通聊天为 `null` |
| `data` | `object \| null` | 业务数据，结构随事件类型变化 |

`data` 的三种结构：

```ts
// 消息类：MESSAGE / THINKING / THINKING_END / TOOL_EXEC_BEFORE / TOOL_EXEC_DONE
interface EventMessageData { message: string | null; fromNodeId: string | null; }

// 工作流汇总类：FLOW_STARTED / FLOW_FINISHED / ERROR
interface EventFlowData {
  success: boolean;
  message: string | null;
  inputs: Record<string, unknown> | null;
  outputs: unknown;
  executeSteps: unknown;
}

// 工作流节点类：NODE_STARTED / NODE_FINISHED
interface EventFlowNodeData {
  id: string | null;
  type: string | null;
  success: boolean | null;
  message: string | null;
  text: string | null;
  inputs: Record<string, unknown> | null;
  outputs: Record<string, unknown> | null;
}
```

### 4.4 事件类型

| `event` | `data` 结构 | 含义 | 前端动作 |
| --- | --- | --- | --- |
| `INIT_REQUEST_ID` | `EventMessageData`（`message` 为空串） | 请求已受理 | 记录 `requestId` / `conversationId` / `topicId` |
| `MESSAGE` | `EventMessageData` | 正文增量 | 追加到本轮正文缓冲并渲染 |
| `THINKING` | `EventMessageData` | 思考过程增量 | 展示在「思考中」区域，**不要**拼进正文 |
| `THINKING_END` | `EventMessageData` | 思考结束 | 收起思考态 |
| `TOOL_EXEC_BEFORE` | `EventMessageData` | 开始执行工具 | 可选：显示工具执行中 |
| `TOOL_EXEC_DONE` | `EventMessageData` | 工具执行结束 | 可选：收起工具执行中 |
| `NODE_STARTED` | `EventFlowNodeData` | 工作流节点开始 | 可选：按 `data.type` 显示「正在检索知识库」等进度 |
| `NODE_FINISHED` | `EventFlowNodeData` | 工作流节点结束 | 可选：读取 `data.outputs` 里的文档列表做引用来源展示 |
| `FLOW_STARTED` | `EventFlowData` | 工作流开始 | 可选 |
| `FLOW_FINISHED` | `EventFlowData` | 工作流结束，**流程类应用的终止事件** | 检查 `data.success`；失败时读 `data.message` |
| `MESSAGE_END` | `null` | 本轮流结束，**普通聊天应用的终止事件** | 结束 loading，判定成败 |
| `ERROR` | `EventFlowData`（`success=false`） | 请求失败 | 展示 `data.message`，结束 loading |

约束：

- 未知事件必须忽略，不能抛异常、不能中断渲染。
- `data.type` 的常见取值（用于进度文案）：`llm`、`reply`、`knowledge`、`classifier`、`code`、`subflow`、`enhanceJava`、`http`。
- 工具类事件和 `MESSAGE` 里可能夹带内部标记，例如 `<jeecg-tool-exec ...>`、`::card::`、`::cardConfig::`。如果接入方 UI 不支持这些标记，展示正文前统一过滤掉，不要原样渲染成乱码文本。

### 4.5 终止条件与成败判定

普通聊天应用：

```text
INIT_REQUEST_ID -> MESSAGE* -> MESSAGE_END
```

流程类应用：

```text
INIT_REQUEST_ID / FLOW_STARTED -> NODE_STARTED / NODE_FINISHED* -> MESSAGE（一次性完整答案） -> FLOW_FINISHED
```

判定规则：

1. 收到 `ERROR`：失败。展示 `data.message`，保留已经渲染的正文，**不要**再请求推荐问题。
2. 收到 `FLOW_FINISHED` 且 `data.success === false`：失败，文案取 `data.message`。
3. 收到 `MESSAGE_END` 且本轮没有出现 `ERROR`：成功（正文可能为空，空正文按失败处理更安全）。
4. 流被关闭但既没有 `MESSAGE_END` 也没有 `FLOW_FINISHED`：视为中断，展示「回答已中断，请重试」；
   不要把「连接关闭」当成成功。
5. 上下文超长时服务端会先补一条 `MESSAGE`（文案含「上下文长度超过限制」）再发 `MESSAGE_END`，
   这种情况下正文存在但本轮是失败的，建议按正文是否为空 + 文案做降级提示。

`INIT_REQUEST_ID` 只代表请求被受理，**不保证**一定出现在首个正文事件之前（流程类应用尤其如此）。
需要会话标识时，从任意一个事件里取，不要只依赖 `INIT_REQUEST_ID`。

流程类应用的完整答案是在 `FLOW_FINISHED` 之前用**一条** `MESSAGE` 一次性下发的，
而且 `FLOW_FINISHED` 之后服务端可能不会再发 `MESSAGE_END`、也不会主动关闭连接。
前端收到 `FLOW_FINISHED` 后必须立即结束本轮，主动 `abort()` 请求或释放 reader，不要等流自然结束。

### 4.6 多轮对话

```text
第 1 轮：conversationId 不传，topicId 不传
        -> 从事件中取得 conversationId=A、topicId=T1
第 2 轮：传 conversationId=A、topicId=T1
        -> 服务端带上第 1 轮上下文，返回新的 topicId=T2
第 3 轮：传 conversationId=A、topicId=T2（用上一轮返回的最新值）
```

要点：

- 每一轮都用**上一轮事件里返回的最新** `topicId`，不要一直复用第一轮的。
- 会话标识与 Session 绑定，跨 Session 传同样的 id 也拿不到历史。
- 需要清空上下文时，两个字段都置空重新开始。
- 多轮上下文仍读取服务端 Redis；正文默认额外写入 MySQL 归档，显式传数字 `0` 可关闭，归档不替代 Session Cookie。页面刷新后若要恢复会话列表，需要调用平台的其他会话接口（不在本文两个接口范围内）。

### 4.7 停止与续接（可选，不属于本文两个接口）

如果接入方需要「停止生成」或「断线续接」，可以使用同一套聊天服务暴露的两个辅助接口：

| 接口 | 方法 | 路径 | 说明 |
| --- | --- | --- | --- |
| 停止 | `GET` | `/airag/chat/stop/{requestId}` | 用本轮 `requestId`，返回统一包装的成功/失败 |
| 续接 | `GET` | `/airag/chat/receive/{requestId}` | 用本轮 `requestId` 重新接收 SSE，从本次请求开始处重放已缓存事件 |

注意：

- 这两个接口不属于 mianyang 控制器，是平台通用入口；不需要 `appId` / `shareToken`。
- `receive` 依赖服务端内存中的 requestId 缓存，`requestId` 已被清理或服务重启后返回空响应，此时只能让用户重新提问。
- `stop` 之后 SSE 仍会收到一个 `MESSAGE_END`，前端应把它当作「用户主动停止」而不是失败。

---

## 5. 接口二：非流式对话 `POST /airag/chat/mianyang/completions`

### 5.1 请求示例

```http
POST /airag/chat/mianyang/completions
Content-Type: application/json
```

```json
{
  "appId": "正文应用ID",
  "shareToken": "正文应用分享令牌",
  "content": "学校宿舍怎么样？",
  "conversationId": "",
  "topicId": "",
  "saveHistory": 1
}
```

### 5.2 成功响应

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {
    "requestId": "00000000a1c43aab01a1c43aac200019",
    "conversationId": "1950000000000000001",
    "topicId": "1950000000000000002",
    "content": "学生公寓为四人间，配备空调、独立卫浴……"
  },
  "timestamp": 1731302400000
}
```

| `result` 字段 | 类型 | 说明 |
| --- | --- | --- |
| `requestId` | `string` | 本次请求 id，仅用于排障 |
| `conversationId` | `string` | 会话 id，下一轮回传 |
| `topicId` | `string` | 话题 id，下一轮回传 |
| `content` | `string` | 模型完整回答。通常是 Markdown，**原样展示**，不要二次加工 |

`content` 只保证是模型输出的文本，不保证是 JSON。若应用提示词要求结构化输出（例如推荐问题），
需要前端自己解析字符串里的 JSON，见 5.4。

### 5.3 作为「推荐问题」接口使用

推荐问题由第二个 AI 应用承担。与正文参数相同，区别只有四点：

1. 换成推荐应用的 `appId` + `shareToken`；
2. **不要**传 `conversationId` / `topicId`（推荐调用应无状态，历史放在 `content` 里）；
3. 请传 `izSaveSession: false`，否则默认 `saveHistory` 会把推荐请求也归档；
4. `content` 传入组装好的完整材料，模板如下：

```text
【对话历史】
用户：{历史提问1}
助手：{历史回答1}
……

【用户本轮问题】
{question}

【助手本轮回答】
{answer}
```

材料要求：

- 历史只放最近 3~5 轮，单条超长时截断（建议 300 字）。
- `【助手本轮回答】` 必须是正文的**最终完整文本**，不能是截断片段。
- 正文里如果混入了 `::card::`、`::cardConfig::`、`<jeecg-tool-exec ...>` 等内部标记，先清洗再传。
- 总长度建议控制在 2000~3000 字。

推荐应用的约定输出（由应用提示词决定，接口不校验）：

```json
{"questions":[{"key":1,"descr":"宿舍一年住宿费是多少？"},{"key":2,"descr":"校园参观怎么预约？"}]}
```

返回体里它是**字符串**：

```json
{
  "success": true,
  "code": 200,
  "result": {
    "requestId": "r-2",
    "conversationId": "c-2",
    "topicId": "t-2",
    "content": "{\"questions\":[{\"key\":1,\"descr\":\"宿舍一年住宿费是多少？\"},{\"key\":2,\"descr\":\"校园参观怎么预约？\"}]}"
  }
}
```

### 5.4 解析与兜底（必须照做）

解析顺序：

1. 去掉首尾空白；
2. 如果被 Markdown 代码块围栏（三重反引号，可能带 `json` 标记）包裹，剥掉围栏；
3. 取第一个 `{` 到最后一个 `}` 之间的子串；
4. `JSON.parse`；
5. 校验 `questions` 是数组、长度 2、每项 `descr` 是非空字符串、长度不超过 20；
6. 校验通过才渲染按钮。

任何一步失败都当作「没有推荐」：隐藏按钮区，不弹错误提示，不影响正文。

推荐请求必须在正文成功之后发起，且**不要 `await` 它再渲染正文**；失败、超时、解析失败都静默降级。
同时要记录「这次推荐属于哪条消息」，用户已切换轮次时不要把结果挂到最新消息上。

### 5.5 超时

- 正文：`content` 是一次性生成完才返回，建议前端超时 ≥ 60 秒，长文场景 120 秒。
- 推荐：20~30 秒即可，超时直接放弃。
- 如果前面有 Nginx / 网关，`proxy_read_timeout` 必须大于前端超时，否则会出现后端仍在生成、网关先断开的 504。

---

## 6. 错误处理

### 6.1 `send`

| 情况 | 表现 | 前端处理 |
| --- | --- | --- |
| 限流 | HTTP 200 + 只有一个 `ERROR` 事件 | 展示 `data.message` |
| 匿名校验失败 | HTTP 200 + 只有一个 `ERROR` 事件 | 展示 `data.message`（`请通过分享链接访问` / `分享链接无效或已取消发布`） |
| 模型/应用配置错误 | `ERROR` 事件（可能在部分正文之后） | 保留已渲染正文，展示错误文案 |
| 请求体非法 JSON | HTTP 4xx，非 SSE | 检查请求序列化逻辑 |
| 网络中断 | 流被关闭，没有终止事件 | 标记「回答已中断」，不要当成功 |

只有 `ERROR` 事件的响应示例：

```text
data: {"requestId":"r-x","flowId":null,"event":"ERROR","data":{"success":false,"message":"分享链接无效或已取消发布"},"conversationId":null,"topicId":null}

```

### 6.2 `completions`

| `code` / `success` | 含义 | 前端处理 |
| --- | --- | --- |
| `200` + `success=true` | 成功 | 读 `result.content` |
| `500` + `success=false` | 参数缺失、未发布、令牌错误、限流、模型异常、空回答等 | 展示 `message`，必要时做一次重试 |

常见 `message`：

| `message` | 原因 |
| --- | --- |
| `至少发送一条消息` | `content` 为空 |
| `请先选择模型` | 应用未配置模型 |
| `请通过分享链接访问` | 匿名且缺 `appId` 或 `shareToken` |
| `分享链接无效或已取消发布` | 应用未发布、已取消发布或令牌不匹配 |
| `发送消息过于频繁，请稍后再试` | 触发限流 |
| `调用大模型接口失败，详情请查看后台日志。` | 模型服务异常，需查后端日志 |
| `大模型未返回有效回答，请稍后重试` | 模型返回空内容 |
| `应用未返回有效回答，请检查应用配置` | 应用/流程输出为空 |

业务失败 HTTP 状态码通常也是 200，必须按 `success` / `code` 判断，不要只看 HTTP 状态。

---

## 7. 跨域与部署

如果接入方前端与后端不同域：

- 允许 `POST`、`OPTIONS`；
- `Access-Control-Allow-Headers` 至少包含 `Content-Type`；
- 必须 `Access-Control-Allow-Credentials: true`，且 `Access-Control-Allow-Origin` 返回具体 Origin，不能用 `*`；
- 正确响应 `OPTIONS` 预检（`204`）；
- 响应不能开启会缓冲流的中间件（SSE 需要关闭代理缓冲，例如 Nginx 的 `proxy_buffering off`、`X-Accel-Buffering: no`）。

同域部署或用开发代理（Vite `server.proxy`）可以绕开大部分 Cookie 与预检问题，推荐优先采用。

---

## 8. 前端参考实现（TypeScript）

以下代码只依赖浏览器原生能力，可直接改造后使用。注意：代码中只有路径，没有 host。

### 8.1 类型定义

```ts
export interface ApiResult<T> {
  success: boolean;
  code: number;
  message: string;
  result?: T;
  timestamp: number;
}

export interface ChatSendParams {
  content: string;
  appId: string;
  shareToken: string;
  conversationId?: string;
  topicId?: string;
  izSaveSession?: boolean;
  saveHistory?: 0 | 1;
  images?: string[];
  files?: string[];
  flowInputs?: Record<string, unknown>;
  enableSearch?: boolean;
  enableThink?: boolean;
  enableDraw?: boolean;
  drawModelId?: string;
}

export interface ChatCompletionResult {
  requestId: string;
  conversationId: string;
  topicId: string;
  content: string;
}

export type ChatEventName =
  | 'INIT_REQUEST_ID'
  | 'MESSAGE'
  | 'THINKING'
  | 'THINKING_END'
  | 'TOOL_EXEC_BEFORE'
  | 'TOOL_EXEC_DONE'
  | 'NODE_STARTED'
  | 'NODE_FINISHED'
  | 'FLOW_STARTED'
  | 'FLOW_FINISHED'
  | 'MESSAGE_END'
  | 'ERROR';

export interface ChatEvent {
  event: ChatEventName | string;
  requestId?: string | null;
  flowId?: string | null;
  conversationId?: string | null;
  topicId?: string | null;
  data?: Record<string, any> | null;
}
```

### 8.2 非流式调用

```ts
const API_BASE = import.meta.env.VITE_CHAT_API_BASE; // 由部署环境注入，含 context-path
export async function chatCompletions(
  params: ChatSendParams,
  options: { signal?: AbortSignal } = {}
): Promise<ChatCompletionResult> {
  const response = await fetch(`${API_BASE}/airag/chat/mianyang/completions`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify(params),
    signal: options.signal,
  });
  if (!response.ok) {
    throw new Error(`请求失败（HTTP ${response.status}）`);
  }
  const payload = (await response.json()) as ApiResult<ChatCompletionResult>;
  if (!payload || payload.success !== true || payload.code !== 200 || !payload.result) {
    throw new Error(payload?.message || '请求失败，请稍后重试');
  }
  return payload.result;
}
```

### 8.3 流式调用与 SSE 分帧

```ts
export interface StreamChatOptions {
  signal?: AbortSignal;
  onEvent?: (event: ChatEvent) => void;
}

export interface StreamChatOutcome {
  answerText: string;
  requestId: string;
  conversationId: string;
  topicId: string;
  finished: boolean;
  errorMessage: string;
}

export async function streamChat(
  params: ChatSendParams,
  options: StreamChatOptions = {}
): Promise<StreamChatOutcome> {
  const response = await fetch(`${API_BASE}/airag/chat/mianyang/send`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify(params),
    signal: options.signal,
  });
  if (!response.ok || !response.body) {
    throw new Error(`请求失败（HTTP ${response.status}）`);
  }

  const outcome: StreamChatOutcome = {
    answerText: '',
    requestId: '',
    conversationId: '',
    topicId: '',
    finished: false,
    errorMessage: '',
  };

  const reader = response.body.getReader();
  const decoder = new TextDecoder('utf-8');
  let buffer = '';

  const handleEvent = (event: ChatEvent) => {
    if (event.requestId) outcome.requestId = event.requestId;
    if (event.conversationId) outcome.conversationId = event.conversationId;
    if (event.topicId) outcome.topicId = event.topicId;
    options.onEvent?.(event);

    if (event.event === 'MESSAGE') {
      const text = String(event.data?.message ?? '');
      if (text) outcome.answerText += text;
      return;
    }
    if (event.event === 'ERROR') {
      outcome.errorMessage = String(event.data?.message ?? '请求出错，请稍后重试');
      outcome.finished = true;
      return;
    }
    if (event.event === 'MESSAGE_END') {
      outcome.finished = true;
      return;
    }
    if (event.event === 'FLOW_FINISHED') {
      outcome.finished = true;
      if (event.data && event.data.success === false) {
        outcome.errorMessage = String(event.data.message ?? '请求出错，请稍后重试');
      }
      return;
    }
    // 其他事件（THINKING / TOOL_EXEC_* / NODE_* / FLOW_STARTED / INIT_REQUEST_ID）由 onEvent 自行处理
  };

  const drainFrames = (flush = false) => {
    // 兼容 \n\n 与 \r\n\r\n；最后一段可能不完整，除非 flush 否则留在 buffer
    const normalized = buffer.replace(/\r\n/g, '\n');
    const parts = normalized.split('\n\n');
    buffer = flush ? '' : (parts.pop() ?? '');

    for (const part of parts) {
      const frame = part.trim();
      if (!frame) continue;
      const payload = frame.startsWith('data:') ? frame.slice(5).trim() : frame;
      if (!payload) continue;
      try {
        handleEvent(JSON.parse(payload) as ChatEvent);
      } catch {
        // 单帧解析失败不影响后续帧
      }
    }
  };

  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });
    drainFrames();
  }
  buffer += decoder.decode();
  if (buffer.trim()) drainFrames(true);

  return outcome;
}
```

### 8.4 页面调用示例

```ts
let conversationId = '';
let topicId = '';
let abortController: AbortController | null = null;
let answerBuffer = '';

async function ask(question: string) {
  abortController = new AbortController();
  answerBuffer = '';
  resetAnswerArea();

  const outcome = await streamChat(
    {
      appId: CHAT_APP_ID,
      shareToken: CHAT_SHARE_TOKEN,
      content: question,
      conversationId,
      topicId,
      saveHistory: 1,
    },
    {
      signal: abortController.signal,
      onEvent(event) {
        if (event.event === 'MESSAGE') {
          answerBuffer += String(event.data?.message ?? '');
          renderAnswer(cleanAnswerText(answerBuffer));
        }
        if (event.event === 'THINKING') {
          appendThinking(String(event.data?.message ?? ''));
        }
      },
    }
  );

  conversationId = outcome.conversationId || conversationId;
  topicId = outcome.topicId || topicId;

  if (outcome.errorMessage) {
    renderError(outcome.errorMessage);
    return;
  }
  if (!outcome.finished) {
    renderError('回答已中断，请重试');
    return;
  }
  if (!outcome.answerText.trim()) {
    renderError('未收到有效回答，请重试');
    return;
  }
  renderAnswer(cleanAnswerText(outcome.answerText));
  void loadSuggestions(question, outcome.answerText, recentHistory);
}
```

说明：`onEvent` 中的 `answerBuffer` 负责即时渲染，`streamChat` 返回的 `answerText` 是同一份文本的校准结果，
用于最终渲染和推荐材料，不要在 `onEvent` 里读取 `outcome`（此时 `outcome` 尚未返回）。

### 8.5 推荐问题调用

```ts
interface SuggestedQuestion { key: number; descr: string; }

export async function loadSuggestions(
  question: string,
  answerText: string,
  history: Array<{ role: 'user' | 'assistant'; content: string }>
): Promise<SuggestedQuestion[]> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 25_000);
  try {
    const result = await chatCompletions(
      {
        appId: SUGGEST_APP_ID,
        shareToken: SUGGEST_SHARE_TOKEN,
        content: buildSuggestionInput(question, answerText, history),
        izSaveSession: false,
      },
      { signal: controller.signal }
    );
    return parseSuggestions(result.content);
  } catch {
    return [];
  } finally {
    clearTimeout(timer);
  }
}

function buildSuggestionInput(
  question: string,
  answerText: string,
  history: Array<{ role: 'user' | 'assistant'; content: string }>
): string {
  const historyText = history
    .slice(-5)
    .map((item) => `${item.role === 'user' ? '用户' : '助手'}：${item.content.slice(0, 300)}`)
    .join('\n');
  return `【对话历史】\n${historyText}\n\n【用户本轮问题】\n${question}\n\n【助手本轮回答】\n${answerText}`;
}

export function parseSuggestions(content: string): SuggestedQuestion[] {
  const text = String(content ?? '')
    .trim()
    .replace(/^```(?:json)?/i, '')
    .replace(/```$/, '')
    .trim();
  const start = text.indexOf('{');
  const end = text.lastIndexOf('}');
  if (start === -1 || end <= start) return [];
  try {
    const parsed = JSON.parse(text.slice(start, end + 1));
    const list = Array.isArray(parsed?.questions) ? parsed.questions : [];
    return list
      .filter((item: any) => item && typeof item.descr === 'string' && item.descr.trim())
      .slice(0, 2)
      .map((item: any, index: number) => ({
        key: Number(item.key) || index + 1,
        descr: item.descr.trim().slice(0, 20),
      }));
  } catch {
    return [];
  }
}

/**
 * 过滤内部协议标记，避免把工具执行载荷、卡片配置渲染成正文。
 * 保底规则：删除 <jeecg-tool-exec ...> 标签；命中 ::card:: / ::cardConfig:: 时整段忽略或交给专用渲染器。
 */
export function cleanAnswerText(raw: string): string {
  return String(raw ?? '')
    .replace(/<jeecg-tool-exec[\s\S]*?<\/jeecg-tool-exec>/gi, '')
    .replace(/<jeecg-tool-exec[^>]*\/>/gi, '');
}
```

---

## 9. 自测清单

联调时可先只带 `appId` + `shareToken` 用 curl 验证。

```bash
# 非流式
curl -X POST "$API_BASE/airag/chat/mianyang/completions" \
  -H 'Content-Type: application/json' \
  -d '{"appId":"正文应用ID","shareToken":"正文应用分享令牌","content":"学校宿舍怎么样？"}'

# 流式（-N 关闭 curl 缓冲，便于观察 SSE）
curl -N -X POST "$API_BASE/airag/chat/mianyang/send" \
  -H 'Content-Type: application/json' \
  -d '{"appId":"正文应用ID","shareToken":"正文应用分享令牌","content":"学校宿舍怎么样？"}'
```

- [ ] 首轮正文能逐字渲染，最终收到 `MESSAGE_END`
- [ ] 第二轮带回 `conversationId` + `topicId`，回答能接上上下文
- [ ] 只传 `conversationId` 不传 `topicId` 时，确认历史不带（预期行为，不是 bug）
- [ ] 请求不带 Cookie 时，多轮上下文确实丢失（说明 Session 配置有问题）
- [ ] 匿名只带 `appId` 不带 `shareToken`，能拿到 `请通过分享链接访问`
- [ ] 传错 `shareToken`，能拿到 `分享链接无效或已取消发布`
- [ ] 断开网络，前端进入「已中断」态而不是一直 loading
- [ ] 收到 `ERROR` 时保留已有正文并展示错误，不请求推荐
- [ ] 推荐接口返回可解析的两条问题；解析失败时按钮区隐藏且不报错
- [ ] 跨域部署时预检通过，流没有被网关缓冲

---

## 10. 禁止事项

1. 不要用 `EventSource` 调 `send`，它不能发 POST 请求体。
2. 不要对每个网络 chunk 直接 `JSON.parse`，必须按 `\n\n` 分帧并保留未完成片段。
3. 不要把 `THINKING` 内容拼进正文。
4. 不要把「流关闭」当成功；成功必须有 `MESSAGE_END`（普通聊天）或 `FLOW_FINISHED.success=true`（流程应用）。
5. 不要在推荐请求里带正文会话的 `conversationId` / `topicId`，也不要用推荐的返回值覆盖正文会话标识。
6. 不要使用 `/airag/chat/send`、`/airag/chat/completions`、`/airag/app/debug/*` 作为接入入口。
7. 不要在公开前端内置管理端账号、平台登录 token 或大模型 API Key；`shareToken` 不是登录 token。
8. 不要把 host 写死在前端代码里，使用环境变量注入的 API 根地址。

---

## 附录 A：字段速查

| 场景 | 接口 | appId | conversationId | topicId | izSaveSession |
| --- | --- | --- | --- | --- | --- |
| 正文首轮 | `send` | 正文应用 | 不传/空 | 不传/空 | 不传 |
| 正文后续轮 | `send` | 正文应用 | 回传最新值 | 回传最新值 | 不传 |
| 正文一次性 | `completions` | 正文应用 | 不传/空 | 不传/空 | 不传 |
| 推荐问题 | `completions` | 推荐应用 | **不要传** | **不要传** | `false` |

## 附录 B：事件速查

| `event` | 是否终止 | 是否成功 | 关键 `data` |
| --- | --- | --- | --- |
| `INIT_REQUEST_ID` | 否 | - | `message`（空串） |
| `MESSAGE` | 否 | - | `message` |
| `THINKING` | 否 | - | `message` |
| `THINKING_END` | 否 | - | `message` |
| `TOOL_EXEC_BEFORE` / `TOOL_EXEC_DONE` | 否 | - | `message`（可能含内部标记） |
| `NODE_STARTED` / `NODE_FINISHED` | 否 | - | `id` / `type` / `success` / `outputs` |
| `FLOW_STARTED` | 否 | - | `success` / `inputs` |
| `FLOW_FINISHED` | 是（流程应用） | `data.success` | `success` / `message` / `outputs` |
| `MESSAGE_END` | 是（普通聊天） | 无 `ERROR` 即成功 | 无 |
| `ERROR` | 是 | 否 | `success=false` / `message` |

## 附录 C：后端需要提前准备的内容

接口能否使用，取决于后端是否已配置好两个 AI 应用：

**正文应用**

- 类型：简单聊天（`chatSimple`）
- 模型：已激活
- 提示词：面向业务场景
- 知识库：按需绑定
- 状态：已发布，拿到 `appId` + `shareToken`

**推荐应用**

- 类型：简单聊天（`chatSimple`）
- 模型：建议使用便宜的小模型，温度 0.3 左右，`max_tokens` 200 左右
- 提示词：只输出 JSON、恰好两条问题、必须能被正文应用的知识库回答
- 知识库：**与正文应用使用同一套知识库**
- 状态：已发布，拿到自己的 `appId` + `shareToken`

推荐应用不需要配置开场白和预设问题。
