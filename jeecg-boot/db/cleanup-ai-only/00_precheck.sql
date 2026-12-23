-- PostgreSQL 业务库 public，禁止在向量库、共享业务库或未备份的库执行。
-- 停写后在全新专用连接依次执行 00 → 05。由本脚本开启事务，不要逐文件提交或新建连接。
-- 本文件只建会话临时视图并预览。先核对结果；有误就 ROLLBACK 并修改清单后重来。
-- 05 不提交。检查通过后手动 COMMIT，试跑或异常时 ROLLBACK。
BEGIN ISOLATION LEVEL REPEATABLE READ;
SET LOCAL search_path = pg_catalog, public;
SELECT current_database() AS business_database, current_user AS operator;

-- 保留跨模块使用的原按钮及其授权，改挂到实际调用页，不留下原管理菜单。
CREATE TEMP VIEW ai_move_permission AS
SELECT p.id, p.perms, p.parent_id, p.menu_type, (
    SELECT q.id FROM public.sys_permission q
    WHERE q.del_flag = 0 AND q.menu_type <> 2 AND CASE WHEN p.perms = 'system:datasource:list'
        THEN q.url = '/process/list/airag' OR q.component LIKE '%airag/aiflow/%'
        ELSE q.url = '/system/role' OR q.component = 'system/role/index' END
    ORDER BY q.id LIMIT 1
) AS target_id
FROM public.sys_permission p WHERE p.perms IN (
    'system:datasource:list', 'system:roleindex:add', 'system:roleindex:edit'
);

-- 匹配实际页面而不是名称或整个顶级目录。定制的保留页面可在此补充 id。
CREATE TEMP VIEW ai_keep_permission AS
WITH RECURSIVE pages(id) AS (
    SELECT id FROM public.sys_permission
    WHERE component ~* '(^|/)(airag|dashboard/ai|sys/(login|forget-password|lock))(/|$)'
       OR component ~* '(^|/)system/((user|role|menu)/index|usersetting/UserSetting)(\.vue)?$'
       OR url ~* '^/(ai|airag|aiflow|super/airag|process/list/airag|textbook|textbook-portal|session-history)(/|$)'
       OR url IN ('/system/user', '/system/role', '/system/menu', '/system/usersetting', '/login', '/forget-password')
       OR perms ~* '^(airag|aiflow|aigc|wordtpl|textbook):'
    UNION
    -- 保留这些页面下的按钮、字段权限，不把同目录下的其他业务页带回来。
    SELECT p.id FROM public.sys_permission p JOIN pages x ON x.id = p.parent_id
    WHERE p.menu_type = 2
      AND coalesce(p.perms, '') !~ '^system:tenant:'
      AND coalesce(p.perms, '') NOT IN ('system:user:editDepartWithUser', 'system:user:deleteUserInDepart',
          'system:user:deleteUserInDepartBatch', 'system:user:addTenantUser')
), tree(id) AS (
    SELECT id FROM pages
    UNION
    SELECT p.parent_id FROM public.sys_permission p JOIN tree t ON t.id = p.id
    WHERE p.parent_id IS NOT NULL AND p.parent_id NOT IN ('', '0')
)
SELECT id FROM tree
UNION SELECT id FROM pg_temp.ai_move_permission;

CREATE TEMP VIEW ai_retire_permission AS
SELECT p.id, p.parent_id, p.name, p.url, p.component, p.perms, p.menu_type
FROM public.sys_permission p
WHERE NOT EXISTS (SELECT FROM pg_temp.ai_keep_permission k WHERE k.id = p.id);

-- 保留可独立访问的静态首页和仍有效的动态页面。定制静态路由也需在这里列出。
CREATE TEMP VIEW ai_reset_home AS
SELECT r.id, r.role_code, r.url, r.component FROM public.sys_role_index r
WHERE coalesce(r.url, '') !~ '^/(ai(/chat(/[^/]+)?|/app/(chat|chatIcon)/[^/]+)?|textbook-portal(/.*)?|super/airag/aitextbook/(edit/[^/]+|content-admin|review-admin))([?#].*)?$'
  AND NOT EXISTS (SELECT FROM public.sys_permission p JOIN pg_temp.ai_keep_permission k USING (id)
                  WHERE p.url = r.url AND p.del_flag = 0 AND p.menu_type <> 2
                    AND NOT EXISTS (SELECT FROM pg_temp.ai_move_permission m WHERE m.id = p.id));

