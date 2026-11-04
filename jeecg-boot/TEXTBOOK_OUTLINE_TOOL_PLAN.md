# 教材目录工具（listOutline）改造方案

> 状态：**已落地**（两层目录 + 精简字段），见第 12 节的落地记录与验证结果。
> 验证范围与限制见第 12 节；代码位置以方法名定位，避免行号随编辑失效。

## 1. 为什么要改

### 1.1 返回量

改前 `listOutline` 每次最多返回 40 个节点，每个节点 10 个字段：

```
sectionId / dataHash / title / level / parentId / ordinal / titlePath / textbookId / unitId / lessonId
```

此前的构造样本与界面观察（并非同一口径）：

| 场景 | 字节 | 约合 tokens |
| --- | --- | --- |
| 改前 listOutline，40 条构造样本 | 17.2 KB（UTF-8） | 未用 tokenizer 测量 |
| 截图显示的返回长度 | 12694（Java 字符串长度） | 未测量 |

保留 `sectionId`（下钻/读取正文）、`title`、`level`、`titlePath`（引用来源）和 `lessonId`（课时筛选）。删除的字段及原因如下：

- `dataHash`：若每个值为 64 个 ASCII 字符，40 条的值本身共 2560 字节，尚未计字段名；目录导航使用 `sectionId`，无需这个原文锚点
- `ordinal`、`textbookId`、`unitId`：目录工具不需要把这些排序或内部关联字段发给模型
- `parentId`：当前输出按文档顺序排列，保留 `level` 与 `titlePath` 表达层级，不再重复父节点 ID

调试面板目前把 `String.length()` 标成“字节”；它实际是 UTF-16 代码单元数。本次不改前端，试用时可比较同一口径的长度变化，但不能直接换算 UTF-8 字节或模型 token。

### 1.2 截断不可见（比体积更要紧）

改前 SQL 是 `ORDER BY l.filename, s.ordinal LIMIT 40`，**没有截断标记**。后果：

- 当前面的课时已占满 40 个节点时，后续课时不会出现在该次结果中
- 模型拿到一张看起来完整、实际被裁掉的目录，会据此断言"本书只有这些章节"，甚至补全不存在的内容

参照对比：`getSection()` 返回了 `truncated` + `contentLength`，目录反而没有。

### 1.3 重复发送放大

工具结果会追加进消息列表，之后**每次模型调用都会重传**。典型路径 `listOutline` → `getChapterContent` → 作答，这段目录至少传 2 遍。

如果所用提供方支持前缀缓存且实际命中，重复输入可能按缓存价格计费；当前没有本次请求的缓存命中和账单数据，因此不按“发送两遍就费用翻倍”估算收益。减少目录体积仍可减少输入上下文占用。

### 1.4 不会跨轮累积（无需处理）

`TextbookSessionService.loadContextMessages()` 只回放最近 5 轮「问题 + 助手回答」纯文本；工具结果只写进 turn metadata 供调试面板查看，不重新进模型上下文。这是每轮固定开销。

## 2. 目标与非目标

**目标**

1. 默认查询顶层及其直接子节点（两级），传 `parentId` 时查询该节点的直接子节点；每次合计最多返回 40 条
2. 截断对模型可见（`truncated` / `total`），提示模型不要把部分结果当成完整目录
3. 节点字段收敛到模型用得上的集合

**非目标（本次不动）**

- 不动 `MAX_HITS` / `MAX_CONTENT_CHARS`（检索正文注入策略）：那是"内容"不是"噪声"，且收益要等真实 token 账单支撑
- 不动 SSE tool 事件结构（`resultLength` / `hits` / `resultPreview`）与调试面板
- 不动固定流程（`askGlobal` / `askChapter`）使用的原始 `listOutline` 方法

## 3. 语义：从「前 N 条平铺」改为「两层有界」

