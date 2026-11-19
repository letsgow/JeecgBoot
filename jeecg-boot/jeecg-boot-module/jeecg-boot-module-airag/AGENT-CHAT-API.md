# AI Agent 对话接口文档（mianyang 免登录接入）

> 面向外部前端项目接入：一个接口用于**正文回答**，一个接口用于**推荐问题**。
> 文档中的域名、`appId` 均为占位，部署后由前端配置注入。
> 接口路径与字段以下述实现为准；如后端升级请同步核对。

## mianyang 接入入口

新接入方可以使用以下两个 **POST** 入口，不需要平台账号登录，也不需要 `X-Access-Token`：

- **正文流式接口**：`{BASE_URL}/airag/chat/mianyang/send`，返回 `text/event-stream`。
- **推荐问题非流式接口**：`{BASE_URL}/airag/chat/mianyang/completions`，返回 `application/json`。

两条新路径由独立的 `MianyangChatController` 提供，各自具有独立处理方法，
不再与原接口共用路径映射。模型调用、知识库、会话处理和限流仍复用现有服务。
以后可在该控制器接入 mianyang 专用业务逻辑，不影响原 `/airag/chat/send` 和 `/airag/chat/completions`。
两个 mianyang 入口均复用现有 MySQL 异步归档，不新增专用记录表；正文请求不传 `saveHistory` 时默认按 `1` 归档。
显式传数字 `0` 可关闭；`izSaveSession: false` 时 Redis 会话和 MySQL 归档均不保存。
原有接口继续可用。选择新路径不会改变应用自身的提示词或知识库配置。

### MySQL 归档接入

正文请求不传 `"saveHistory"` 时默认按数字 `1` 归档；显式传数字 `0` 可关闭。
字符串 `"1"`、`true`、`1.0` 等非空值按关闭处理，开关不在轮次间继承。
推荐问题继续传 `"izSaveSession": false`，不会归档。服务端总开关为 `jeecg.airag.history.enabled`，默认 `true`。

问答保存在业务库 `airag_chat_history`，采集到的知识库检索和分片分别保存在
`airag_chat_retrieval`、`airag_chat_retrieval_chunk`。部署前确认三张表已建立；建表脚本为后端根目录下
`jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql/V3.9.5_3__airag_chat_history.sql`
（MySQL 8.0+；Flyway 在 dev/prod 默认关闭、test/docker 开启，关闭时需手工到 `jeecg-boot` 库执行；
脚本可重复执行且不含 DROP）。
归档异步处理，接口成功不等于已入库，可按响应 `requestId` 查询 `airag_chat_history.request_id`；
原有 Redis 多轮上下文和匿名 Session 绑定不变，MySQL 归档不自动恢复或回填会话。

### 匿名访问条件与令牌获取

免登录不等于无需凭据：匿名调用两个入口，都必须传 **已发布应用的 `appId + shareToken`**。
正文、推荐两个应用要分别发布，并使用各自的令牌，不能互换。

`shareToken` 是应用分享访问令牌，不是用户登录 Token，也不是大模型 API Key。
在管理端发布应用后，可从分享链接的 `shareToken` 参数取得；发布接口
`POST /airag/app/release?id={应用ID}&release=true` 的 `result` 也会返回该令牌，此管理接口仍需要登录。
取消发布期间，匿名访问会被拒绝；再次发布沿用已有令牌，旧链接恢复访问。没有令牌的应用在发布时生成新令牌。
如需撤销旧链接，可在应用卡片菜单选择「重置分享令牌」。管理接口 `POST /airag/app/shareToken/reset?id={应用ID}`
要求 `airag:app:edit` 权限，返回的新令牌位于 `result`。重置不改变发布状态，接入方需更新使用旧令牌的链接和配置。
不要为了获取令牌在公开前端内置管理端账号或登录 Token。

### 第一步：正文流式请求

```http
POST {BASE_URL}/airag/chat/mianyang/send
Content-Type: application/json
```

```json
{
  "appId": "正文应用ID",
  "shareToken": "正文应用分享令牌",
  "content": "学校宿舍怎么样？",
  "saveHistory": 1
}
```

返回示例（仅展示相关事件，正文片段和示例问题不是实际知识库内容）：

