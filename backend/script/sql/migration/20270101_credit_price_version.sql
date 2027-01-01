-- 与 01_schema.sql 同步。历史免费没有可核验的来源，保持版本 0、自动免费版本为空。
-- 加列需要排他锁，等待超过 3 秒则退出，待长事务结束后可重跑。回退旧应用时保留两列。
BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.ai_config
    ADD COLUMN IF NOT EXISTS credit_price_version bigint DEFAULT 0 NOT NULL,
    ADD COLUMN IF NOT EXISTS credit_auto_free_version bigint;

COMMENT ON COLUMN public.ai_config.credit_price_version IS '积分价写入版本，含同值手工保存，0 表示存量未标记';
COMMENT ON COLUMN public.ai_config.credit_auto_free_version IS '零成本自动免费时的价格版本，仅与当前正版本一致才允许恢复收费';

COMMIT;
