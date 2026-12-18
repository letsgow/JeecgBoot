-- 前三个计数应为 0。孤立关系可能在清理前已存在，只报告，不扩大删除范围。
SELECT (SELECT count(*) FROM pg_temp.ai_retire_permission) AS retired_permissions,
       (SELECT count(*) FROM pg_temp.ai_retire_dict) AS retired_dicts,
       (SELECT count(*) FROM pg_temp.ai_retire_table) AS retired_tables;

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

SELECT id, parent_id, name, url, redirect FROM public.sys_permission WHERE menu_type <> 2 ORDER BY parent_id, sort_no;
SELECT role_code, url, component FROM public.sys_role_index;
SELECT required AS missing_table FROM unnest(ARRAY[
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

DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_temp.ai_move_permission WHERE target_id IS NULL OR parent_id IS DISTINCT FROM target_id)
       OR EXISTS (SELECT FROM pg_temp.ai_reset_home) THEN
        RAISE EXCEPTION '共享权限迁移或首页清理未完成，请回滚检查';
    END IF;
END $$;

DROP VIEW pg_temp.ai_reset_home, pg_temp.ai_retire_permission, pg_temp.ai_keep_permission, pg_temp.ai_move_permission,
          pg_temp.ai_retire_dict, pg_temp.ai_retire_table;
-- 检查结果后，在同一连接手动选择 COMMIT 或 ROLLBACK；不要让事务长期持锁。
