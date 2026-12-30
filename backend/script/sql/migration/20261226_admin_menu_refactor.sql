-- ============================================================
-- 2026-12-26 企业后台菜单重排（平台运营 / 系统 / 风控 / AI 助手）
-- 对应拍板：2026-12-26 admin-menu-refactor（全部按推荐）
-- 终态要点：
--   1) 平台运营(6)：删 12071/12072 中间目录，10 个页面平铺直挂 6；
--      12073 按钮改挂 12074；隐藏页 9068=90 / 9096=100。
--   2) 风控中心(9080)：删文字分隔 11910，11900 自动处置转可见，8 页 order 10..80。
--   3) AI 助手(11930)：11920 / 12081 转隐藏并写入口remark；11928/12063/11927 可见 10/20/30。
--   4) 系统(1)：12075 改名部署形态并隐藏；107 保留入口 remark；三个分组恢复为
--      M / path='#' / component='ParentView' 可折叠容器，子页挂回组下（9+8+3 可见页）。
--   5) 顶层顺序：平台运营 10 / 风控 20 / 画像 30 / AI 40 / 任务 50 / 系统 60。
--   6) 角色授权：移动页/容器持有者补父节点；成员角色(5) 旧路由授权保持不动
--      （侧栏 6 页由前端 memberNav 过滤，旧会话/记忆/能力中心地址仍可直达）。
-- 可重复执行：全部为幂等 UPDATE / DELETE / INSERT ... SELECT ... NOT EXISTS。
-- 基线同步：baseline/02_reference.sql 的 20261226_ADMIN_MENU_START 块、
--           baseline/04_role_menu.sql 末尾 2026-12-26 段；SysMenuStructureTest 校验同步。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 顶层模块顺序
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 6;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9080;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12000;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11930;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9000;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1;

-- 2) 平台运营(6)：10 个页面平铺直挂 6，删除 12071/12072 中间目录
UPDATE public.sys_menu SET parent_id = 6, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 121;
UPDATE public.sys_menu SET parent_id = 6, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET parent_id = 6, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12074;
UPDATE public.sys_menu SET parent_id = 6, order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9060;
UPDATE public.sys_menu SET parent_id = 6, order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
UPDATE public.sys_menu SET parent_id = 6, order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9069;
UPDATE public.sys_menu SET parent_id = 6, order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET parent_id = 6, order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9067;
UPDATE public.sys_menu SET parent_id = 6, order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET parent_id = 6, order_num = 100, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
-- 业务模块开关按钮 12073 改挂 12074，order 避开 12074 下其他子项，module_key 保持 core
UPDATE public.sys_menu SET parent_id = 12074, order_num = 99, module_key = 'core', update_time = CURRENT_TIMESTAMP WHERE menu_id = 12073;

-- 3) 风控中心(9080)：删除 11910 风控配置，页面直接挂 9080，11900 自动处置转可见
UPDATE public.sys_menu SET parent_id = 9080, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (9082, 9086, 11911);
UPDATE public.sys_menu SET visible = '0', order_num = 50,
  remark = 'L3/L4 可逆安全处置', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9081;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9085;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9082;
UPDATE public.sys_menu SET order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
UPDATE public.sys_menu SET order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;

-- 4) AI 助手(11930)：11920 会话 / 12081 数据保留说明转隐藏并补入口 remark
UPDATE public.sys_menu SET visible = '1', order_num = 40,
  remark = '入口菜单=11930（AI 助手→记忆/能力中心/管理；旧会话地址仍可直达）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11920;
UPDATE public.sys_menu SET visible = '1', order_num = 70,
  remark = '入口菜单=11930（AI 助手；账号菜单与工作台帮助另有入口）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 12081;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11928;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12063;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET order_num = 50,
  remark = '转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）；入口菜单=11927（管理→文档转换）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11997;
UPDATE public.sys_menu SET order_num = 60,
  remark = '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11936;

-- 5) 系统(1)：12075 更名部署形态并隐藏；107 补入口 remark；三组恢复 M 可折叠容器
UPDATE public.sys_menu SET menu_name = '部署形态', visible = '1', order_num = 1,
  remark = '入口菜单=1（头像菜单→部署形态；原系统设置入口仍保留）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 12075;
UPDATE public.sys_menu SET visible = '1', order_num = 2,
  remark = '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 保留）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;

UPDATE public.sys_menu SET menu_name = '后台管理', menu_type = 'M', parent_id = 1, order_num = 10,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（后台管理），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 12070;
UPDATE public.sys_menu SET menu_name = '运行监控', menu_type = 'M', parent_id = 1, order_num = 20,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（运行监控），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 2;
UPDATE public.sys_menu SET menu_name = '支持与反馈', menu_type = 'M', parent_id = 1, order_num = 30,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（支持与反馈），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 9180;