| 调用方式 | 返回 |
| --- | --- |
| 不传 `parentId` | 全书（或指定课时）的顶层节点**及其直接子节点**（两层），即整本书的结构骨架 |
| 传 `parentId` | 该节点的直接子节点（现有语义），用于继续下钻 |

选这个语义的理由：

1. 限制深度减少无关的深层标题；两级节点合计仍可能超过 40 条，此时显式标记截断，不保证一次覆盖全部课时
2. 当顶层是书名、其下一层是章名时，两级比纯顶层更适合回答「有哪些章节」，可减少为取得章名而增加的工具调用；真实教材结构及往返耗时尚未实测
3. 与 `getChapterOutline` 现有 `listOutline(null, sectionId, MAX_LIMIT)` 的子节点语义一致，不引入第二套概念

**被否掉的备选**

- **按 `level <= 1` 过滤**：不可靠。`level` 是 Markdown 标题级别（`##` → level 2），不能代替父子关系的树深度
- **只给一层**：顶层为书名时，需要再次调用才能看到章名，本次按用户选择改为两级
- **无限深度平铺**：即改前的行为，跨课时截断且层级混杂，正是要修的问题本身

## 4. 返回结构

```json
{
  "nodes": [
    {
      "sectionId": "7242d735-d881-3cc2-b08e-76fc3cf71895",
      "title": "民航安全检查实务",
      "level": 2,
      "titlePath": "民航安全检查实务",
      "lessonId": "7989338958046234279",
      "hasChildren": true
    }
  ],
  "returned": 1,
  "total": 1,
  "truncated": false
}
```

字段取舍依据：

- **保留 `lessonId`**：课时在首个标题前有非空正文时，解析器才生成 level 0、父节点为空的「导言」。课时标识可区分重名目录，且是 `listOutline` 的筛选入参
- **新增 `hasChildren`**：用一条批量 `SELECT DISTINCT parent_id` 查询计算，让模型知道哪些节点还有下级，减少对叶子的无效下钻；代价是额外查询及每节点一个布尔字段
- **删除 `dataHash` / `ordinal` / `parentId` / `textbookId` / `unitId`**：如 1.1 所述，模型用不上；调试面板对目录类结果只显示 500 字符的 `resultPreview`（`TextbookChatService#extractHits` 要求元素带 `chunkId`，目录节点没有），前端也不依赖这些字段

## 5. 代码改动

### 5.1 `TextbookQueryService`：新增目录工具查询

