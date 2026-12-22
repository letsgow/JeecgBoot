-- 调整侧边栏一级菜单顺序：「会话历史」排到「AI应用平台」之前
--
-- 背景：两者都是顶级目录（parent_id = ''，menu_type = 0）。
--       侧边栏顺序由 sys_permission.sort_no 升序决定（同值时再看 create_time 等）。
--       本脚本不新增/删除菜单，只做排序重排，保证结果稳定：
--         首页(/ai) → 会话历史(/session-history) → AI应用平台 → 其余保持原有相对顺序
--
-- 数据库：PostgreSQL（业务库，schema public）
-- 幂等：按当前排序重新编号，可重复执行；结果一致
-- 执行后需重新登录（或刷新菜单缓存）侧边栏才会更新

-- 1. 查看调整前的顶级菜单顺序
SELECT id, name, url, menu_type, sort_no
FROM sys_permission
WHERE parent_id = '' AND del_flag = 0 AND menu_type = 0
ORDER BY sort_no, create_time;

-- 2. 重排顶级目录 sort_no
--    规则：首页固定最小；「会话历史」紧随其后；「AI应用平台」再往后；其他目录按原顺序顺延
WITH ordered AS (
    SELECT
        p.id,
        ROW_NUMBER() OVER (
            ORDER BY
                CASE
                    WHEN p.url = '/ai' THEN 0
                    WHEN p.url = '/session-history' THEN 1
                    WHEN p.name IN ('AI应用平台', 'AI 应用平台', 'AI应用') THEN 2
                    ELSE 3
                END,
                p.sort_no,
                p.create_time
        ) AS seq
    FROM sys_permission p
    WHERE p.parent_id = '' AND p.del_flag = 0 AND p.menu_type = 0
)
UPDATE sys_permission target
SET sort_no = ordered.seq
FROM ordered
WHERE target.id = ordered.id
  AND target.sort_no IS DISTINCT FROM ordered.seq::numeric;

-- 3. 校验调整结果
SELECT id, name, url, menu_type, sort_no
FROM sys_permission
WHERE parent_id = '' AND del_flag = 0 AND menu_type = 0
ORDER BY sort_no, create_time;