```text
data: {"event":"MESSAGE","requestId":"request-1","conversationId":"conversation-1","topicId":"topic-1","data":{"message":"学生公寓……"}}

data: {"event":"MESSAGE","requestId":"request-1","conversationId":"conversation-1","topicId":"topic-1","data":{"message":"相关配套设施……"}}

data: {"event":"MESSAGE_END","requestId":"request-1","conversationId":"conversation-1","topicId":"topic-1"}

```

- 浏览器使用 `fetch` 发送 POST，读取响应流；原生 `EventSource` 不能发送这个 POST 请求。
- 这是 SSE 的 `data:` 帧，事件类型放在 JSON 的 `event` 字段中。缓冲数据直到收到完整帧后再解析，
  不要直接对每个网络分片执行 `JSON.parse`。
- 拼接 `MESSAGE` 的 `data.message` 展示正文；`THINKING` 等思考事件不要拼进正文。
- `MESSAGE_END` 表示本次流结束，但错误、超时或截断后也可能结束；只有本轮完整回答正常完成时才调用推荐。
  收到 `ERROR` 时读取 `data.message`，不触发推荐；连接意外中断也不能当作回答完成。
- 后续正文请求带回 `conversationId + topicId`，继续使用正文应用的 `appId + shareToken`。
- 流程类应用还会发送节点事件及 `FLOW_FINISHED`，需检查其中 `data.success`；本文两个普通聊天 Agent 使用前述消息事件。

### 第二步：正文完成后请求推荐问题

```http
POST {BASE_URL}/airag/chat/mianyang/completions
Content-Type: application/json
```

```json
{
  "appId": "推荐应用ID",
  "shareToken": "推荐应用分享令牌",
  "content": "【对话历史】\n用户：学校有哪些专业？\n助手：上一轮完整回答\n\n【用户本轮问题】\n学校宿舍怎么样？\n\n【助手本轮回答】\n这里放第一步累积的完整正文",
  "izSaveSession": false
}
```

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {
    "requestId": "request-2",
    "conversationId": "recommendation-conversation",
    "topicId": "recommendation-topic",
    "content": "{\"questions\":[{\"key\":1,\"descr\":\"宿舍一年住宿费是多少？\"},{\"key\":2,\"descr\":\"校园参观怎么预约？\"}]}"
  }
}
```

先检查 `success === true && code === 200`，再解析 `result.content` 中的 JSON 文本。
推荐问题结构由推荐应用提示词约定，接口本身不保证模型一定返回两个合法问题；
返回 `questions: []` 或解析、校验失败时隐藏推荐区域，保留正文。
推荐调用不传正文会话的 `conversationId` 和 `topicId`，也不要用其返回值覆盖正文会话标识。
点击推荐问题后，把问题文字作为下一次正文流式请求的 `content`。

### Session、跨域与限流

匿名会话的历史归属依赖浏览器 Session Cookie。需要多轮上下文时，两次正文请求必须保持同一个 Session；
跨域 `fetch` 需使用 `credentials: 'include'`，部署时相应允许具体前端 Origin 和携带凭据，
并检查浏览器的 SameSite / 第三方 Cookie 限制。同源反向代理可减少跨站 Cookie 限制。
仅携带 `conversationId + topicId` 不能替代 Session Cookie。

两个新入口与原入口共用限流计数，换路径不会获得独立额度。以上是免平台登录接入，
应用发布状态和分享令牌校验仍然保留。

下面各节继续说明**非流式通用协议**；其中 `/airag/chat/completions` 可等价替换为
`/airag/chat/mianyang/completions`。流式正文按本节处理，不能使用下文的 `response.json()` 封装读取 SSE。

---

## 0. 非流式通用协议

如果正文也选择非流式，「正文」和「推荐问答」可以使用同一个 HTTP 接口
`POST /airag/chat/completions`（或 mianyang 专用入口），用请求体里的 `appId` 区分 AI 应用：

| 角色 | 说明 | appId |
| --- | --- | --- |
| 正文 Agent | 面向用户的正式问答，返回 Markdown 正文 | 正文应用的 id |
| 推荐 Agent | 根据本轮问答生成后续问题，返回 JSON 文本 | 推荐应用的 id |

**注意**：`/airag/app/debug/completions` 是后台调试接口，需要管理员登录且要传整个应用对象，
**不要**在公开业务前端使用。业务前端使用正式聊天接口或 mianyang 专用入口。

该接口**始终是非流式**，与应用里配置的 `responseMode` 无关——那个配置只影响平台自带的聊天页。
外部前端接入时不需要关心它。

推荐的整体调用时序：

```
用户提问
   │
   ├─► POST /airag/chat/completions（正文应用）
   │      返回完整正文 + conversationId + topicId
   │      前端一次性渲染
   │
   └─► POST /airag/chat/completions（推荐应用）
          把「历史 + 本轮问题 + 本轮回答」组装成 content
          返回 JSON 文本，前端解析后渲染成两个可点击按钮
