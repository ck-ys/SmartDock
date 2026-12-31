-- 2026-12-31 Q4：assistant_run_issue.code 新增原因码 quota_daily（当天/免费额度用完）
-- 可重复执行；只改 CHECK 约束，不触碰存量数据。
-- 执行前预检：SELECT DISTINCT code FROM assistant_run_issue;
-- 回滚：删除新码前先确认没有 quota_daily 行；再恢复旧 CHECK（旧六码）。
BEGIN;
SET LOCAL lock_timeout = '3s';
ALTER TABLE IF EXISTS public.assistant_run_issue DROP CONSTRAINT IF EXISTS ck_asst_issue_code;
ALTER TABLE IF EXISTS public.assistant_run_issue
    ADD CONSTRAINT ck_asst_issue_code
    CHECK (code::text = ANY (ARRAY['empty','rate','quota','quota_daily','timeout','auth','other']::text[]));
COMMIT;
