-- ============================================================
-- 2026-12-31 定价优化（拍板 20261231-pricing-optimization v4.0；Q2-3 / Q4-1）
-- 用途与执行顺序（两段事务：第一段 DDL 立即提交释放表锁，第二段只做回填）：
--   1) 旧三档保持停售（LITE / PRO / MAX 置 enabled='0'，只改状态不删行；带 NOT EXISTS 守卫，重跑不覆盖事后人工上架）；
--   2) 上架三档 4 周订阅套餐 LITE4 / PRO4 / MAX4（enabled='1'）；
--   3) ai_credit_ledger 新增 expires_at（timestamptz，仅 BOOST 行有值）；
--   4) ai_config 三个积分价列由 numeric(14,6) 加宽到 numeric(25,6)（对齐 D10 校验允许的 long 范围）；
--   5) 更新日志 v1.21.0 草稿条目（status='0'，publish_time 留空，发布由部署时执行）。
--   6) 历史 BOOST 行回填 expires_at = 发放时间 + 12 个月（只补 NULL；按 Asia/Shanghai 墙上时间解释）；
--   依赖：20261230_pricing_center.sql（定价中心菜单与加油包三档）已执行；
--   本文件按文件名日期排在 20261230 之后，与 baseline/01_schema.sql、02_reference.sql 终态一致。
-- 可重复执行（幂等依据）：
--   旧档停售 UPDATE：带 enabled <> '0' 且 NOT EXISTS(LITE4)，首次执行后重跑 0 行、不覆盖事后人工上架；
--   套餐 INSERT：plan_code 唯一约束 ai_credit_plan_code_uk + ON CONFLICT (plan_code) DO NOTHING；
--   加列：ADD COLUMN IF NOT EXISTS；
--   列宽：ALTER COLUMN TYPE numeric(25,6) 重复执行无副作用；
--   回填 UPDATE：条件 biz_type='BOOST' AND expires_at IS NULL AND create_time IS NOT NULL，只补空值，第二遍 0 行；
--   更新日志 INSERT：version 部分唯一索引 + ON CONFLICT (version) WHERE del_flag='0' DO NOTHING。
-- 锁影响：ai_credit_plan 为小表；ai_credit_ledger 加列为元数据操作（可空无默认），
--   但 ACCESS EXCLUSIVE 表锁持有到本段事务 COMMIT，故第一段只做 DDL 并立即提交、回填单独一段事务，
--   不在同一事务里拖长表锁。回填按 biz_type 过滤用不上 (tenant_id, biz_type, create_time) 索引前缀
--   （该索引首列是 tenant_id），大表会全表扫描，请低峰执行；执行前先跑文件末尾只读影响面查询核对行数
--   （2026-12-31 正式库 ai_credit_ledger 无 BOOST 行，回填 0 行）。
--   回填时间口径：create_time 是 Asia/Shanghai 墙上时间（timestamp without time zone），
--   用 (create_time + interval '12 months') AT TIME ZONE 'Asia/Shanghai' 显式解释，不依赖数据库会话 TimeZone；
--   create_time 为空的历史行无法推算发放日，保持 expires_at NULL（按旧数据不过期处理，不追溯作废）。
-- 基线同步：baseline/01_schema.sql（ai_credit_ledger.expires_at、ai_config 积分价列 numeric(25,6)）、
--           baseline/02_reference.sql（210101/210102/210103 三条套餐 INSERT）。
-- 回滚：见文件末尾注释块（默认注释不执行）。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 旧三档保持停售（保留行，不删；带守卫：LITE4 已存在说明本迁移已执行过，重跑不覆盖事后人工上架）
UPDATE public.ai_credit_plan
   SET enabled = '0'
 WHERE plan_code IN ('LITE', 'PRO', 'MAX')
   AND enabled <> '0'
   AND NOT EXISTS (SELECT 1 FROM public.ai_credit_plan WHERE plan_code = 'LITE4');

-- 2) 新三档 4 周订阅套餐（id 固定可读，避开旧订阅 210001-210003 与加油包 210004-210007）
INSERT INTO public.ai_credit_plan
    (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours,
     duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily,
     total_credits, suggested_daily_credit_per_user)
VALUES
    (210101, 'LITE4', 'SUBSCRIBE', '轻量版 · 4 周', 40.00, 1000, 200, 5, 4,
     '4 周套餐：每周 1,000 积分（共 4,000），5 小时内最多用 200', '1', '2026-12-31 00:00:00', 50, 4000, 50),
    (210102, 'PRO4', 'SUBSCRIBE', '标准版 · 4 周', 200.00, 5000, 1000, 5, 4,
     '4 周套餐：每周 5,000 积分（共 20,000），5 小时内最多用 1,000，每人每天联网搜索 150 次', '1', '2026-12-31 00:00:00', 150, 20000, 225),
    (210103, 'MAX4', 'SUBSCRIBE', '旗舰版 · 4 周', 680.00, 17000, 3400, 5, 4,
     '4 周套餐：每周 17,000 积分（共 68,000），5 小时内最多用 3,400，每人每天联网搜索 400 次', '1', '2026-12-31 00:00:00', 400, 68000, 900)