```

推荐请求应在正文成功后再发，失败不影响正文展示。

---

## 1. 基础约定

### 1.1 地址

```
{BASE_URL}/airag/chat/completions
```

`BASE_URL` 含后端 context-path，例如 `https://your-host/jeecg-boot`。
部署后由前端环境变量注入，不要写死在代码里。

### 1.2 请求头

| Header | 必填 | 说明 |
| --- | --- | --- |
| `Content-Type` | 是 | 固定 `application/json` |
| `X-Access-Token` | 视场景 | 登录用户传平台签发的 token |
| `X-Tenant-Id` | 视部署 | 开启多租户时传租户 id |

### 1.3 统一响应结构

所有响应都是同一个包装，**HTTP 状态码通常都是 200**，业务结果看 `code` / `success`：

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": { },
  "timestamp": 1731302400000
}
```

判断规则：`success === true && code === 200` 才算成功，然后读 `result`。

---

## 2. 请求体（两个角色通用）

`POST /airag/chat/completions`

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `content` | string | 是 | 用户输入。推荐场景放组装后的完整提示材料 |
| `appId` | string | 是 | 应用 id，决定用哪个 Agent |
| `conversationId` | string | 否 | 会话 id。正文多轮对话必须回传 |
| `topicId` | string | 否 | 话题 id。正文多轮对话必须回传 |
| `shareToken` | string | 匿名必填 | 已发布应用的分享令牌 |
| `izSaveSession` | boolean | 否 | `false` 表示不落会话，推荐场景建议设 `false` |
| `saveHistory` | integer | 否 | 不传默认归档；显式数字 `0` 关闭；`izSaveSession: false` 时不归档 |
| `flowInputs` | object | 否 | 工作流入参，仅流程类应用需要 |
| `enableSearch` | boolean | 否 | 联网搜索开关 |
| `enableThink` | boolean | 否 | 深度思考开关 |
| `sessionType` | string | 否 | 会话分组，门户场景填 `portal` |
| `images` | string[] | 否 | 图片地址数组，支持多模态的应用才需要 |
| `files` | string[] | 否 | 文件地址数组 |
| `enableDraw` | boolean | 否 | 强制生图，普通问答不传 |
| `drawModelId` | string | 否 | 绘画模型 id，配合 `enableDraw` |

最小可用请求体：

```json
{
  "appId": "你的应用ID",
  "content": "学校宿舍怎么样？"
}
```

---

## 3. 接口一：正文对话

### 3.1 请求

```http
POST {BASE_URL}/airag/chat/completions
Content-Type: application/json
X-Access-Token: {token}
```

```json
{
  "appId": "1890xxxxxxxxxxxx",
  "content": "学校宿舍怎么样？",
  "conversationId": "",
  "topicId": ""
}
```

### 3.2 响应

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

| 字段 | 说明 |
| --- | --- |
| `requestId` | 本次请求标识，仅用于排查日志 |
| `conversationId` | 会话 id，下一轮必须回传 |
| `topicId` | 话题 id，下一轮必须回传 |
| `content` | 模型完整回答，通常是 Markdown，原样展示即可 |

### 3.3 多轮对话规则（最容易踩的坑）

**`conversationId` 和 `topicId` 必须成对回传，只传一个等于新开话题，历史不会被带上。**

```
第 1 轮：不传 → 返回 conversationId=A, topicId=T1
第 2 轮：传 A + T1 → 带上第 1 轮上下文
```

前端请把这一对存在会话对象上，不要只存其中一个。

如果需要「新开一轮对话」，就把两个都清空；`conversationId` 为空时服务端会新建会话。

---

## 4. 接口二：推荐问答

### 4.1 请求

同一个接口，换成推荐应用的 `appId`。

```json
{
  "appId": "1890yyyyyyyyyyyy",
  "content": "【对话历史】\n用户：学校有哪些专业？\n助手：学院开设空中乘务、民航安全技术管理……\n\n【用户本轮问题】\n宿舍怎么样？\n\n【助手本轮回答】\n学生公寓为四人间，配备空调、独立卫浴……",
  "izSaveSession": false
}
```

要点：

- **不要传 `conversationId` / `topicId`**。推荐调用是无状态的，历史由你在 `content` 里给全，
  传会话 id 会让服务端额外拼接它自己的历史，反而造成内容重复或串味。
- **请传 `izSaveSession: false`**，否则默认 `saveHistory` 会把推荐请求也归档。
- `content` 里的【助手本轮回答】必须是正文的**最终完整文本**，不能是截断片段。
  如果正文里有工具执行标记、卡片载荷（`::card::`、`<jeecg-tool-exec>` 等），先清洗再传。

### 4.2 推荐输入材料模板

```text
【对话历史】
用户：{历史提问1}
助手：{历史回答1}
……（建议最近 3~5 轮，单条超 300 字截断）

