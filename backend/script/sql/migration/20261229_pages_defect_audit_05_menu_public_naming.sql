-- ============================================================
-- 2026-12-29 页面缺陷巡查 · Q4.12 / Q8.3 · 菜单名称与公告管理路由同步
--   Q4.12 菜单 117「Admin监控」→「应用监控」（与页面 H1 同名）
--   Q8.3  菜单 107「通知公告」→「公告管理」，path notice → announcement-manage
--         （旧地址 /system/notice 由前端静态路由重定向到 /system/announcement-manage）
-- 幂等：WHERE 带旧值 / IS DISTINCT FROM；重复执行 0 行。
-- 回滚：
--   UPDATE public.sys_menu SET menu_name='Admin监控', remark='Admin监控菜单' WHERE menu_id=117;
--   UPDATE public.sys_menu SET menu_name='通知公告', path='notice', remark='通知公告菜单' WHERE menu_id=107;
-- ============================================================

BEGIN;

UPDATE public.sys_menu
SET menu_name = '应用监控',
    remark = '应用监控菜单',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 117
  AND (menu_name IS DISTINCT FROM '应用监控' OR remark IS DISTINCT FROM '应用监控菜单');

UPDATE public.sys_menu
SET menu_name = '公告管理',
    path = 'announcement-manage',
    remark = '公告管理菜单（入口=9150 公告→发布 / 管理；旧地址 /system/notice 重定向）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 107
  AND (menu_name IS DISTINCT FROM '公告管理'
       OR path IS DISTINCT FROM 'announcement-manage'
       OR remark IS DISTINCT FROM '公告管理菜单（入口=9150 公告→发布 / 管理；旧地址 /system/notice 重定向）');

COMMIT;
