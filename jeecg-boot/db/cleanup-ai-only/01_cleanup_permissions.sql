-- 同一连接，确认 00 的删除和保留名单后执行。不重新分配角色，不给用户补授权。
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM public.sys_permission p JOIN pg_temp.ai_keep_permission k USING (id)
                   WHERE p.del_flag = 0 AND (p.url = '/system/user' OR p.component = 'system/user/index'))
       OR NOT EXISTS (SELECT FROM public.sys_permission p JOIN pg_temp.ai_keep_permission k USING (id)
                      WHERE p.del_flag = 0 AND (p.component LIKE '%airag/%' OR p.perms LIKE 'airag:%')) THEN
        RAISE EXCEPTION '没有识别到有效的账号和 AI 权限，请回滚并核实业务库、路径和保留名单';
    END IF;
    IF EXISTS (SELECT FROM pg_temp.ai_move_permission m
               WHERE NOT EXISTS (SELECT FROM pg_temp.ai_keep_permission k WHERE k.id = m.target_id)
                  OR EXISTS (SELECT FROM pg_temp.ai_move_permission n WHERE n.id = m.target_id)) THEN
        RAISE EXCEPTION '未找到角色或 AI 流程目标菜单，请回滚后核对 00 的按钮迁移目标';
    END IF;
    IF EXISTS (SELECT FROM pg_temp.ai_move_permission m JOIN public.sys_permission p USING (id)
               WHERE m.menu_type IS DISTINCT FROM 2 AND coalesce(p.url, '') NOT IN
                   ('/monitor/datasource','/system/homeConfig')) THEN
        RAISE EXCEPTION '自定义页面直接携带共享权限，请回滚并核实该页面是否应改为按钮';
    END IF;
END $$;

-- 先处理跳转，页面转成按钮后就取不到它原来的 URL 了。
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
