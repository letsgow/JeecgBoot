# 教材 AI 资源模块上线查询与开关接口文档

> 面向**外部电子书平台**（只读消费端）与**教材管理后台**（开关配置端）。
> 文档中的域名、教材 ID、应用 ID 均为示例占位，部署后由调用方在配置中注入，禁止在代码或文档中写死具体域名与 IP。
> 接口路径与字段以下述实现为准；如后端升级请同步核对。

地址约定：`{BASE_URL}` 含后端 context-path，例如 `https://your-host/jeecg-boot`（本地调试经前端代理时为 `/jeecgboot`）。

字段与行为依据：

- `TextbookContentController`（接口路由、参数校验、鉴权边界）
- `TextbookModuleService`（上线判定规则、7 类模块聚合、伴学应用关联、课时级分布、`meta_json.enabledModules` 持久化）
- `TextbookResourceService`（消费端 7 类 AI 模块资源统一只读加载、开关门禁、播客 OSS 地址与逐字稿拼装）
- `PortalLoginVerifier`（外部电子书平台 RS256 学习凭证 JWT 验签与购书/试读权限校验）
- `TextbookPortal.api.ts` / `TextbookContentAdmin.vue` / `bookDataLoader.ts`（前端调用与管理端配置）

---

## 0. 核心判定口径与模块编码

### 0.1 上线判定公式

某一教材的某一 AI 模块是否「已上线」，统一按以下规则判定：

```text
online = (bookEnabled === true) && (hasData === true) && (switchEnabled === true)
```

- `bookEnabled`：教材总启用状态（`public.textbook_books.enabled`）。整本书停用时，所有模块 `online` 均为 `false`，`onlineModules` 为 `[]`，`chatApp` 为 `null`。
- `hasData`：该模块在数据库中存在有效数据（`count > 0`），各模块数据来源见下表。
- `switchEnabled`：管理员为该教材配置的模块开关状态，持久化在 `public.textbook_books.meta_json.enabledModules`（无需修改表结构）。
  - **存量兼容**：若 `meta_json` 未配置 `enabledModules` 键，默认全部 7 个模块开关打开（`switchConfigured: false`），不影响既有教材。
  - **显式配置**：管理员通过管理端保存过一次开关后（包含全部关闭保存为 `[]`），`switchConfigured: true`，严格按 `enabledModules` 生效。

### 0.2 标准模块编码清单（固定返回顺序）

| `code` | 中文名（`name`） | 粒度（`scope`） | 「库里有数据（`hasData`）」判定来源 | `count` 口径 |
| --- | --- | --- | --- | --- |
| `self-learning` | AI伴学问答 | `book` | `airag_textbook_binding` → 已完成构建 `airag_textbook_import(state='COMPLETE')` → 已启用的教材伴学应用 `airag_app(type='chatTextbook', status='enable')` | `1` 或 `0` |
| `knowledge-cards` | 知识卡片 | `lesson` | `content_documents(type='card', deleted_at IS NULL)` | 卡片文档数 |
| `knowledge-points` | 核心知识点 | `lesson` | `content_documents(type='kp', deleted_at IS NULL)` | 知识点文档数 |
| `ideological` | 课程思政 | `lesson` | `content_documents(type='ideology', deleted_at IS NULL)` | 思政文档数 |
| `podcast` | AI播客 | `lesson` | `content_documents(type='podcast', deleted_at IS NULL)` 或 `textbook_books.podcasts_json` 音频条目 | 两者取最大值 |
| `knowledge-graph` | 全书知识图谱 | `lesson` | `graph_entities(deleted_at IS NULL)` | 图谱实体总数 |
| `unit-graph` | 单元图谱 | `lesson` | `content_documents(type='unitGraph', deleted_at IS NULL)` | 单元图谱文档数 |

> 模块编码严格区分大小写，后端所有接口均按上表固定顺序输出。

---

## 1. 接口清单

### 1.1 消费端只读接口（给外部电子书平台与用户端）

