-- 2026-12-14 平台转向 · B3 计费用量状态（plan §3.4.4「No-Op 不是不记账」）
--
-- 计费模块关着时，用量照记、但不算钱：ai_usage 每行标一个计费状态。
--   BILLED = 计费模块开着，正常扣钱包 / 积分并写流水。存量行默认 BILLED——它们当时是真扣过费的。
--   PAUSED = 计费模块关着，只记用量，不写 tenant_wallet_ledger / ai_credit_ledger。
--   FREE   = 调用方显式声明的免费调用（预留值，v1 没有产生它的路径）。
-- 钱包对账（WalletReconcileJob 检查④）只对 BILLED 行查漏扣：PAUSED 永远不算欠费，
-- 否则计费重开后每晚都会为关闭期间的用量重复告警。
--
-- 与 baseline/01_schema.sql 同步。可重复执行：列 IF NOT EXISTS、约束按名幂等、索引 IF NOT EXISTS。

BEGIN;

ALTER TABLE public.ai_usage
    ADD COLUMN IF NOT EXISTS billing_state character varying(16) DEFAULT 'BILLED'::character varying NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.ai_usage'::regclass AND conname = 'ck_ai_usage_billing_state') THEN
        ALTER TABLE ONLY public.ai_usage
            ADD CONSTRAINT ck_ai_usage_billing_state CHECK (billing_state IN ('BILLED', 'PAUSED', 'FREE'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_ai_usage_billing_state ON public.ai_usage USING btree (billing_state, caller, tenant_id);

COMMENT ON COLUMN public.ai_usage.billing_state IS '计费状态：BILLED 正常扣费 / PAUSED 计费模块关闭（用量照记不扣费） / FREE 显式免费';

COMMIT;
