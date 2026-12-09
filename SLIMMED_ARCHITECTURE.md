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

系统管理、系统监控、消息中心、租户、OpenAPI 和 AI 应用仍在保留范围内。`@jeecg/aiflow` 是 AI 流程能力，不属于已删除的 Online 模块。

### 第二轮清理（首页 / 可视化 / 报表）

- 删除前端目录：`src/views/dashboard/Analysis`、`src/views/dashboard/workbench`、`src/views/report`
- 删除静态路由模块：`src/router/routes/modules/dashboard.ts`
- `PageEnum.BASE_HOME` 兜底首页由 `/dashboard/analysis` 改为 `/ai`；实际首页仍以后端 `sys_role_index_vue3` 配置为准
- 保留 `src/views/dashboard/ai`（AI 助手），它被顶栏、标签栏和 `staticRouter.ts` 引用
- 菜单清理脚本：`flyway/sql/mysql/V3.9.5_4__remove_visual_report_tenant_menus.sql`（按 URL/组件路径匹配，幂等）

`jimureport` / `jimubi` 后端 starter 依赖本轮**未移除**。若确认不再需要可视化大屏能力，可在 `jeecg-system-biz/pom.xml` 中移除这两个依赖，并删除对应的菜单数据。

## 启动路径

后端只使用单体入口：

```text
jeecg-boot/jeecg-module-system/jeecg-system-start
org.jeecg.JeecgSystemApplication
```

前端继续使用 `jeecgboot-vue3`。仓库不再提供 `SpringCloud` Maven profile、`build:dockercloud`、云版 Dockerfile 或云版 compose 启动脚本。

使用知识库时，必须连接已启用 `vector` 扩展的 PostgreSQL；阿里云实例需先确认该扩展可用，并在目标数据库内启用。向量库配置使用固定的 `jeecg.ai-rag.embed-store` 属性，无需环境变量。使用阿里云数据库时，请在实际生效的 `jeecg-system-start/src/main/resources/application-<profile>.yml` 中直接填写向量库的 host、port、database、user、password 和 table；当前开发配置仍指向本机，不会自动连接阿里云。不要将真实密码提交到版本库。

## 菜单数据迁移

源码包含增量迁移：

```text
jeecg-boot/jeecg-module-system/jeecg-system-start/src/main/resources/flyway/sql/mysql/V3.9.5_1__remove_slimmed_module_permissions.sql
```

它只清理已退出模块的菜单及角色、部门、租户套餐授权关系，不删除 Online、示例或 AI 业务表。若当前环境关闭了 Flyway，需要由维护者按现有数据库发布流程手工执行该脚本；本次代码精简没有连接或修改实际数据库。

## 后续业务开发

- 新前端页面放入明确的业务目录，通过后端权限菜单返回组件路径；不要重新依赖 `src/views/demo` 或 `src/views/super/online`。
- 新后端业务优先建立普通 Maven 业务模块，并由 `jeecg-system-start` 的单体依赖链接入；不要新增 Feign、Gateway 或服务注册发现入口。
- 通用系统能力放在 system/base-core 现有边界，AI 业务放在 airag；不要把 AI 流程能力当作普通 Online 低代码依赖清理。
- 多数据源测试连接已迁移到 `/sys/dataSource/testConnection`，不再依赖 Online 报表接口。

## 验证状态

本次按用户要求未运行编译、构建、自动化测试或应用启动。已执行的验证仅限静态引用、配置和 Git 差异检查；运行结果需在现有开发环境中自行确认。