```java
    /**
     * 目录工具专用查询：默认返回「顶层 + 其直接子节点」两层，传入 {@code parentId} 时只返回该节点的直接子节点。
     *
     * <p>按父子关系限定深度，不依赖 Markdown 标题级别。范围内仍按文档顺序取前 N 条，
     * 超限通过 {@code truncated} 显式标记；更深的层级可用 {@code sectionId} 继续下钻。</p>
     *
     * @param lessonId 可选，限定某个课时
     * @param parentId 可选，留空时返回顶层及其直接子节点
     * @param limit    返回节点数上限，超出时 {@code truncated} 为 true
     * @return {@code {nodes, returned, total, truncated}}
     */
    public Map<String, Object> outlineNodesForTool(String lessonId, String parentId, Integer limit)
            throws SQLException {
        int size = clamp(limit);
        List<Object> params = new ArrayList<>();
        params.add(runId);
        StringBuilder sql = new StringBuilder("SELECT s.id,s.title,s.level,s.title_path,l.lesson_id"
                + " FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=?");
        sql.append(outlineScope(runId, lessonId, parentId, params));
        sql.append(" ORDER BY l.filename, s.ordinal LIMIT ?");
        params.add(size);
        List<Map<String, Object>> nodes = new ArrayList<>();
        try (PreparedStatement statement = mysql.prepareStatement(sql.toString())) {
            bind(statement, params);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    nodes.add(outlineNode(rows.getString("id"), rows.getString("title"), rows.getInt("level"),
                            rows.getString("title_path"), rows.getString("lesson_id")));
                }
            }
        }
        markHasChildren(nodes);
        return outlineResponse(nodes, countOutlineNodes(lessonId, parentId));
    }

    /**
     * 目录范围：留空 {@code parentId} 时取「顶层 + 其直接子节点」，否则只取该节点的直接子节点。
     *
     * <p>两层用子查询表达而不是递归查询，避免不同数据库对递归语法的兼容差异。</p>
     *
     * @param params 追加本范围需要绑定的参数，顺序与拼出的 SQL 一致
     */
    static String outlineScope(String runId, String lessonId, String parentId, List<Object> params) {
        StringBuilder scope = new StringBuilder();
        if (parentId == null || parentId.isBlank()) {
            scope.append(" AND (s.parent_id IS NULL OR s.parent_id IN (SELECT p.id FROM")
                    .append(" airag_textbook_section p WHERE p.import_id=? AND p.parent_id IS NULL))");
            params.add(runId);
        } else {
            scope.append(" AND s.parent_id=?");
            params.add(parentId);
        }
        if (lessonId != null && !lessonId.isBlank()) {
            scope.append(" AND l.lesson_id=?");
            params.add(lessonId);
        }
        return scope.toString();
    }

    /** 同一范围下的节点总数，用于判断是否被截断。 */
    private long countOutlineNodes(String lessonId, String parentId) throws SQLException {
        List<Object> params = new ArrayList<>();
        params.add(runId);
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM airag_textbook_section s"
                + " JOIN airag_textbook_lesson l ON l.import_id=s.import_id AND l.id=s.lesson_record_id"
                + " WHERE s.import_id=?");
        sql.append(outlineScope(runId, lessonId, parentId, params));
        try (PreparedStatement statement = mysql.prepareStatement(sql.toString())) {
            bind(statement, params);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getLong(1) : 0L;
            }
        }
    }

    /** 一次性标出本层哪些节点还有下级：避免模型对叶子节点发起无效下钻。 */
    private void markHasChildren(List<Map<String, Object>> nodes) throws SQLException {
        if (nodes.isEmpty()) {
            return;
        }
        StringBuilder sql = new StringBuilder("SELECT DISTINCT parent_id FROM airag_textbook_section"
                + " WHERE import_id=? AND parent_id IN (");
        sql.append("?,".repeat(nodes.size()));
        sql.setLength(sql.length() - 1);
        sql.append(")");
        Set<String> parentsWithChildren = new HashSet<>();
        try (PreparedStatement statement = mysql.prepareStatement(sql.toString())) {
            statement.setString(1, runId);
            for (int i = 0; i < nodes.size(); i++) {
                statement.setString(i + 2, String.valueOf(nodes.get(i).get("sectionId")));
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    parentsWithChildren.add(rows.getString(1));
                }
            }
        }
        for (Map<String, Object> node : nodes) {
            node.put("hasChildren", parentsWithChildren.contains(String.valueOf(node.get("sectionId"))));
        }
    }

    /** 保留定位、引用及课时筛选字段，不下发 dataHash、ordinal、parentId、textbookId、unitId。 */
    static Map<String, Object> outlineNode(String sectionId, String title, int level, String titlePath,
                                          String lessonId) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("sectionId", sectionId);
        item.put("title", title);
        item.put("level", level);
        item.put("titlePath", titlePath);
        item.put("lessonId", lessonId);
        return item;
    }

    /** 组装目录工具的返回体；截断必须显式告知，否则模型会把「本层的前 N 条」当成完整目录。 */
    static Map<String, Object> outlineResponse(List<Map<String, Object>> nodes, long total) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("nodes", nodes);
        result.put("returned", nodes.size());
        result.put("total", total);
        result.put("truncated", total > nodes.size());
        return result;
    }
```

需要补的 import：`java.util.HashSet`、`java.util.Set`。`IN (?,?,...)` 的拼法沿用同类里 `collectSectionIds` 的既有写法。

