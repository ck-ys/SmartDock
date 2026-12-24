-- 2026-12-22 专家模式二期 DDL：assistant_subagent_def 新增专家自定义图标列 icon
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_subagent_def 新增 1 列：
--     icon varchar(64)  专家自定义图标（表情或 lucide:<name>；NULL=回落色块+名字首字）
--     + 列注释（COMMENT ON COLUMN 幂等）
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；COMMENT ON 幂等。不删除/不改名/不改既有列类型，
--   不加 NOT NULL/DEFAULT，不回填存量行（存量行 icon 保持 NULL，即回落色块+名字首字）。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   -- 1) 新列应尚不存在（已升级库：列已存在，属正常幂等）
--   SELECT column_name, data_type, character_maximum_length, is_nullable, column_default
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_subagent_def'
--      AND column_name = 'icon';
--   -- 2) 既有子智能体定义行数（本迁移不改任何业务列；新增列生效后这些行 icon 均为 NULL）
--   SELECT count(*) AS subagent_def_rows FROM public.assistant_subagent_def;
--   -- 3) 执行后复核：预期所有存量行 icon IS NULL
--   SELECT count(*) FILTER (WHERE icon IS NOT NULL) AS icon_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_subagent_def;
--
-- 锁影响：ADD COLUMN 可空无默认值（PostgreSQL 11+ 元数据操作，不重写表）本身毫秒级；
--   但 ALTER TABLE ... ADD COLUMN 取 ACCESS EXCLUSIVE 锁并持有到 COMMIT，期间
--   assistant_subagent_def 的读写会排队。该表行数很少，无低峰窗口要求。
--   事务开头 SET LOCAL lock_timeout = '3s'（与 20261221_expert_autoread.sql 同口径）：
--   等锁超过 3 秒直接失败，不会让后续读写一直排队；失败了先确认没有长事务占着表，再重跑（可重复执行）。
--
-- 回滚（仅删本迁移新增对象；本批不执行。删列会丢失专家自定义图标，确认不需要后再删）：
--   ALTER TABLE public.assistant_subagent_def DROP COLUMN IF EXISTS icon;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. assistant_subagent_def 增 icon 列（可空；NULL=回落色块+名字首字）
ALTER TABLE public.assistant_subagent_def
    ADD COLUMN IF NOT EXISTS icon character varying(64);

-- 2. 列注释（重复执行幂等）
COMMENT ON COLUMN public.assistant_subagent_def.icon IS '专家自定义图标：表情或 lucide:<name>；NULL=回落色块+名字首字';

COMMIT;