【用户本轮问题】
{question}

【助手本轮回答】
{answer}
```

总长度建议控制在 2000~3000 字，太长会稀释小模型的注意力。

### 4.3 响应

```json
{
  "success": true,
  "code": 200,
  "result": {
    "requestId": "...",
    "conversationId": "...",
    "topicId": "...",
    "content": "{\"questions\":[{\"key\":1,\"descr\":\"宿舍一年住宿费是多少？\"},{\"key\":2,\"descr\":\"校园参观怎么预约？\"}]}"
  }
}
```

**`content` 是字符串，里面才是 JSON，需要前端自己解析。** 服务端不会替你解成对象。

### 4.4 解析与兜底（务必照做）

小模型偶尔会带 Markdown 围栏或多余文字，按下面顺序处理：

1. 去掉首尾空白；
2. 如果被三重反引号（Markdown 代码块围栏）包裹，剥掉围栏；
3. 取第一个 `{` 到最后一个 `}` 之间的子串；
4. `JSON.parse`；
5. 校验 `questions` 是数组、长度 2、每项 `descr` 为非空字符串、长度 ≤ 20；
6. 校验通过才渲染按钮。

**任何一步失败都当作"没有推荐"处理：隐藏按钮区，不要弹错误提示，更不要影响正文显示。**

推荐问题是装饰性内容，不能因为它的失败让用户觉得整次问答失败了。

可选：应用级配置 2~3 条固定兜底问题，接口失败时顶上，保证 UI 恒定有两个按钮。

---

## 5. 鉴权与访问控制

### 5.1 登录用户

请求头带 `X-Access-Token` 即可，服务端按该用户身份处理变量、记忆等能力。

### 5.2 匿名 / 公开页面

匿名访问**必须同时满足**：

1. 传 `appId`，且该应用状态为**已发布**；
2. 传该应用当前的 `shareToken`（首次发布生成，手动重置后需用新令牌）。

否则返回 `code 500`，`message` 为「请通过分享链接访问」或「分享链接无效或已取消发布」。

`shareToken` 与 `appId` 是一一绑定的，A 应用的令牌不能访问 B 应用。

### 5.3 token 失效的隐性行为

**带了一个过期/无效 token 时，服务端会按匿名处理**，此时同样要求 `appId + shareToken`。
如果前端只在登录态下接入了正文、没准备分享令牌，token 过期后会突然收到「请通过分享链接访问」。
建议对 `401`、`510` 和这条文案做统一处理，引导重新登录。

### 5.4 限流

接口对**会话维度**和**IP 维度**都有每分钟调用上限，超限返回
`code 500`，`message` 为「发送消息过于频繁，请稍后再试」。

推荐请求会和正文请求**共用同一份配额**。如果一次提问要打两次接口，请评估额度是否够，
不要对同一个问题重试轰炸。

---

## 6. 错误处理

| code | 含义 | 前端建议 |
| --- | --- | --- |
| `200` 且 `success=true` | 成功 | 读 `result.content` |
| `500` | 业务异常：参数缺失、应用未配置模型、匿名校验失败、限流、模型调用失败、空回答等 | 展示 `message`，可重试的做一次重试 |
| `510` | 无权限 | 引导登录 |
| `401` | 登录态失效（HTTP 401），仅在调用平台其它需登录接口时出现 | 跳转登录 |

常见 `message` 及含义：

| message | 原因 |
| --- | --- |
| `至少发送一条消息` | `content` 为空 |
| `请先选择模型` | 应用没配模型 |
| `请通过分享链接访问` | 匿名且没传 appId / shareToken |
| `分享链接无效或已取消发布` | 应用未发布或令牌不匹配 |
| `发送消息过于频繁，请稍后再试` | 触发限流 |
| `调用大模型接口失败，详情请查看后台日志。` | 模型服务异常，查后端日志 |
| `大模型未返回有效回答，请稍后重试` | 模型返回空内容 |
| `应用未返回有效回答，请检查应用配置` | 流程类应用输出为空 |

注意：

1. 业务失败也是 HTTP 200，**不能用 HTTP 状态码判断成败**。
2. 本接口是免登录接口，自身不会返回 401。token 失效在这里表现为「按匿名处理」，见 5.3。

---

## 7. 超时与性能

非流式意味着**首字节延迟 = 整段回答生成时间**，通常 3~30 秒，长回答可能更久。

前端超时建议：

- 正文：≥ 60 秒，长文场景给 120 秒
- 推荐：20~30 秒足够，超时直接放弃并隐藏按钮区

如果前面有 Nginx / 网关，`proxy_read_timeout` 必须大于前端超时，
否则会出现「后端还在生成、网关先断开」的 504。

---

## 8. 跨域与部署

如果接入方前端与后端**不同域**，需要在网关/Nginx 或后端补齐 CORS，至少要：

- 允许 `POST`、`OPTIONS`；
- `Access-Control-Allow-Headers` 包含 `Content-Type, X-Access-Token, X-Tenant-Id`；
- 正确处理 `OPTIONS` 预检并返回 `204`。

同域部署或用开发代理（Vite `server.proxy`）则不需要额外配置。

---

## 9. 前端接入示例

### 9.1 类型定义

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
  conversationId?: string;
  topicId?: string;
  shareToken?: string;
  izSaveSession?: boolean;
  saveHistory?: 0 | 1;
  images?: string[];
  files?: string[];
  flowInputs?: Record<string, unknown>;
  enableSearch?: boolean;
  enableThink?: boolean;
  sessionType?: string;
}

export interface ChatCompletionResult {
  requestId: string;
  conversationId: string;
  topicId: string;
  content: string;
}

export interface SuggestedQuestion {
  key: number;
  descr: string;
}
```

