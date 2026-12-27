-- ============================================================
-- 2026-12-27 菜单改名与图标补齐（板 Q8 N-01 / N-02）
-- 只改 menu_name 与 icon：不改 perms、path、menu_id、parent_id，旧地址与角色授权照旧。
-- 改名（3 处）：
--   11927「管理」        → 「AI 助手管理」
--    9091「内容安全词库」→ 「敏感词库」
--   11911「内容机检」    → 「机检开关」
-- 图标补齐（12 处；共用图标组只保留 1 个页面用原图标，其余换成当前无人使用的语义图标）：
--   9070 用户画像       user     → people
--   11981 画像分群      peoples  → user-group
--   11979 画像工作室    edit     → magic
--   9007 文件审核       upload   → shield
--   122  租户套餐管理   form     → shopping
--   9170 反馈中心       email    → chat
--   9040 数据看板       chart    → data-line
--   11980 画像 RFM      chart    → rate
--   11940 积分套餐      money    → coin
--   11927 AI 助手管理   tool     → ai-brain
--   9160 更新日志       log      → documentation
--   9086 白名单         lock     → checkbox
-- 终态：49 个可见 C 页面各用不同图标（49 个图标，0 处共用）。
-- 可重复执行：全部为幂等 UPDATE，按 menu_id 定位稳定库已有行，不插不删。
-- 基线同步：baseline/02_reference.sql 的 20261227_MENU_NAMES_ICONS_START 块；
--           SysMenuStructureTest 校验同步与可重复执行。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 菜单改名（只改 menu_name）
UPDATE public.sys_menu SET menu_name = 'AI 助手管理', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET menu_name = '敏感词库', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET menu_name = '机检开关', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;

-- 2) 图标补齐（拆开共用图标，每页一个）
UPDATE public.sys_menu SET icon = 'people', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9070;
UPDATE public.sys_menu SET icon = 'user-group', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11981;
UPDATE public.sys_menu SET icon = 'magic', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11979;
UPDATE public.sys_menu SET icon = 'shield', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET icon = 'shopping', update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET icon = 'chat', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;
UPDATE public.sys_menu SET icon = 'data-line', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9040;
UPDATE public.sys_menu SET icon = 'rate', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11980;
UPDATE public.sys_menu SET icon = 'coin', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET icon = 'ai-brain', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET icon = 'documentation', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET icon = 'checkbox', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;

COMMIT;

-- ============================================================
-- 逆操作（回滚用，默认注释不执行；需要回滚时取消注释后执行）
-- 把名字与图标改回旧值；只改 menu_name / icon，不碰权限与授权。
-- ============================================================
-- BEGIN;
-- SET LOCAL lock_timeout = '3s';
-- -- 1) 名字改回旧值
-- UPDATE public.sys_menu SET menu_name = '管理', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
-- UPDATE public.sys_menu SET menu_name = '内容安全词库', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
-- UPDATE public.sys_menu SET menu_name = '内容机检', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;
-- -- 2) 图标改回旧值
-- UPDATE public.sys_menu SET icon = 'user', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9070;
-- UPDATE public.sys_menu SET icon = 'peoples', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11981;
-- UPDATE public.sys_menu SET icon = 'edit', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11979;
-- UPDATE public.sys_menu SET icon = 'upload', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
-- UPDATE public.sys_menu SET icon = 'form', update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
-- UPDATE public.sys_menu SET icon = 'email', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;
-- UPDATE public.sys_menu SET icon = 'chart', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9040;
-- UPDATE public.sys_menu SET icon = 'chart', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11980;
-- UPDATE public.sys_menu SET icon = 'money', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
-- UPDATE public.sys_menu SET icon = 'tool', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
-- UPDATE public.sys_menu SET icon = 'log', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
-- UPDATE public.sys_menu SET icon = 'lock', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
-- COMMIT;
