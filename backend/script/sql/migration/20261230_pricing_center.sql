-- ============================================================
-- 2026-12-30 定价中心 v1.6（拍板 20261230-credit-pricing-center；0 新表 0 新列）
-- 口径：
--   1) 套餐：旧 LITE/PRO/MAX 与 BOOST99 置 enabled='0'（保留行，不删）；
--      新增 BOOST24/BOOST60/BOOST144 三条 1.2 倍价一次性加油包（2000/5000/12000 积分）。
--   2) 配置种子：sys_config 插入 ai.credit.standard-multiplier = 1.666667
--      （tenant_id='000000'，只取一层不相乘；仅当键不存在时插入，不覆盖已调过的值）。
--   3) 菜单：新增 12084「高级设置」M 可折叠容器（收纳旧页 9060/9069）、
--      12085「定价中心」C、12086「定价管理」F；11940 改名「套餐与加油包」；平台运营(6) 重排。
--   4) 角色/套餐：超管(1)+platform_admin 授 6/12084/12085/12086/11940/11941；
--      持有 9060/9069 的角色补 12084/6；启用 tenant_admin 授 6/11940/11941；
--      sys_tenant_package.menu_ids 含 9060/9069 的补 6/12084，含 11940 的追加 11941。
-- 可重复执行：UPDATE 按主键定位；INSERT 带 WHERE NOT EXISTS / ON CONFLICT DO NOTHING；
--   套餐按 plan_code 唯一键冲突忽略；不 UPDATE ai_config 价格（价格重算由应用触发）。
-- 基线同步：baseline/02_reference.sql 的 20261230_PRICING_CENTER_MENU_START 块（含套餐/配置种子行）、
--           baseline/04_role_menu.sql 末尾的 20261230_PRICING_CENTER_ROLE_MENU_START 块。
-- 锁影响：仅改 ai_credit_plan / sys_config / sys_menu / sys_role_menu / sys_tenant_package
--   五张元数据小表，短事务；建议低峰执行。
-- 逆操作/回滚：见文件末尾注释块（默认注释不执行；上线后若已改过值/套餐请先按备份核对）。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 旧套餐停售（保留行，仅 enabled 翻转；仅首次执行生效，重放不覆盖事后人工上架，P2-9 回修）
UPDATE public.ai_credit_plan SET enabled = '0'
WHERE plan_code IN ('LITE', 'PRO', 'MAX', 'BOOST99')
  AND NOT EXISTS (SELECT 1 FROM public.ai_credit_plan WHERE plan_code = 'BOOST24');

-- 2) 新增 1.2 倍价一次性加油包（2000/5000/12000 积分）
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user)
VALUES (210005, 'BOOST24', 'BOOST', '加油包 2000 积分', 24.00, 2000, 0, 5, 0, '1.2 倍价：一次性 2,000 积分，不受 5 小时窗口限制', '1', CURRENT_TIMESTAMP, 0, NULL, NULL)
ON CONFLICT (plan_code) DO NOTHING;
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user)
VALUES (210006, 'BOOST60', 'BOOST', '加油包 5000 积分', 60.00, 5000, 0, 5, 0, '1.2 倍价：一次性 5,000 积分，不受 5 小时窗口限制', '1', CURRENT_TIMESTAMP, 0, NULL, NULL)
ON CONFLICT (plan_code) DO NOTHING;
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user)
VALUES (210007, 'BOOST144', 'BOOST', '加油包 12000 积分', 144.00, 12000, 0, 5, 0, '1.2 倍价：一次性 12,000 积分，不受 5 小时窗口限制', '1', CURRENT_TIMESTAMP, 0, NULL, NULL)
ON CONFLICT (plan_code) DO NOTHING;

-- 3) 配置种子：定价中心默认倍率（固定 tenant_id='000000'；只取一层不相乘）
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 2126300000000000001, '000000', '定价中心-默认倍率', 'ai.credit.standard-multiplier', '1.666667', 'N', NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '定价中心默认倍率 K（值必须 ≥1）；生效倍率只取一层（模型覆盖 > 厂商覆盖 > 默认），不相乘'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_config WHERE tenant_id = '000000' AND config_key = 'ai.credit.standard-multiplier');