| 接口 | 方法 | 路径 | 鉴权 | 用途 |
| --- | --- | --- | --- | --- |
| 单本教材上线状态查询 | `GET` | `/airag/textbook/content/modules/check` | 免登录（`@IgnoreAuth`） | 查询单本教材已上线的 AI 模块、伴学应用 `appId/knowledgeId`，可选返回全书课时级或指定课时的上线模块 |
| 批量教材上线状态查询 | `GET` | `/airag/textbook/content/modules/batch` | 免登录（`@IgnoreAuth`） | 书架页一次性批量查询多本教材的书籍级上线状态（单次上限 100 本，无 N+1 查询） |
| 单个 AI 模块资源内容获取 | `GET` | `/airag/textbook/content/resource` | 免 Jeecg 登录（`@IgnoreAuth`）+ **校验学习凭证 JWT**（`Authorization: Bearer <study_jwt>`） | 按标准模块编码统一读取 7 类 AI 模块的实际资源内容（卡片 JSON、知识点/思政 Markdown、播客音频与台词、全书/单元图谱、伴学接入配置），严格受教材启用与模块开关控制 |

> 前两个状态查询接口**仅返回**模块上线元信息及伴学接入标识（`appId` / `knowledgeId` / `importId`），不返回正文内容；
> 实际资源内容统一通过 `/resource` 获取，并使用与 `POST /airag/textbook/chat` 完全一致的外部电子书平台 RS256 学习凭证鉴权。

### 1.2 管理端接口（后台配置与展示）

| 接口 | 方法 | 路径 | 鉴权 | 用途 |
| --- | --- | --- | --- | --- |
| 保存教材 AI 模块开关 | `PUT` | `/airag/textbook/content/modules` | 需登录 `X-Access-Token` + 管理员角色 | 单独更新某本教材的 `meta_json.enabledModules` 并返回最新状态 |
| 查询教材列表（已增强） | `GET` | `/airag/textbook/content/books` | 需登录 `X-Access-Token` | 每本书新增返回 `switchConfigured`、`enabledModules`、`onlineModules`、`chatApp`、`boundChatApp`、`modules` |
| 查询单本教材详情（已增强） | `GET` | `/airag/textbook/content/book` | 需登录 `X-Access-Token` | 同步返回上述 AI 模块状态与伴学绑定字段 |
| 保存教材元数据（已增强） | `PUT` | `/airag/textbook/content/book` | 需登录 `X-Access-Token` + 管理员角色 | 合并更新 `meta_json`（不再覆盖已有开关），同时支持可选传入 `enabledModules` |

> **鉴权路径隔离说明**：JeecgBoot 的 Shiro `@IgnoreAuth` 按 URL 路径匹配、不区分 HTTP Method。因此消费端只读查询路径为 `/modules/check` 与 `/modules/batch`，管理端写入路径为 `/modules`，未登录调用 `PUT /modules` 将由 `JwtFilter` 直接拦截返回 HTTP `401`。

---

## 2. 公共约定

### 2.1 请求头

| Header | 消费端状态查询（`/modules/check`、`/modules/batch`） | 消费端资源内容（`/resource`） | 管理端接口 | 说明 |
| --- | --- | --- | --- | --- |
| `Content-Type` | `GET` 无需 | `GET` 无需 | `application/json` | `PUT` 请求体使用 UTF-8 JSON |
| `Authorization` | 不需要 | **必填**（`Bearer <study_jwt>`） | 不需要 | 外部电子书平台签发的 RS256 学习凭证（与 `POST /airag/textbook/chat` 共用同一套 `FM_STUDY_RSA_PUBLIC_JWK` 公钥） |
| `X-Access-Token` | 不需要 | 不需要 | **必填** | 平台登录 Token；管理端缺失返回 HTTP `401`，非管理员返回业务 `code 403` |

### 2.2 统一响应包装

所有接口均使用平台标准 `Result<T>` 包装，**业务错误时 HTTP 状态码可能仍为 `200`**，调用方必须同时校验 `success === true && code === 200`：

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {},
  "timestamp": 1798081117690
}
```

### 2.3 参数格式约束

- `bookId`：匹配 `^[A-Za-z0-9_-]{1,64}$`（典型为 19 位数字字符串）。
- `lessonId`：匹配 `^[A-Za-z0-9_.-]{1,80}$`。
- `bookIds`：英文逗号分隔，自动去空白并去重，单次最多 `100` 个。

---

## 3. 消费端接口详解

### 3.1 单本教材 AI 模块上线状态查询

`GET {BASE_URL}/airag/textbook/content/modules/check`

#### Query 参数

| 参数 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `bookId` | `string` | 是 | - | 教材 ID |
| `includeLessons` | `boolean` | 否 | `false` | 为 `true` 时额外返回 `lessons` 对象（按目录顺序映射每个有上线资源的 `lessonId -> onlineModuleCodes[]`） |
| `lessonId` | `string` | 否 | - | 传入时额外返回 `lesson` 对象，给出该课时的课时级模块及合并书籍级后的可用模块 |

#### 请求示例

```bash
# 1. 仅查全书级上线状态
curl "{BASE_URL}/airag/textbook/content/modules/check?bookId=8753330031725715456"

