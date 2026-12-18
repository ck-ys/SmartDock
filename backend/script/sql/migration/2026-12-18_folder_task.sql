-- 2026-12-18 图标接线板 Q1补-1：assistant_conversation 增加文件夹任务标记列 folder_task
--
-- 背景：左侧「文件夹」区上传本地文件夹时，先建一条正式会话行（is_draft='0'、status='ACTIVE'、
-- folder_task='1'、title=用户确认的名称），随后文件副本传到该 threadId 的会话文件夹。
-- 老数据自动为普通会话（'0'），不改任何已有行；不新增表/索引/约束。
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS / 列注释可重复设置，重复执行不改数据。
-- 方言：PostgreSQL 17。
-- 影响面预检查（只读）：旧库尚无 folder_task 列；执行后复核：
--   SELECT column_name, data_type, character_maximum_length, column_default, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema='public' AND table_name='assistant_conversation' AND column_name='folder_task';
-- 预期：character varying / 1 / '0'::character varying / NO。

BEGIN;

ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS folder_task character varying(1) DEFAULT '0'::character varying NOT NULL;

COMMENT ON COLUMN public.assistant_conversation.folder_task IS '图标接线板 Q1补-1 文件夹任务标记：1=左侧文件夹区上传文件夹建的任务，0=普通会话';

COMMIT;
