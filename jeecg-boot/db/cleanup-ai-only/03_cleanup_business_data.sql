-- 已失效的角色和个人首页切换到静态 AI 助手。保留有效的定制首页、原有状态与优先级。
-- 无需清空日志、会话、索引或用户数据；退出模块的专用数据随 04 删表处理。
UPDATE public.sys_role_index r SET url = '/ai', component = 'dashboard/ai/index', is_route = 1
WHERE r.id IN (SELECT id FROM pg_temp.ai_reset_home);
