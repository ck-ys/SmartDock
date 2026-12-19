-- 2026-12-19 子智能体 + 联网搜索（WP-A 数据地基）：4 张新表 + assistant_config 1 列 + 内置 2 种子 + 写权限菜单
--
-- 覆盖清单：
--   assistant_config.subagent_always_background 新列（'1'=派活总在后台，默认；'0'=可前台同步等待）
--   assistant_subagent_def    子智能体定义（租户级：内置 2 个 + 管理员自建；逻辑删）
--     + 部分唯一索引 (tenant_id, slug) WHERE del_flag='0'；索引 (tenant_id, del_flag, sort)
--   assistant_subagent_run    子智能体会话运行/目录（7 态；保留 90 天）
--     + 唯一索引 (subagent_run_id)；索引 (tenant_id, parent_thread_id, status, create_time)
--       / (tenant_id, user_id, create_time) / (tenant_id, status, last_heartbeat_at)
--   assistant_subagent_event  子会话完整事件流（seq 增量；保留 90 天）
--     + 唯一索引 (subagent_run_id, seq)；索引 (tenant_id, parent_thread_id, subagent_run_id, seq)
--   assistant_web_search_log  搜索账本（保留 90 天）
--     + 索引 (tenant_id, create_time) / (tenant_id, user_id, thread_id, create_time) / (query_hash, create_time)
--   sys_menu 12082「子智能体编辑」F 权限点（parent=11927 管理，order=11，perms=smartdock:assistant:subagent:edit）
--     + 角色授权：超管(1) / 持有 11927 的 tenant_admin / platform_admin
--   内置种子 general-purpose、explore 各租户一份（SELECT 现有 sys_tenant + NOT EXISTS；服务层 ensureBuiltins 兜新租户）
--
-- 与 baseline/01_schema.sql、02_reference.sql、04_role_menu.sql 同步；可重复执行
-- （ADD COLUMN / CREATE TABLE / CREATE INDEX IF NOT EXISTS；约束按 pg_constraint 判存在；种子/菜单/授权 ON CONFLICT 幂等）。
-- 方言：PostgreSQL 17。不修改/删除任何已有表结构或存量行（仅给 assistant_config 加一列 DDL 默认 '1'）。
--
-- 影响面预检查（只读；新表应为 NULL / 0 行）：
--   SELECT to_regclass('public.assistant_subagent_def'),
--          to_regclass('public.assistant_subagent_run'),
--          to_regclass('public.assistant_subagent_event'),
--          to_regclass('public.assistant_web_search_log');
--   SELECT menu_id FROM public.sys_menu WHERE menu_id = 12082;
--   SELECT slug, tenant_id FROM public.assistant_subagent_def WHERE slug IN ('general-purpose', 'explore');
-- 预期：新库四表 NULL、菜单 0 行、种子 0 行；存量库已有同名表/行时幂等跳过，不覆盖已有行。
-- 锁影响：ADD COLUMN ... DEFAULT 常量（PG 11+ 元数据操作，不重写表）+ 新建空表与索引；毫秒级，无低峰窗口要求。
--
-- 回滚（仅删本迁移新增对象；本批不执行。新表未写入业务数据时可安全回滚）：
--   DELETE FROM public.sys_role_menu WHERE menu_id = 12082;
--   DELETE FROM public.sys_menu WHERE menu_id = 12082;
--   DELETE FROM public.assistant_subagent_def WHERE builtin = '1' AND slug IN ('general-purpose', 'explore');
--   DROP TABLE IF EXISTS public.assistant_web_search_log;
--   DROP TABLE IF EXISTS public.assistant_subagent_event;
--   DROP TABLE IF EXISTS public.assistant_subagent_run;
--   DROP TABLE IF EXISTS public.assistant_subagent_def;
--   ALTER TABLE public.assistant_config DROP COLUMN IF EXISTS subagent_always_background;

