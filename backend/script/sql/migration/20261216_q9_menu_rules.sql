-- ============================================================
-- 2026-12-16 Q9-1 菜单规矩结构重排
-- 对应拍板：20261215-business-direction-board.html Q9（R1/R2/R3 + G1~G5）
-- 与 baseline/02_reference.sql 的 Q3_Q9_MENU_START 块、baseline/04_role_menu.sql 的 Q9-1 段严格同步；
-- SysMenuStructureTest 会按基线标记还原迁移前状态并逐行比对菜单终态、并扫描角色授权语句。
-- 可重复执行：全部为幂等 UPDATE / DELETE / INSERT ... SELECT ... NOT EXISTS。
-- ============================================================

-- 1) 三个系统分组标题：M -> L 真文字分隔；所有子页 parent_id 上移到系统(1)
UPDATE public.sys_menu SET menu_type = 'L', path = '#', component = NULL, query_param = NULL, perms = '',
  visible = '0', status = '0', icon = '#', module_key = 'core', update_time = CURRENT_TIMESTAMP,
  remark = 'Q9-1：侧栏文字分隔（原系统分组标题），不可点不展开；页面直接挂系统(1)并按 order 排在标题后'
WHERE menu_id IN (12070, 2, 9180);
UPDATE public.sys_menu SET parent_id = 1, update_time = CURRENT_TIMESTAMP WHERE parent_id IN (12070, 2, 9180);

-- 2) 删除两个隐藏空目录：108 日志管理 / 12018 引擎与运维（先确认无子节点；角色绑定在 02 与 04 末尾各清一次）
DELETE FROM public.sys_role_menu WHERE menu_id IN (108, 12018);
DELETE FROM public.sys_menu WHERE menu_id IN (108, 12018);

-- 3) 「我的消息」9020 从系统移到任务中心 9000，与「我的待办」并排；其子按钮 9115/11961 留在 9020 下
UPDATE public.sys_menu SET parent_id = 9000, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9020;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9001;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9005;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11970;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9040;

-- 4) 风控三层压平（G3 混类型 + G4 深度）：11910 风控配置转 L 文字分隔，三个页面改挂风控中心 9080
UPDATE public.sys_menu SET menu_type = 'L', path = '#', component = NULL, query_param = NULL, perms = '',
  visible = '0', status = '0', icon = '#', module_key = 'core', update_time = CURRENT_TIMESTAMP,
  remark = 'Q9-1：侧栏文字分隔（原风控配置目录），不可点不展开；规则配置/白名单/内容机检直接挂风控中心(9080)'
WHERE menu_id = 11910;
UPDATE public.sys_menu SET parent_id = 9080, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (9082, 9086, 11911);
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9081;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9085;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11910;
UPDATE public.sys_menu SET order_num = 61, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9082;
UPDATE public.sys_menu SET order_num = 62, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
UPDATE public.sys_menu SET order_num = 63, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;

-- 5) 系统(1) 下直接子项 order 按 10/20/30 分段重排：直接页 1..9；后台管理 L=10 页 11..19；
--    运行监控 L=20 页 21..28；支持与反馈 L=30 页 31..33。同父 order 唯一、页面排在所属分隔之后。
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12075;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12070;
UPDATE public.sys_menu SET order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 100;
UPDATE public.sys_menu SET order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 101;
UPDATE public.sys_menu SET order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 102;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 103;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 104;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 105;
UPDATE public.sys_menu SET order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 106;
UPDATE public.sys_menu SET order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 118;
UPDATE public.sys_menu SET order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 123;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 2;
UPDATE public.sys_menu SET order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE public.sys_menu SET order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE public.sys_menu SET order_num = 23, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE public.sys_menu SET order_num = 24, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE public.sys_menu SET order_num = 25, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE public.sys_menu SET order_num = 26, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE public.sys_menu SET order_num = 27, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE public.sys_menu SET order_num = 28, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9180;
UPDATE public.sys_menu SET order_num = 31, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9150;
UPDATE public.sys_menu SET order_num = 32, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET order_num = 33, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;

