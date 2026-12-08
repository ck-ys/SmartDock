-- 写文件总板 v1.2（2026-12-05）Q4-1 / Q5-1：运行环境（第二道门）开关与最近一次体检
-- 可重复执行：表、索引、菜单行全部 IF NOT EXISTS / ON CONFLICT。
-- 全局一行（tenant_id=000000）：一份装给所有租户；只有超级管理员能改（smartdock:assistant:runtime）。

CREATE TABLE IF NOT EXISTS public.assistant_runtime_setting (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    enabled character varying(1) DEFAULT '0'::character varying NOT NULL,
    status character varying(16) DEFAULT 'UNKNOWN'::character varying NOT NULL,
    step_find character varying(1),
    step_daemon character varying(1),
    step_probe character varying(1),
    detail character varying(1000),
    last_check_at timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'pk_assistant_runtime_setting'
    ) THEN
        ALTER TABLE public.assistant_runtime_setting
            ADD CONSTRAINT pk_assistant_runtime_setting PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_runtime_tenant
    ON public.assistant_runtime_setting USING btree (tenant_id);

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (11996, '运行环境', 11920, 6, '', NULL, NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:runtime', '#', 103, 1, '2026-12-06 00:00:00', NULL, NULL, '第二道门：只授超级管理员（租户管理员看不见这个页签）')
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
VALUES (1, 11996)
ON CONFLICT (role_id, menu_id) DO NOTHING;
