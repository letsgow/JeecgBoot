-- 有损操作：须已备份并逐表核准 00 的结果，仅在当前事务内运行。
-- 一次删除清单内的表，允许清单内部依赖；外部依赖阻止删除，禁止改为 CASCADE。
DO $$
DECLARE
    targets text;
BEGIN
    IF EXISTS (SELECT FROM pg_temp.ai_retire_permission) OR EXISTS (SELECT FROM pg_temp.ai_retire_dict) THEN
        RAISE EXCEPTION '菜单或字典清理未完成，请回滚并按顺序执行';
    END IF;
    SELECT string_agg(format('public.%I', table_name), ', ' ORDER BY table_name)
      INTO targets FROM pg_temp.ai_retire_table;
    IF targets IS NOT NULL THEN
        EXECUTE 'DROP TABLE ' || targets || ' RESTRICT';
    END IF;
END $$;
