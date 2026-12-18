-- ============================================================
-- 2026-12-16 Q4-1 成本可见性 + 商业化 P0（成本看板默认开 / 充值申请→确认入账 / 钱包状态与对账收紧）
-- 对应基线同步：
--   baseline/01_schema.sql   wallet_payment_order.voucher_no
--   baseline/02_reference.sql  9066 改名改权限 + 12076-12080 权限行
--   baseline/04_role_menu.sql  新权限授权 + 收回租户管理员 9097/11941
-- 全部语句可重复执行。
-- ============================================================

-- ── 1. 充值申请凭证号列 ──
ALTER TABLE public.wallet_payment_order
    ADD COLUMN IF NOT EXISTS voucher_no character varying(64);
COMMENT ON COLUMN public.wallet_payment_order.voucher_no IS
    'Q4-1：充值申请付款凭证号（转账回单号或流水号，最多 64 字）';

-- ── 2. 成本看板页面 9066：改名 + 本人查看权限（默认所有登录角色可见） ──
UPDATE public.sys_menu
   SET menu_name = '用量与成本',
       perms = 'smartdock:usage:view',
       remark = 'Q4-1 成本看板：默认所有登录用户可见；普通成员只看本人，租户管理员看本租户，平台管理员可切租户',
       update_time = CURRENT_TIMESTAMP
 WHERE menu_id = 9066;

-- ── 3. 新权限行（12076-12080）：可重复执行（按 menu_id upsert） ──
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12076, '本人用量与成本', 9066, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:view', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：普通成员查看本人今日/本月概览与按人汇总（仅本人）'),
  (12077, '本租户用量与成本', 9066, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:tenant', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：租户管理员/owner 查看本租户按人汇总与明细/分析'),
  (12078, '平台用量与成本', 9066, 3, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:platform', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：平台管理员按选中租户查看用量与成本'),
  (12079, '充值申请', 9096, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:payment-order:add', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：提交充值申请（金额+凭证，仅创建 PENDING 订单等待确认）'),
  (12080, '充值确认入账', 9096, 3, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:payment-order:confirm', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：仅 owner/平台管理员确认充值订单入账（PENDING→PAID 幂等一次）')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- ── 4. 成本看板默认所有人可见：9066 + 12076 + 祖先链 12071/6/1 给所有有效角色 ──
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (9066), (12076), (12071), (6), (1)) AS m(menu_id)
WHERE r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- ── 5. 租户管理员/owner/平台管理员 + 自定义 admin：本租户查看 12077 + 充值申请 12079 + 充值订单页 9096 ──
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12077), (12079), (9096), (12072), (6), (1)) AS m(menu_id)
WHERE (r.role_id = 1 OR r.role_key IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin'))
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- ── 6. 平台管理员/超管专属：平台跨租户查看 12078 + 充值确认入账 12080 ──
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12078), (12080)) AS m(menu_id)
WHERE (r.role_id = 1 OR r.role_key IN ('superadmin', 'platform_admin'))
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- ── 7. 商业化 P0-1 收回：除超管(角色 1)与平台管理员(role_key=platform_admin)外，
--      所有角色（含 tenant_admin / admin）收回 9097 钱包充值（直接加余额）与
--      11941 积分订阅与加油包（直接买套餐）──
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id IN (9097, 11941)
  AND r.role_id <> 1
  AND r.role_key <> 'platform_admin';
