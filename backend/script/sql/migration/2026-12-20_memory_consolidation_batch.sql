-- 2026-12-20 记忆功能对标 ZCode P3-1：自动整理批次表 assistant_memory_consolidation_batch
--
-- 背景：记忆自动整理按人按批记录（触发原因、模式、状态、整理前快照条数与计划 JSON、改了什么 JSON、
-- 并入 / 归档 / 规则去重 / 模型调用计数、应用与还原时间），供「整理记录」回看、应用与还原；
-- 每人同时只许一个「计划中」（部分唯一索引）。整理模式在 P1 已加的 assistant_config.memory_options 里，
-- 本迁移不加新配置列。
-- 可重复执行：CREATE TABLE IF NOT EXISTS / CREATE INDEX IF NOT EXISTS / 注释可重复设置。
-- 方言：PostgreSQL 17。
-- 影响面预检查（只读）：
--   SELECT to_regclass('public.assistant_memory_consolidation_batch') AS consolidation_batch_table;
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public' AND tablename = 'assistant_memory_consolidation_batch';
-- 本迁移只建新表与新索引，不修改任何已有表或既有数据；执行前表不存在即无存量影响面。
--
BEGIN;
SET LOCAL lock_timeout = '3s';

CREATE TABLE IF NOT EXISTS public.assistant_memory_consolidation_batch (
    id               bigint NOT NULL,
    tenant_id        character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id          bigint NOT NULL,
    trigger_reason   character varying(16) NOT NULL,
    mode             character varying(16) NOT NULL,
    status           character varying(16) NOT NULL,
    snapshot_count   integer DEFAULT 0 NOT NULL,
    plan_json        text,
    changes_json     text,
    merged_groups    integer DEFAULT 0 NOT NULL,
    archived_count   integer DEFAULT 0 NOT NULL,
    rule_dedup_count integer DEFAULT 0 NOT NULL,
    model_calls      integer DEFAULT 0 NOT NULL,
    applied_at       timestamp without time zone,
    restored_at      timestamp without time zone,
    create_dept      bigint,
    create_by        bigint,
    create_time      timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by        bigint,
    update_time      timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag         character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_assistant_memory_consolidation_batch PRIMARY KEY (id)
);
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.id IS '批次编号（雪花主键）';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.tenant_id IS '租户编号';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.user_id IS '用户编号';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.trigger_reason IS '触发原因：COUNT_40 生效记忆 ≥40 条 / DAILY_5 隔天且聊了 5 段';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.mode IS '模式：PREVIEW 只出不改 / AUTO 自动应用';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.status IS '批次状态：PLANNED 计划中 / PREVIEW 待你看 / APPLIED 已应用 / DISCARDED 已丢弃 / RESTORED 已还原 / FAILED 失败 / PARTIAL 部分成功';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.snapshot_count IS '快照条数（整理前生效记忆的条数）';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.plan_json IS '计划 JSON（模型出的原始计划，校验前）';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.changes_json IS '「改了什么」JSON（还原 / 回看用）';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.merged_groups IS '并入组数';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.archived_count IS '归档条数';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.rule_dedup_count IS '规则去重条数';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.model_calls IS '模型调用次数';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.applied_at IS '应用时间';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.restored_at IS '还原时间';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.create_dept IS '创建部门';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.create_by IS '创建者';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.create_time IS '创建时间';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.update_by IS '更新者';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.update_time IS '更新时间';
COMMENT ON COLUMN public.assistant_memory_consolidation_batch.del_flag IS '删除标记（0=正常，1=删除）';
CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_mem_consol_planned
    ON public.assistant_memory_consolidation_batch (tenant_id, user_id) WHERE status = 'PLANNED' AND del_flag = '0';
CREATE INDEX IF NOT EXISTS idx_asst_mem_consol_user
    ON public.assistant_memory_consolidation_batch (tenant_id, user_id, create_time DESC);
COMMENT ON TABLE public.assistant_memory_consolidation_batch IS '记忆自动整理批次：按人按批记录整理计划、改动与结果；状态 PLANNED 计划中 / PREVIEW 待你看 / APPLIED 已应用 / DISCARDED 已丢弃 / RESTORED 已还原 / FAILED 失败 / PARTIAL 部分成功';
COMMIT;
-- 回滚（倒序；先回滚代码再回滚表；只回滚代码不回滚表是安全的）：
-- DROP TABLE IF EXISTS public.assistant_memory_consolidation_batch;
