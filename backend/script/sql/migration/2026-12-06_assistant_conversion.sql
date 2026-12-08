-- 文档转换运行时（Docker 转换运行时设计页第一期，2026-12-06）
-- 可重复执行：表 / 索引 IF NOT EXISTS，菜单 ON CONFLICT DO NOTHING。
-- 数据库是唯一真相；Redis Stream 只做「敲门」，坏了由 5 秒补扫捡起来。

CREATE TABLE IF NOT EXISTS public.assistant_conversion_task (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128) NOT NULL,
    source_path character varying(255) NOT NULL,
    source_name character varying(255) NOT NULL,
    source_bytes bigint NOT NULL,
    target_format character varying(16) DEFAULT 'pdf'::character varying NOT NULL,
    status character varying(16) DEFAULT 'QUEUED'::character varying NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    max_attempts integer DEFAULT 3 NOT NULL,
    lease_owner character varying(128),
    lease_until timestamp without time zone,
    result_path character varying(255),
    result_bytes bigint,
    error_code character varying(32),
    error_message character varying(1000),
    idempotency_key character varying(200) NOT NULL,
    started_at timestamp without time zone,
    finished_at timestamp without time zone,
    duration_ms bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character varying(1) DEFAULT '0'::character varying NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'pk_assistant_conversion_task'
    ) THEN
        ALTER TABLE ONLY public.assistant_conversion_task
            ADD CONSTRAINT pk_assistant_conversion_task PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_conv_idem
    ON public.assistant_conversion_task USING btree (tenant_id, idempotency_key);
CREATE INDEX IF NOT EXISTS idx_asst_conv_queue
    ON public.assistant_conversion_task USING btree (status, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_conv_thread
    ON public.assistant_conversion_task USING btree (tenant_id, user_id, thread_id, create_time);

CREATE TABLE IF NOT EXISTS public.assistant_conversion_worker (
    worker_id character varying(128) NOT NULL,
    status character varying(16) DEFAULT 'IDLE'::character varying NOT NULL,
    current_task_id bigint,
    mem_used_mb integer,
    cpu_percent integer,
    done_today integer DEFAULT 0 NOT NULL,
    version character varying(64),
    message character varying(500),
    started_at timestamp without time zone,
    last_heartbeat timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'pk_assistant_conversion_worker'
    ) THEN
        ALTER TABLE ONLY public.assistant_conversion_worker
            ADD CONSTRAINT pk_assistant_conversion_worker PRIMARY KEY (worker_id);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_asst_conv_worker_hb
    ON public.assistant_conversion_worker USING btree (last_heartbeat);

CREATE TABLE IF NOT EXISTS public.assistant_conversion_setting (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    paused character varying(1) DEFAULT '0'::character varying NOT NULL,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'pk_assistant_conversion_setting'
    ) THEN
        ALTER TABLE ONLY public.assistant_conversion_setting
            ADD CONSTRAINT pk_assistant_conversion_setting PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_conv_setting_tenant
    ON public.assistant_conversion_setting USING btree (tenant_id);

-- 管理页入口：AI助手管理 → 文档转换（只授超级管理员，role_id=1）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time,
    update_by, update_time, remark)
VALUES (11997, '文档转换', 11930, 3, 'assistant-conversion', 'smartdock/assistant/conversion/index',
    NULL, '1', '0', 'C', '0', '0', 'smartdock:conversion:view', 'documentation', 103, 1,
    '2026-12-06 00:00:00', NULL, NULL, '转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）')
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time,
    update_by, update_time, remark)
VALUES (11998, '转换操作', 11997, 1, '', '', NULL, '1', '0', 'F', '0', '0',
    'smartdock:conversion:manage', '#', 103, 1, '2026-12-06 00:00:00', NULL, NULL,
    '暂停 / 恢复接单、失败重试、取消排队任务')
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11997) ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11998) ON CONFLICT DO NOTHING;
