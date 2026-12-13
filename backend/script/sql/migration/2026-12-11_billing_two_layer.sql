-- 2026-12-11 计费两层账本（v1.3 拍板回执）
--
-- 背景：把「钱包 / 积分二选一」改成「钱包 = 现金层 + 积分套餐 = 预付费层」两层账本；
-- 扣减顺序：免费额度（本批不做，留位）→ 订阅周池 → 加油包 → 钱包余额（需开启兜底）→ 拦。
-- 本迁移只加存储位与权限，不改存量资金流水；钱包余额不结转、不迁移。
--
-- 可重复执行：
--   * 加列一律 IF NOT EXISTS；
--   * wallet_fallback_enabled 的存量回填只在「首次加列」的 DO 块里执行一次——
--     重跑不会覆盖租户后来自己改的开关值；
--   * 权限用 WHERE NOT EXISTS 幂等插入。

-- ── 1. 两层流水统一关联：两本账加 request_id ──
-- 同一次模型调用如果跨「积分 + 钱包」两层扣，两条流水写同一个 request_id；
-- 对账 job 按 request_id 聚合即可还原一笔调用的完整扣费链。
ALTER TABLE public.ai_credit_ledger
    ADD COLUMN IF NOT EXISTS request_id character varying(128);
ALTER TABLE public.tenant_wallet_ledger
    ADD COLUMN IF NOT EXISTS request_id character varying(128);
-- 自动化运行关联（Q8/Q9）：同一轮自动化可能连续调多次模型，每次调用都有独立
-- request_id；要按「哪条自动化 / 哪次运行」汇总预算与导出，必须再挂一个运行号。
ALTER TABLE public.ai_credit_ledger
    ADD COLUMN IF NOT EXISTS automation_run_id bigint;
ALTER TABLE public.tenant_wallet_ledger
    ADD COLUMN IF NOT EXISTS automation_run_id bigint;

COMMENT ON COLUMN public.ai_credit_ledger.request_id IS
    '一次调用的统一请求号；同一次调用跨积分/钱包两层扣时两本账同值。历史行 NULL=未关联';
COMMENT ON COLUMN public.tenant_wallet_ledger.request_id IS
    '一次调用的统一请求号；与 ai_credit_ledger.request_id 同值即可还原整笔扣费链。历史行 NULL=未关联';
COMMENT ON COLUMN public.ai_credit_ledger.automation_run_id IS
    '自动化运行 id（automation_run.id）；非自动化调用为 NULL。预算汇总/运行导出按此列聚合';
COMMENT ON COLUMN public.tenant_wallet_ledger.automation_run_id IS
    '自动化运行 id；与 ai_credit_ledger.automation_run_id 同值，用于导出「扣费来源」与周预算';

-- ── 2. 钱包兜底开关（Q14=1）：默认关，存量 WALLET 迁移为开 ──
-- 腾讯云口径：资源包耗尽后默认不自动转后付费，必须去控制台主动开通。
-- 本仓同样：新租户默认关；关着时预付费额度用完就拦，不动钱包余额。
-- 存量迁移：consume_mode=WALLET 的租户原本就靠钱包消费，迁为开；
--           CREDIT 租户默认关，避免买套餐的租户被悄悄扣现金。
-- 回填只在首次加列时执行（DO 块内判断列不存在），之后重跑不覆盖租户改过的值。
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'tenant_billing_mode'
          AND column_name = 'wallet_fallback_enabled'
    ) THEN
        ALTER TABLE public.tenant_billing_mode
            ADD COLUMN wallet_fallback_enabled boolean NOT NULL DEFAULT false;
        UPDATE public.tenant_billing_mode
           SET wallet_fallback_enabled = true
         WHERE consume_mode = 'WALLET';
    END IF;
END $$;

COMMENT ON COLUMN public.tenant_billing_mode.wallet_fallback_enabled IS
    '钱包余额兜底开关：true=预付费额度用完后自动扣钱包；false=直接拦。默认 false，存量 WALLET 租户迁移为 true';

-- ── 3. 自动化子预算 + 审批人（Q8=1）──
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS budget_weekly_credits integer;
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS budget_per_run_credits integer;
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS approver_user_id bigint;

COMMENT ON COLUMN public.automation.budget_weekly_credits IS
    '该自动化每周最多消耗积分；NULL=不限（但仍受租户总池约束）';
COMMENT ON COLUMN public.automation.budget_per_run_credits IS
    '该自动化单次运行最多消耗积分；NULL=不限';
COMMENT ON COLUMN public.automation.approver_user_id IS
    '超预算时的审批人用户 ID；NULL=不审批，直接按预算拦截';

-- 审批留痕：超预算不执行，落一行 PENDING_APPROVAL 的运行记录；
-- 审批通过后改 APPROVED/QUEUED，驳回改 REJECTED。运行记录本身仍是一行一次执行。
ALTER TABLE public.automation_run
    ADD COLUMN IF NOT EXISTS approved_by bigint;
ALTER TABLE public.automation_run
    ADD COLUMN IF NOT EXISTS approved_at timestamp without time zone;
ALTER TABLE public.automation_run
    ADD COLUMN IF NOT EXISTS approval_note character varying(300);

COMMENT ON COLUMN public.automation_run.approved_by IS
    '审批人；status=PENDING_APPROVAL 时为空，审批后写入';
COMMENT ON COLUMN public.automation_run.approval_note IS
    '审批意见（通过/驳回原因）';

-- ── 4. 加油包价格 ¥99 → ¥50（Q11=1）──
-- 只改 BOOST99 这一行；订阅三档已签合同不动。只改仍为 99 的行，重跑不覆盖运营后来改的价。
UPDATE public.ai_credit_plan
   SET price_yuan = 50.00
 WHERE plan_code = 'BOOST99'
   AND price_yuan = 99.00;

-- ── 5. 钱包兜底开关按钮 + 充值/兜底权限授予租户管理员（Q7=1 / Q14=1）──
-- 9097 充值：2026-11-25 曾有意不授（直接加余额=平台的钱）；本批拍板改为「租户管理员可给自己充值」，
--   服务端已按登录租户绑定 + 幂等键防重（TenantWalletService#loadAndCheck 归属校验）。
-- 9105 兜底开关：新增按钮权限 smartdock:wallet:fallback，只授租户管理员与平台管理员。
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 9105, '余额兜底开关', 9067, 4, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:wallet:fallback', '#', 103, 1, '2026-12-11 10:00:00', NULL, NULL, '租户级钱包余额兜底开关（默认关）'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9105);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (9097), (9105)) AS m(menu_id)
WHERE r.role_key IN ('admin', 'tenant_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);
