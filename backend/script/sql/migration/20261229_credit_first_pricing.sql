-- ============================================================
-- 2026-12-29 积分优先定价（拍板 20261229-credit-pricing-board v2.0 方案 A）
-- 独立积分价目：不填人民币单价也能在积分模式下按积分价选模型/扣分；
-- 老模型未填积分价时继续按旧人民币价换算兜底（1 元 = 100 积分）。
-- 可重复执行：ADD COLUMN IF NOT EXISTS + COMMENT；不回填旧数据。
-- 回滚：DROP COLUMN IF EXISTS 五个新列（旧逻辑不读取这些列，可直接回退）
-- ============================================================

BEGIN;

ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_pricing_mode character varying(16);
ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_input_per_million numeric(14,6);
ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_cached_input_per_million numeric(14,6);
ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_output_per_million numeric(14,6);
ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_per_call numeric(12,4);

COMMENT ON COLUMN public.ai_config.credit_pricing_mode IS '积分定价方式：TOKEN=按量（每百万 token 积分）/ PER_CALL=按次积分 / FREE=免费；空=未填，按旧人民币价换算';
COMMENT ON COLUMN public.ai_config.credit_input_per_million IS '按量积分价：输入 每百万 token 扣多少积分（credit_pricing_mode=TOKEN 时必填）';
COMMENT ON COLUMN public.ai_config.credit_cached_input_per_million IS '按量积分价：缓存输入 每百万 token 扣多少积分（可空，空则同输入价）';
COMMENT ON COLUMN public.ai_config.credit_output_per_million IS '按量积分价：输出 每百万 token 扣多少积分（credit_pricing_mode=TOKEN 时必填）';
COMMENT ON COLUMN public.ai_config.credit_per_call IS '按次积分价：每次调用扣多少积分（credit_pricing_mode=PER_CALL 时必填）';

COMMIT;
