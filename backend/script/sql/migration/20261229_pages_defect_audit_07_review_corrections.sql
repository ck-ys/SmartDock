-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 终审回修 · 数据面口径修正
--   1) 菜单 107 remark 改为 activeMenu 可解析写法（入口菜单=9150；旧版写成
--      「公告管理菜单（入口=9150 ...」导致后端 extractActiveMenu 取不到 activeMenu）
--   2) sys_config 的 ai.rate.standard-round-cost remark 去掉开发备注「本批只展示，不改扣费」
-- 幂等：WHERE 带旧值 / IS DISTINCT FROM；重复执行 0 行。
-- 回滚：
--   UPDATE public.sys_menu SET remark='公告管理菜单（入口=9150 公告→发布 / 管理；旧地址 /system/notice 重定向）'
--   WHERE menu_id=107;
--   UPDATE public.sys_config SET remark='模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。本批只展示，不改扣费'
--   WHERE config_key='ai.rate.standard-round-cost';
-- ============================================================

BEGIN;

UPDATE public.sys_menu
SET remark = '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 重定向）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 107
  AND remark IS DISTINCT FROM '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 重定向）';

UPDATE public.sys_config
SET remark = '模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。',
    update_time = CURRENT_TIMESTAMP
WHERE config_key = 'ai.rate.standard-round-cost'
  AND remark IS DISTINCT FROM '模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。';

COMMIT;
