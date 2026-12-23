-- 教材资源管理一级菜单及管理端菜单（教材Agent管理 / 教材知识库 / 教材内容管理 / 内容审核记录）
-- 用户端（/textbook-portal）为独立全屏前端页面，不挂在管理端侧边栏
-- 数据库：MySQL
-- 支持重复执行（ON DUPLICATE KEY UPDATE）
--
-- !!! 注意：本文件是 MySQL 语法（ON DUPLICATE KEY UPDATE / INSERT IGNORE），
-- !!! PostgreSQL 业务库请改用同目录的 textbook-content-menu-pg.sql（ON CONFLICT 版本），
-- !!! 本文在 PG 上执行会直接语法报错。

SET NAMES utf8mb4;

-- 1. 新增「教材资源管理」一级菜单
INSERT INTO sys_permission
    (id, parent_id, name, url, component, is_route, component_name, redirect, menu_type, perms,
     perms_type, sort_no, always_show, icon, is_leaf, keep_alive, hidden, hide_tab, description,
     create_by, create_time, del_flag, rule_flag, status, internal_or_external)
VALUES
    ('1900000000000000009', '', '教材资源管理',
     '/textbook', 'layouts/default/index',
     1, '', NULL, 0, NULL, '0', 3.00, 0, 'ant-design:book-twotone', 0, 0, 0, 0, '教材相关管理端页面统一分组',
     'admin', NOW(), 0, 0, 1, 0)
ON DUPLICATE KEY UPDATE
    parent_id = VALUES(parent_id),
    name = VALUES(name),
    url = VALUES(url),
    component = VALUES(component),
    menu_type = VALUES(menu_type),
    is_leaf = 0,
    sort_no = VALUES(sort_no),
    icon = VALUES(icon),
    del_flag = 0,
    status = 1;

-- 2. 将原有「教材Agent管理」归入「教材管理」分组
UPDATE sys_permission
SET parent_id = '1900000000000000009',
    sort_no = 1.00,
    del_flag = 0,
    status = 1
WHERE id = '1900000000000000002';

-- 3. 教材知识库 / 教材内容管理 / 内容审核记录 归入「教材资源管理」分组
--    教材知识库原属「AI知识库」页面内的分类，已拆为独立菜单单独维护
INSERT INTO sys_permission
    (id, parent_id, name, url, component, is_route, component_name, redirect, menu_type, perms,
     perms_type, sort_no, always_show, icon, is_leaf, keep_alive, hidden, hide_tab, description,
     create_by, create_time, del_flag, rule_flag, status, internal_or_external)
VALUES
    ('1900000000000000013', '1900000000000000009', '教材知识库',
     '/super/airag/aitextbook/TextbookKnowledgeList', 'super/airag/aitextbook/TextbookKnowledgeList',
     1, '', NULL, 1, 'airag:knowledge:list', '0', 2.00, 0, 'ant-design:database-twotone', 1, 0, 0, 0, '教材知识库增删改与教材 Markdown / 知识图谱上传',
     'admin', NOW(), 0, 0, 1, 0),
    ('1900000000000000010', '1900000000000000009', '教材内容管理',
     '/super/airag/aitextbook/portal/TextbookContentAdmin', 'super/airag/aitextbook/portal/TextbookContentAdmin',
     1, '', NULL, 1, NULL, '0', 3.00, 0, 'ant-design:cloud-upload-outlined', 1, 0, 0, 0, '思政/KP/播客/知识卡片/图谱上传与版本管理',
     'admin', NOW(), 0, 0, 1, 0),
    ('1900000000000000012', '1900000000000000009', '内容审核记录',
     '/super/airag/aitextbook/portal/TextbookReviewAdmin', 'super/airag/aitextbook/portal/TextbookReviewAdmin',
     1, '', NULL, 1, NULL, '0', 4.00, 0, 'ant-design:audit-outlined', 1, 0, 0, 0, '思政/KP/播客/知识卡片审核记录与复审通知',
     'admin', NOW(), 0, 0, 1, 0)
ON DUPLICATE KEY UPDATE
    parent_id = VALUES(parent_id),
    name = VALUES(name),
    url = VALUES(url),
    component = VALUES(component),
    sort_no = VALUES(sort_no),
    icon = VALUES(icon),
    description = VALUES(description),
    del_flag = 0,
    status = 1;

-- 4. 移除已迁移到独立用户端的旧后台菜单项
DELETE FROM sys_role_permission WHERE permission_id = '1900000000000000011';
DELETE FROM sys_permission WHERE id = '1900000000000000011';

-- 5. 授予 admin 角色（f6817f48af4fb3af11b9e8bf182f618b）访问「教材资源管理」分组及管理端菜单权限
INSERT IGNORE INTO sys_role_permission (id, role_id, permission_id, data_rule_ids)
VALUES
    ('1900000000000000109', 'f6817f48af4fb3af11b9e8bf182f618b', '1900000000000000009', NULL),
    ('1900000000000000110', 'f6817f48af4fb3af11b9e8bf182f618b', '1900000000000000010', NULL),
    ('1900000000000000112', 'f6817f48af4fb3af11b9e8bf182f618b', '1900000000000000012', NULL),
    ('1900000000000000113', 'f6817f48af4fb3af11b9e8bf182f618b', '1900000000000000013', NULL);
