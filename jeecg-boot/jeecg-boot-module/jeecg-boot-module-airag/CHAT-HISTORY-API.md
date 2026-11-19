# AI 对话历史查询接口（管理后台）

> 面向做「对话历史」页面的前端同学。三个接口只读 MySQL 归档，不读 Redis 会话，也不回查当前向量库。
> 页面典型动线：按天看会话数 → 点某天看会话列表（首轮问答）→ 点会话看每轮问答及召回分片。

## 0. 接入前提

| 项 | 说明 |
| --- | --- |
| 登录 | 需要平台账号，请求头带 `X-Access-Token`；未登录由 JwtFilter 返回 HTTP 401 |
| 权限 | 需 `airag:chat:history:view`，缺失返回业务 `code 510` |
| 租户 | 开启多租户时传 `X-Tenant-Id`；有租户的账号不传或不匹配会返回 `510` |
| 数据范围 | 只返回当前租户的归档；同一 `conversationId` 跨应用仍属一个会话 |
| 数据来源 | 表 `airag_chat_history`、`airag_chat_retrieval`、`airag_chat_retrieval_chunk` |

权限点默认不在初始化脚本里，需手工执行 `db/chat-history-menu.sql`（幂等），或在「角色管理」里勾选。
菜单由前端按实际路由新增，把菜单的 `perms` 设为 `airag:chat:history:view` 即可复用该权限点。

`BASE_URL` 含 context-path，例如 `https://your-host/jeecg-boot`。

---

## 1. 按天统计会话数量

`GET {BASE_URL}/airag/chat/history/daily`

| 参数 | 必填 | 说明 |
| --- | --- | --- |
| `startDate` | 否 | 起始日期，`yyyy-MM-dd`，含当天；空表示不限 |
| `endDate` | 否 | 结束日期，`yyyy-MM-dd`，含当天；空表示不限 |
| `appId` | 否 | 筛选包含该应用问答的会话；归日仍按整个会话首轮计算 |

最近 7 天由前端算：`endDate` 取今天，`startDate` 取今天往前 6 天。两端都不传就是全部日期。

计数口径：**每个不同 `conversationId` 计 1 个会话**，与该会话有多少轮、跨几天、跨几个应用无关；按整个会话首条已归档问答的北京时间归日，所以一个会话只出现在一天。

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": [
    { "date": "2026-11-18", "sessionCount": 12 },
    { "date": "2026-11-17", "sessionCount": 8 }
  ],
  "timestamp": 1763500000000
}
```

- 结果按日期倒序，**没有会话的日期不返回**；画 7 天柱状图时请在前端补 0。
- `date` 是纯日期字符串，可直接当 key 传给列表接口的 `date`。

---

## 2. 分页查询会话

`GET {BASE_URL}/airag/chat/history/list`

| 参数 | 必填 | 说明 |
| --- | --- | --- |
| `date` | 否 | 会话首轮日期，`yyyy-MM-dd`；空表示不限日期 |
| `appId` | 否 | 筛选包含该应用问答的会话；首轮与轮数仍包含同一会话的其他应用记录 |
| `pageNo` | 否 | 页码，从 1 开始，默认 1 |
| `pageSize` | 否 | 每页 1~100 条，默认 20 |
| `sortField` | 否 | `firstTime`（默认）、`lastTime`、`turnCount` |
| `sortOrder` | 否 | `desc`（默认）、`asc` |

每个 `conversationId` 只返回一条，`firstQuestion` 与 `firstAnswer` 是同一首轮的**完整问答，不截断**。

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {
    "records": [
      {
        "appId": "1900000000000000001",
        "appName": "学校问答",
        "conversationId": "1950000000000000001",
        "firstQuestion": "学校宿舍怎么样？",
        "firstAnswer": "学生公寓为四人间，配备空调、独立卫浴……",
        "firstTime": "2026-11-18 09:12:31",
        "lastTime": "2026-11-18 15:04:12",
        "turnCount": 3
      }
    ],
    "total": 1,
    "size": 20,
    "current": 1,
    "pages": 1
  },
  "timestamp": 1763500000000
}
```