### 9.2 请求封装

```ts
const API_BASE = import.meta.env.VITE_AI_API_BASE;   // 部署后填写

export async function chatCompletions(
  params: ChatSendParams,
  options: { token?: string; tenantId?: string; signal?: AbortSignal } = {}
): Promise<ChatCompletionResult> {
  const response = await fetch(`${API_BASE}/airag/chat/completions`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(options.token ? { 'X-Access-Token': options.token } : {}),
      ...(options.tenantId ? { 'X-Tenant-Id': options.tenantId } : {}),
    },
    body: JSON.stringify(params),
    signal: options.signal,
  });

  const payload = (await response.json()) as ApiResult<ChatCompletionResult>;
  if (!payload || payload.success !== true || payload.code !== 200 || !payload.result) {
    throw new Error(payload?.message || '请求失败，请稍后重试');
  }
  return payload.result;
}
```

### 9.3 正文调用

```ts
const answer = await chatCompletions({
  appId: APP_ID_CHAT,
  content: question,
  conversationId: current.conversationId || '',
  topicId: current.topicId || '',
  saveHistory: 1,
});

current.conversationId = answer.conversationId;
current.topicId = answer.topicId;
renderMarkdown(answer.content);
```

### 9.4 推荐调用

```ts
function parseSuggestions(content: string): SuggestedQuestion[] {
  const text = content.trim().replace(/^```(?:json)?/i, '').replace(/```$/, '').trim();
  const start = text.indexOf('{');
  const end = text.lastIndexOf('}');
  if (start === -1 || end <= start) return [];
  try {
    const parsed = JSON.parse(text.slice(start, end + 1));
    const list = Array.isArray(parsed?.questions) ? parsed.questions : [];
    return list
      .filter((item: any) => item && typeof item.descr === 'string' && item.descr.trim())
      .slice(0, 2)
      .map((item: any, index: number) => ({ key: index + 1, descr: item.descr.trim() }));
  } catch {
    return [];
  }
}

async function loadSuggestions(question: string, answerText: string, history: Array<{ role: string; content: string }>) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 25000);
  try {
    const completion = await chatCompletions(
      {
        appId: APP_ID_SUGGESTION,
        content: buildSuggestionInput({ question, answerText, history }),
        izSaveSession: false,
      },
      { signal: controller.signal }
    );
    return parseSuggestions(completion.content);
  } catch {
    return [];
  } finally {
    clearTimeout(timer);
  }
}

function buildSuggestionInput(input: { question: string; answerText: string; history: Array<{ role: string; content: string }> }) {
  const history = input.history
    .slice(-5)
    .map((item) => `${item.role === 'user' ? '用户' : '助手'}：${item.content.slice(0, 300)}`)
    .join('\n');
  return `【对话历史】\n${history}\n\n【用户本轮问题】\n${input.question}\n\n【助手本轮回答】\n${input.answerText}`;
}
```

### 9.5 与正文解耦

```ts
const answer = await chatCompletions({ appId: APP_ID_CHAT, content: question, ... });
renderMarkdown(answer.content);          // 正文先渲染出来

loadSuggestions(question, answer.content, history)   // 不 await，不阻塞
  .then((questions) => { if (questions.length === 2) renderQuestionButtons(questions); });
```

推荐是异步增强，**不要 `await` 它再渲染正文**。

同时注意：记录「这次推荐请求属于哪条消息」，用户已经切到下一轮时不要把它挂到最新消息上。

---

## 10. 联调自测

### 10.1 curl

```bash
curl -X POST '{BASE_URL}/airag/chat/completions' \
  -H 'Content-Type: application/json' \
  -H 'X-Access-Token: {token}' \
  -d '{
    "appId": "你的正文应用ID",
    "content": "学校宿舍怎么样？"
  }'
```

### 10.2 检查清单

- [ ] 正文首次提问返回非空 `content`
- [ ] 第二轮带上 `conversationId` + `topicId` 后，回答能接上上下文
- [ ] 只传 `conversationId` 不传 `topicId` 时，确认历史不带（这是预期行为，不是 bug）
- [ ] 推荐接口返回可解析的 `questions`
- [ ] 把推荐返回的 `appId` 换成正文应用 id 时，行为符合预期（不会串）
- [ ] 断开网络 / 加大超时，确认前端进入失败态而不是卡住
- [ ] 匿名场景：不带 token，只带 `appId + shareToken`，能正常返回
- [ ] 匿名场景：故意传错 `shareToken`，确认拿到「分享链接无效或已取消发布」
- [ ] 跨域（不同域部署）预检请求返回正常

---

## 附录 A：后端需要先准备好的两件事

接口能不能用，取决于后端有没有配好两个应用：

**正文应用**

- 类型：简单聊天（`chatSimple`）
- 模型：已激活
- 提示词：面向业务场景的回答提示词
- 知识库：按需绑定

**推荐应用**

- 类型：简单聊天（`chatSimple`）
- 模型：建议用便宜的小模型
- 提示词：使用定稿的「后续问题推荐」提示词，核心要求是
  **只输出 JSON、恰好两条、必须能被绑定的知识库回答**
- 知识库：**必须与正文应用使用同一套知识库**，否则会出现"正文答得出来、推荐点进去答不出来"
- 温度：0.3 左右；`max_tokens` 200 左右

推荐应用不需要配置开场白和预设问题。

## 附录 B：字段速查

| 场景 | appId | conversationId | topicId | izSaveSession | shareToken |
| --- | --- | --- | --- | --- | --- |
| 正文首轮 | 正文应用 | 不传/空 | 不传/空 | 不传 | 匿名必传 |
| 正文后续轮 | 正文应用 | 回传 | 回传 | 不传 | 匿名必传 |
| 推荐 | 推荐应用 | **不要传** | **不要传** | 建议 `false` | 匿名必传 |