-- 4) 菜单（与 baseline/02_reference.sql 的 20261230_PRICING_CENTER_MENU_START 块严格同步）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12084, '高级设置', 6, 100, '#', 'ParentView', NULL, '1', '0', 'M', '0', '0', '', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：侧栏可折叠分组（高级设置），收纳旧页 9060 AI 模型与钥匙 / 9069 余额兜底策略'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12084);
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12085, '定价中心', 6, 40, 'pricing-center', 'pricing/center', NULL, '1', '0', 'C', '0', '0', 'smartdock:pricing:view', 'price-tag', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：平台管理员定价中心（默认/厂商/模型倍率、成本与套餐运营；租户管理员不可见）'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12085);
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12086, '定价管理', 12085, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:pricing:manage', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：定价中心写权限（保存倍率/成本、套餐上下架与发布）'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12086);
UPDATE public.sys_menu SET parent_id = 12084, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9060;
UPDATE public.sys_menu SET parent_id = 12084, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9069;
UPDATE public.sys_menu SET menu_name = '套餐与加油包', parent_id = 6, order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET parent_id = 6, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 121;
UPDATE public.sys_menu SET parent_id = 6, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET parent_id = 6, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12074;
UPDATE public.sys_menu SET parent_id = 6, order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
UPDATE public.sys_menu SET parent_id = 6, order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9067;
UPDATE public.sys_menu SET parent_id = 6, order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET parent_id = 6, order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;

-- 5) 角色授权（与 baseline/04_role_menu.sql 末尾的 20261230_PRICING_CENTER_ROLE_MENU_START 块严格同步）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM (VALUES (6), (12084), (12085), (12086), (11940), (11941)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (6), (12084), (12085), (12086), (11940), (11941)) AS m(menu_id)
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12084
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9060, 9069)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12084)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12084)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 6
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9060, 9069)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 6)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (6), (11940), (11941)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',6'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') ~ ',(9060|9069),'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,6,%';
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',12084'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') ~ ',(9060|9069),'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,12084,%';
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',11941'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11940,%'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,11941,%';

COMMIT;

-- ============================================================
-- 逆操作（回滚用，默认注释不执行；需要回滚时取消注释后按执行前备份核对）
-- 警告：以下均为示例，不要直接整段复制执行——先按执行前备份快照逐项核对影响行数。
-- 1) 套餐：删除新增 BOOST24/BOOST60/BOOST144 三行；旧 LITE/PRO/MAX/BOOST99 的 enabled
--    不要无条件改回 '1'（会重新上架本已停售的档位），请按执行前备份的 ai_credit_plan 快照恢复，
--    并明确确认 BOOST24/BOOST60/BOOST144 下架后再切换。
-- 2) 配置：删除 ai.credit.standard-multiplier（若上线后已在定价中心改过值，删除前先备份该行）。
-- 3) 菜单：9060/9069 挂回 6（order 40/60）；11940 改回「积分套餐」order 70；
--    121=10 / 122=20 / 12074=30 / 9066=50 / 9067=80 / 9068=90 / 9096=100（2026-12-26 状态）；
--    删除 12084/12085/12086 及其 sys_role_menu 绑定。
-- 4) 角色：收回 tenant_admin 的 11941（按 2026-12-16 Q4-1 口径仅 role 1 与 platform_admin 保留 11941）；
--    12084/12085/12086 授权随菜单删除一并清理。
-- 5) 租户套餐 menu_ids 中本次追加的 11941 无法与原值区分，按执行前备份的 sys_tenant_package 快照恢复。
-- ============================================================
-- BEGIN;
-- SET LOCAL lock_timeout = '3s';
-- -- 1) 套餐回滚（先备份再按快照恢复旧档 enabled；不要盲目无条件 UPDATE enabled='1'）
-- DELETE FROM public.ai_credit_plan WHERE plan_code IN ('BOOST24', 'BOOST60', 'BOOST144');
-- -- UPDATE public.ai_credit_plan p SET enabled = b.enabled
-- -- FROM backup_ai_credit_plan b WHERE p.plan_code = b.plan_code AND p.plan_code IN ('LITE', 'PRO', 'MAX', 'BOOST99');
-- -- 2) 配置回滚
-- DELETE FROM public.sys_config WHERE tenant_id = '000000' AND config_key = 'ai.credit.standard-multiplier';
-- -- 3) 菜单回滚（先搬回旧页，再删新菜单）
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9060;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9069;
-- UPDATE public.sys_menu SET menu_name = '积分套餐', parent_id = 6, order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 121;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12074;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9067;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 100, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
-- DELETE FROM public.sys_role_menu WHERE menu_id IN (12084, 12085, 12086);
-- DELETE FROM public.sys_menu WHERE menu_id IN (12084, 12085, 12086);
-- -- 4) 角色回滚：收回 tenant_admin 的 11941（仅 role 1 / platform_admin 保留）
-- DELETE FROM public.sys_role_menu rm
-- USING public.sys_role r
-- WHERE r.role_id = rm.role_id
--   AND rm.menu_id = 11941
--   AND r.role_id <> 1
--   AND r.role_key <> 'platform_admin';
-- COMMIT;