BEGIN;

-- 1. assistant_config 增列：子智能体派活是否总在后台（默认 1=总在后台）
ALTER TABLE public.assistant_config
    ADD COLUMN IF NOT EXISTS subagent_always_background character(1) DEFAULT '1'::bpchar NOT NULL;
COMMENT ON COLUMN public.assistant_config.subagent_always_background IS '子智能体派活总在后台：1=是（默认）/0=可前台同步等待';

-- 2. 子智能体定义（租户级）
CREATE TABLE IF NOT EXISTS public.assistant_subagent_def (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    slug character varying(64) NOT NULL,
    name character varying(64) NOT NULL,
    color character varying(16) DEFAULT '#2f5fd0'::character varying NOT NULL,
    model_config_id bigint,
    think_tier character varying(16),
    description character varying(1024) DEFAULT ''::character varying NOT NULL,
    tools_mode character varying(16) DEFAULT 'all'::character varying NOT NULL,
    allowed_tools jsonb DEFAULT '[]'::jsonb NOT NULL,
    system_prompt text DEFAULT '' NOT NULL,
    inject_conventions character(1) DEFAULT '0'::bpchar NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    sort integer DEFAULT 0 NOT NULL,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL,
    create_by bigint,
    update_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_subagent_def_pk'
          AND conrelid = 'public.assistant_subagent_def'::regclass
    ) THEN
        ALTER TABLE public.assistant_subagent_def
            ADD CONSTRAINT assistant_subagent_def_pk PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_subagent_def_tenant_slug
    ON public.assistant_subagent_def USING btree (tenant_id, slug)
    WHERE (del_flag = '0'::bpchar);
CREATE INDEX IF NOT EXISTS idx_asst_subagent_def_tenant_sort
    ON public.assistant_subagent_def USING btree (tenant_id, del_flag, sort);

COMMENT ON TABLE public.assistant_subagent_def IS '子智能体定义（租户级）：内置 2 个 + 管理员自建；逻辑删 del_flag=1';
COMMENT ON COLUMN public.assistant_subagent_def.slug IS '目录/图标标识：^[a-z0-9][a-z0-9_-]{0,47}$；租户内未删行唯一（部分唯一索引）';
COMMENT ON COLUMN public.assistant_subagent_def.think_tier IS '推理档：fast|balanced|deep；NULL=继承父会话';
COMMENT ON COLUMN public.assistant_subagent_def.allowed_tools IS 'tools_mode=custom 时生效的子体安全带内工具名数组（jsonb）';
COMMENT ON COLUMN public.assistant_subagent_def.builtin IS '1=内置（不可删/不可改 slug），只允许改模型配置、推理档、启用状态';

-- 3. 子智能体会话运行/目录（7 态）
CREATE TABLE IF NOT EXISTS public.assistant_subagent_run (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    parent_thread_id character varying(128) NOT NULL,
    parent_run_id character varying(128),
    subagent_run_id character varying(64) NOT NULL,
    def_id bigint NOT NULL,
    def_slug character varying(64) NOT NULL,
    def_name character varying(64) NOT NULL,
    status character varying(16) NOT NULL,
    task_text text NOT NULL,
    latest_action character varying(512) DEFAULT ''::character varying NOT NULL,
    result_summary text,
    usage_json jsonb,
    todo_items jsonb,
    cancel_requested character(1) DEFAULT '0'::bpchar NOT NULL,
    owner_instance character varying(128),
    last_heartbeat_at timestamp without time zone,
    seq bigint DEFAULT 0 NOT NULL,
    started_at timestamp without time zone,
    ended_at timestamp without time zone,
    elapsed_ms bigint,
    error_message character varying(1024),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_subagent_run_pk'
          AND conrelid = 'public.assistant_subagent_run'::regclass
    ) THEN
        ALTER TABLE public.assistant_subagent_run
            ADD CONSTRAINT assistant_subagent_run_pk PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_subagent_run_id
    ON public.assistant_subagent_run USING btree (subagent_run_id);
