# 教材块 JSON 改造执行计划

**依据**：根目录《教材RAG-正文与溯源分离流程梳理.md》和本任务已确认约束；不新增业务设计，不修改前端，不提交 Git。

**目标**：每课块 JSON 直接派生干净章节、分片和 UTF-16 来源范围，正式 MySQL 快照支持版本回查，暂存与图谱按教材隔离，PG 结构保持不变。

1. 先补块协议、分片、指纹和图谱匹配测试，再实现 Parser；保留历史 Markdown 解析工具兼容。
2. 先补正式快照一致性、来源详情版本权限和暂存过滤测试，再改 ImportService 的写入、校验、读取与构建锁。
3. 更新 HTTP 参数、CLI、工具标识与各自测试；模型工具仍仅三个字段。
4. 提供 MySQL 5.7/8.0 幂等迁移：先审计旧 source 冲突及图谱归属，拒绝破坏性自动删改；同步建表定义。
5. 离线编译后用 TextbookTestRunner 全包运行，复核文件范围与 SQL 安全说明；不运行真实数据库迁移。

**验证命令**：`python3 jeecg-boot/import_textbook.py --self-test`。

**执行结果**：以上五步完成。实际使用已缓存 Maven 3.9.13；`python3 jeecg-boot/import_textbook.py --self-test` 离线编译成功，TextbookTestRunner 194/194 测试通过，零失败、零跳过、零中止。定向 `git diff --check` 通过。未执行真实 MySQL 迁移或远端 Embedding/PG 导入，未修改前端及原有本地环境配置，未提交 Git。
