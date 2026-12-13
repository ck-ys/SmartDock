-- 2026-12-14 平台转向 B2 · 技能跟模块开关（工单 B2 §5）
--
-- assistant_skill 增加 module_key：core=核心恒可见；mission 等五个业务模块关着时，
-- 该技能不列出、不注入、不能自取（工具体执行面另有模块闸，技能不绕过工具闸）。
-- 与 baseline/01_schema.sql 同步；可重复执行（列 IF NOT EXISTS，约束按名判存在）。
--
-- 回滚（按需）：ALTER TABLE public.assistant_skill DROP CONSTRAINT IF EXISTS ck_assistant_skill_module_key;
--              ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS module_key;

BEGIN;

ALTER TABLE public.assistant_skill
    ADD COLUMN IF NOT EXISTS module_key character varying(32) DEFAULT 'core'::character varying NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'ck_assistant_skill_module_key'
          AND conrelid = 'public.assistant_skill'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill
            ADD CONSTRAINT ck_assistant_skill_module_key
            CHECK (module_key IN ('core', 'profile', 'billing', 'risk', 'mission', 'file_security'));
    END IF;
END $$;

COMMIT;