原有的 `listOutline(...)` 保持不动：`getChapterOutline`（第 79 行）以及固定流程的 `TextbookImportService` 第 615/631/658 行仍在用它。

### 5.2 `TextbookImportService`：薄封装换返回类型（3 行）

```java
    /** 目录查询，供 listOutline 工具使用。 */
    public Map<String, Object> outlineNodesForTool(String lessonId, String parentId, int limit)
            throws SQLException {
        return query().outlineNodesForTool(lessonId, parentId, limit);
    }
```

替换现有的 `listOutlineForTool`（第 675 行附近，唯一调用者是下面的工具执行器）。

### 5.3 `TextbookToolBuilder`：执行器适配 + description 重写

```java
    private static ToolExecutor listOutlineExecutor(TextbookImportService service) {
        return (request, memoryId) -> {
            try {
                JSONObject args = JSON.parseObject(request.arguments());
                Map<String, Object> outline = service.outlineNodesForTool(
                        args.getString("lessonId"), args.getString("parentId"), MAX_OUTLINE);
                return JSON.toJSONString(outline);
            } catch (Exception e) {
                log.warn("listOutline 工具执行失败", e);
                return "查询目录失败：" + describeForTool(e) + "。可以改用 searchContent 检索内容。";
            }
        };
    }

```

`MAX_OUTLINE = 40` 保留，含义变为「一次返回的节点数上限（两层合计）」。

### 5.4 工具 description 新文案

```text
查看教材的目录结构（章节标题），不返回正文。

- 不传 parentId：返回全书（或指定课时）的顶层章节及其直接子节点（两层），
  也就是整本书的结构骨架；
- 传 parentId（某个 sectionId）：返回该章节的直接子节点，用于继续往下看。

适用场景：用户问「整本书的结构」「有哪些章节」「目录是什么」，
或需要先了解教材结构再决定检索哪个章节。

返回 {nodes, returned, total, truncated}，节点含 title、level、titlePath、sectionId、
lessonId 与 hasChildren：
- hasChildren 为 true 表示还有下级，把该 sectionId 作为 parentId 再调一次即可下钻；
- truncated 为 true 表示节点没有返回完，不得据此断言「本书只有这些章节」，
  可按 lessonId 收窄、按 parentId 下钻或改用 findSectionByTitle 按名称定位；
- nodes 为空只表示当前条件下未找到目录节点，请检查筛选条件，不要编造目录。
```

工具说明增加了两级范围、下钻和截断规则，会增加每次请求携带的工具定义长度。实际净收益取决于目录节点数、标题长度和目录工具调用频率；不以构造样本推算真实账单。

## 6. 真实教材数据校验（未执行）

已静态核对 `TextbookParser`：没有父标题的节点写入空 `parentId`，子节点写入父节点 ID，支持按树结构取两级。真实导入数据还未执行 SQL 验证；以下查询用于试用环境确认当前数据是否符合解析器规则。

```sql
-- 0. 取当前生效版本（工具查询用的 runId）
SELECT b.knowledge_id, b.active_import_id
FROM airag_textbook_binding b
WHERE b.knowledge_id = <知识库ID>;

-- 1. 层级分布：确认 level 与顶层节点的关系（本教材章节是 ## → level 2）
SELECT s.level,
       COUNT(*)                                              AS nodes,
       SUM(CASE WHEN s.parent_id IS NULL THEN 1 ELSE 0 END)   AS top_level_nodes
FROM airag_textbook_section s
WHERE s.import_id = <active_import_id>
GROUP BY s.level
ORDER BY s.level;

-- 2. 顶层节点清单：确认有几个顶层节点、是否每课时都有一条独立「导言」
SELECT l.filename, l.lesson_id, s.id, s.title, s.level, s.ordinal
FROM airag_textbook_section s
JOIN airag_textbook_lesson l ON l.import_id = s.import_id AND l.id = s.lesson_record_id
WHERE s.import_id = <active_import_id> AND s.parent_id IS NULL
ORDER BY l.filename, s.ordinal;
```

