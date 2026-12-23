-- 仅用于 PostgreSQL 测试业务库 public。在新连接中整份执行，替代 00～05。
-- 会删除未保留的菜单和授权、指定字典、指定表及其数据。成功自动提交，提交后只能从备份恢复。
BEGIN ISOLATION LEVEL REPEATABLE READ;
SET LOCAL search_path = pg_catalog, public;

-- 保留跨模块使用的原按钮及其授权，改挂到实际调用页。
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

CREATE TEMP VIEW ai_keep_permission AS
WITH RECURSIVE pages(id) AS (
    SELECT id FROM public.sys_permission
    WHERE component ~* '(^|/)(airag|dashboard/ai|sys/(login|forget-password|lock))(/|$)'
       OR component ~* '(^|/)system/((user|role|menu)/index|usersetting/UserSetting)(\.vue)?$'
       OR url ~* '^/(ai|airag|aiflow|super/airag|process/list/airag|textbook|textbook-portal|session-history)(/|$)'
       OR url IN ('/system/user', '/system/role', '/system/menu', '/system/usersetting', '/login', '/forget-password')
       OR perms ~* '^(airag|aiflow|aigc|wordtpl|textbook):'
    UNION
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

CREATE TEMP VIEW ai_reset_home AS
SELECT r.id, r.role_code, r.url, r.component FROM public.sys_role_index r
WHERE coalesce(r.url, '') !~ '^/(ai(/chat(/[^/]+)?|/app/(chat|chatIcon)/[^/]+)?|textbook-portal(/.*)?|super/airag/aitextbook/(edit/[^/]+|content-admin|review-admin))([?#].*)?$'
  AND NOT EXISTS (SELECT FROM public.sys_permission p JOIN pg_temp.ai_keep_permission k USING (id)
                  WHERE p.url = r.url AND p.del_flag = 0 AND p.menu_type <> 2
                    AND NOT EXISTS (SELECT FROM pg_temp.ai_move_permission m WHERE m.id = p.id));

CREATE TEMP VIEW ai_retire_dict AS
SELECT id, dict_name, dict_code FROM public.sys_dict
WHERE coalesce(tenant_id, 0) = 0 AND coalesce(low_app_id, '') = '' AND dict_code IN (
    'online_graph_display_template', 'online_graph_data_type', 'online_graph_type',
    'ol_form_biz_type', 'cgform_table_type', 'ceshi_online', 'quartz_status',
    'eoa_cms_menu_type', 'eoa_plan_status', 'eoa_plan_type',
    'msg_category', 'notice_type', 'msg_type', 'msgSendStatus', 'msgCategory', 'msgType'
);

-- 只删除明确列出的表，保留 chat2bi_* 对话历史和 AI Flow 数据源。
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
    'open_api', 'open_api_auth', 'open_api_log', 'open_api_permission', 'sys_gateway_route',
    'sys_announcement_send', 'sys_announcement', 'sys_sms', 'sys_sms_template', 'sys_comment',
    'sys_app_version', 'sys_check_rule', 'sys_category', 'sys_data_log', 'sys_fill_rule',
    'sys_form_file', 'sys_ugroup_user', 'sys_ugroup', 'oss_file',
    'sys_quartz_job', 'qrtz_blob_triggers', 'qrtz_calendars', 'qrtz_cron_triggers',
    'qrtz_fired_triggers', 'qrtz_job_details', 'qrtz_locks', 'qrtz_paused_trigger_grps',
    'qrtz_scheduler_state', 'qrtz_simple_triggers', 'qrtz_simprop_triggers', 'qrtz_triggers'
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM public.sys_permission p JOIN pg_temp.ai_keep_permission k USING (id)
                   WHERE p.del_flag = 0 AND (p.url = '/system/user' OR p.component = 'system/user/index'))
       OR NOT EXISTS (SELECT FROM public.sys_permission p JOIN pg_temp.ai_keep_permission k USING (id)
                      WHERE p.del_flag = 0 AND (p.component LIKE '%airag/%' OR p.perms LIKE 'airag:%')) THEN
        RAISE EXCEPTION '没有识别到有效的账号和 AI 权限，请核实业务库、路径和保留名单';
    END IF;
    IF EXISTS (SELECT FROM pg_temp.ai_move_permission m
               WHERE NOT EXISTS (SELECT FROM pg_temp.ai_keep_permission k WHERE k.id = m.target_id)
                  OR EXISTS (SELECT FROM pg_temp.ai_move_permission n WHERE n.id = m.target_id)) THEN
        RAISE EXCEPTION '未找到角色或 AI 流程目标菜单，请核对按钮迁移目标';
    END IF;
    IF EXISTS (SELECT FROM pg_temp.ai_move_permission m JOIN public.sys_permission p USING (id)
               WHERE m.menu_type IS DISTINCT FROM 2 AND coalesce(p.url, '') NOT IN
                   ('/monitor/datasource','/system/homeConfig')) THEN
        RAISE EXCEPTION '自定义页面直接携带共享权限，请核实该页面是否应改为按钮';
    END IF;
END $$;

-- 先清除失效跳转，再将共享权限改为按钮。
UPDATE public.sys_permission p SET redirect = NULL
WHERE p.redirect <> '' AND p.redirect IN (
    SELECT url FROM pg_temp.ai_retire_permission
    UNION SELECT q.url FROM public.sys_permission q JOIN pg_temp.ai_move_permission m USING (id)
) AND NOT EXISTS (
    SELECT FROM public.sys_permission q JOIN pg_temp.ai_keep_permission k USING (id)
    WHERE q.url = p.redirect AND q.menu_type <> 2 AND q.del_flag = 0
      AND NOT EXISTS (SELECT FROM pg_temp.ai_move_permission m WHERE m.id = q.id)
);

