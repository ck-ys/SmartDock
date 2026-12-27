-- 2026-12-27 智能体工作台对齐 ZCode · Q8-E 消息回退（append-only superseded_at）DDL：
--   assistant_message 新增 1 列 superseded_at（退出当前对话时间；非空=已被编辑退出，行不物理删）
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_message 新增：
--     superseded_at timestamp without time zone  空=有效消息；非空=历史回放/最新读取/分享均不再返回
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；COMMENT ON 幂等。不删除/不改名/不改既有列类型，
--   存量行保持 NULL（既有消息行为不变）；回退走 UPDATE 标记，不物理删除任何消息。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_message'
--      AND column_name = 'superseded_at';
--   SELECT count(*) AS assistant_message_rows FROM public.assistant_message;
--   -- 执行后复核：预期所有存量行 superseded_at IS NULL
--   SELECT count(*) FILTER (WHERE superseded_at IS NOT NULL) AS superseded_rows,
--          count(*) AS total_rows
--     FROM public.assistant_message;
--
-- 锁影响：PostgreSQL 11+ ADD COLUMN 无 DEFAULT 为元数据级操作、不重写表；仍取
--   ACCESS EXCLUSIVE 锁至 COMMIT。assistant_message 可能较大，SET LOCAL lock_timeout = '3s'
--   等锁超过 3 秒直接失败（可重复执行，重跑即可）。
--
-- 回滚（仅删本迁移新增列；本批不执行）：
--   ALTER TABLE public.assistant_message DROP COLUMN IF EXISTS superseded_at;

BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.assistant_message
    ADD COLUMN IF NOT EXISTS superseded_at timestamp without time zone;

COMMENT ON COLUMN public.assistant_message.superseded_at IS '退出当前对话时间（Q8-E append-only 回退：非空=已被编辑退出，历史回放/最新读取/分享不再返回，行不物理删除）';

COMMIT;
