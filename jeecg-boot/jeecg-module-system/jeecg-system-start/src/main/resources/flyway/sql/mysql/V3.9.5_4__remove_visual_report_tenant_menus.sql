-- 移除首页看板、数据可视化、统计报表、我的租户相关的菜单与按钮权限。
--
-- 背景：项目只保留 AI/Agent 能力，前端已删除以下页面目录：
--   src/views/dashboard/Analysis   （首页分析看板）
--   src/views/dashboard/workbench  （工作台）
--   src/views/report               （统计报表、图表示例）
--
-- 本脚本只清理 sys_permission 及其授权关系，不删除业务表数据。
-- 采用"根节点 + 逐层收集子孙节点"的方式，确保菜单下的按钮/子页面一并清除。
--
-- 注意：本脚本按 URL / 组件路径匹配，不依赖固定 ID，可在不同环境重复执行（幂等）。

DROP TEMPORARY TABLE IF EXISTS `_drop_permission_roots`;
DROP TEMPORARY TABLE IF EXISTS `_drop_permission_ids`;

-- 第一步：定位需要整棵删除的菜单根节点
CREATE TEMPORARY TABLE `_drop_permission_roots` (
  `id` varchar(32) NOT NULL,
  PRIMARY KEY (`id`)
);

INSERT IGNORE INTO `_drop_permission_roots` (`id`)
SELECT `id`
FROM `sys_permission`
WHERE `url` LIKE '%/dashboard/analysis%'
   OR `url` LIKE '%/dashboard/workbench%'
   OR `url` LIKE '%/dashboard%'
   OR `component` LIKE '%dashboard/Analysis%'
   OR `component` LIKE '%dashboard/workbench%'
   OR `url` LIKE '%/report%'
   OR `component` LIKE '%views/report%'
   OR `url` LIKE '%jmreport%'
   OR `url` LIKE '%jimubi%'
   OR `component` LIKE '%jmreport%'
   OR `component` LIKE '%jimubi%'
   -- 我的租户 / 租户管理
   OR `url` LIKE '%/system/tenant%'
   OR `component` LIKE '%system/tenant%'
   OR `name` IN ('我的租户', '租户管理', '租户套餐', '租户列表');

-- 第二步：向上回溯，把命中的节点提升到其所属的顶层父节点，
-- 避免只删子页面而留下空目录菜单
INSERT IGNORE INTO `_drop_permission_roots` (`id`)
SELECT p1.`id`
FROM `sys_permission` p1
JOIN `_drop_permission_roots` r ON p1.`id` = r.`id`
WHERE p1.`parent_id` IS NOT NULL
  AND p1.`parent_id` NOT IN ('', '0')
  AND NOT EXISTS (
    SELECT 1 FROM `sys_permission` p0
    WHERE p0.`id` = p1.`parent_id`
      AND p0.`parent_id` IN ('', '0')
  );

-- 第三步：收集根节点及其所有子孙节点
CREATE TEMPORARY TABLE `_drop_permission_ids` (
  `id` varbinary(32) NOT NULL,
  PRIMARY KEY (`id`)
);

INSERT IGNORE INTO `_drop_permission_ids` (`id`)
SELECT `id` FROM `_drop_permission_roots`;

-- 逐层向下收集（覆盖 6 层，足以涵盖"目录 -> 菜单 -> 页面 -> 按钮"）
INSERT IGNORE INTO `_drop_permission_ids` (`id`)
SELECT p1.`id` FROM `sys_permission` p1
JOIN `_drop_permission_roots` r ON p1.`parent_id` = r.`id`
UNION
SELECT p2.`id` FROM `sys_permission` p1
JOIN `sys_permission` p2 ON p2.`parent_id` = p1.`id`
JOIN `_drop_permission_roots` r ON p1.`parent_id` = r.`id`
UNION
SELECT p3.`id` FROM `sys_permission` p1
JOIN `sys_permission` p2 ON p2.`parent_id` = p1.`id`
JOIN `sys_permission` p3 ON p3.`parent_id` = p2.`id`
JOIN `_drop_permission_roots` r ON p1.`parent_id` = r.`id`
UNION
SELECT p4.`id` FROM `sys_permission` p1
JOIN `sys_permission` p2 ON p2.`parent_id` = p1.`id`
JOIN `sys_permission` p3 ON p3.`parent_id` = p2.`id`
JOIN `sys_permission` p4 ON p4.`parent_id` = p3.`id`
JOIN `_drop_permission_roots` r ON p1.`parent_id` = r.`id`
UNION
SELECT p5.`id` FROM `sys_permission` p1
JOIN `sys_permission` p2 ON p2.`parent_id` = p1.`id`
JOIN `sys_permission` p3 ON p3.`parent_id` = p2.`id`
JOIN `sys_permission` p4 ON p4.`parent_id` = p3.`id`
JOIN `sys_permission` p5 ON p5.`parent_id` = p4.`id`
JOIN `_drop_permission_roots` r ON p1.`parent_id` = r.`id`;

-- 第四步：先清理授权关系，再删除菜单本身
DELETE FROM `sys_depart_permission`
WHERE BINARY `permission_id` IN (SELECT `id` FROM `_drop_permission_ids`);

DELETE FROM `sys_depart_role_permission`
WHERE BINARY `permission_id` IN (SELECT `id` FROM `_drop_permission_ids`);

DELETE FROM `sys_permission_data_rule`
WHERE BINARY `permission_id` IN (SELECT `id` FROM `_drop_permission_ids`);

DELETE FROM `sys_role_permission`
WHERE BINARY `permission_id` IN (SELECT `id` FROM `_drop_permission_ids`);

DELETE FROM `sys_tenant_pack_perms`
WHERE BINARY `permission_id` IN (SELECT `id` FROM `_drop_permission_ids`);

DELETE FROM `sys_permission`
WHERE BINARY `id` IN (SELECT `id` FROM `_drop_permission_ids`);

-- 第五步：修正角色首页配置，避免登录后跳转到已删除页面（404）。
-- vue3 前端读取的是 sys_role_index_vue3（由 sys_role_index 动态加后缀得到），
-- vue2 读取 sys_role_index，两张表按存在与否分别处理。
SET @has_role_index := (
  SELECT COUNT(*) FROM information_schema.tables
  WHERE table_schema = DATABASE() AND table_name = 'sys_role_index'
);
SET @has_role_index_vue3 := (
  SELECT COUNT(*) FROM information_schema.tables
  WHERE table_schema = DATABASE() AND table_name = 'sys_role_index_vue3'
);

SET @sql_role_index := IF(@has_role_index > 0,
  'UPDATE `sys_role_index` SET `url` = ''/ai'' WHERE `url` LIKE ''%/dashboard/analysis%'' OR `url` LIKE ''%/dashboard/workbench%''',
  'SELECT 1');
PREPARE stmt_role_index FROM @sql_role_index;
EXECUTE stmt_role_index;
DEALLOCATE PREPARE stmt_role_index;

SET @sql_role_index_vue3 := IF(@has_role_index_vue3 > 0,
  'UPDATE `sys_role_index_vue3` SET `url` = ''/ai'' WHERE `url` LIKE ''%/dashboard/analysis%'' OR `url` LIKE ''%/dashboard/workbench%''',
  'SELECT 1');
PREPARE stmt_role_index_vue3 FROM @sql_role_index_vue3;
EXECUTE stmt_role_index_vue3;
DEALLOCATE PREPARE stmt_role_index_vue3;

DROP TEMPORARY TABLE `_drop_permission_ids`;
DROP TEMPORARY TABLE `_drop_permission_roots`;