判定标准与分支：

| 查询 1/2 的结果 | 处理 |
| --- | --- |
| 顶层节点存在 | 继续核对顶层及其直接子节点的合计数量和实际返回值 |
| 两级节点合计 > 40 | 结果应带 `truncated=true`；保留当前限制，按已知课时或父节点收窄范围 |
| 已有章节但顶层节点为 0（parent_id 全非空） | 检查导入数据和父子关系，不自动按 Markdown level 改写树深度语义 |
| 顶层节点里出现大量重名「导言」 | 确认 `lessonId` 保留是对的；必要时在 description 里提示用 `lessonId` 收窄 |

## 7. 影响面

| 位置 | 影响 |
| --- | --- |
| `TextbookQueryService.listOutline` | 不改，仍服务 `getChapterOutline` 与固定流程 |
| `TextbookImportService.listOutlineForTool` | 换返回类型，唯一调用者是工具执行器 |
| `TextbookToolBuilder#listOutlineExecutor` | 适配新返回结构 + description |
| `TextbookChatService#toolEvent` / `#extractHits` | **不用改**：新返回以 `{` 开头，继续走 `resultPreview`；`resultLength` 保持原有 Java 字符串长度口径 |
| 前端 `AiTextbookDebugPanel.vue` | **不用改**：目录类结果本来只显示 `resultPreview` |
| CLI 的工具调用路径 / `TextbookTestRunner` | CLI 使用同一工具定义时同步采用新结果；测试入口无需修改 |

## 8. 测试计划

现有测试没有任何 DB 桩（`TextbookQueryService` 直接吃 `Connection`），所以测试落点是「把可独立验证的部分抽成纯函数」：

新增 `TextbookQueryServiceTest`（6 个用例，已在 `--self-test` 里跑通）：

1. 未传 `parentId` 时范围是「顶层 + 其直接子节点」，且子查询绑定 `runId`
2. 传了 `parentId` 时只按 `s.parent_id=?` 过滤，不再附带两层范围
3. 默认两级范围可叠加课时过滤 `l.lesson_id=?`，检查 scope 的参数顺序；传父节点时叠加课时的分支已静态核对，未单独测试
4. `truncated` 只在 `total > returned` 时为 true（46 条里返回 1 条 → true；1 条里返回 1 条 → false）
5. 空结果：`returned=0`、`total=0`、`truncated=false`
6. 基础节点映射的字段集合恰好是 5 个（`sectionId/title/level/titlePath/lessonId`）；查询随后补充第 6 个字段 `hasChildren`，其 JDBC 查询尚未做真实库验证

现有 `TextbookToolBuilderTest#listOutlineTakesNoRequiredParameterSoTheModelCanAskForTheWholeBook` 继续成立（仍不强制传参）。

手工验证见 12.3。

## 9. 预期收益

| 场景 | 改前 | 改后 |
| --- | --- | --- |
| 40 条全字段平铺（长标题样本） | 16.0 KB ≈ 4.6k tokens | — |
| A 单课时：3 顶层 + 8 章（11 节点） | — | 2.5 KB ≈ 0.7k tokens |
| B 5 课时：35 节点 | — | 7.9 KB ≈ 2.3k tokens |
| C 顶层超限 40/46（`truncated=true`） | — | 8.1 KB ≈ 2.3k tokens |
| D 下钻某章：6 小节 | — | 1.4 KB ≈ 0.4k tokens |

（均为此前构造样本，不是当前教材实测；A/B/C/D 带 `total` / `truncated` / `hasChildren`。表中 token 仅为粗略字节比例估算，不用于验收或费用结论。）

## 10. 风险与回滚

