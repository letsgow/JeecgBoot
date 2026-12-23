# AI 单体精简版开发说明

## 当前定位

本仓库按前后端分离的单体模式维护：

- 前端：`jeecgboot-vue3`
- 后端单体入口：`jeecg-boot/jeecg-module-system/jeecg-system-start`
- AI 后端模块：`jeecg-boot/jeecg-boot-module/jeecg-boot-module-airag`
- 系统 API：只保留 `jeecg-system-local-api`，业务模块通过本地调用接入

## 已退出范围

- 后端 Spring Cloud、Nacos、Gateway、Feign cloud-api、Sentinel、Seata 和云端示例服务
- `jeecg-module-demo` 后端示例模块
- 前端组件示例、导航示例及其静态路由和专用 API
- Online 表单、Online 报表、Online 图表、Online 代码生成页面与 `jeecg-online` 后端运行依赖
- 网关路由管理页面和接口
- 首页分析看板（`src/views/dashboard/Analysis`）与工作台（`src/views/dashboard/workbench`）
- 统计报表与图表示例页面（`src/views/report`）
- 系统监控、消息公告、Quartz、OpenAPI 管理、通用配置、报表、组织和租户管理页面

## 保留范围

- 登录与账号管理、角色、菜单、按钮与数据权限、个人设置。部门、职务、租户关系仍用于账号查询和隔离，不能按管理页面是否存在判断对应表能否删除。
- AI 助手 `/ai`（`src/views/dashboard/ai`）、`super/airag`、知识库、会话历史（包括绵阳招生咨询）、教材管理和教材门户。角色首页配置实际映射 `sys_role_index`。
- `@jeecg/aiflow` 是 AI 流程能力，不是 Online。SQL 节点仍依赖数据源选择、原 `system:datasource:list` 权限、`sys_data_source` 和后端动态数据源读取；不需要通用数据源管理页面。
- 字典查询、上传下载、验证码、登录日志等由保留功能共用。教材复审通知和通用消息中心属于不同业务。
- 旧 `chat2bi_*` 表包含 AI 对话、消息及其关联上下文，按会话历史保留，清理脚本不恢复旧 BI 管理入口。

## 启动路径

后端只使用单体入口：

```text
jeecg-boot/jeecg-module-system/jeecg-system-start
org.jeecg.JeecgSystemApplication
```

前端继续使用 `jeecgboot-vue3`。仓库不再提供 `SpringCloud` Maven profile、`build:dockercloud`、云版 Dockerfile 或云版 compose 启动脚本。

使用知识库时，必须连接已启用 `vector` 扩展的 PostgreSQL；阿里云实例需先确认该扩展可用，并在目标数据库内启用。向量库配置使用固定的 `jeecg.ai-rag.embed-store` 属性，无需环境变量。使用阿里云数据库时，请在实际生效的 `jeecg-system-start/src/main/resources/application-<profile>.yml` 中直接填写向量库的 host、port、database、user、password 和 table；当前开发配置仍指向本机，不会自动连接阿里云。不要将真实密码提交到版本库。

## PostgreSQL 业务库手工清理

脚本位于 `jeecg-boot/db/cleanup-ai-only/`，不挂载到 Flyway 或应用启动流程。历史全量建库和转换脚本是迁移基准，不代表精简后的数据库。新库也要先完成数据导入，核实账号、权限及自定义 AI、会话和教材菜单，再执行清理。脚本不会创建缺失的菜单或给用户补授权。

1. 在维护窗口停写，备份业务库并确认可恢复。仅适用于独享的 PostgreSQL 业务库 `public`，不是向量库。用一个新的专用连接，按文件整体执行，保持同一显式事务；使用 psql 时先设置 `\set ON_ERROR_STOP on`。
2. 运行 `00_precheck.sql`，核对当前库、删除和保留的菜单、按钮迁移目标、字典、角色首页和表清单。**菜单采用保留名单，未识别的自定义菜单也会被移除。** 表按精确名称列举，不匹配前缀。确认示例表未被复用、AI 流程未直接引用待删表。发现差异先 `ROLLBACK`，按实际环境调整名单再从 00 开始。
3. 依次执行 `01_cleanup_permissions.sql`、`02_cleanup_dict.sql`、`03_cleanup_business_data.sql`、`04_drop_retired_tables.sql`。前两步清理权限关系与字典，03 处理失效首页，04 删除专用表及数据。外部依赖阻止删表时回滚，不能用级联删除绕过。
4. 运行 `05_verify.sql`，确认三个残留数为零、没有新增孤立关系、没有缺失的核心表，复核菜单和首页。试跑、报错或结果不符时 `ROLLBACK`，确认无误才手动 `COMMIT`。不要在事务中长时间等待。提交后恢复需要备份及匹配的应用版本。
5. 切换到对应的前后端版本，按项目运维流程使旧首页、字典和权限缓存失效，重新登录。用管理员及普通账号核验菜单、权限拒绝和租户隔离，再检查 AI 流程、文档检索、历史详情和教材会话。

## 后续业务开发

- 新前端页面放入明确的业务目录，通过后端权限菜单返回组件路径；不要重新依赖 `src/views/demo` 或 `src/views/super/online`。
- 新后端业务优先建立普通 Maven 业务模块，并由 `jeecg-system-start` 的单体依赖链接入；不要新增 Feign、Gateway 或服务注册发现入口。
- 通用系统能力放在 system/base-core 现有边界，AI 业务放在 airag；不要把 AI 流程能力当作普通 Online 低代码依赖清理。

## SQL 离线回归

`jeecg-boot/db/cleanup-ai-only/tests/cleanup.test.cjs` 在内存中载入项目的三份 PostgreSQL 建表脚本和合成数据，不使用应用连接配置。用 Node.js 可解析的 `@electric-sql/pglite`（已测 0.6.3）运行 `node --test jeecg-boot/db/cleanup-ai-only/tests/cleanup.test.cjs`。单独安装到临时前缀时将 `NODE_PATH` 指向其 `node_modules` 即可，不需要修改应用依赖。