# 2. 一次拉取全书 + 各课时上线映射（推荐进入教材阅读页时调用一次并缓存）
curl "{BASE_URL}/airag/textbook/content/modules/check?bookId=8753330031725715456&includeLessons=true"

# 3. 仅查单个课时的可用模块
curl "{BASE_URL}/airag/textbook/content/modules/check?bookId=8753330031725715456&lessonId=7989338958046234896"
```

#### 返回示例（`includeLessons=true` 且传 `lessonId`）

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {
    "bookId": "8753330031725715456",
    "title": "示例教材名称",
    "exists": true,
    "bookEnabled": true,
    "switchConfigured": false,
    "enabledModules": [
      "self-learning",
      "knowledge-cards",
      "knowledge-points",
      "ideological",
      "podcast",
      "knowledge-graph",
      "unit-graph"
    ],
    "onlineModules": [
      "self-learning",
      "knowledge-cards",
      "knowledge-points",
      "ideological",
      "podcast",
      "knowledge-graph"
    ],
    "chatApp": {
      "appId": "2135919856065224706",
      "appName": "示例教材伴学应用",
      "knowledgeId": "2135659133418409985",
      "importId": "9bc88c2c-03c9-48f4-b1f6-e12275944b99"
    },
    "boundChatApp": {
      "appId": "2135919856065224706",
      "appName": "示例教材伴学应用",
      "knowledgeId": "2135659133418409985",
      "importId": "9bc88c2c-03c9-48f4-b1f6-e12275944b99"
    },
    "modules": [
      {
        "code": "self-learning",
        "name": "AI伴学问答",
        "scope": "book",
        "hasData": true,
        "switchEnabled": true,
        "online": true,
        "count": 1,
        "appId": "2135919856065224706",
        "appName": "示例教材伴学应用",
        "knowledgeId": "2135659133418409985",
        "importId": "9bc88c2c-03c9-48f4-b1f6-e12275944b99"
      },
      {
        "code": "knowledge-cards",
        "name": "知识卡片",
        "scope": "lesson",
        "hasData": true,
        "switchEnabled": true,
        "online": true,
        "count": 21
      },
      {
        "code": "knowledge-points",
        "name": "核心知识点",
        "scope": "lesson",
        "hasData": true,
        "switchEnabled": true,
        "online": true,
        "count": 21
      },
      {
        "code": "ideological",
        "name": "课程思政",
        "scope": "lesson",
        "hasData": true,
        "switchEnabled": true,
        "online": true,
        "count": 21
      },
      {
        "code": "podcast",
        "name": "AI播客",
        "scope": "lesson",
        "hasData": true,
        "switchEnabled": true,
        "online": true,
        "count": 21
      },
      {
        "code": "knowledge-graph",
        "name": "全书知识图谱",
        "scope": "lesson",
        "hasData": true,
        "switchEnabled": true,
        "online": true,
        "count": 513
      },
      {
        "code": "unit-graph",
        "name": "单元图谱",
        "scope": "lesson",
        "hasData": false,
        "switchEnabled": true,
        "online": false,
        "count": 0
      }
    ],
    "lessons": {
      "7989338958046234896": [
        "knowledge-cards",
        "knowledge-points",
        "ideological",
        "podcast",
        "knowledge-graph"
      ]
    },
    "lesson": {
      "lessonId": "7989338958046234896",
      "lessonModules": [
        "knowledge-cards",
        "knowledge-points",
        "ideological",
        "podcast",
        "knowledge-graph"
      ],
      "onlineModules": [
        "self-learning",
        "knowledge-cards",
        "knowledge-points",
        "ideological",
        "podcast",
        "knowledge-graph"
      ]
    }
  },
  "timestamp": 1798081117690
}
```

