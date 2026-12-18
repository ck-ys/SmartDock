-- ============================================================
-- 2026-12-16 Q5-1 邀请成员：sys_user_invite
-- 只存令牌 SHA-256 hex（不存明文），24 小时过期（DB 时钟），单次原子消费。
-- 可重复执行（IF NOT EXISTS / COMMENT 幂等）。
-- ============================================================

CREATE TABLE IF NOT EXISTS public.sys_user_invite (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    token_hash character(64) NOT NULL,
    inviter_user_id bigint NOT NULL,
    role_id bigint NOT NULL,
    expire_at timestamp(6) without time zone NOT NULL,
    used_at timestamp(6) without time zone,
    used_by_user_id bigint,
    revoked_at timestamp(6) without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT ''::character varying,
    CONSTRAINT pk_sys_user_invite PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_sys_user_invite_token_hash
    ON public.sys_user_invite USING btree (token_hash);

CREATE INDEX IF NOT EXISTS idx_sys_user_invite_tenant_created
    ON public.sys_user_invite USING btree (tenant_id, create_time);

CREATE INDEX IF NOT EXISTS idx_sys_user_invite_expire_at
    ON public.sys_user_invite USING btree (expire_at);

COMMENT ON TABLE public.sys_user_invite IS '成员邀请（Q5-1）：token 只存 SHA-256 哈希，24 小时过期，原子消费一次';
COMMENT ON COLUMN public.sys_user_invite.token_hash IS '邀请令牌的 SHA-256 hex（64 位），明文只在创建响应返回一次';
COMMENT ON COLUMN public.sys_user_invite.expire_at IS '过期时间（DB 时钟 clock_timestamp() 为准）';
COMMENT ON COLUMN public.sys_user_invite.used_at IS '被消费时间；非空后不可再用';
COMMENT ON COLUMN public.sys_user_invite.revoked_at IS '撤销时间；仅未使用未过期的邀请可撤销';