| 字段 | 说明 |
| --- | --- |
| `appId` / `appName` | 首轮所属应用及其快照名称 |
| `conversationId` | 会话 ID，传给详情接口 |
| `firstQuestion` / `firstAnswer` | 首轮完整问答；回答未生成时为 `null` |
| `firstTime` / `lastTime` | 首轮与最近一轮时间，`yyyy-MM-dd HH:mm:ss` |
| `turnCount` | 会话累计归档轮数，含跨天、跨应用轮次 |
| `total` | 筛选后的会话总数；超出末页时 `records` 为空但 `total` 仍准确 |

排序只影响分页顺序，不改变日期筛选和统计口径。`records`、`total`、`size`、`current`、`pages` 之外的字段是 MyBatis-Plus 分页对象自带的，前端忽略即可。

---

## 3. 查询会话详情（两层：轮次 → 召回分片）

`GET {BASE_URL}/airag/chat/history/detail`

| 参数 | 必填 | 说明 |
| --- | --- | --- |
| `conversationId` | 是 | 列表返回的会话 ID |
| `appId` | 否 | 传了只校验该会话包含这个应用，仍返回整个会话 |

返回会话全部已归档轮次（含跨应用、跨天），按 `createTime`、`historyId` 正序。会话不存在、不属于当前租户、或不满足 `appId` 筛选时返回业务 `code 404`。

```json
{
  "success": true,
  "code": 200,
  "message": "",
  "result": {
    "appId": "1900000000000000001",
    "appName": "学校问答",
    "conversationId": "1950000000000000001",
    "turns": [
      {
        "historyId": "3f1c8a5b0d9e4c7a8b2f6d1e0c3a5b7d",
        "appId": "1900000000000000001",
        "appName": "学校问答",
        "requestId": "request-1",
        "topicId": "topic-1",
        "question": "学校宿舍怎么样？",
        "answer": "学生公寓为四人间，配备空调、独立卫浴……",
        "status": "SUCCESS",
        "errorCode": null,
        "retrievalCaptureStatus": "COMPLETE",
        "createTime": "2026-11-18 09:12:31",
        "finishTime": "2026-11-18 09:12:48",
        "chunks": [
          {
            "id": "c0000000000000000000000000000001",
            "retrievalId": "r0000000000000000000000000000001",
            "retrievalKey": "k0000000000000000000000000000001",
            "knowledgeId": "kb-1",
            "knowledgeName": "招生问答知识库",
            "sourceType": "KNOWLEDGE",
            "queryText": "学校宿舍条件",
            "scoreMetric": "COSINE_SIMILARITY",
            "retrievalStatus": "HIT",
            "rankNo": 1,
            "embeddingId": "emb-1",
            "docId": "doc-1",
            "docName": "宿舍管理规定.pdf",
            "chunkIndex": 3,
            "score": 0.93,
            "chunkText": "学生公寓为四人间……",
            "usedInContext": 1,
            "contextText": "学生公寓为四人间……"
          }
        ]
      },
      {
        "historyId": "9a2b4c6d8e0f1a3b5c7d9e1f2a4b6c8d",
        "appId": "1900000000000000002",
        "appName": "招生问答",
        "requestId": "request-2",
        "topicId": "topic-2",
        "question": "宿舍一年住宿费是多少？",
        "answer": "住宿费按学年收取……",
        "status": "SUCCESS",
        "errorCode": null,
        "retrievalCaptureStatus": "INCOMPLETE",
        "createTime": "2026-11-18 15:04:12",
        "finishTime": "2026-11-18 15:04:20",
        "chunks": []
      }
    ]
  },
  "timestamp": 1763500000000
}
```

### 3.1 `turns[]` 字段

| 字段 | 说明 |
| --- | --- |
| `historyId` | 该轮归档记录 ID，可配合 `requestId` 查后台日志 |
| `appId` / `appName` | 这一轮实际所属应用（跨应用会话里可能与本会话其他轮不同） |
| `question` / `answer` | 本轮完整问答；未成功时 `answer` 可能是部分正文或 `null` |
| `status` | `SUCCESS` / `FAILED` / `CANCELLED` / `TIMED_OUT` / `INTERRUPTED` |
| `errorCode` | 失败或中止分类，成功为 `null` |
| `retrievalCaptureStatus` | 召回采集状态：`PENDING`、`COMPLETE`、`INCOMPLETE` |
| `chunks` | 本轮召回分片，无分片为 `[]` |

### 3.2 `chunks[]` 字段