#### 字段说明

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `bookId` / `title` | `string` | 教材 ID 与标题；教材未录入时 `title` 为 `""` |
| `exists` | `boolean` | 该教材是否已录入 `textbook_books` |
| `bookEnabled` | `boolean` | 教材总启用开关状态 |
| `switchConfigured` | `boolean` | 管理员是否显式保存过 `enabledModules`（`false` 表示沿用默认全开） |
| `enabledModules` | `string[]` | 当前打开了开关的模块编码列表（**尚未**结合有无数据过滤） |
| `onlineModules` | `string[]` | **最终对外已上线的模块编码列表**（消费端直接以此字段为准） |
| `chatApp` | `object \| null` | 当 `self-learning` 已上线时返回 `{ appId, appName, knowledgeId, importId }`；否则为 `null`（**消费端用此字段**） |
| `boundChatApp` | `object \| null` | 底层已绑定的伴学应用信息，不受开关关闭影响，主要用于管理端展示「已绑定但已关闭」状态 |
| `modules` | `ModuleState[]` | 全部 7 个模块的明细状态，含 `code / name / scope / hasData / switchEnabled / online / count`（`self-learning` 绑定成功时附带 `appId / appName / knowledgeId / importId`） |
| `lessons` | `Record<string, string[]>` | 仅 `includeLessons=true` 时返回。key 为 `lessonId`，value 为该课时实际有数据且已上线的**课时级**模块编码（不含书籍级 `self-learning`；无任何上线模块的课时不出现在 map 中） |
| `lesson` | `object` | 仅传入 `lessonId` 时返回：`lessonModules` 为该课时级上线模块，`onlineModules` 为合并了书籍级 `self-learning` 后该课时可用的完整模块列表 |

> **特殊映射说明**：
> - `unit-graph` 在库中按单元 ID（`unitId`）存储；当教材目录 `catalog_json` 中存在该单元下的 `lessonList` 时，接口会自动将 `unit-graph` 展开映射到该单元下所有 `lessonId`。
> - `podcast` 同时兼容 `podcasts_json` 中的 `lessonid` / `lessonId` / `lesson_id` 字段与长 ID 形式的 `content_documents(type='podcast')`。
> - 教材不存在时接口仍返回 `success: true, code: 200`，但 `exists: false`、`bookEnabled: false`、`onlineModules: []`、`chatApp: null`、`modules: []`，便于前端直接按空态隐藏入口而不必按异常处理。

---

### 3.2 批量查询多本教材上线状态

`GET {BASE_URL}/airag/textbook/content/modules/batch?bookIds=id1,id2,...`

#### Query 参数

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `bookIds` | `string` | 是 | 英文逗号分隔的教材 ID 列表，去重后最多 100 本 |

