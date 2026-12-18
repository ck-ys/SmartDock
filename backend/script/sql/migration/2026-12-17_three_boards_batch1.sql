-- 2026-12-17 三张板并行·大批次 1：被挡能力登记 + 会话文件回收站
--
-- 覆盖清单：
--   assistant_blocked_capability 新表（被挡说明卡记一笔：模型工具 report_blocked_capability / 用户点「我需要这个能力」）
--     + 索引 (tenant_id, create_time) / (user_id, create_time) / (thread_id, create_time)
--   assistant_workspace_trash 新表（会话文件回收站元数据：软删除台账，30 天过期由 WorkspaceJanitor 清理）
--     + UNIQUE (trash_key) / 索引 (tenant_id, user_id, thread_id) / 索引 (expires_at)
--
-- 与 baseline/01_schema.sql 同步；可重复执行（建表/索引 IF NOT EXISTS，主键约束按 pg_constraint 判存在，COMMENT 幂等）。
-- 方言：PostgreSQL 17。不修改/删除任何已有表或存量行，不新增菜单/权限。
-- 两表均带显式 tenant_id 归属查询条件，不依赖租户插件注入；回收站文件不计入会话配额。
--
-- 影响面预检查（只读；新表应为 NULL / 0 行）：
--   SELECT to_regclass('public.assistant_blocked_capability') AS blocked,
--          to_regclass('public.assistant_workspace_trash') AS trash;
--   SELECT count(*) FROM public.assistant_blocked_capability;
--   SELECT count(*) FROM public.assistant_workspace_trash;
-- 预期：新库两表均 NULL；存量库若已有同名表则不改其结构，只补缺失索引与注释。
-- 锁影响：只新建空表与其索引，不锁任何存量表，毫秒级；无低峰窗口要求。
--
-- 回滚（仅删本迁移新建的两张表；本批不执行。删前确认回收站无待恢复记录）：
--   DROP TABLE IF EXISTS public.assistant_workspace_trash;
--   DROP TABLE IF EXISTS public.assistant_blocked_capability;

BEGIN;

-- 1. 被挡能力登记（state：A=运行环境未开启 / B=已开启但检测未通过；source：tool=模型登记 / button=用户点击）
CREATE TABLE IF NOT EXISTS public.assistant_blocked_capability (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128),
    need_text character varying(500) NOT NULL,
    state character varying(8) NOT NULL,
    source character varying(16) NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_blocked_capability_pk'
          AND conrelid = 'public.assistant_blocked_capability'::regclass
    ) THEN
        ALTER TABLE public.assistant_blocked_capability
            ADD CONSTRAINT assistant_blocked_capability_pk PRIMARY KEY (id);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_asst_blocked_capability_tenant_time
    ON public.assistant_blocked_capability USING btree (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_blocked_capability_user_time
    ON public.assistant_blocked_capability USING btree (user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_blocked_capability_thread_time
    ON public.assistant_blocked_capability USING btree (thread_id, create_time);

COMMENT ON TABLE public.assistant_blocked_capability IS '被挡能力登记：模型/用户登记「这项用不了」，供管理员按租户/日期统计';
COMMENT ON COLUMN public.assistant_blocked_capability.need_text IS '用户想做的事一句话摘要（模型填写，工具侧限 200 字；列宽 500 留余量）';
COMMENT ON COLUMN public.assistant_blocked_capability.state IS '挡在哪一档：A=运行环境未开启，B=已开启但检测未通过';
COMMENT ON COLUMN public.assistant_blocked_capability.source IS '登记来源：tool=模型工具 report_blocked_capability，button=用户点「我需要这个能力」';

-- 2. 会话文件回收站元数据（trash_key 即接口 trashId，UUID；expires_at = deleted_at + 30 天）
CREATE TABLE IF NOT EXISTS public.assistant_workspace_trash (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128) NOT NULL,
    trash_key character varying(64) NOT NULL,
    original_path character varying(512) NOT NULL,
    name character varying(255) NOT NULL,
    is_dir boolean DEFAULT FALSE NOT NULL,
    size_bytes bigint DEFAULT 0 NOT NULL,
    deleted_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at timestamp without time zone NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_workspace_trash_pk'
          AND conrelid = 'public.assistant_workspace_trash'::regclass
    ) THEN
        ALTER TABLE public.assistant_workspace_trash
            ADD CONSTRAINT assistant_workspace_trash_pk PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_workspace_trash_key
    ON public.assistant_workspace_trash USING btree (trash_key);
CREATE INDEX IF NOT EXISTS idx_asst_workspace_trash_owner
    ON public.assistant_workspace_trash USING btree (tenant_id, user_id, thread_id);
CREATE INDEX IF NOT EXISTS idx_asst_workspace_trash_expires
    ON public.assistant_workspace_trash USING btree (expires_at);

COMMENT ON TABLE public.assistant_workspace_trash IS '会话文件回收站元数据：软删除台账，文件本体在会话可见目录之外的回收站目录；不计入会话配额';
COMMENT ON COLUMN public.assistant_workspace_trash.trash_key IS '回收站条目键（UUID，接口 trashId），全局唯一';
COMMENT ON COLUMN public.assistant_workspace_trash.original_path IS '删除前相对会话根目录的原始路径';
COMMENT ON COLUMN public.assistant_workspace_trash.is_dir IS '是否目录：true=整棵目录进回收站';
COMMENT ON COLUMN public.assistant_workspace_trash.size_bytes IS '文件/目录树字节数（展示用，不计入会话配额）';
COMMENT ON COLUMN public.assistant_workspace_trash.expires_at IS '过期时间 = deleted_at + 30 天；过期后由 WorkspaceJanitor 清理且不可恢复';

COMMIT;
