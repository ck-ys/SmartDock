-- 菜单排序撞号修复（沙箱欠账清点板 波 C #32，2026-12-10）
-- 撞号现状：父 11920 下 11926 会话管理 / 11996 运行环境 都是 6；
--           父 11930 下 11936 写操作审计 / 11997 文档转换 都是 3。
-- 处置：保留现有可见项顺序，运行环境 11996 -> 7、文档转换 11997 -> 4。
-- 可重复执行：带原 order_num 条件，改过一次后再跑是 no-op。

UPDATE public.sys_menu
   SET order_num = 7, update_time = CURRENT_TIMESTAMP
 WHERE menu_id = 11996 AND parent_id = 11920 AND order_num = 6;

UPDATE public.sys_menu
   SET order_num = 4, update_time = CURRENT_TIMESTAMP
 WHERE menu_id = 11997 AND parent_id = 11930 AND order_num = 3;
