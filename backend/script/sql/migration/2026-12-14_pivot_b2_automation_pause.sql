-- 2026-12-14 平台转向 B2 · 自动化引用了已关模块时暂停（工单 B2 §3，门禁 #26）
--
-- used_modules：这条自动化实际用过的业务模块（逗号分隔；NULL=还没用过）。
-- paused_by_module：因为哪个模块关闭而暂停（NULL=没有暂停）；模块重开后由扫描器自动清空。
-- 与 baseline/01_schema.sql 同步；可重复执行（ADD COLUMN IF NOT EXISTS）。
--
-- 回滚（按需）：ALTER TABLE public.automation DROP COLUMN IF EXISTS used_modules;
--              ALTER TABLE public.automation DROP COLUMN IF EXISTS paused_by_module;

BEGIN;

ALTER TABLE public.automation ADD COLUMN IF NOT EXISTS used_modules character varying(120);
ALTER TABLE public.automation ADD COLUMN IF NOT EXISTS paused_by_module character varying(32);

COMMENT ON COLUMN public.automation.used_modules IS '实际用过的业务模块（逗号分隔；空=还没用过）';
COMMENT ON COLUMN public.automation.paused_by_module IS '因该业务模块关闭而暂停（空=未暂停）';

COMMIT;
