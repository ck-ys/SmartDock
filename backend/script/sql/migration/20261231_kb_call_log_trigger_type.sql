-- 2026-12-31 专家包 / 知识库优化 Q1 · kb_call_log 增触发方式列
--   给 public.kb_call_log 增加可空列 trigger_type varchar(16)（无默认值）：
--     SYSTEM=系统先查，TOOL=模型自查；历史行保持 NULL，不回填。
--   CHECK 约束 ck_kb_call_log_trigger_type：只允许 'SYSTEM' / 'TOOL'，NULL 放行。
--   与 baseline/01_schema.sql 同步（deploy/sql/initdb 副本由主代理同步）。
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   kb_call_log 新增列：
--     trigger_type varchar(16)（可空；无默认值；历史数据 NULL）
--       CHECK ck_kb_call_log_trigger_type：trigger_type IS NULL OR trigger_type IN ('SYSTEM', 'TOOL')
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；CHECK 约束在 DO block 内按 pg_constraint 判存在后添加；
--   COMMENT ON 幂等。不插入/更新/删除业务数据，不回填历史行，不删除/不改名/不改既有列类型，
--   不碰白名单历史表。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, character_maximum_length, is_nullable, column_default
--     FROM information_schema.columns
--    WHERE table_schema='public' AND table_name='kb_call_log' AND column_name='trigger_type';
--   SELECT conname, pg_get_constraintdef(oid) AS def
--     FROM pg_constraint
--    WHERE conrelid='public.kb_call_log'::regclass
--      AND conname='ck_kb_call_log_trigger_type';
--   SELECT count(*) AS kb_call_log_rows FROM public.kb_call_log;
--   -- 执行后核对（应为 0 行既有非空错误值；旧行 trigger_type 全为 NULL）：
--   SELECT trigger_type, count(*) AS rows FROM public.kb_call_log GROUP BY trigger_type ORDER BY trigger_type NULLS FIRST;
--
-- 锁影响：ADD COLUMN 可空、无默认值在 PostgreSQL 11+ 为元数据操作、不重写表，毫秒级，但取
--   ACCESS EXCLUSIVE 锁并持有到 COMMIT；ADD CONSTRAINT CHECK 会扫描全表校验既有行（历史行均为 NULL，
--   校验必过）。kb_call_log 是检索账本（保留 90 天，行数通常很小），仍建议低峰窗口执行。
--   事务开头 SET LOCAL lock_timeout = '3s'（与既有迁移同口径）：等锁超过 3 秒直接失败，核实无长事务后重跑。
--
-- 交付后回滚（仅在需要撤销本迁移且已确认可弃用新增列数据后执行）：
--   ALTER TABLE public.kb_call_log DROP CONSTRAINT IF EXISTS ck_kb_call_log_trigger_type;
--   ALTER TABLE public.kb_call_log DROP COLUMN IF EXISTS trigger_type;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. kb_call_log 增触发方式列（可空，无默认值；历史行保持 NULL，不回填）
ALTER TABLE public.kb_call_log
    ADD COLUMN IF NOT EXISTS trigger_type character varying(16);

-- 2. CHECK 约束（按约束名+表判存在；重复执行跳过）：只允许 SYSTEM/TOOL，NULL 放行
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'ck_kb_call_log_trigger_type'
           AND conrelid = 'public.kb_call_log'::regclass
    ) THEN
        ALTER TABLE public.kb_call_log
            ADD CONSTRAINT ck_kb_call_log_trigger_type
            CHECK (trigger_type IS NULL OR trigger_type IN ('SYSTEM', 'TOOL'));
    END IF;
END $$;

-- 3. 中文注释（与 baseline/01_schema.sql 终态一致；重复执行幂等）
COMMENT ON COLUMN public.kb_call_log.trigger_type IS '触发方式：SYSTEM=系统先查，TOOL=模型自查；历史数据 NULL';

COMMIT;