#### 返回示例

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {
    "8753330031725715456": {
      "bookId": "8753330031725715456",
      "title": "示例教材 A",
      "exists": true,
      "bookEnabled": true,
      "switchConfigured": false,
      "enabledModules": ["self-learning", "knowledge-cards", "knowledge-points", "ideological", "podcast", "knowledge-graph", "unit-graph"],
      "onlineModules": ["self-learning", "knowledge-cards", "knowledge-points", "ideological", "podcast", "knowledge-graph"],
      "chatApp": { "appId": "2135919856065224706", "appName": "示例教材 A 伴学", "knowledgeId": "2135659133418409985", "importId": "9bc88c2c-03c9-48f4-b1f6-e12275944b99" },
      "boundChatApp": { "appId": "2135919856065224706", "appName": "示例教材 A 伴学", "knowledgeId": "2135659133418409985", "importId": "9bc88c2c-03c9-48f4-b1f6-e12275944b99" },
      "modules": []
    },
    "8641003944115118080": {
      "bookId": "8641003944115118080",
      "title": "示例教材 B",
      "exists": true,
      "bookEnabled": true,
      "switchConfigured": false,
      "enabledModules": ["self-learning", "knowledge-cards", "knowledge-points", "ideological", "podcast", "knowledge-graph", "unit-graph"],
      "onlineModules": ["unit-graph"],
      "chatApp": null,
      "boundChatApp": null,
      "modules": []
    },
    "nonexistent_book": {
      "bookId": "nonexistent_book",
      "title": "",
      "exists": false,
      "bookEnabled": false,
      "switchConfigured": false,
      "enabledModules": [],
      "onlineModules": [],
      "chatApp": null,
      "boundChatApp": null,
      "modules": []
    }
  },
  "timestamp": 1798081117690
}
```

> 批量接口仅返回书籍级摘要（不含 `lessons` 明细），以保证书架页查询轻量高效。

---

### 3.3 获取指定 AI 模块的资源内容（学习凭证鉴权）

`GET {BASE_URL}/airag/textbook/content/resource`

#### 鉴权规则（与 `POST /airag/textbook/chat` 一致）

1. 请求头必须携带 `Authorization: Bearer <study_jwt>`（仅允许单条 `Authorization` 头）。
2. 服务端使用本地环境变量 `FM_STUDY_RSA_PUBLIC_JWK` 配置的 RS256 公钥验签，校验 `type="study"`、`iss`（`EDU-*`）、`sub`、`nbf`、`exp`、`textbookId`。
3. 校验权限字段：`purchased === true || freeTrial === true`，否则返回 HTTP `403`。
4. **单书隔离**：若传了 `bookId`，必须与 JWT 中的 `textbookId` 完全一致，否则返回 HTTP `403`（防跨书越权）；若省略 `bookId`，默认自动取 JWT 中的 `textbookId`。
5. **模块开关门禁**：鉴权通过后，继续校验 `textbook_books.enabled === true` 且目标 `module` 开关已打开，否则拒绝返回（业务 `code: 403`）。

#### Query 参数

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `module` | `string` | **是** | 标准 AI 模块编码（见第 0.2 节，7 选 1） |
| `bookId` | `string` | 否 | 教材 ID；省略时自动取 JWT 中的 `textbookId`；传入时必须与 JWT `textbookId` 一致 |
| `lessonId` | `string` | 按模块决定 | `knowledge-cards` / `knowledge-points` / `ideological` **必填**；`podcast` / `knowledge-graph` / `unit-graph` **可选**（用于按课时筛选或自动反查所属单元） |
| `unitId` | `string` | 否 | `unit-graph` 指定读取某个单元图谱；`knowledge-graph` 按单元筛选子图 |
| `podcastId` | `string` | 否 | `podcast` 指定读取某集播客（匹配 `podcasts_json[].id`） |

#### 各模块请求示例与返回格式

| `module` | 典型请求参数 | 返回 `format` | 核心返回字段 |
| --- | --- | --- | --- |
| `knowledge-cards` | `module=knowledge-cards&lessonId={lessonId}` | `"json"` | `lessonId`, `rev`, `updatedAt`, `data`（已解析的卡片 JSON 对象） |
| `knowledge-points` | `module=knowledge-points&lessonId={lessonId}` | `"markdown"` | `lessonId`, `rev`, `updatedAt`, `content`（Markdown 文本） |
| `ideological` | `module=ideological&lessonId={lessonId}` | `"markdown"` | `lessonId`, `rev`, `updatedAt`, `content`（Markdown 文本） |
| `podcast` | `module=podcast`（或加 `&lessonId=...` / `&podcastId=...`） | `"podcast"` | `total`, `episodes[]`（保留原字段并补齐 `audioOssUrl` / `coverOssUrl` / `srtOssUrl` 绝对地址，以及关联的 `transcript` 逐字稿 JSON 与 `transcriptRev`） |
| `knowledge-graph` | `module=knowledge-graph`（可选 `&lessonId=...` 或 `&unitId=...`） | `"graph"` | `scope`（`book`/`unit`/`lesson`）, `docVersion`, `updatedAt`, `metadata`, `entityCount`, `relationCount`, `entities[]`, `relations[]` |
| `unit-graph` | `module=unit-graph&unitId={unitId}` 或 `&lessonId={lessonId}`（均不传则返回全书单元列表） | `"json"` 或 `"json-list"` | 单单元：`unitId`, `rev`, `updatedAt`, `data`；全书：`total`, `items[]` |
| `self-learning` | `module=self-learning` | `"chat-app"` | `chatApp`（`appId/appName/knowledgeId/importId`）及 `endpoints`（问答/会话/溯源接口路径清单） |

#### 请求示例

```bash
# 1. 获取某课时的知识卡片（JSON）
curl -X GET \
  "{BASE_URL}/airag/textbook/content/resource?module=knowledge-cards&bookId=8753330031725715456&lessonId=7989338958046234896" \
  -H "Authorization: Bearer <study_jwt>"