UPDATE public.sys_permission p SET parent_id = m.target_id, menu_type = 2, url = NULL, component = NULL,
       redirect = NULL, is_route = 0, is_leaf = 1
FROM pg_temp.ai_move_permission m WHERE p.id = m.id
  AND (p.parent_id IS DISTINCT FROM m.target_id OR p.menu_type IS DISTINCT FROM 2);

DELETE FROM public.sys_depart_permission WHERE permission_id IN (SELECT id FROM pg_temp.ai_retire_permission);
DELETE FROM public.sys_depart_role_permission WHERE permission_id IN (SELECT id FROM pg_temp.ai_retire_permission);
DELETE FROM public.sys_role_permission WHERE permission_id IN (SELECT id FROM pg_temp.ai_retire_permission);
DELETE FROM public.sys_tenant_pack_perms WHERE permission_id IN (SELECT id FROM pg_temp.ai_retire_permission);
DELETE FROM public.sys_permission_data_rule WHERE permission_id IN (SELECT id FROM pg_temp.ai_retire_permission);
DELETE FROM public.sys_permission WHERE id IN (SELECT id FROM pg_temp.ai_retire_permission);
DELETE FROM public.sys_dict_item WHERE dict_id IN (SELECT id FROM pg_temp.ai_retire_dict);
DELETE FROM public.sys_dict WHERE id IN (SELECT id FROM pg_temp.ai_retire_dict);

UPDATE public.sys_role_index r SET url = '/ai', component = 'dashboard/ai/index', is_route = 1
WHERE r.id IN (SELECT id FROM pg_temp.ai_reset_home);

DO $$
DECLARE
    targets text;
BEGIN
    IF EXISTS (SELECT FROM pg_temp.ai_retire_permission) OR EXISTS (SELECT FROM pg_temp.ai_retire_dict) THEN
        RAISE EXCEPTION '菜单或字典清理未完成';
    END IF;
    SELECT string_agg(format('public.%I', table_name), ', ' ORDER BY table_name)
      INTO targets FROM pg_temp.ai_retire_table;
    IF targets IS NOT NULL THEN
        EXECUTE 'DROP TABLE ' || targets || ' RESTRICT';
    END IF;
END $$;

-- 自动提交前核对清理结果及核心表。
DO $$
DECLARE
    missing_tables text;
BEGIN
    IF EXISTS (SELECT FROM pg_temp.ai_move_permission WHERE target_id IS NULL OR parent_id IS DISTINCT FROM target_id)
       OR EXISTS (SELECT FROM pg_temp.ai_reset_home) OR EXISTS (SELECT FROM pg_temp.ai_retire_table) THEN
        RAISE EXCEPTION '共享权限迁移、首页清理或删表未完成';
    END IF;
    SELECT string_agg(required, ', ') INTO missing_tables FROM unnest(ARRAY[
        'sys_user','sys_role','sys_user_role','sys_permission','sys_role_permission','sys_dict','sys_dict_item',
        'sys_data_source','sys_log','sys_user_tenant','sys_tenant','sys_depart','sys_user_depart',
        'sys_position','sys_user_position','sys_user_dep_post','sys_table_white_list','sys_role_index',
        'airag_app','airag_model','airag_knowledge','airag_knowledge_doc','airag_flow','airag_prompts','airag_mcp',
        'airag_chat_history','airag_chat_retrieval','airag_chat_retrieval_chunk',
        'airag_textbook_import','airag_textbook_binding','airag_textbook_lesson','airag_textbook_section',
        'airag_textbook_chunk','airag_textbook_source','airag_textbook_graph_entity',
        'airag_textbook_graph_relation','airag_textbook_graph_link',
        'airag_textbook_session','airag_textbook_message'
    ]) required WHERE to_regclass('public.' || required) IS NULL;
    IF missing_tables IS NOT NULL THEN
        RAISE EXCEPTION '缺少核心表：%', missing_tables;
    END IF;
END $$;

-- 既有孤立关系只报告，不扩大删除范围。
WITH bindings(source, permission_id) AS (
    SELECT 'sys_role_permission', permission_id FROM public.sys_role_permission
    UNION ALL SELECT 'sys_depart_permission', permission_id FROM public.sys_depart_permission
    UNION ALL SELECT 'sys_depart_role_permission', permission_id FROM public.sys_depart_role_permission
    UNION ALL SELECT 'sys_tenant_pack_perms', permission_id FROM public.sys_tenant_pack_perms
    UNION ALL SELECT 'sys_permission_data_rule', permission_id FROM public.sys_permission_data_rule
    UNION ALL SELECT 'sys_permission', parent_id FROM public.sys_permission WHERE parent_id NOT IN ('', '0')
)
SELECT source, count(*) AS orphan_count FROM bindings b
WHERE NOT EXISTS (SELECT FROM public.sys_permission p WHERE p.id = b.permission_id) GROUP BY source;

DROP VIEW pg_temp.ai_reset_home, pg_temp.ai_retire_permission, pg_temp.ai_keep_permission, pg_temp.ai_move_permission,
          pg_temp.ai_retire_dict, pg_temp.ai_retire_table;
COMMIT;
