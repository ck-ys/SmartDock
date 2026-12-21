-- 2026-12-20 记忆功能对标 ZCode P0-1：assistant_memory 加结构化记忆卡 5 列
-- （title / summary / why / applies_when / related_ids）
--
-- 背景：记忆从「一段正文」升级为结构化卡片，供模型按清单取用；旧数据按正文前 20 字回填标题。
-- 只加可空、无默认值的列：PostgreSQL 只改目录、不重写表数据，瞬间完成；不改已有正文与其他列。
-- 可重复执行：ADD COLUMN IF NOT EXISTS / 列注释可重复设置 / 回填只补 title 为空的行。
-- 方言：PostgreSQL 17。
-- 影响面预检查（只读）：
--   SELECT column_name, data_type, character_maximum_length, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema='public' AND table_name='assistant_memory'
--      AND column_name IN ('title','summary','why','applies_when','related_ids');
-- 回填影响面（只读）：SELECT count(*) FROM public.assistant_memory WHERE title IS NULL;
--
BEGIN;
SET LOCAL lock_timeout = '3s';
ALTER TABLE public.assistant_memory
  ADD COLUMN IF NOT EXISTS title        character varying(40),
  ADD COLUMN IF NOT EXISTS summary      character varying(80),
  ADD COLUMN IF NOT EXISTS why          character varying(300),
  ADD COLUMN IF NOT EXISTS applies_when character varying(300),
  ADD COLUMN IF NOT EXISTS related_ids  character varying(500);
COMMENT ON COLUMN public.assistant_memory.title        IS '标题（≤40 字；旧数据回填 = 正文前 20 个字）';
COMMENT ON COLUMN public.assistant_memory.summary      IS '一句摘要（≤80 字；每轮带给模型的清单用它）';
COMMENT ON COLUMN public.assistant_memory.why          IS '为什么记（≤300 字）';
COMMENT ON COLUMN public.assistant_memory.applies_when IS '什么时候用（≤300 字）';
COMMENT ON COLUMN public.assistant_memory.related_ids  IS '关联的记忆编号，JSON 数组文本，最多 20 个';
COMMIT;
-- 旧数据回填（不调模型）
UPDATE public.assistant_memory SET title = left(content, 20) WHERE title IS NULL;
-- 回滚 SQL（倒序执行；只回滚代码不回滚列是安全的）：
-- ALTER TABLE public.assistant_memory
--   DROP COLUMN IF EXISTS title, DROP COLUMN IF EXISTS summary, DROP COLUMN IF EXISTS why,
--   DROP COLUMN IF EXISTS applies_when, DROP COLUMN IF EXISTS related_ids;