# 2. 获取某课时的核心知识点（Markdown）
curl -X GET \
  "{BASE_URL}/airag/textbook/content/resource?module=knowledge-points&lessonId=7989338958046234896" \
  -H "Authorization: Bearer <study_jwt>"

# 3. 获取某课时的 AI 播客（含 OSS 音频/字幕地址与逐字稿）
curl -X GET \
  "{BASE_URL}/airag/textbook/content/resource?module=podcast&lessonId=7989338958046234896" \
  -H "Authorization: Bearer <study_jwt>"

# 4. 获取全书知识图谱（或传 lessonId 仅取当前课时子图）
curl -X GET \
  "{BASE_URL}/airag/textbook/content/resource?module=knowledge-graph" \
  -H "Authorization: Bearer <study_jwt>"
```

#### 返回示例（以 `podcast` 为例）

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {
    "bookId": "8753330031725715456",
    "title": "示例教材名称",
    "module": "podcast",
    "format": "podcast",
    "lessonId": "7989338958046234896",
    "total": 1,
    "episodes": [
      {
        "id": "1",
        "lessonid": "7989338958046234896",
        "title": "第一讲播客标题",
        "audioUrl": "src/config/bookData/8753330031725715456/podcast/1/ep01.mp3",
        "audioOssUrl": "https://fm-ai-book-aisource-review.oss-cn-shenzhen.aliyuncs.com/bookData/8753330031725715456/podcast/1/ep01.mp3",
        "srtfile": "src/config/bookData/8753330031725715456/podcast/1/ep01.srt",
        "srtOssUrl": "https://fm-ai-book-aisource-review.oss-cn-shenzhen.aliyuncs.com/bookData/8753330031725715456/podcast/1/ep01.srt",
        "transcriptRev": 2,
        "transcript": {}
      }
    ]
  },
  "timestamp": 1798081117690
}
```

> 播客 OSS 根地址可通过后端配置 `jeecg.textbook.podcast-oss-base` 覆盖（默认指向当前公开读 OSS 桶）。消费端播放音频和加载 SRT 字幕时直接使用 `audioOssUrl` / `coverOssUrl` / `srtOssUrl` 即可。

---

## 4. 外部电子书平台典型接入动线

1. **书架页展示 AI 徽标**：
   调用 `GET /airag/textbook/content/modules/batch?bookIds=...`，按 `result[bookId].onlineModules.length > 0` 决定是否展示「含 AI 资源」角标或对应模块标签。
2. **进入教材详情 / 阅读页**：
   调用 `GET /airag/textbook/content/modules/check?bookId={bookId}&includeLessons=true` 并缓存结果：
   - 顶部或侧栏全书功能入口：依据 `result.onlineModules` 渲染；
   - 切换当前阅读课时 `currentLessonId` 时：
     - 书籍级模块（`self-learning`）：看 `result.onlineModules.includes('self-learning')`；
     - 课时级模块：看 `(result.lessons[currentLessonId] || []).includes(code)`。
3. **点击某个 AI 模块拉取资源内容**：
   携带当前教材的学习凭证 `Authorization: Bearer <study_jwt>`，调用 `GET /airag/textbook/content/resource?module={code}&bookId={bookId}&lessonId={currentLessonId}`：
   - `knowledge-cards` → 渲染 `result.data` 卡片 JSON；
   - `knowledge-points` / `ideological` → 渲染 `result.content` Markdown；
   - `podcast` → 播放 `result.episodes[i].audioOssUrl`、加载 `srtOssUrl` 与 `transcript`；
   - `knowledge-graph` → 渲染 `result.entities` 与 `result.relations`；
   - `unit-graph` → 渲染 `result.data`（传 `lessonId` 自动反查所属单元）或 `result.items`。
4. **打开「AI伴学问答」**：
   当 `result.chatApp` 非空时，取 `chatApp.appId` 与 `chatApp.knowledgeId`，携带同一份 `Authorization: Bearer <study_jwt>` 串联教材问答接口（详见仓库 `jeecg-boot/TEXTBOOK_IMPORT.md`）：
   - 对话流式接口：`POST /airag/textbook/chat`
   - 会话历史接口：`POST /airag/textbook/session/open`、`GET /airag/textbook/session/history`、`GET /airag/textbook/session/list`、`POST /airag/textbook/session/delete`
   - 原文溯源接口：`GET /airag/textbook/chunk`

---

## 5. 管理端开关配置接口

