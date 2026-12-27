-- 2026-12-27 智能体工作台对齐 ZCode · Q6 归档时间 + Q10 已读时间 DDL：
--   assistant_conversation 新增 archived_at（Q6 归档排序 / 恢复清空）与 last_read_at（Q10 未读判定）
--   工单只指定三份 20261227_*.sql，故 Q6 与 Q10 两列合并在本迁移（baseline/01_schema.sql 已同步）。
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_conversation 新增：
--     archived_at timestamp without time zone  归档时间；归档时写当前时间，恢复时清空
--     last_read_at timestamp without time zone 最近已读时间；Q10 未读判定用
--   回填：
--     既有 status='ARCHIVED' 且 archived_at IS NULL 的行回填 COALESCE(update_time, create_time)
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；COMMENT ON 幂等；回填只命中 archived_at IS NULL，
--   重跑不会覆盖已有归档时间。不删除/不改名/不改既有列类型。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_conversation'
--      AND column_name IN ('archived_at', 'last_read_at');
--   SELECT count(*) FILTER (WHERE status = 'ARCHIVED' AND archived_at IS NULL) AS to_backfill,
--          count(*) AS total_rows
--     FROM public.assistant_conversation;
--   -- 执行后复核：预期 to_backfill = 0，且 ARCHIVED 行 archived_at 非空
--   SELECT count(*) FILTER (WHERE status = 'ARCHIVED' AND archived_at IS NULL) AS still_missing,
--          count(*) FILTER (WHERE status = 'ARCHIVED' AND archived_at IS NOT NULL) AS archived_filled
--     FROM public.assistant_conversation;
--
-- 锁影响：PostgreSQL 11+ ADD COLUMN 无 DEFAULT 为元数据级操作；回填 UPDATE 会写存量 ARCHIVED 行，
--   SET LOCAL lock_timeout = '3s' 等锁超过 3 秒直接失败（可重复执行，重跑即可）。
--
-- 回滚（仅删本迁移新增列；本批不执行）：
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS archived_at;
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS last_read_at;

BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS archived_at timestamp without time zone;

ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS last_read_at timestamp without time zone;

-- 存量已归档会话回填归档时间：优先 update_time（最后一次写入时间），缺失回落 create_time
UPDATE public.assistant_conversation
SET archived_at = COALESCE(update_time, create_time)
WHERE status = 'ARCHIVED' AND archived_at IS NULL;

COMMENT ON COLUMN public.assistant_conversation.archived_at IS '归档时间（Q6 归档管理：归档时写入，恢复时清空；按归档时间排序）';
COMMENT ON COLUMN public.assistant_conversation.last_read_at IS '最近已读时间（Q10 未读：最后消息晚于已读时间且最后一轮为后台自动轮次才算未读）';

COMMIT;
