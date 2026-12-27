-- 2026-12-27 Q5（智能体工作台对齐 ZCode）自动化调度补间隔 DDL：
--   automation 新增 2 列 + 放宽日程类型约束：
--     schedule_interval     integer  「每 N」的 N（1–200）；仅间隔类型有值，每天 / 每周 / 内置为 NULL
--     schedule_anchor_date  date     天 / 周 / 月 / 年的节奏锚点日（新建 = 当天；改了调度 = 改的那天）；
--                                     分钟 / 小时是固定格子、每天 / 每周 / 内置不用，均为 NULL
--   ck_automation_schedule 放宽为 DAILY / WEEKLY / BUILTIN + MINUTE / HOUR / DAY / WEEK / MONTH / YEAR，
--     并要求间隔类型必须带 1–200 的间隔（应用层已校验，这里兜底：写不进「算不出下次」的行）。
--
-- 覆盖清单（与 baseline/01_schema.sql 同步；deploy/sql/initdb 由 DeploySqlSyncTest 钉着）：
--   automation 新增：schedule_interval integer、schedule_anchor_date date
--   automation 约束：ck_automation_schedule 删旧建新（同名）
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；约束 DROP IF EXISTS 后 ADD。不删除/不改名/不改既有列类型，
--   不回填存量行（存量行都是 DAILY / WEEKLY / BUILTIN，升级后行为与升级前一致）。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'automation' AND column_name LIKE 'schedule%'
--    ORDER BY ordinal_position;
--   SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_automation_schedule';
--   -- 存量行的类型分布：预期只有 DAILY / WEEKLY / BUILTIN，否则新约束建不起来
--   SELECT schedule_type, count(*) FROM public.automation GROUP BY 1;
--   SELECT count(*) AS automation_rows FROM public.automation;
--   -- 执行后复核：预期两列已存在、约束定义含 'MINUTE'、行数不变
--
-- 锁影响：ADD COLUMN（无 DEFAULT）与 ADD CONSTRAINT 校验存量行都取 ACCESS EXCLUSIVE 锁至 COMMIT；
--   automation 表行数很小（每人最多 5 条 + 每租户 1 条内置），无低峰窗口要求。
--   SET LOCAL lock_timeout = '3s'：等锁超过 3 秒直接失败（可重复执行，重跑即可）。
--
-- 回滚（仅删本迁移新增对象；回滚前先把间隔类型的行改回每天或停用，否则旧约束建不回去）：
--   ALTER TABLE public.automation DROP CONSTRAINT IF EXISTS ck_automation_schedule;
--   ALTER TABLE public.automation ADD CONSTRAINT ck_automation_schedule
--     CHECK (((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying])::text[])));
--   ALTER TABLE public.automation DROP COLUMN IF EXISTS schedule_anchor_date;
--   ALTER TABLE public.automation DROP COLUMN IF EXISTS schedule_interval;

BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS schedule_interval integer;
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS schedule_anchor_date date;

ALTER TABLE public.automation
    DROP CONSTRAINT IF EXISTS ck_automation_schedule;
ALTER TABLE public.automation
    ADD CONSTRAINT ck_automation_schedule CHECK (
        ((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying, 'MINUTE'::character varying, 'HOUR'::character varying, 'DAY'::character varying, 'WEEK'::character varying, 'MONTH'::character varying, 'YEAR'::character varying])::text[]))
        AND (
            ((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying])::text[]))
            OR (schedule_interval IS NOT NULL AND schedule_interval >= 1 AND schedule_interval <= 200)
        )
    );

COMMENT ON COLUMN public.automation.schedule_interval IS '「每 N」的 N（1–200）：仅间隔类型 MINUTE/HOUR/DAY/WEEK/MONTH/YEAR 有值，每天/每周/内置为 NULL';
COMMENT ON COLUMN public.automation.schedule_anchor_date IS '天/周/月/年间隔的节奏锚点日（新建=当天；改了调度=改的那天）；分钟/小时是固定格子，每天/每周/内置不用，均为 NULL';

COMMIT;