### 5.1 单独保存某本教材的 AI 模块开关

`PUT {BASE_URL}/airag/textbook/content/modules`

- 权限：需携带有效 `X-Access-Token`，且当前账号具有管理员权限（`admin` / `ROLE_ADMIN`）；未登录返回 HTTP `401`，无管理员权限返回 `code: 403`。

#### 请求体

```json
{
  "bookId": "8753330031725715456",
  "enabledModules": [
    "self-learning",
    "knowledge-cards",
    "knowledge-points",
    "ideological",
    "podcast",
    "knowledge-graph"
  ]
}
```

- `enabledModules`：必填数组，仅允许传入第 0.2 节定义的 7 个标准模块编码；传空数组 `[]` 表示关闭该教材全部 AI 模块（不影响教材基础信息和已有数据）。
- 后端会合并写入 `public.textbook_books.meta_json.enabledModules`，不会覆盖 `meta_json` 中的其他元数据字段。
- 成功响应的 `result` 与 `GET /airag/textbook/content/modules/check` 的书籍级结构一致，可直接回刷前端状态。

### 5.2 教材元数据维护接口增强

- `GET /airag/textbook/content/books` 与 `GET /airag/textbook/content/book`：除原有字段外，每本教材额外返回 `switchConfigured`、`enabledModules`、`onlineModules`、`chatApp`、`boundChatApp`、`modules`。
- `PUT /airag/textbook/content/book`：
  - 先读取已有 `meta_json` 再合并更新基础信息，编辑教材标题/简介/封面不会误清空已保存的 `enabledModules`；
  - 可选传入 `enabledModules` 数组，与教材基础信息一并保存。

---

## 6. 常见错误与排障清单

| 现象 / 报错 | 原因 | 处理方式 |
| --- | --- | --- |
| `GET /resource` 返回 HTTP `503`（`学习凭证验签公钥未配置`） | 服务端未配置 `FM_STUDY_RSA_PUBLIC_JWK` 或公钥格式不合法 | 在部署环境变量中配置正确的 RS256 JWK 公钥（与 `/airag/textbook/chat` 共用） |
| `GET /resource` 返回 HTTP `401`（`未提供有效的学习凭证`） | 缺失 `Authorization: Bearer <study_jwt>`、签名无效或已过期 | 电子书平台重新签发有效的学习凭证 JWT |
| `GET /resource` 返回 HTTP `403`（`无该教材学习权限` / `教材不匹配`） | 凭证中 `purchased` 与 `freeTrial` 均为 `false`，或请求的 `bookId` 与 JWT 中 `textbookId` 不一致 | 使用当前教材且已购/试读状态的凭证请求 |
| `GET /resource` 返回业务 `code: 403`（`未开启此 AI 模块` / `该教材未启用`） | 管理端已关闭该教材或该 AI 模块开关 | 在「教材内容管理 → AI模块开关」中确认已启用 |
| `PUT /modules` 返回 HTTP `401`（`token为空!`） | 未带 `X-Access-Token` 或登录过期 | 管理员登录后携带有效 Token 调用 |
| `PUT /modules` 返回 `code: 403` | 当前登录账号不是管理员 | 使用管理员账号操作 |
| `不支持的 AI 模块编码：xxx` | `enabledModules` 中传入了非标准编码 | 仅使用第 0.2 节列出的 7 个标准编码 |
| `单次最多批量查询 100 本教材` | `bookIds` 去重后超过 100 个 | 调用方按每批 ≤100 本分片请求 |
| `self-learning` 的 `hasData` 为 `false`、`chatApp` 为 `null` | 教材尚未完成索引构建（`airag_textbook_import.state != 'COMPLETE'`），或尚未创建/启用对应知识库的 `chatTextbook` 应用（`airag_app.status != 'enable'`） | 在知识库完成教材索引构建，并在 AI 应用中创建且启用绑定该知识库的教材伴学应用 |
| 管理端看到 `hasData=true` 但 `online=false` | 该模块开关已关闭，或整本教材 `enabled=false` | 在「教材内容管理 → AI模块开关」中开启对应开关，并确认教材处于启用状态 |
| 某课时在 `lessons` 中找不到 | 该教材下该课时没有任何已上线的课时级资源 | 前端按无课时级模块处理（若全书 `self-learning` 已上线，仍可提供伴学问答入口） |
