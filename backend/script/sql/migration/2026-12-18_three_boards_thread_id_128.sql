-- 2026-12-18 三张板并行·大批次 1 回修：两张新表 thread_id 放宽到 varchar(128)
--
-- 背景：assistant_blocked_capability / assistant_workspace_trash 初版把 thread_id 定为 varchar(64)，
-- 与既有会话及 9 张助手表的 varchar(128) 不一致；ConversationDraftService 明确接受最长 128 字的
-- threadId，65–128 字的合法会话在回收站删除/被挡能力登记 INSERT 时会因超长失败（删除回滚放回、登记丢失）。
--
-- 可重复执行：把两列放宽到 128；已是 128 时重复执行不改数据（仍会执行 ALTER 语句），不改索引/约束。
-- 方言：PostgreSQL 17。只加宽列，不修改/删除任何已有表或存量数据。
-- 影响面预检查（只读）：旧库两表当前列宽为 64，新装库（基线已更新）已是 128。
--   SELECT table_name, character_maximum_length FROM information_schema.columns
--    WHERE table_schema='public' AND column_name='thread_id'
--      AND table_name IN ('assistant_blocked_capability','assistant_workspace_trash');
-- 预期：旧库两行均为 64、执行后复核为 128；新装库两行已是 128（重复执行不改数据，仍会发出 ALTER）。

BEGIN;

ALTER TABLE public.assistant_blocked_capability
    ALTER COLUMN thread_id TYPE character varying(128);
ALTER TABLE public.assistant_workspace_trash
    ALTER COLUMN thread_id TYPE character varying(128);

COMMIT;