分片平铺携带所属检索与知识库信息，**不再额外嵌套检索层**；一次检索命中多个分片时，`retrievalId`、`queryText` 等字段相同。

| 字段 | 说明 |
| --- | --- |
| `retrievalId` / `retrievalKey` | 所属检索记录 ID / 一次逻辑检索调用 ID（同次多知识库共用） |
| `knowledgeId` / `knowledgeName` | 命中的知识库及其快照名称 |
| `sourceType` | `KNOWLEDGE` 业务知识库、`MEMORY` 用户记忆库 |
| `queryText` | 实际检索问题，可能已被改写，与 `question` 不同 |
| `rankNo` | 该次检索内的相关性排名，从 1 开始 |
| `score` / `scoreMetric` | 原始相关性得分及口径；**不同口径的分数不可直接比较** |
| `docId` / `docName` / `chunkIndex` | 文档与分片位置；旧数据缺元数据时可为 `null` |
| `chunkText` | 检索返回的分片正文快照，文档更新后仍可核查 |
| `usedInContext` | `1` 送入模型上下文、`0` 未送入、`null` 未知 |
| `contextText` | 实际送入模型的裁剪后文本；未送入或未知时为 `null` |

### 3.3 展示注意

- `chunks` 为空不代表「没有检索」：失败轮次、记忆库之外的路径或采集缺口都可能是空数组，请结合 `retrievalCaptureStatus` 展示。
- 同一 `embeddingId` 可能在不同检索、不同轮次重复出现，这是真实召回记录，不要按 `embeddingId` 去重。
- 分片正文可能很长，建议默认折叠、点击展开，不要一次性渲染整页。
- `retrievalCaptureStatus` 为 `INCOMPLETE` 时，建议给该轮标注「召回轨迹可能不完整」。

---

## 4. 错误码与常见提示

| 场景 | HTTP | 业务 code | message |
| --- | --- | --- | --- |
| 未登录 / token 失效 | 401 | 401 | 由 JwtFilter 返回 |
| 缺少 `conversationId` 等必传参数 | 200 | 400 | 缺少必传参数或参数格式不正确，请检查接口说明 |
| 日期格式非法、起止倒置、分页越界 | 200 | 400 | `startDate 必须是 yyyy-MM-dd 格式的有效日期` 等 |
| `sortField` / `sortOrder` 非法 | 200 | 400 | `sortField 只能是 firstTime、lastTime 或 turnCount` |
| 无权限 / 未选择有效租户 | 200 | 510 | 没有权限，请联系管理员分配权限！/ 未选择有效的所属租户 |
| 会话不存在或不属于当前租户 | 200 | 404 | 会话不存在 |
| 查询归档失败 | 200 | 500 | 查询对话历史失败，请联系管理员 |

判断成功一律看 `success === true && code === 200`，不要只看 HTTP 状态码。

---

## 5. 联调注意事项

1. **归档是异步的**：聊天接口成功不等于已入库，刚结束的会话可能延迟几秒才出现在列表里。
2. **时区**：归档写入与统计都按部署时区（`deploy/deploy.sh` 设置 `-Duser.timezone=Asia/Shanghai`），日期口径是北京时间，不随浏览器时区变化；前端不要本地化这两个日期字段的时区。
3. **数据库要求**：查询使用 CTE（`WITH`）、`CAST(... AS DATE)` 及 `HAVING` 聚合过滤，需要 **MySQL 8.0+**；5.7 不支持。
4. **不返回 Redis 会话**：归档关闭（`saveHistory=0`、`izSaveSession=false` 或总开关关闭）的问答不会出现在这里，属预期行为。
5. **数据量**：列表接口已按会话预聚合并先分页再取正文；但 `firstAnswer`、`chunkText` 可能较大，页面别一次请求过大 `pageSize`。
6. **详情一次取全会话**：会话轮数极多时响应体可能偏大，前端建议做折叠或分步渲染；如需按轮次翻页，请提需求另加接口。

---

## 6. 一页调通的最小步骤

```text
1) 执行 db/chat-history-menu.sql，给管理角色补 airag:chat:history:view
2) GET /airag/chat/history/daily?startDate=<今天-6>&endDate=<今天>
3) 点击柱状图某天 → GET /airag/chat/history/list?date=<该天>&pageNo=1&pageSize=20
4) 点击列表某行 → GET /airag/chat/history/detail?conversationId=<该行 conversationId>
```
