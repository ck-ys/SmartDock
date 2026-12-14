-- 2026-12-14 平台转向 B5 · 强制改密标记（工单 §2）
--
-- sys_user.pwd_change_required：'1' = 下次登录必须先改密码（首启 owner / 管理员新建或重置的账号），
-- '0' = 正常。老库升级默认 '0'，不锁任何存量账号；出厂默认密码只在登录后软提示（DefaultPasswordDetector）。
-- 与 baseline/01_schema.sql 同步；可重复执行（ADD COLUMN IF NOT EXISTS + 约束按名幂等）。
--
-- 回滚（按需）：ALTER TABLE public.sys_user DROP CONSTRAINT IF EXISTS ck_sys_user_pwd_change_required;
--              ALTER TABLE public.sys_user DROP COLUMN IF EXISTS pwd_change_required;

BEGIN;

ALTER TABLE public.sys_user ADD COLUMN IF NOT EXISTS pwd_change_required character(1) DEFAULT '0'::bpchar NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_user'::regclass AND conname = 'ck_sys_user_pwd_change_required') THEN
        ALTER TABLE ONLY public.sys_user ADD CONSTRAINT ck_sys_user_pwd_change_required
            CHECK (pwd_change_required IN ('0'::bpchar, '1'::bpchar));
    END IF;
END $$;

COMMENT ON COLUMN public.sys_user.pwd_change_required IS '是否必须先改密码：1=首启 owner / 管理员新建或重置的账号，0=正常';

COMMIT;
