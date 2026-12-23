-- 只处理 00 预览的字典及其字典项。保留 AI 类型、模型、账号权限和教材配置。
DELETE FROM public.sys_dict_item WHERE dict_id IN (SELECT id FROM pg_temp.ai_retire_dict);
DELETE FROM public.sys_dict WHERE id IN (SELECT id FROM pg_temp.ai_retire_dict);
