-- 后台脚本任务登记落库（沙箱欠账清点板 Q6-1，2026-12-10）
-- 可重复执行：表 / 索引 IF NOT EXISTS，约束按名字判重。
-- 内存登记簿仍是运行中的真相；这张表负责「后端重启后还能按任务号查结果」。
-- 启动时把所有 running 行收成「中断」，结束的任务保留 7 天（服务每小时清一次）。

CREATE TABLE IF NOT EXISTS public.assistant_script_job (
    id bigint NOT NULL,
    tenant_id character varying(20),
    user_id bigint,
    thread_id character varying(128) NOT NULL,
    job_id character varying(32) NOT NULL,
    command text,
    timeout_seconds integer,
    status character varying(16) DEFAULT 'running'::character varying NOT NULL,
    started_at timestamp without time zone,
    last_output_at timestamp without time zone,
    finished_at timestamp without time zone,
    stdout_tail text,
    stderr_tail text,
    result_json text,
    output_observed boolean DEFAULT FALSE NOT NULL,
    output_file_written boolean DEFAULT FALSE NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'pk_assistant_script_job'
    ) THEN
        ALTER TABLE ONLY public.assistant_script_job
            ADD CONSTRAINT pk_assistant_script_job PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_script_job
    ON public.assistant_script_job USING btree (job_id);
CREATE INDEX IF NOT EXISTS idx_asst_script_job_thread
    ON public.assistant_script_job USING btree (thread_id, job_id);
CREATE INDEX IF NOT EXISTS idx_asst_script_job_retain
    ON public.assistant_script_job USING btree (status, finished_at);

COMMENT ON TABLE public.assistant_script_job IS '后台脚本任务登记（重启后按任务号可查；running 行在启动时收成中断）';