| 风险 | 说明与对策 |
| --- | --- |
| 更深层级需要继续调用 | 默认只给两级；模型可根据 `hasChildren` 和问题需要下钻，实际延迟未测量 |
| 两级结果仍可能超过上限 | `truncated` 标记的是当前查询范围的数量截断，`false` 也不代表已返回所有深层标题；没有新增分页参数 |
| 数据库查询开销增加 | 非空结果执行节点查询、批量子节点标记查询及总数查询，共 3 次；未测量真实库延迟 |
| 导入数据不符合父子规则 | 按第 6 节核对数据，不自动切换为不等价的 `level` 过滤 |
| 回滚 | 恢复本次工具专用查询、封装与执行器改动；没有建表或数据迁移，不影响已导入正文 |

## 11. 决策记录

1. **默认返回两级**（顶层 + 其直接子节点）——已按用户选择实现；合计超过 40 条时显式标记截断
2. **保留原始查询**：`askGlobal` 等固定流程继续使用原有 `listOutline`，本次只修改模型目录工具，避免改变其他调用契约

## 12. 落地记录

### 12.1 改动的文件

| 文件 | 改动 |
| --- | --- |
| `TextbookQueryService.java` | 新增 `outlineNodesForTool`、`outlineScope`（包级静态，便于单测）、`countOutlineNodes` / `markHasChildren`（私有）、`outlineNode` / `outlineResponse`（包级静态）；补 `HashSet` / `Set` 两个 import。原 `listOutline` 未动 |
| `TextbookImportService.java` | `listOutlineForTool` → `outlineNodesForTool`（返回 `Map`），唯一调用者是工具执行器 |
| `TextbookToolBuilder.java` | 更新范围与截断说明，执行器直接序列化结构化结果，空结果同样保留 `nodes/returned/total/truncated`，查询异常仍沿用错误文本 |
| `TextbookQueryServiceTest.java`（新增） | 6 个纯函数用例，见第 8 节 |

未改动：`TextbookChatService`（`extractHits` 用 `startsWith("[")` 判定分片，新返回以 `{` 开头会自然走 `resultPreview` 分支）、前端调试面板。

### 12.2 验证结果

- `python3 jeecg-boot/import_textbook.py --self-test`：编译通过；整个 textbook 包共 130 项测试，93 项通过
- **37 个失败集中在 `TextbookSessionServiceTest`（28 项）与 `TextbookChatPersistenceTest`（9 项）**，直接报错是 Mockito / Byte Buddy 代理附加失败，测试未完成目标行为验证；没有修改这些测试或环境配置
- 新增目录纯函数测试通过，覆盖 SQL scope 的结构及返回体组装，未执行真实 SQL；完整失败日志保留在 `/tmp/selftest2.log`
- 最终收尾修正了空结果序列化和说明文案，随后离线 Maven 模块编译退出码为 0；未再次重复执行已受环境阻塞的包测试

### 12.3 还没做的验证

1. **真实数据查询未验证**：本会话的开发库端口探测未成功，没有执行认证或数据库 SQL。试用环境可按第 6 节核对顶层及直接子节点；不用重导教材或执行迁移
2. **端到端效果待确认**（调试面板）：
   - 后端重新编译、重启后新建会话，问「这本书有哪些章节」，比较 `listOutline` 返回长度和目录内容，不预设具体降幅
   - 追问某章的小节，观察模型是否按需要带 `parentId` 调用；核对正文阅读仍能使用返回的 `sectionId`
3. 若目录为空或层级异常，保留工具参数和结果，按第 6 节核对数据，不直接更改深度定义

## 附：数字是怎么来的

- 字节数：用 Python 按真实字段名与字段长度构造代表性节点后 `json.dumps(separators=(',',':'))` 取 UTF-8 字节数，标题按中文 10~12 字、`titlePath` 按真实层级路径构造
- token 估算：`字节 / 3.5`（本类内容以 ASCII 的 JSON 骨架为主）；中文 description 的估算按中文 `2.2 字节/token`
- 截图显示的 12694 与 UTF-8 构造样本采用不同长度口径，不直接作字节或 token 比较
