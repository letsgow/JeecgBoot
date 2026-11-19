-- 会话历史 / 绵阳招生咨询：管理后台菜单与管理员授权
--
-- 一级目录「会话历史」，二级菜单「绵阳招生咨询」。
-- 页面调用 /airag/chat/history/**，控制器要求 airag:chat:history:view。
-- 二级菜单携带该权限标识，授权后即可访问接口。
-- 若已执行 chat-history-menu.sql，按钮权限点可以并存，不影响本菜单显示。
--
-- Flyway 在 dev/prod 默认关闭，需手工连到 jeecg-boot 库执行本文件。
-- 幂等：目录按 url 判断，页面按 url 判断；已挂在其他目录下时会改挂到「会话历史」。
-- 执行后重新登录，侧边栏才会出现新菜单。

-- 1. 一级目录「会话历史」
INSERT INTO sys_permission
    (id, parent_id, name, url, component, is_route, component_name, redirect, menu_type, perms,
     perms_type, sort_no, always_show, icon, is_leaf, keep_alive, hidden, hide_tab, description,
     create_by, create_time, del_flag, rule_flag, status, internal_or_external)
SELECT '2026000000000000003', '', '会话历史',
       '/session-history', 'layouts/default/index',
       1, NULL, '/super/airag/mianyang/MianyangConsult', 0, NULL, '1', 2.50, 1,
       'ant-design:history-outlined', 0, 0, 0, 0,
       '会话历史',
       'admin', NOW(), 0, 0, '1', 0
FROM DUAL
WHERE NOT EXISTS (
    SELECT 1 FROM sys_permission
    WHERE url = '/session-history' AND menu_type = 0 AND del_flag = 0
);

UPDATE sys_permission
SET name = '会话历史',
    component = 'layouts/default/index',
    redirect = '/super/airag/mianyang/MianyangConsult',
    always_show = 1,
    is_leaf = 0,
    hidden = 0
WHERE url = '/session-history' AND menu_type = 0 AND del_flag = 0;

-- 2. 二级菜单「绵阳招生咨询」
INSERT INTO sys_permission
    (id, parent_id, name, url, component, is_route, component_name, redirect, menu_type, perms,
     perms_type, sort_no, always_show, icon, is_leaf, keep_alive, hidden, hide_tab, description,
     create_by, create_time, del_flag, rule_flag, status, internal_or_external)
SELECT '2026000000000000002', parent.id, '绵阳招生咨询',
       '/super/airag/mianyang/MianyangConsult', 'super/airag/mianyang/MianyangConsult',
       1, NULL, NULL, 1, 'airag:chat:history:view', '1', 1.00, 0,
       'ant-design:comment-outlined', 1, 0, 0, 0,
       '查看当前租户的招生咨询归档会话',
       'admin', NOW(), 0, 0, '1', 0
FROM (
    SELECT id FROM sys_permission
    WHERE url = '/session-history' AND menu_type = 0 AND del_flag = 0
    LIMIT 1
) parent
WHERE NOT EXISTS (
    SELECT 1 FROM sys_permission WHERE url = '/super/airag/mianyang/MianyangConsult' AND del_flag = 0
);

UPDATE sys_permission child
JOIN sys_permission parent
  ON parent.url = '/session-history' AND parent.menu_type = 0 AND parent.del_flag = 0
SET child.parent_id = parent.id,
    child.name = '绵阳招生咨询',
    child.menu_type = 1,
    child.hidden = 0,
    child.is_leaf = 1
WHERE child.url = '/super/airag/mianyang/MianyangConsult' AND child.del_flag = 0;

-- 3. 授权给管理员角色（role_code = 'admin'）：目录和页面都要授，侧边栏才会显示
INSERT INTO sys_role_permission (id, role_id, permission_id, data_rule_ids, operate_date, operate_ip)
SELECT REPLACE(UUID(), '-', ''), role.id, permission.id, NULL, NOW(), '127.0.0.1'
FROM sys_role role
JOIN sys_permission permission
  ON permission.del_flag = 0
 AND permission.url IN ('/session-history', '/super/airag/mianyang/MianyangConsult')
WHERE role.role_code = 'admin'
  AND NOT EXISTS (
      SELECT 1 FROM sys_role_permission granted
      WHERE granted.role_id = role.id AND granted.permission_id = permission.id
  );
