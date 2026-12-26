-- 2026-12-26 设置页「回答偏好」（2026-12-25 智能体工作台体验板 顺手必修 6）DDL：
--   assistant_user_pref 新增 1 列 answer_preference（用户自填的回答风格/格式偏好，最多 200 字）
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_user_pref 新增：
--     answer_preference varchar(200) NOT NULL DEFAULT ''  空串=默认风格；写进主助手系统提示词
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；COMMENT ON 幂等。不删除/不改名/不改既有列类型，
--   不回填存量行（存量行默认空串，行为与升级前一致）。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, character_maximum_length, is_nullable, column_default
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_user_pref'
--      AND column_name = 'answer_preference';
--   SELECT count(*) AS user_pref_rows FROM public.assistant_user_pref;
--   -- 执行后复核：预期所有存量行 answer_preference = ''
--   SELECT count(*) FILTER (WHERE answer_preference <> '') AS pref_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_user_pref;
--
-- 锁影响：PostgreSQL 11+ ADD COLUMN 带常量 DEFAULT 为元数据级操作、不重写表；仍取
--   ACCESS EXCLUSIVE 锁至 COMMIT，该表行数很少，无低峰窗口要求。SET LOCAL lock_timeout = '3s'
--   等锁超过 3 秒直接失败（可重复执行，重跑即可）。
--
-- 回滚（仅删本迁移新增对象；本批不执行）：
--   ALTER TABLE public.assistant_user_pref DROP COLUMN IF EXISTS answer_preference;

BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.assistant_user_pref
    ADD COLUMN IF NOT EXISTS answer_preference character varying(200) DEFAULT '' NOT NULL;

COMMENT ON COLUMN public.assistant_user_pref.answer_preference IS '回答偏好：用户自填的风格/格式说明（最多 200 字，空串=默认风格），写进主助手系统提示词';

COMMIT;
