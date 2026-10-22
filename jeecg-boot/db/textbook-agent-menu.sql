-- 教材 Agent 管理：新增应用类型字典项与菜单
--
-- 背景：教材问答按 appId 读取 airag_app 的 model_id / prompt，
-- 需要把「教材 agent」与普通 AI 应用区分开，因此新增应用类型 chatTextbook。
--
-- 执行方式：flyway 当前为关闭状态（spring.flyway.enabled: false），需手动执行。
-- 幂等：重复执行会因主键冲突失败，可先按 name / item_value 查询是否已存在。

-- 1. 应用类型字典新增「教材配置」（dict_id 为现有 ai_app_type 字典）
INSERT INTO sys_dict_item
    (id, dict_id, item_text, item_value, description, sort_order, status, create_by, create_time)
VALUES
    ('1900000000000000001', '1894701158027554818', '教材配置', 'chatTextbook', NULL, 3, 1, 'admin', NOW());

-- 2. 菜单新增「教材Agent管理」，挂在「AI大模型」目录下
INSERT INTO sys_permission
    (id, parent_id, name, url, component, is_route, component_name, redirect, menu_type, perms,
     perms_type, sort_no, always_show, icon, is_leaf, keep_alive, hidden, hide_tab, description,
     create_by, create_time, del_flag, rule_flag, status, internal_or_external)
VALUES
    ('1900000000000000002', '1892553163993931777', '教材Agent管理',
     '/super/airag/aitextbook/AiTextbookList', 'super/airag/aitextbook/AiTextbookList',
     1, '', NULL, 1, NULL, '0', 6.00, 0, 'ant-design:book-twotone', 1, 0, 0, 0, NULL,
     'admin', NOW(), 0, 0, 1, 0);
