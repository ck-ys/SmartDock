-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 批 A · Q2.3
-- 写操作审计隐藏页（sys_menu 11936）的 activeMenu 入口改为有效可见叶子
--   /ai/assistant-admin（11927「管理」，visible='0' 且非改道目标）。
-- remark 约定：以 "/" 开头时，SysMenuServiceImpl.extractActiveMenu 直接取路径，
-- 取到「；」/「入口菜单=」/ 空白为止；后续说明保留给 G5 门禁（入口菜单=12063 仍须存在）。
--
-- 幂等：WHERE remark IS DISTINCT FROM 新值；重复执行 0 行、不改 update_time。
-- 回滚：
--   UPDATE public.sys_menu SET remark = '助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）',
--     update_time = CURRENT_TIMESTAMP WHERE menu_id = 11936;
-- ============================================================

BEGIN;

UPDATE public.sys_menu
SET remark = '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 11936
  AND remark IS DISTINCT FROM '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）';

COMMIT;