CREATE INDEX IF NOT EXISTS idx_asst_subagent_run_parent
    ON public.assistant_subagent_run USING btree (tenant_id, parent_thread_id, status, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_subagent_run_user
    ON public.assistant_subagent_run USING btree (tenant_id, user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_subagent_run_status_hb
    ON public.assistant_subagent_run USING btree (tenant_id, status, last_heartbeat_at);

COMMENT ON TABLE public.assistant_subagent_run IS '子智能体会话运行/目录：7 态（running/waiting/blocked/completed/failed/cancelled/lost）；保留 90 天';
COMMENT ON COLUMN public.assistant_subagent_run.subagent_run_id IS '对外 runId（UUID 32 位），全局唯一';
COMMENT ON COLUMN public.assistant_subagent_run.cancel_requested IS '1=父会话已请求停止，运行器尽快落 cancelled 终态';
COMMENT ON COLUMN public.assistant_subagent_run.owner_instance IS '运行实例标识；跨实例停止接口据此返回 409';
COMMENT ON COLUMN public.assistant_subagent_run.seq IS '事件序号高水位（与 assistant_subagent_event.seq 对应）';

-- 4. 子会话完整事件流
CREATE TABLE IF NOT EXISTS public.assistant_subagent_event (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    parent_thread_id character varying(128) NOT NULL,
    subagent_run_id character varying(64) NOT NULL,
    seq integer NOT NULL,
    type character varying(32) NOT NULL,
    payload_json jsonb NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_subagent_event_pk'
          AND conrelid = 'public.assistant_subagent_event'::regclass
    ) THEN
        ALTER TABLE public.assistant_subagent_event
            ADD CONSTRAINT assistant_subagent_event_pk PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_subagent_event_run_seq
    ON public.assistant_subagent_event USING btree (subagent_run_id, seq);
CREATE INDEX IF NOT EXISTS idx_asst_subagent_event_run_seq
    ON public.assistant_subagent_event USING btree (tenant_id, parent_thread_id, subagent_run_id, seq);

COMMENT ON TABLE public.assistant_subagent_event IS '子会话完整事件流（按 seq 增量拉取，刷新/重连天然补齐）；保留 90 天';
COMMENT ON COLUMN public.assistant_subagent_event.type IS 'started|task|text|tool_call|tool_result|todo|file_edit|status|result|error|done';
COMMENT ON COLUMN public.assistant_subagent_event.payload_json IS '事件载荷（字段口径见执行计划 §3.3）';

-- 5. 联网搜索账本
CREATE TABLE IF NOT EXISTS public.assistant_web_search_log (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128),
    run_id character varying(128),
    turn_key character varying(128),
    query_hash character varying(64) NOT NULL,
    query_masked character varying(200) NOT NULL,
    count_requested integer NOT NULL,
    freshness character varying(16) NOT NULL,
    include_json text,
    exclude_json text,
    cache_hit character(1) DEFAULT '0'::bpchar NOT NULL,
    result_count integer DEFAULT 0 NOT NULL,
    status character varying(32) NOT NULL,
    error_code character varying(32),
    refunded character(1) DEFAULT '0'::bpchar NOT NULL,
    latency_ms integer DEFAULT 0 NOT NULL,
    key_id bigint,
    key_source character varying(16),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_web_search_log_pk'
          AND conrelid = 'public.assistant_web_search_log'::regclass
    ) THEN
        ALTER TABLE public.assistant_web_search_log
            ADD CONSTRAINT assistant_web_search_log_pk PRIMARY KEY (id);
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_asst_web_search_log_tenant_time
    ON public.assistant_web_search_log USING btree (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_web_search_log_user_thread
    ON public.assistant_web_search_log USING btree (tenant_id, user_id, thread_id, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_web_search_log_hash_time
    ON public.assistant_web_search_log USING btree (query_hash, create_time);

COMMENT ON TABLE public.assistant_web_search_log IS '联网搜索账本：不论成功/失败/拒绝/缓存都记一行；保留 90 天';
COMMENT ON COLUMN public.assistant_web_search_log.query_masked IS 'PII 脱敏后的查询文本（不存原文密钥/敏感原文）';
COMMENT ON COLUMN public.assistant_web_search_log.status IS 'OK|CACHED|UPSTREAM_ERROR|LIMIT|BAD_REQUEST|DISABLED|ERROR';
COMMENT ON COLUMN public.assistant_web_search_log.error_code IS 'HTTP 状态码|timeout|redis_down|pii_mask_unavailable|NULL';
COMMENT ON COLUMN public.assistant_web_search_log.key_source IS 'POOL|SYS_CONFIG';

-- 6. 内置种子：每租户 2 份（general-purpose 通用执行 / explore 只读探索）
--    id 用 tenant_id + slug 的 md5 前 15 位 hex 转 60 位正整数，确定性且不与雪花冲突（量级 < 2^60）。
INSERT INTO public.assistant_subagent_def
    (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,
     allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,
     create_time, update_time)
SELECT (('x' || substr(md5('smartdock:subagent-def:' || t.tenant_id || ':general-purpose'), 1, 15))::bit(60)::bigint),
       t.tenant_id, 'general-purpose', '通用执行', '#2f5fd0', NULL, NULL,
       '通用点子智能体：按父会话工具与权限完成交给你的任务',
       'all', '[]'::jsonb,
       '你是子智能体，只完成交给你的任务',
       '0', '1', '1', 0, '0', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM public.sys_tenant t
WHERE COALESCE(t.del_flag, '0') = '0'
  AND NOT EXISTS (SELECT 1 FROM public.assistant_subagent_def d
                  WHERE d.tenant_id = t.tenant_id AND d.slug = 'general-purpose' AND d.del_flag = '0')
ON CONFLICT DO NOTHING;

INSERT INTO public.assistant_subagent_def
    (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,
     allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,
     create_time, update_time)
SELECT (('x' || substr(md5('smartdock:subagent-def:' || t.tenant_id || ':explore'), 1, 15))::bit(60)::bigint),
       t.tenant_id, 'explore', '只读探索', '#2f5fd0', NULL, NULL,
       '只读探索子智能体：检索与阅读会话文件，不写不改',
       'custom', '["read_file","grep_files","glob_files","list_files","read_attachment"]'::jsonb,
       '只读检索，不写文件',
       '0', '1', '1', 1, '0', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM public.sys_tenant t
WHERE COALESCE(t.del_flag, '0') = '0'
  AND NOT EXISTS (SELECT 1 FROM public.assistant_subagent_def d
                  WHERE d.tenant_id = t.tenant_id AND d.slug = 'explore' AND d.del_flag = '0')
ON CONFLICT DO NOTHING;

-- 7. 权限载体行 12082（与 baseline/02_reference.sql 同步）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12082, '子智能体编辑', 11927, 11, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:subagent:edit', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-19：子智能体定义/行为开关写权限（设置›智能体›子智能体）')
ON CONFLICT (menu_id) DO NOTHING;

-- 8. 角色授权（与 baseline/04_role_menu.sql 同步；超管 + 持有 11927 的 tenant_admin + platform_admin）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12082
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = 12082)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = 12082);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12082)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 11927)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12082)) AS m(menu_id)
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 9. 租户套餐 menu_ids 补链（2026-12-19 回归审查 P1）：含 11927（AI 助手管理）的套餐补 12082，
--    否则新建租户或「同步套餐」按菜单模板重插授权时会丢掉子智能体写权限；可重复执行。
UPDATE public.sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '12082' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
  ) u
  WHERE x <> ''
)
WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927'];

COMMIT;