ON CONFLICT (plan_code) DO NOTHING;

-- 3) 加油包到期字段（timestamptz NULL；DEDUCT 行恒 NULL）
ALTER TABLE public.ai_credit_ledger ADD COLUMN IF NOT EXISTS expires_at timestamptz;
COMMENT ON COLUMN public.ai_credit_ledger.expires_at IS '积分到期时间（仅 BOOST 加油包发放行有值=发放时间+12个月；DEDUCT 行恒 NULL）';

-- 4) 积分价列加宽（D10：校验允许成本 ≤ 1e6、倍率 ≤ 1000，积分价可超 numeric(14,6) 上限约 1e8；
--    numeric(25,6) 有 19 位整数，容得下 long 范围，写库不再溢出；ai_config 为小表）
ALTER TABLE public.ai_config ALTER COLUMN credit_input_per_million TYPE numeric(25,6);
ALTER TABLE public.ai_config ALTER COLUMN credit_cached_input_per_million TYPE numeric(25,6);
ALTER TABLE public.ai_config ALTER COLUMN credit_output_per_million TYPE numeric(25,6);

-- 5) 更新日志草稿（v1.21.0；正式库已发布最新为 v1.20.1，草稿版本号不得倒挂；status='0'，不写 publish_time）
INSERT INTO public.dcs_changelog
    (log_id, version, title, items, target_tenants, status, publish_time,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
VALUES
    (2026123112000000001,
     'v1.21.0',
     '定价优化：到期说明、套餐上架、缺成本阻断、加油包有效期',
     '[{"type":"new","text":"上架三档 4 周套餐：轻量版 40 元（4,000 积分）、标准版 200 元（20,000 积分）、旗舰版 680 元（68,000 积分）；旧三档套餐保持停售。"},{"type":"optimize","text":"到期规则说清楚：套餐到期后停止发放套餐积分，如需继续请续费或自行开启「自动扣余额」；到期前 14 / 7 / 1 天各提醒一次，不再和额度用尽混在一起。"},{"type":"new","text":"调整倍率或成本前会先检查在售模型成本，缺成本价且未标免费时阻止保存并列出缺失清单；手动发布时同样校验，缺成本的模型不会被覆盖。"}]'::text,
     '["000000"]'::text,
     '0',
     NULL,
     NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '0')
ON CONFLICT (version) WHERE del_flag = '0' DO NOTHING;

COMMIT;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 6) 历史 BOOST 行回填（第二段事务，避免与上面的 DDL 同事务拖长表锁；只补 NULL；
--    create_time 按 Asia/Shanghai 墙上时间解释，不依赖会话 TimeZone；create_time 为空的行保持 NULL）
UPDATE public.ai_credit_ledger
   SET expires_at = (create_time + interval '12 months') AT TIME ZONE 'Asia/Shanghai'
 WHERE biz_type = 'BOOST'
   AND expires_at IS NULL
   AND create_time IS NOT NULL;

COMMIT;

-- ============================================================
-- 执行前影响面只读查询（不强求执行，人工核对用）：
--   SELECT plan_code, kind, enabled FROM public.ai_credit_plan
--    WHERE plan_code IN ('LITE4','PRO4','MAX4','LITE','PRO','MAX') ORDER BY plan_code;
--   SELECT count(*) AS boost_rows_to_backfill FROM public.ai_credit_ledger
--    WHERE biz_type = 'BOOST' AND expires_at IS NULL;
--    注：加列前第二条会报列不存在，先跑第一条与 ledger 表结构检查。
--   SELECT version, status FROM public.dcs_changelog WHERE version = 'v1.21.0';
-- ============================================================
-- 回滚（默认注释不执行；先按执行前备份核对影响行数）：
-- BEGIN;
-- SET LOCAL lock_timeout = '3s';
-- -- 仅当没有订阅引用新三档时删除：SELECT count(*) FROM ai_credit_subscription WHERE plan_code IN ('LITE4','PRO4','MAX4');
-- DELETE FROM public.ai_credit_plan WHERE plan_code IN ('LITE4', 'PRO4', 'MAX4');
-- -- 旧三档 enabled 不要盲目改回 '1'：按执行前备份的 ai_credit_plan 行恢复。
-- -- 加油包有效期回滚（会丢已发/已回填的到期时间，先确认业务可接受）；
-- -- 应用回退后再执行：
-- -- ALTER TABLE public.ai_credit_ledger DROP COLUMN IF EXISTS expires_at;
-- DELETE FROM public.dcs_changelog WHERE log_id = 2026123112000000001 AND version = 'v1.21.0';
-- COMMIT;
-- ============================================================