UPDATE public.sys_menu SET parent_id = 12070, order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 100;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 101;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 102;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 103;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 104;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 105;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 106;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 118;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 123;

UPDATE public.sys_menu SET parent_id = 2, order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE public.sys_menu SET parent_id = 2, order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE public.sys_menu SET parent_id = 2, order_num = 23, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE public.sys_menu SET parent_id = 2, order_num = 24, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE public.sys_menu SET parent_id = 2, order_num = 25, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE public.sys_menu SET parent_id = 2, order_num = 26, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE public.sys_menu SET parent_id = 2, order_num = 27, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE public.sys_menu SET parent_id = 2, order_num = 28, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;

UPDATE public.sys_menu SET parent_id = 9180, order_num = 31, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9150;
UPDATE public.sys_menu SET parent_id = 9180, order_num = 32, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET parent_id = 9180, order_num = 33, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;

-- 6) 删除被替换的中间目录 / 文字分隔菜单行（角色绑定在下面角色段先补后删）
DELETE FROM public.sys_menu WHERE menu_id IN (12071, 12072);
DELETE FROM public.sys_menu WHERE menu_id = 11910;

-- ============================================================
-- 角色授权（与 baseline/04_role_menu.sql 末尾 2026-12-26 段同步）
-- ============================================================

-- 7) 平台运营：任何持有被移动页/旧容器/按钮的角色补授父节点 6（先补后删旧绑定）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 6
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12071, 12072, 121, 122, 12074, 9060, 9066, 9069, 11940, 9067, 9068, 9096, 12073)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 6)
ON CONFLICT DO NOTHING;

-- 8) 系统三组恢复可折叠容器：持有组内任一直属子页的角色补对应组 M id 与祖先 1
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
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12075, 107, 133, 131, 130, 12070, 2, 9180, 100, 101, 102, 103, 104, 105, 106, 118, 123, 500, 501, 109, 12010, 113, 117, 12001, 120, 9150, 9160, 9170)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 1)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;

-- 9) 风控：持有 11910 或 9082/9086/11911 的角色补授 9080
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9080
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11910, 9082, 9086, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9080)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9080)
ON CONFLICT DO NOTHING;

-- 10) AI 助手：持有 11920/12081 的角色补授 11930
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11920, 12081)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11930)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11930)
ON CONFLICT DO NOTHING;

-- 11) 公告权限：107 通知公告 + 9150 公告 确保超管/租户管理员/平台管理员拥有（成员不授 107）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM (VALUES (107), (9150)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (107), (9150)) AS m(menu_id)
WHERE r.role_key IN ('admin', 'tenant_admin', 'platform_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 12) 成员角色(5)：旧路由授权保持不动（拍板 Q7-1 / Q5-1）
--     Q7-1：工作台已经能做的会话、记忆、能力中心不在侧栏重复，但旧地址仍可直达；
--     因此不删除成员已有的 11920（会话）/ 11928（记忆）/ 12063（能力中心）及其父 11930。
--     成员侧栏只显示 6 页由前端 memberNav.ts 过滤实现；本迁移也不新增 107 / 12081 等管理页授权。
--     2026-12-28 Q5 更新：11928 已改为租户记忆管理页并由 20261228_memory_menu_split.sql 从成员角色收回；本段为当时口径。

-- 13) 删除被删菜单 12071/12072/11910 的遗留角色绑定
DELETE FROM public.sys_role_menu WHERE menu_id IN (12071, 12072, 11910);

-- 14) 平台管理员角色(8) 照抄超管(1) 此刻全部授权（含新增的 107/6/8 链路）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r
CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id)
ON CONFLICT DO NOTHING;

-- 15) 租户套餐 menu_ids 同步（终审 P1）：剔除被删菜单 12071/12072/11910，
--     按套餐里持有的子页补齐新父节点/祖先，避免新建租户或同步套餐后丢页面或产生孤儿绑定。
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE((
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '6'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['121','122','12074','9060','9066','9069','11940','9067','9068','9096','12073']
    UNION ALL SELECT '12070' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['100','101','102','103','104','105','106','118','123']
    UNION ALL SELECT '2'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['500','501','109','12010','113','117','12001','120']
    UNION ALL SELECT '9180'  WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['9150','9160','9170']
    UNION ALL SELECT '9080'  WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['9081','9085','9007','9091','11900','9082','9086','11911']
    UNION ALL SELECT '11930' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920','12081','11928','12063','11927','11997','11936']
    UNION ALL SELECT '1'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['12075','107','133','131','130','12070','2','9180','100','101','102','103','104','105','106','118','123','500','501','109','12010','113','117','12001','120','9150','9160','9170']
  ) u
  WHERE x <> '' AND x NOT IN ('12071', '12072', '11910')
), '')
WHERE COALESCE(p.menu_ids, '') <> '';

COMMIT;
