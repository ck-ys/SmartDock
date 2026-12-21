-- 2026-12-20 记忆功能对标 ZCode P1-1：回合结束后自动记任务表 + assistant_config 记忆小开关列
--
-- 背景：每回合结束后由后台任务自动抽取长期记忆；每人只有一个等待位、同时只有一个在跑。
-- 可重复执行：ADD COLUMN IF NOT EXISTS / CREATE TABLE IF NOT EXISTS / CREATE INDEX IF NOT EXISTS / 注释可重复设置。
-- 方言：PostgreSQL 17。
-- 影响面预检查（只读）：
--   SELECT to_regclass('public.assistant_memory_auto_task') AS auto_task_table;
--   SELECT column_name, data_type, is_nullable FROM information_schema.columns
--    WHERE table_schema='public' AND table_name='assistant_config' AND column_name='memory_options';
--
BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.assistant_config ADD COLUMN IF NOT EXISTS memory_options text;
COMMENT ON COLUMN public.assistant_config.memory_options IS '记忆小开关，JSON 对象文本：auto（回合结束后自动记，缺省开）/ recall（取用方式 catalog|digest，缺省 catalog）/ consolidate（整理模式 preview|auto，缺省 preview）；空 = 全部按缺省';

CREATE TABLE IF NOT EXISTS public.assistant_memory_auto_task (
    id                bigint NOT NULL,
    tenant_id         character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id           bigint NOT NULL,
    thread_id         character varying(128),
    run_id            character varying(128),
    anchor_message_id bigint,
    status            character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    attempts          integer DEFAULT 0 NOT NULL,
    next_run_at       timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    lease_owner       character varying(64),
    lease_until       timestamp without time zone,
    skip_reason       character varying(40),
    model_id          bigint,
    saved_count       integer DEFAULT 0 NOT NULL,
    result_json       text,
    error_msg         character varying(500),
    create_dept       bigint,
    create_by         bigint,
    create_time       timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by         bigint,
    update_time       timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag          character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_assistant_memory_auto_task PRIMARY KEY (id)
);
COMMENT ON COLUMN public.assistant_memory_auto_task.id IS '任务编号（雪花主键）';
COMMENT ON COLUMN public.assistant_memory_auto_task.tenant_id IS '租户编号';
COMMENT ON COLUMN public.assistant_memory_auto_task.user_id IS '用户编号';
COMMENT ON COLUMN public.assistant_memory_auto_task.thread_id IS '会话号';
COMMENT ON COLUMN public.assistant_memory_auto_task.run_id IS '本轮运行号';
COMMENT ON COLUMN public.assistant_memory_auto_task.anchor_message_id IS '本回合那条助手消息的编号（读对话尾巴的锚点）';
COMMENT ON COLUMN public.assistant_memory_auto_task.status IS '任务状态：PENDING 等待 / RUNNING 在跑 / DONE 完成 / SKIPPED 跳过 / ABANDONED 放弃';
COMMENT ON COLUMN public.assistant_memory_auto_task.attempts IS '已经试了几次';
COMMENT ON COLUMN public.assistant_memory_auto_task.next_run_at IS '下次尝试时间';
COMMENT ON COLUMN public.assistant_memory_auto_task.lease_owner IS '认领者';
COMMENT ON COLUMN public.assistant_memory_auto_task.lease_until IS '租约到期时间';
COMMENT ON COLUMN public.assistant_memory_auto_task.skip_reason IS '跳过原因码';
COMMENT ON COLUMN public.assistant_memory_auto_task.model_id IS '本轮对话用的模型编号';
COMMENT ON COLUMN public.assistant_memory_auto_task.saved_count IS '记下几条';
COMMENT ON COLUMN public.assistant_memory_auto_task.result_json IS '结果 JSON（记下了哪些：记忆编号、账本行编号、标题）';
COMMENT ON COLUMN public.assistant_memory_auto_task.error_msg IS '最后一次错误';
COMMENT ON COLUMN public.assistant_memory_auto_task.create_dept IS '创建部门';
COMMENT ON COLUMN public.assistant_memory_auto_task.create_by IS '创建者';
COMMENT ON COLUMN public.assistant_memory_auto_task.create_time IS '创建时间';
COMMENT ON COLUMN public.assistant_memory_auto_task.update_by IS '更新者';
COMMENT ON COLUMN public.assistant_memory_auto_task.update_time IS '更新时间';
COMMENT ON COLUMN public.assistant_memory_auto_task.del_flag IS '删除标记（0=正常，1=删除）';
CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_mem_auto_pending
    ON public.assistant_memory_auto_task (tenant_id, user_id) WHERE status = 'PENDING' AND del_flag = '0';
CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_mem_auto_running
    ON public.assistant_memory_auto_task (tenant_id, user_id) WHERE status = 'RUNNING' AND del_flag = '0';
CREATE INDEX IF NOT EXISTS idx_asst_mem_auto_sweep
    ON public.assistant_memory_auto_task (status, next_run_at);
CREATE INDEX IF NOT EXISTS idx_asst_mem_auto_user
    ON public.assistant_memory_auto_task (tenant_id, user_id, update_time);
COMMENT ON TABLE public.assistant_memory_auto_task IS '回合结束后自动记的任务：每人只有一个等待位、同时只有一个在跑；状态 PENDING 等待 / RUNNING 在跑 / DONE 完成 / SKIPPED 跳过 / ABANDONED 放弃';
COMMIT;
-- 回滚（倒序；先回滚代码再回滚表；只回滚代码不回滚表是安全的）：
-- DROP TABLE IF EXISTS public.assistant_memory_auto_task;
-- ALTER TABLE public.assistant_config DROP COLUMN IF EXISTS memory_options;