-- 仅清理框架原有、已退出功能的字典，不按名称模糊匹配或删除租户定制字典。
CREATE TEMP VIEW ai_retire_dict AS
SELECT id, dict_name, dict_code FROM public.sys_dict
WHERE coalesce(tenant_id, 0) = 0 AND coalesce(low_app_id, '') = '' AND dict_code IN (
    'online_graph_display_template', 'online_graph_data_type', 'online_graph_type',
    'ol_form_biz_type', 'cgform_table_type', 'ceshi_online', 'quartz_status',
    'eoa_cms_menu_type', 'eoa_plan_status', 'eoa_plan_type',
    'msg_category', 'notice_type', 'msg_type', 'msgSendStatus', 'msgCategory', 'msgType'
);

-- 明确枚举专用表。新增同前缀表、业务扩展、迁移记录、用户及权限关联表不自动删除。
CREATE TEMP VIEW ai_retire_table AS
SELECT c.relname AS table_name, c.reltuples AS estimated_rows
FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public' AND c.relkind = 'r' AND c.relname IN (
    'demo', 'joa_demo', 'ins_claim', 'ins_customer', 'ins_policy',
    'jeecg_order_customer', 'jeecg_order_ticket', 'jeecg_order_main',
    'test_demo', 'test_enhance_select', 'test_note', 'test_online_link', 'test_order_customer',
    'test_order_main', 'test_order_product', 'test_person', 'test_shoptype_tree',
    'rep_demo_dxtj', 'rep_demo_employee', 'rep_demo_gongsi', 'rep_demo_jianpiao',
    'rep_demo_order_main', 'rep_demo_order_product',
    'onl_auth_data', 'onl_auth_page', 'onl_auth_relation', 'onl_cgform_button',
    'onl_cgform_enhance_java', 'onl_cgform_enhance_js', 'onl_cgform_enhance_sql',
    'onl_cgform_field', 'onl_cgform_head', 'onl_cgform_index', 'onl_cgreport_head',
    'onl_cgreport_item', 'onl_cgreport_param', 'onl_drag_comp', 'onl_drag_dataset_head',
    'onl_drag_dataset_item', 'onl_drag_dataset_param', 'onl_drag_page', 'onl_drag_page_comp',
    'onl_drag_share', 'onl_drag_table_relation', 'onl_graphreport_head', 'onl_graphreport_item',
    'onl_graphreport_params', 'onl_graphreport_templet', 'onl_graphreport_templet_item',
    'jimu_dict', 'jimu_dict_item', 'jimu_report', 'jimu_report_category', 'jimu_report_data_source',
    'jimu_report_db', 'jimu_report_db_field', 'jimu_report_db_param', 'jimu_report_export_job',
    'jimu_report_export_log', 'jimu_report_ext_data', 'jimu_report_icon_lib', 'jimu_report_link',
    'jimu_report_map', 'jimu_report_share', 'jimu_report_sheet',
    -- chat2bi_* 包含历史 AI 对话及还原所需的助理、数据域等信息，不能随报表删除。
    'open_api', 'open_api_auth', 'open_api_log', 'open_api_permission', 'sys_gateway_route',
    'sys_announcement_send', 'sys_announcement', 'sys_sms', 'sys_sms_template', 'sys_comment',
    'sys_app_version', 'sys_check_rule', 'sys_category', 'sys_data_log', 'sys_fill_rule',
    'sys_form_file', 'sys_ugroup_user', 'sys_ugroup', 'oss_file',
    'sys_quartz_job', 'qrtz_blob_triggers', 'qrtz_calendars', 'qrtz_cron_triggers',
    'qrtz_fired_triggers', 'qrtz_job_details', 'qrtz_locks', 'qrtz_paused_trigger_grps',
    'qrtz_scheduler_state', 'qrtz_simple_triggers', 'qrtz_simprop_triggers', 'qrtz_triggers'
);

SELECT * FROM pg_temp.ai_retire_permission ORDER BY parent_id, menu_type, id;
SELECT * FROM pg_temp.ai_move_permission WHERE parent_id IS DISTINCT FROM target_id OR menu_type <> 2;
SELECT p.id, p.name, p.url, p.component, p.perms AS retained_permission
FROM public.sys_permission p JOIN pg_temp.ai_keep_permission k USING (id) ORDER BY p.parent_id, p.id;
SELECT * FROM pg_temp.ai_retire_dict ORDER BY dict_code;
SELECT * FROM pg_temp.ai_retire_table ORDER BY table_name;
SELECT * FROM pg_temp.ai_reset_home;
SELECT tablename AS retained_table FROM pg_catalog.pg_tables WHERE schemaname = 'public'
AND tablename NOT IN (SELECT table_name FROM pg_temp.ai_retire_table) ORDER BY tablename;