-- 6) 全库同父 order 撞号清零（G1）：除上面的可见导航撞号外，既有 F 按钮行也有 4 处重复，一并排成唯一
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1600;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1601;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1602;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1603;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1620;
UPDATE public.sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1621;
UPDATE public.sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1622;
UPDATE public.sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1623;
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9097;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9098;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9099;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9105;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9145;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11901;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11971;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11972;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11973;
UPDATE public.sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11974;
UPDATE public.sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11975;
UPDATE public.sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11976;
UPDATE public.sys_menu SET order_num = 9, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11977;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11978;
UPDATE public.sys_menu SET order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11983;
UPDATE public.sys_menu SET order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11984;
UPDATE public.sys_menu SET order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11985;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12015;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12016;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12017;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11990;
UPDATE public.sys_menu SET order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11991;
UPDATE public.sys_menu SET order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11982;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11987;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11988;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11993;
UPDATE public.sys_menu SET order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11994;
UPDATE public.sys_menu SET order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11995;
UPDATE public.sys_menu SET order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11992;

-- 7) G5 隐藏页面入口注释（Q9-1 最小正确：能确认真实入口的补在 remark；107 无界面入口登记在测试真隐藏清单）
UPDATE public.sys_menu SET remark = '/system/role；入口菜单=101（角色管理→分配用户）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;
UPDATE public.sys_menu SET remark = '/system/user；入口菜单=100（用户管理→分配角色）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET remark = '/system/oss；入口菜单=118（文件管理→文件配置）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET remark = '钱包账变流水审计；入口菜单=9067（账户与账单→钱包流水页签）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET remark = '只允许超管、租户管理员或当前任务发布人执行；服务端二次校验并记录审计；入口菜单=9067（账户与账单→充值订单页签）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
UPDATE public.sys_menu SET remark = 'L3/L4 可逆安全处置；入口菜单=9081（风控大盘→自动处置）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET remark = '助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11936;
UPDATE public.sys_menu SET remark = '转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）；入口菜单=11927（管理→文档转换）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11997;
UPDATE public.sys_menu SET remark = '通知公告菜单（Q9-1 G5 遗留：无界面入口，仅直链 /system/notice；待 Q9-3 补入口或显性化）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;

-- ============================================================
-- 8) 角色授权复核（与 baseline/04_role_menu.sql 的 Q9-1 段同步）
-- 1) 删除空目录 108/12018 遗留绑定；
-- 2) 9020 移到任务中心 9000：持有 9020 的角色补 9000；
-- 3) 三个 L 文字分隔（12070/2/9180）与 11910 只授给「该组至少有 1 个页面」的角色，避免空标题；
-- 4) 风控页面挂回 9080：持有子页的角色补 9080，11910 文字分隔按页面派生；
-- 5) 系统(1) 下直接页面/分隔/新入口全部补父节点 1。
-- ============================================================
DELETE FROM public.sys_role_menu WHERE menu_id IN (108, 12018);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9000
FROM public.sys_role_menu rm
WHERE rm.menu_id = 9020
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9000)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9000)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12070
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12070)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12070)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 2
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (500, 501, 109, 12010, 113, 117, 12001, 120)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 2)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 2)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9180
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9150, 9160, 9170)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9180)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9180)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11910
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9082, 9086, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11910)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11910)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9080
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9081, 9082, 9085, 9086, 9007, 9091, 11900, 11910, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9080)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9080)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12075, 12070, 2, 9180, 100, 101, 102, 103, 104, 105, 106, 107, 118, 123, 130, 131, 133, 500, 501, 109, 113, 117, 120, 12010, 12001, 9150, 9160, 9170)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;

-- 9) 平台管理员角色（8）照抄超管（1）此刻的全部授权，必须放在 Q3/Q9 补链之后
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id)
ON CONFLICT DO NOTHING;
