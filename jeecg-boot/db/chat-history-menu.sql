-- AI 对话历史查询：权限点与管理员授权
--
-- 背景：/airag/chat/history/** 由 AiragChatHistoryController 提供，整类接口要求
-- airag:chat:history:view 权限。该权限点默认不存在于任何初始化脚本，需手工补一次。
--
-- 执行方式：Flyway 在 dev/prod 默认关闭，需手工连到 jeecg-boot 库执行本文件。
-- 幂等：两条语句都用 NOT EXISTS 判断，可重复执行；已存在时不会插入重复数据。
-- 说明：这里只插入按钮级权限点，不插入前端菜单。菜单由负责页面的前端同学按实际路由新增，
--       新增菜单时把 perms 设为 airag:chat:history:view 即可复用本权限点。
-- 前端调试若暂时没有菜单，可先按文件末尾的查询确认当前账号是否已拿到权限。

-- 1. 新增权限点，挂在「AI 应用管理」菜单下（按 airag:app:list 定位父菜单）
INSERT INTO sys_permission
    (id, parent_id, name, url, component, is_route, component_name, redirect, menu_type, perms,
     perms_type, sort_no, always_show, icon, is_leaf, keep_alive, hidden, hide_tab, description,
     create_by, create_time, del_flag, rule_flag, status, internal_or_external)
SELECT '2026000000000000001', parent.id, '对话历史查询', NULL, NULL, 0, NULL, NULL, 2,
       'airag:chat:history:view', '1', 9.00, 0, NULL, 1, 0, 0, 0,
       '按会话查看 AI 对话归档，含每轮召回分片',
       'admin', NOW(), 0, 0, '1', 0
FROM (SELECT id FROM sys_permission WHERE perms = 'airag:app:list' LIMIT 1) parent
WHERE NOT EXISTS (SELECT 1 FROM sys_permission WHERE perms = 'airag:chat:history:view');

-- 2. 授权给管理员角色（role_code = 'admin'）
--    若贵司管理员角色编码不同，把下面的 'admin' 改成实际编码；也可直接在「角色管理」里勾选该权限。
INSERT INTO sys_role_permission (id, role_id, permission_id, data_rule_ids, operate_date, operate_ip)
SELECT REPLACE(UUID(), '-', ''), role.id, permission.id, NULL, NOW(), '127.0.0.1'
FROM sys_role role
JOIN sys_permission permission ON permission.perms = 'airag:chat:history:view'
WHERE role.role_code = 'admin'
  AND NOT EXISTS (
      SELECT 1 FROM sys_role_permission granted
      WHERE granted.role_id = role.id AND granted.permission_id = permission.id
  );

-- 3. 自检：确认权限点已落库
-- SELECT id, name, parent_id, perms FROM sys_permission WHERE perms = 'airag:chat:history:view';
--
-- 4. 自检：确认某账号所属角色已拿到该权限（登录后调用接口仍返回 510 时先查这里）
-- SELECT r.role_code, p.perms
-- FROM sys_user_role ur
-- JOIN sys_role r ON r.id = ur.role_id
-- JOIN sys_role_permission rp ON rp.role_id = r.id
-- JOIN sys_permission p ON p.id = rp.permission_id
-- WHERE ur.user_id = (SELECT id FROM sys_user WHERE username = 'admin');
