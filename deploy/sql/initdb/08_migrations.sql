-- 后置增量：baseline 之后的所有迁移，按文件名日期序合并。
-- 批 9（2026-11-21）起两处口径变化：
--   ① baseline 01..07 已是全量新世界结构（含分析中心/画像/自动化/记忆等全部表），
--      本文件在全新库上预期全部幂等 no-op，仅为「增量留档 + 存量核对」保留；
--   ② 历史迁移里的 dcs_ 前缀表名/权限串已随批 9 统一改写为新名（原文见 git 历史，
--      b9 提交 diff 可逐行对照），保证「新 baseline + 本文件」重放自洽。
-- 存量旧库（表名仍带 dcs_ 前缀）升级不走本文件，走 2026-11-21_b9_strip_dcs_prefix.sql。

-- ===================== 2026-10-19_analytics_center.sql =====================
-- =====================================================================
-- 批4 分析中心：会话、日汇总、漏斗、采集站点
-- 可重复执行（IF NOT EXISTS / ON CONFLICT DO NOTHING）
-- 依赖：01_schema.sql（profile_event / profile_subject）
-- =====================================================================

CREATE TABLE IF NOT EXISTS public.analytics_session (
    session_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    session_key character varying(160) NOT NULL,
    visitor_id character varying(160) NOT NULL,
    subject_type character varying(32),
    subject_id character varying(64),
    anonymous_id character varying(128),
    is_new_visitor character(1) DEFAULT '0'::bpchar NOT NULL,
    started_at timestamp without time zone NOT NULL,
    ended_at timestamp without time zone NOT NULL,
    last_event_at timestamp without time zone NOT NULL,
    duration_seconds integer DEFAULT 0 NOT NULL,
    page_views integer DEFAULT 0 NOT NULL,
    event_count integer DEFAULT 0 NOT NULL,
    is_bounce character(1) DEFAULT '1'::bpchar NOT NULL,
    entry_page character varying(512),
    exit_page character varying(512),
    referrer character varying(1024),
    source_channel character varying(128),
    campaign character varying(128),
    device_type character varying(32),
    os character varying(64),
    browser character varying(64),
    country character varying(64),
    province character varying(64),
    city character varying(64),
    search_term character varying(256),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_analytics_session PRIMARY KEY (session_id),
    CONSTRAINT uk_analytics_session_key UNIQUE (tenant_id, source, session_key)
);
CREATE INDEX IF NOT EXISTS idx_analytics_session_time
    ON public.analytics_session USING btree (tenant_id, source, started_at DESC);
CREATE INDEX IF NOT EXISTS idx_analytics_session_visitor
    ON public.analytics_session USING btree (tenant_id, source, visitor_id, started_at);
CREATE INDEX IF NOT EXISTS idx_analytics_session_subject
    ON public.analytics_session USING btree (tenant_id, source, subject_id, started_at)
    WHERE subject_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS public.analytics_daily (
    daily_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    stat_date date NOT NULL,
    pv bigint DEFAULT 0 NOT NULL,
    uv bigint DEFAULT 0 NOT NULL,
    visits bigint DEFAULT 0 NOT NULL,
    events bigint DEFAULT 0 NOT NULL,
    new_visitors bigint DEFAULT 0 NOT NULL,
    returning_visitors bigint DEFAULT 0 NOT NULL,
    bounces bigint DEFAULT 0 NOT NULL,
    duration_seconds bigint DEFAULT 0 NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone,
    CONSTRAINT pk_analytics_daily PRIMARY KEY (daily_id),
    CONSTRAINT uk_analytics_daily UNIQUE (tenant_id, source, stat_date)
);

CREATE TABLE IF NOT EXISTS public.analytics_funnel (
    funnel_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    funnel_code character varying(64) NOT NULL,
    funnel_name character varying(128) NOT NULL,
    steps jsonb DEFAULT '[]'::jsonb NOT NULL,
    window_days integer DEFAULT 7 NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_analytics_funnel PRIMARY KEY (funnel_id),
    CONSTRAINT uk_analytics_funnel UNIQUE (tenant_id, source, funnel_code)
);

CREATE TABLE IF NOT EXISTS public.analytics_site (
    site_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    site_key character varying(64) NOT NULL,
    site_name character varying(128) NOT NULL,
    allowed_domains character varying(512),
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_analytics_site PRIMARY KEY (site_id),
    CONSTRAINT uk_analytics_site_key UNIQUE (site_key)
);

CREATE INDEX IF NOT EXISTS idx_profile_event_visitor
    ON public.profile_event USING btree (tenant_id, source, anonymous_id, occurred_time)
    WHERE anonymous_id IS NOT NULL;

-- 采集站点：siteKey 是公开标识，不是密钥；域名白名单用于后台提示与人工排查
INSERT INTO public.analytics_site
    (site_id, tenant_id, source, site_key, site_name, allowed_domains, enabled, remark, create_by, create_time)
VALUES
    (9800, '000000', 'web', 'sd_demo_site', '演示网站', 'localhost,127.0.0.1', '1',
     '内置演示站点，可在采集代码页复制 SDK 片段', 1, '2026-10-19 00:00:00')
ON CONFLICT DO NOTHING;

-- 采集源默认只做分析，不触发画像重算/复核；需要画像时再单独打开
INSERT INTO public.profile_engine_config
    (config_id, tenant_id, source, auto_recalc, review_enabled, review_threshold, debounce_ms, remark, create_by, create_time)
VALUES
    (9820, '000000', 'web', '0', '0', 60, 2000, '分析采集源默认关闭画像重算', 1, '2026-10-19 00:00:00')
ON CONFLICT DO NOTHING;

-- 内置漏斗
INSERT INTO public.analytics_funnel
    (funnel_id, tenant_id, source, funnel_code, funnel_name, steps, window_days, enabled, builtin, remark, create_by, create_time)
VALUES
    (9810, '000000', 'web', 'web_conversion', '访问转化', '[
        {"eventName":"page_view","name":"访问页面"},
        {"eventName":"search","name":"站内搜索"},
        {"eventName":"signup","name":"完成注册"}
     ]'::jsonb, 1, '1', '1', '演示站点：访问 → 搜索 → 注册', 1, '2026-10-19 00:00:00'),
    (9811, '000000', 'dcs', 'task_delivery', '任务交付', '[
        {"eventName":"task.published","name":"任务发布"},
        {"eventName":"data.submitted","name":"数据提交"},
        {"eventName":"data.audit_passed","name":"审核通过"}
     ]'::jsonb, 30, '1', '1', '数据采集：任务发布 → 提交 → 审核通过', 1, '2026-10-19 00:00:00')
ON CONFLICT DO NOTHING;

-- 菜单与权限
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES
(11986, '数据分析', 9000, 6, 'profile-analytics', 'smartdock/profile/analytics', '', '1', '0', 'C', '0', '0', 'analytics:center:query', 'chart', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '流量/页面/漏斗/留存/访问明细/采集'),
(11987, '数据分析编辑', 11986, 14, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:center:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '重建汇总/导入/漏斗维护')
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 11986 WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 11986);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 11987 WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 11987);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 11986 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 11986);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 11987 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 11987);

-- Web 事件 Schema（宽松校验：只约束关键字段）
INSERT INTO public.profile_schema_registry
    (schema_id, tenant_id, source, event_name, schema_version, schema_json, status, create_by, create_time)
VALUES
    (9701, '000000', 'web', 'page_view', '1-0-0', $schema$
    {"type":"object","required":["pageUrl"],"properties":{"pageUrl":{"type":"string"},"title":{"type":"string"}}}
    $schema$::jsonb, 'ACTIVE', 1, '2026-10-19 00:00:00'),
    (9702, '000000', 'web', 'page_leave', '1-0-0', $schema$
    {"type":"object","required":["pageUrl"],"properties":{"pageUrl":{"type":"string"},"durationMs":{"type":"integer"}}}
    $schema$::jsonb, 'ACTIVE', 1, '2026-10-19 00:00:00'),
    (9703, '000000', 'web', 'search', '1-0-0', $schema$
    {"type":"object","required":["keyword"],"properties":{"keyword":{"type":"string"}}}
    $schema$::jsonb, 'ACTIVE', 1, '2026-10-19 00:00:00'),
    (9704, '000000', 'web', 'signup', '1-0-0', $schema$
    {"type":"object","properties":{"plan":{"type":"string"}}}
    $schema$::jsonb, 'ACTIVE', 1, '2026-10-19 00:00:00')
ON CONFLICT DO NOTHING;
-- ===================== 2026-10-19_profile_models_segments_review.sql =====================
-- 2026-10-19 画像二期: 通用 scoreModel / RFM / 标签分群 / 低分复核 / 自动重算配置
-- 幂等，可重复执行；不改历史快照。

BEGIN;

CREATE TABLE IF NOT EXISTS public.profile_score_model (
    model_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    model_code character varying(64) NOT NULL,
    model_name character varying(100) NOT NULL,
    model_type character varying(32) DEFAULT 'GENERIC'::character varying NOT NULL,
    model_version character varying(32) DEFAULT 'v1'::character varying NOT NULL,
    config jsonb DEFAULT '{}'::jsonb NOT NULL,
    score_max numeric(8,2) DEFAULT 100 NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    remark character varying(500),
    revision integer DEFAULT 0 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_score_model PRIMARY KEY (model_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_model_code
    ON public.profile_score_model USING btree (tenant_id, source, model_code)
    WHERE (del_flag = '0'::bpchar);

CREATE TABLE IF NOT EXISTS public.profile_model_run (
    run_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source character varying(32) NOT NULL,
    model_id bigint,
    model_code character varying(64),
    model_version character varying(32),
    status character varying(16) DEFAULT 'RUNNING'::character varying NOT NULL,
    trigger_type character varying(16) DEFAULT 'MANUAL'::character varying NOT NULL,
    total_subjects integer DEFAULT 0 NOT NULL,
    done_subjects integer DEFAULT 0 NOT NULL,
    error_msg text,
    started_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    finished_at timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_model_run PRIMARY KEY (run_id)
);
CREATE INDEX IF NOT EXISTS idx_profile_model_run_model
    ON public.profile_model_run USING btree (tenant_id, source, model_code, create_time DESC);

CREATE TABLE IF NOT EXISTS public.profile_model_snapshot (
    model_snapshot_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source character varying(32) NOT NULL,
    model_id bigint,
    model_code character varying(64) NOT NULL,
    model_version character varying(32) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    subject_id character varying(64) NOT NULL,
    model_score numeric(8,2) DEFAULT 0 NOT NULL,
    normalized_score numeric(8,2) DEFAULT 0 NOT NULL,
    level character varying(64),
    detail jsonb DEFAULT '{}'::jsonb NOT NULL,
    run_id bigint,
    prev_snapshot_id bigint,
    calc_time timestamp without time zone NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_model_snapshot PRIMARY KEY (model_snapshot_id)
);
CREATE INDEX IF NOT EXISTS idx_profile_model_snap_latest
    ON public.profile_model_snapshot USING btree
    (tenant_id, source, model_code, subject_type, subject_id, calc_time DESC, model_snapshot_id DESC);
CREATE INDEX IF NOT EXISTS idx_profile_model_snap_run
    ON public.profile_model_snapshot USING btree (tenant_id, run_id);
CREATE INDEX IF NOT EXISTS idx_profile_model_snap_level
    ON public.profile_model_snapshot USING btree (tenant_id, source, model_code, level);

CREATE TABLE IF NOT EXISTS public.profile_segment (
    segment_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    segment_code character varying(64) NOT NULL,
    segment_name character varying(100) NOT NULL,
    segment_type character varying(16) DEFAULT 'DYNAMIC'::character varying NOT NULL,
    status character varying(16) DEFAULT 'ENABLED'::character varying NOT NULL,
    rule_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    description character varying(500),
    member_count integer DEFAULT 0 NOT NULL,
    last_run_id bigint,
    last_eval_time timestamp without time zone,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    revision integer DEFAULT 0 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_segment PRIMARY KEY (segment_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_segment_code
    ON public.profile_segment USING btree (tenant_id, source, segment_code)
    WHERE (del_flag = '0'::bpchar);

CREATE TABLE IF NOT EXISTS public.profile_segment_run (
    run_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source character varying(32) NOT NULL,
    segment_id bigint NOT NULL,
    trigger_type character varying(16) DEFAULT 'MANUAL'::character varying NOT NULL,
    status character varying(16) DEFAULT 'RUNNING'::character varying NOT NULL,
    total_candidates integer DEFAULT 0 NOT NULL,
    member_count integer DEFAULT 0 NOT NULL,
    error_msg text,
    started_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    finished_at timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_segment_run PRIMARY KEY (run_id)
);
CREATE INDEX IF NOT EXISTS idx_profile_segment_run_segment
    ON public.profile_segment_run USING btree (tenant_id, segment_id, create_time DESC);

CREATE TABLE IF NOT EXISTS public.profile_segment_member (
    member_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source character varying(32) NOT NULL,
    segment_id bigint NOT NULL,
    run_id bigint NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    subject_id character varying(64) NOT NULL,
    display_name character varying(128),
    reason character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_segment_member PRIMARY KEY (member_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_segment_member
    ON public.profile_segment_member USING btree (run_id, subject_type, subject_id)
    WHERE (del_flag = '0'::bpchar);
CREATE INDEX IF NOT EXISTS idx_profile_segment_member_segment
    ON public.profile_segment_member USING btree (tenant_id, segment_id, subject_id);

CREATE TABLE IF NOT EXISTS public.profile_review_queue (
    review_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    subject_id character varying(64) NOT NULL,
    display_name character varying(128),
    snapshot_id bigint,
    total_score numeric(6,2),
    risk_level character varying(20) DEFAULT 'HIGH'::character varying NOT NULL,
    trigger_reason character varying(500) NOT NULL,
    status character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    conclusion character varying(32),
    review_note character varying(500),
    reviewed_by bigint,
    reviewed_at timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_review_queue PRIMARY KEY (review_id),
    CONSTRAINT ck_profile_review_status CHECK (
        (status)::text = ANY (ARRAY['PENDING', 'CONFIRMED', 'DISMISSED', 'SUPERSEDED']::text[])
    )
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_review_pending
    ON public.profile_review_queue USING btree (tenant_id, source, subject_type, subject_id)
    WHERE (status = 'PENDING'::character varying AND del_flag = '0'::bpchar);
CREATE INDEX IF NOT EXISTS idx_profile_review_queue
    ON public.profile_review_queue USING btree (tenant_id, source, status, create_time DESC);

CREATE TABLE IF NOT EXISTS public.profile_engine_config (
    config_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    auto_recalc character(1) DEFAULT '1'::bpchar NOT NULL,
    review_enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    review_threshold numeric(6,2) DEFAULT 60 NOT NULL,
    debounce_ms integer DEFAULT 2000 NOT NULL,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_engine_config PRIMARY KEY (config_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_engine_config
    ON public.profile_engine_config USING btree (tenant_id, source)
    WHERE (del_flag = '0'::bpchar);

-- 默认 RFM 模型(dcs 演示口径: M 用交付通过量, 通用预设仍用 order.paid/amount)
INSERT INTO public.profile_score_model
    (model_id, tenant_id, source, model_code, model_name, model_type, model_version, config,
     score_max, enabled, builtin, remark, revision, create_by, create_time)
VALUES
    (9700, '000000', 'dcs', 'rfm-default', 'RFM 分层', 'RFM', 'v1',
     '{"preset":"RFM","dimensions":[
        {"code":"R","name":"最近活跃","weight":1,"calc":{"type":"RECENCY_DAYS","eventTypes":[]},
         "bins":{"method":"percentile","direction":"lower","quantiles":[0.2,0.4,0.6,0.8],"scores":[1,2,3,4,5],"missingScore":1}},
        {"code":"F","name":"互动频次","weight":1,"calc":{"type":"COUNT","eventTypes":[]},
         "bins":{"method":"percentile","direction":"higher","quantiles":[0.2,0.4,0.6,0.8],"scores":[1,2,3,4,5],"missingScore":1}},
        {"code":"M","name":"交付贡献","weight":1,"calc":{"type":"COUNT","eventTypes":["data.audit_passed"]},
         "bins":{"method":"percentile","direction":"higher","quantiles":[0.2,0.4,0.6,0.8],"scores":[1,2,3,4,5],"missingScore":1}}
     ]}'::jsonb,
     100, '1', '1', '内置 RFM 演示模型, 可在工作室复制修改', 0, 1, CURRENT_TIMESTAMP)
ON CONFLICT (model_id) DO NOTHING;

-- 引擎默认配置: 事件后自动重算 + 低于 60 分入复核队列
INSERT INTO public.profile_engine_config
    (config_id, tenant_id, source, auto_recalc, review_enabled, review_threshold, debounce_ms,
     remark, create_by, create_time)
VALUES
    (9701, '000000', 'dcs', '1', '1', 60, 2000, '默认: 自动重算 + 低分复核', 1, CURRENT_TIMESTAMP)
ON CONFLICT (config_id) DO NOTHING;

-- 示例动态分群
INSERT INTO public.profile_segment
    (segment_id, tenant_id, source, segment_code, segment_name, segment_type, status,
     rule_config, description, member_count, builtin, revision, create_by, create_time)
VALUES
    (9710, '000000', 'dcs', 'high_value_active', '高价值活跃', 'DYNAMIC', 'ENABLED',
     '{"match":"ALL","conditions":[{"field":"totalScore","op":"GTE","value":75}]}'::jsonb,
     '总分不低于 75 的主体', 0, '1', 0, 1, CURRENT_TIMESTAMP),
    (9711, '000000', 'dcs', 'low_score_watch', '低分待关注', 'DYNAMIC', 'ENABLED',
     '{"match":"ALL","conditions":[{"field":"totalScore","op":"LT","value":60}]}'::jsonb,
     '总分低于 60、需要复核的主体', 0, '1', 0, 1, CURRENT_TIMESTAMP)
ON CONFLICT (segment_id) DO NOTHING;

-- 菜单与按钮权限
INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
     menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (11980, '画像 RFM', 9000, 3, 'profile-rfm', 'smartdock/profile/rfm', '', '1', '0', 'C', '0', '0', 'profile:model:query', 'chart', 103, 1, '2026-10-19 00:00:00', NULL, NULL, 'RFM/通用评分模型'),
    (11981, '画像分群', 9000, 4, 'profile-segments', 'smartdock/profile/segments', '', '1', '0', 'C', '0', '0', 'profile:segment:query', 'peoples', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '动态/静态标签分群'),
    (11982, '低分复核', 9000, 5, 'profile-review', 'smartdock/profile/review', '', '1', '0', 'C', '0', '0', 'profile:review:query', 'validCode', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '低分主体复核队列'),
    (11983, '画像模型编辑', 9070, 11, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:model:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '新建/编辑/运行评分模型'),
    (11984, '画像分群编辑', 9070, 12, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:segment:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '新建/编辑/评估/导入分群'),
    (11985, '低分复核处理', 9070, 13, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:review:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '确认/驳回低分复核')
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES
    (1, 11980), (1, 11981), (1, 11982), (1, 11983), (1, 11984), (1, 11985),
    (6, 11980), (6, 11981), (6, 11982), (6, 11983), (6, 11984), (6, 11985)
ON CONFLICT DO NOTHING;

COMMIT;
-- ===================== 2026-10-19_profile_protocol_v1.sql =====================
-- 2026-10-19 profile.protocol/v1 升级脚本（已有库执行；空库直接跑 baseline 即可）
-- 所有语句幂等，可重复执行。

BEGIN;

-- 1. 事件信封扩展
ALTER TABLE public.profile_event ADD COLUMN IF NOT EXISTS event_name character varying(64);
ALTER TABLE public.profile_event ADD COLUMN IF NOT EXISTS anonymous_id character varying(128);
ALTER TABLE public.profile_event ADD COLUMN IF NOT EXISTS session_id character varying(128);
ALTER TABLE public.profile_event ADD COLUMN IF NOT EXISTS schema_version character varying(32) DEFAULT '1-0-0'::character varying NOT NULL;
ALTER TABLE public.profile_event ADD COLUMN IF NOT EXISTS context jsonb DEFAULT '{}'::jsonb NOT NULL;
ALTER TABLE public.profile_event ADD COLUMN IF NOT EXISTS traits jsonb DEFAULT '{}'::jsonb NOT NULL;
ALTER TABLE public.profile_event ADD COLUMN IF NOT EXISTS identifiers jsonb DEFAULT '{}'::jsonb NOT NULL;
UPDATE public.profile_event SET event_name = event_type WHERE event_name IS NULL;

CREATE INDEX IF NOT EXISTS idx_profile_event_name
    ON public.profile_event USING btree (tenant_id, source, event_name, occurred_time DESC);
CREATE INDEX IF NOT EXISTS idx_profile_event_session
    ON public.profile_event USING btree (tenant_id, source, session_id, occurred_time DESC)
    WHERE (session_id IS NOT NULL);

-- 2. 主体属性
ALTER TABLE public.profile_subject ADD COLUMN IF NOT EXISTS properties jsonb DEFAULT '{}'::jsonb NOT NULL;

-- 3. 接入协议
CREATE TABLE IF NOT EXISTS public.profile_protocol (
    protocol_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    version character varying(32) NOT NULL,
    status character varying(16) DEFAULT 'PUBLISHED'::character varying NOT NULL,
    manifest jsonb NOT NULL,
    checksum character varying(64) NOT NULL,
    published_at timestamp without time zone,
    published_by bigint,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_protocol PRIMARY KEY (protocol_id),
    CONSTRAINT uk_profile_protocol_version UNIQUE (tenant_id, source, version)
);
CREATE INDEX IF NOT EXISTS idx_profile_protocol_current
    ON public.profile_protocol USING btree (tenant_id, source, status);
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_protocol_published
    ON public.profile_protocol USING btree (tenant_id, source)
    WHERE (status = 'PUBLISHED' AND del_flag = '0');

-- 4. 事件 schema 注册表
CREATE TABLE IF NOT EXISTS public.profile_schema_registry (
    schema_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    event_name character varying(64) NOT NULL,
    schema_version character varying(32) DEFAULT '1-0-0'::character varying NOT NULL,
    schema_json jsonb NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_schema_registry PRIMARY KEY (schema_id),
    CONSTRAINT uk_profile_schema UNIQUE (tenant_id, source, event_name, schema_version)
);
CREATE INDEX IF NOT EXISTS idx_profile_schema_source
    ON public.profile_schema_registry USING btree (tenant_id, source, event_name);

-- 5. 身份链接与合并审计
CREATE TABLE IF NOT EXISTS public.profile_identity_link (
    link_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    subject_id character varying(64) NOT NULL,
    identifier_type character varying(32) NOT NULL,
    identifier_value character varying(128) NOT NULL,
    identifier_hash character varying(128),
    confidence numeric(5,4) DEFAULT 1.0 NOT NULL,
    is_secure character(1) DEFAULT '0'::bpchar NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    first_seen timestamp without time zone,
    last_seen timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    CONSTRAINT pk_profile_identity_link PRIMARY KEY (link_id),
    CONSTRAINT uk_profile_identity_link UNIQUE (tenant_id, source, identifier_type, identifier_value),
    CONSTRAINT ck_profile_identity_confidence CHECK (confidence >= 0 AND confidence <= 1)
);
CREATE INDEX IF NOT EXISTS idx_profile_identity_link_subject
    ON public.profile_identity_link USING btree (tenant_id, source, subject_type, subject_id);

CREATE TABLE IF NOT EXISTS public.profile_identity_merge (
    merge_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    from_subject_id character varying(64) NOT NULL,
    to_subject_id character varying(64) NOT NULL,
    reason character varying(32) NOT NULL,
    rule_version character varying(32) NOT NULL,
    actor character varying(64),
    occurred_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    reversible_until timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    CONSTRAINT pk_profile_identity_merge PRIMARY KEY (merge_id),
    CONSTRAINT ck_profile_identity_merge_diff CHECK (from_subject_id <> to_subject_id)
);
CREATE INDEX IF NOT EXISTS idx_profile_identity_merge_from
    ON public.profile_identity_merge USING btree (tenant_id, source, subject_type, from_subject_id);

-- 6. 权限菜单（隐藏功能项，挂在“用户画像”目录下）
INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
     menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (11973, '画像协议查询', 9070, 5, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:protocol:query', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '查看/导出画像接入协议'),
    (11974, '画像协议编辑', 9070, 6, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:protocol:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '校验/发布画像接入协议'),
    (11975, '事件Schema查询', 9070, 7, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:schema:query', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '查看事件schema'),
    (11976, '事件Schema编辑', 9070, 8, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:schema:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '注册/更新事件schema')
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES
    (1, 11973), (1, 11974), (1, 11975), (1, 11976),
    (6, 11973), (6, 11974), (6, 11975), (6, 11976)
ON CONFLICT DO NOTHING;

COMMIT;
-- ===================== 2026-10-19_profile_studio.sql =====================
-- 2026-10-19 画像工作室（维度/权重规则治理）升级脚本
-- 幂等，可重复执行；只新增列/索引/菜单，不改历史快照。

BEGIN;

-- 1. 评分规则版本化字段
ALTER TABLE public.profile_score_rule ADD COLUMN IF NOT EXISTS rule_name character varying(100);
ALTER TABLE public.profile_score_rule ADD COLUMN IF NOT EXISTS status character varying(16) DEFAULT 'PUBLISHED'::character varying NOT NULL;
ALTER TABLE public.profile_score_rule ADD COLUMN IF NOT EXISTS remark character varying(500);
ALTER TABLE public.profile_score_rule ADD COLUMN IF NOT EXISTS published_at timestamp without time zone;
ALTER TABLE public.profile_score_rule ADD COLUMN IF NOT EXISTS published_by bigint;
ALTER TABLE public.profile_score_rule ADD COLUMN IF NOT EXISTS base_rule_version character varying(32);
ALTER TABLE public.profile_score_rule ADD COLUMN IF NOT EXISTS revision integer DEFAULT 0 NOT NULL;

UPDATE public.profile_score_rule SET rule_name = rule_version WHERE rule_name IS NULL;
UPDATE public.profile_score_rule SET status = CASE WHEN enabled = '1' THEN 'PUBLISHED' ELSE 'ARCHIVED' END
WHERE status IS NULL OR status = '';

-- 同源多生效行时只保留最新一条为 PUBLISHED，避免部分唯一索引创建失败
UPDATE public.profile_score_rule r
SET status = 'ARCHIVED', enabled = '0', update_time = CURRENT_TIMESTAMP
WHERE r.status = 'PUBLISHED' AND r.del_flag = '0'
  AND r.rule_id NOT IN (
      SELECT DISTINCT ON (tenant_id, source) rule_id
      FROM public.profile_score_rule
      WHERE status = 'PUBLISHED' AND del_flag = '0'
      ORDER BY tenant_id, source, create_time DESC NULLS LAST, rule_id DESC
  );

-- 旧数据没有发布时间: 用创建时间回填, 避免管理面显示空
UPDATE public.profile_score_rule SET published_at = create_time
WHERE status = 'PUBLISHED' AND published_at IS NULL;

-- 2. 查询索引
CREATE INDEX IF NOT EXISTS idx_profile_snap_latest
    ON public.profile_score_snapshot USING btree (tenant_id, source, subject_type, subject_id, calc_time DESC, snapshot_id DESC);
CREATE INDEX IF NOT EXISTS idx_profile_snap_rank
    ON public.profile_score_snapshot USING btree (tenant_id, source, total_score DESC);
CREATE INDEX IF NOT EXISTS idx_profile_rule_source
    ON public.profile_score_rule USING btree (tenant_id, source, status, create_time DESC);
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_rule_published
    ON public.profile_score_rule USING btree (tenant_id, source)
    WHERE (status = 'PUBLISHED' AND del_flag = '0');
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_rule_draft
    ON public.profile_score_rule USING btree (tenant_id, source)
    WHERE (status = 'DRAFT' AND del_flag = '0');

-- 3. 权限菜单
INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
     menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (11977, '画像维度编辑', 9070, 9, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:dimension:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '新增/修改/停用评分维度'),
    (11978, '画像规则编辑', 9070, 10, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:rule:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '创建/编辑/发布/归档评分规则'),
    (11979, '画像工作室', 9000, 2, 'profile-studio', 'smartdock/profile/studio', '', '1', '0', 'C', '0', '0', 'profile:score:query', 'edit', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '维度/权重/覆盖度治理')
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES
    (1, 11977), (1, 11978), (1, 11979),
    (6, 11977), (6, 11978), (6, 11979)
ON CONFLICT DO NOTHING;

COMMIT;
-- ===================== 2026-10-20_assistant_9req_quickfix.sql =====================
-- 2026-10-20 AI 助手九题快刀批（拍板页 20261020 全按推荐）
-- Q6 助手称呼配置列 + Q9 MiniMax 国内站预置种子
-- 幂等，可重复执行；与 baseline 同源双写（01_schema.sql / 02_reference.sql）。

BEGIN;

-- Q6：助手对外称呼（空=平台默认「SmartDock 小助手」；管理台可改，读侧两级默认合并）
ALTER TABLE public.assistant_config
    ADD COLUMN IF NOT EXISTS assistant_name character varying(50);

-- Q9：MiniMax 预置切国内站——文档域名白名单补 api.minimax.cn 与 platform.minimax.cn
-- （枚举 baseUrl 已改 https://api.minimax.cn/v1，官方文档现行端点；与 baseline/02_reference 同值）
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES
    (2110200000000000001, '000000', 'api.minimax.cn', 'MINIMAX', 'MiniMax 国内站 API（快刀批 Q9）', '1', 103, 1, '2026-10-20 12:00:00', NULL, NULL, '0'),
    (2110200000000000002, '000000', 'platform.minimax.cn', 'MINIMAX', 'MiniMax 国内站开放平台（快刀批 Q9）', '1', 103, 1, '2026-10-20 12:00:00', NULL, NULL, '0')
ON CONFLICT (domain_id) DO NOTHING;

-- Q9：MiniMax-M3.1-Flash 人民币价格种子（默认模型升级的计费配套；CNY 计价是硬约束，
-- 计费链 CNY 闸会过滤非 CNY 行——官方价 ¥1 / ¥0.1（缓存）/ ¥4 每百万 token；
-- 与 baseline/02_reference 同值）
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES
    (900000000000003105, '000000', 'MINIMAX', 'MiniMax-M3.1-Flash', 'CNY', 1.000000, 0.100000, 4.000000, 'https://platform.minimax.cn/docs/guides/pricing', '1', 'MiniMax 国内站定价种子（快刀批 Q9）；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行', NULL, NULL, '2026-10-20 12:00:00', NULL, NULL, '0', NULL, 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL)
ON CONFLICT (price_id) DO NOTHING;

COMMIT;
-- ===================== 2026-10-20_batch10_lifecycle.sql =====================
-- 2026-10-20 批10 多实例与数据生命周期
--
-- 覆盖: 回放任务表 / 重建留痕表 / 访客首见物化表(含回填) / 事件归档表 /
--       引擎配置加按源保留期两列 / 身份合并加拆分审计两列 / 模型配置存档加 model_type /
--       菜单(数据运维 C + 引擎健康 C + F 按钮)。
-- 幂等: 全部 IF NOT EXISTS / ON CONFLICT / WHERE NOT EXISTS, 可重复执行。
-- 分区明示不上(拍板 Q8-A/R3): 触发条件=事件总量过亿或单表过千万再立专项批。
BEGIN;

-- ---------------------------------------------------------------- 回放任务(批10 Q3)
CREATE TABLE IF NOT EXISTS analytics_replay_task (
    replay_id      bigint       NOT NULL,
    tenant_id      varchar(20)  NOT NULL DEFAULT '000000',
    source         varchar(32)  NOT NULL,
    from_day       date         NOT NULL,
    to_day         date         NOT NULL,
    chains         varchar(64)  NOT NULL,
    status         varchar(16)  NOT NULL,
    current_day    date,
    days_total     integer      NOT NULL DEFAULT 0,
    days_done      integer      NOT NULL DEFAULT 0,
    stats_before   varchar(2000),
    stats_after    varchar(2000),
    error_msg      varchar(1000),
    create_dept    bigint,
    create_by      bigint,
    create_time    timestamp    DEFAULT CURRENT_TIMESTAMP,
    update_by      bigint,
    update_time    timestamp,
    del_flag       char(1)      DEFAULT '0',
    CONSTRAINT pk_analytics_replay_task PRIMARY KEY (replay_id),
    CONSTRAINT ck_analytics_replay_status CHECK (status IN ('RUNNING', 'PAUSED', 'DONE', 'FAILED')),
    CONSTRAINT ck_analytics_replay_days CHECK (days_total >= 0 AND days_done >= 0)
);
CREATE INDEX IF NOT EXISTS idx_analytics_replay_tenant_source
    ON analytics_replay_task (tenant_id, source, create_time DESC);

-- ---------------------------------------------------------------- 重建留痕(批10 Q5)
CREATE TABLE IF NOT EXISTS analytics_rebuild_log (
    log_id      bigint      NOT NULL,
    tenant_id   varchar(20) NOT NULL,
    source      varchar(32) NOT NULL,
    kind        varchar(16) NOT NULL,
    duration_ms bigint      NOT NULL,
    sessions    integer,
    finished_at timestamp   NOT NULL,
    CONSTRAINT pk_analytics_rebuild_log PRIMARY KEY (log_id),
    CONSTRAINT ck_analytics_rebuild_kind CHECK (kind IN ('RECENT', 'MANUAL', 'REPLAY', 'UNMERGE'))
);
CREATE INDEX IF NOT EXISTS idx_analytics_rebuild_log_source
    ON analytics_rebuild_log (tenant_id, source, finished_at DESC);

-- ---------------------------------------------------------------- 访客首见物化(批10 Q7)
CREATE TABLE IF NOT EXISTS analytics_visitor_first_seen (
    tenant_id  varchar(20) NOT NULL,
    source     varchar(32) NOT NULL,
    visitor_key varchar(128) NOT NULL,
    first_seen timestamp   NOT NULL,
    CONSTRAINT pk_analytics_visitor_first_seen PRIMARY KEY (tenant_id, source, visitor_key)
);
-- 回填: 键口径与原全表聚合完全一致(COALESCE(NULLIF(anonymous_id,''), subject_id))
INSERT INTO analytics_visitor_first_seen (tenant_id, source, visitor_key, first_seen)
SELECT tenant_id, source, COALESCE(NULLIF(anonymous_id, ''), subject_id), min(occurred_time)
FROM profile_event
WHERE del_flag = '0'
GROUP BY 1, 2, 3
ON CONFLICT (tenant_id, source, visitor_key)
DO UPDATE SET first_seen = LEAST(analytics_visitor_first_seen.first_seen, EXCLUDED.first_seen);

-- ---------------------------------------------------------------- 事件归档表(批10 Q4)
-- 结构同 profile_event(不复制唯一约束: 归档只进不出, 由迁移 CTE 保证一行只归档一次)
CREATE TABLE IF NOT EXISTS profile_event_archive (LIKE profile_event INCLUDING DEFAULTS);
DO $$ BEGIN
    ALTER TABLE profile_event_archive ADD CONSTRAINT pk_profile_event_archive PRIMARY KEY (event_id);
EXCEPTION
    WHEN duplicate_object THEN NULL;
    -- 基线已建同表时 PG17 先抛 42P16 multiple primary keys 而非 42710, 同样视为已就绪
    WHEN invalid_table_definition THEN NULL;
END $$;
CREATE INDEX IF NOT EXISTS idx_profile_event_archive_source
    ON profile_event_archive (tenant_id, source, occurred_time DESC);

-- ---------------------------------------------------------------- 引擎配置: 按源保留期(批10 Q4)
ALTER TABLE profile_engine_config ADD COLUMN IF NOT EXISTS event_retention_days integer;
ALTER TABLE profile_engine_config ADD COLUMN IF NOT EXISTS event_archive char(1) DEFAULT '1' NOT NULL;
DO $$ BEGIN
    ALTER TABLE profile_engine_config ADD CONSTRAINT ck_profile_engine_event_retention
        CHECK (event_retention_days IS NULL OR event_retention_days BETWEEN 1 AND 36500);
EXCEPTION WHEN duplicate_object THEN NULL; END $$;
DO $$ BEGIN
    ALTER TABLE profile_engine_config ADD CONSTRAINT ck_profile_engine_event_archive
        CHECK (event_archive IN ('0', '1'));
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

-- ---------------------------------------------------------------- 身份合并: 拆分审计(批10 Q6)
ALTER TABLE profile_identity_merge ADD COLUMN IF NOT EXISTS reversed_at timestamp;
ALTER TABLE profile_identity_merge ADD COLUMN IF NOT EXISTS reversed_by varchar(64);

-- ---------------------------------------------------------------- 模型配置存档: model_type(批10 R5)
ALTER TABLE profile_model_config_snapshot ADD COLUMN IF NOT EXISTS model_type varchar(20);
-- 存量回填: 以模型当前类型为准(历史存档无更准的来源)
UPDATE profile_model_config_snapshot s
SET model_type = m.model_type
FROM profile_score_model m
WHERE s.model_id = m.model_id AND s.model_type IS NULL;

-- ---------------------------------------------------------------- 菜单(批10 C.1)
-- 数据运维(C): 回放任务 + 保留期配置 + 身份合并记录
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12001, '数据运维', 12000, 7, 'profile-ops', 'smartdock/profile/ops', '', '1', '0', 'C', '0', '0', 'profile:replay:query', 'time-range', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '事件回放/数据保留期/身份合并与拆分'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12001);

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12002, '引擎健康', 12000, 8, 'profile-health', 'smartdock/profile/health', '', '1', '0', 'C', '0', '0', 'profile:health:query', 'monitor', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '四指标/越线告警/重建耗时趋势'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12002);

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12003, '回放操作', 12001, 1, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:replay:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '发起回放/断点续跑/暂停'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12003);

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12004, '身份合并查询', 12001, 2, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:identity:query', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '合并记录列表'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12004);

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12005, '身份拆分', 12001, 3, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:identity:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '误合并拆分(不可逆,二次确认)'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12005);

-- 数据运维页保留期保存按钮: 接口是复核配置编辑(profile:review:edit), 按钮权限需挂到本页菜单树下,
-- 否则只授"数据运维"的角色看不到保存按钮
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12006, '保留期配置', 12001, 4, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:review:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '事件保留期保存'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12006);

-- ---------------------------------------------------------------- 重建读取水位(批10 P1-B 回修)
-- 双实例去重比较"读取水位"而非完成时刻: 重建执行期间写入的事件不会被误判为已覆盖
ALTER TABLE analytics_rebuild_log ADD COLUMN IF NOT EXISTS read_watermark timestamp;

COMMIT;
-- ===================== 2026-10-20_batch11_compliance.sql =====================
-- 2026-10-20 批11 安全合规：PII 脱敏清单 / 主体删除向导 / 导出审计 / 采集签名
--
-- 拍板 batch11-decision-board 全 A：
--   Q1 PII 表驱动脱敏（profile_pii_field + 三权限串 profile:pii:score/contact/behavior）
--   Q2 主体级删除向导（profile_deletion_log 审计，重算 kind=DELETION）
--   Q3 采集签名（analytics_site.sign_secret/sign_enabled，HMAC ±10 分钟 + nonce 防重放）
--   Q5 导出审计（profile_export_log + 管理员站内通知 + CSV 公式注入转义）
--
-- 幂等：IF NOT EXISTS / ON CONFLICT / 约束先 DROP IF EXISTS，可重复执行。
BEGIN;

-- ------------------------------------------------------------ 1. PII 字段清单（全局表，键名为主键）

CREATE TABLE IF NOT EXISTS public.profile_pii_field (
    field_key character varying(64) NOT NULL,
    mask_rule character varying(16) NOT NULL,
    remark character varying(200),
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    CONSTRAINT pk_profile_pii_field PRIMARY KEY (field_key),
    CONSTRAINT ck_profile_pii_field_rule CHECK (mask_rule IN ('MOBILE', 'EMAIL', 'IP', 'TERM', 'EDGE', 'FULL')),
    CONSTRAINT ck_profile_pii_field_enabled CHECK (enabled IN ('0', '1'))
);

COMMENT ON TABLE public.profile_pii_field IS 'PII 字段清单：键名→打码规则，出参 map 命中即打码（批11 Q1）';

INSERT INTO public.profile_pii_field (field_key, mask_rule, remark, enabled) VALUES
  ('phone',    'MOBILE', '手机号：保留前3后4', '1'),
  ('mobile',   'MOBILE', '手机号别名键', '1'),
  ('email',    'EMAIL',  '邮箱：保留首字符与域名', '1'),
  ('ip',       'IP',     'IP 地址：末两段打码', '1'),
  ('search_term', 'TERM', '搜索词：整段打码', '1'),
  ('keyword',  'TERM',   '搜索词别名键', '1'),
  ('address',  'EDGE',   '地址：保留首尾各一字符', '1'),
  ('name',     'EDGE',   '姓名：保留首尾各一字符', '1'),
  ('id_card',  'FULL',   '证件号：整串打码', '1'),
  ('idcard',   'FULL',   '证件号别名键', '1')
ON CONFLICT (field_key) DO NOTHING;

-- ------------------------------------------------------------ 2. 删除审计

CREATE TABLE IF NOT EXISTS public.profile_deletion_log (
    log_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) NOT NULL,
    subject_id character varying(64) NOT NULL,
    preview text,
    status character varying(16) NOT NULL,
    events_deleted bigint DEFAULT 0,
    archives_deleted bigint DEFAULT 0,
    sessions_deleted bigint DEFAULT 0,
    links_deleted bigint DEFAULT 0,
    snapshots_deleted bigint DEFAULT 0,
    members_deleted bigint DEFAULT 0,
    days_rebuilt integer DEFAULT 0,
    error_msg character varying(1000),
    executed_at timestamp without time zone,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_profile_deletion_log PRIMARY KEY (log_id),
    CONSTRAINT ck_profile_deletion_status CHECK (status IN ('EXECUTED', 'FAILED'))
);

COMMENT ON TABLE public.profile_deletion_log IS '主体级删除向导审计（批11 Q2）：预览快照+实际清理行数+重算天数';

CREATE INDEX IF NOT EXISTS idx_profile_deletion_time
    ON public.profile_deletion_log (tenant_id, create_time DESC);

-- ------------------------------------------------------------ 3. 导出审计

CREATE TABLE IF NOT EXISTS public.profile_export_log (
    log_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    segment_id bigint NOT NULL,
    segment_name character varying(128),
    row_count bigint NOT NULL DEFAULT 0,
    masked character(1) DEFAULT '1'::bpchar NOT NULL,
    file_hash character varying(16),
    reach_id bigint,
    export_by bigint,
    export_at timestamp without time zone,
    CONSTRAINT pk_profile_export_log PRIMARY KEY (log_id),
    CONSTRAINT ck_profile_export_masked CHECK (masked IN ('0', '1'))
);

COMMENT ON TABLE public.profile_export_log IS '分群成员 CSV 导出审计（批11 Q5）：行数/是否明文/文件哈希';

CREATE INDEX IF NOT EXISTS idx_profile_export_time
    ON public.profile_export_log (tenant_id, export_at DESC);

-- ------------------------------------------------------------ 4. 采集签名（站点级开关，默认关）

ALTER TABLE public.analytics_site ADD COLUMN IF NOT EXISTS sign_secret character varying(128);
ALTER TABLE public.analytics_site ADD COLUMN IF NOT EXISTS sign_enabled character(1) DEFAULT '0'::bpchar NOT NULL;

ALTER TABLE public.analytics_site DROP CONSTRAINT IF EXISTS ck_analytics_site_sign_enabled;
ALTER TABLE public.analytics_site
    ADD CONSTRAINT ck_analytics_site_sign_enabled CHECK (sign_enabled IN ('0', '1'));

-- ------------------------------------------------------------ 5. 重建类型扩 DELETION（删除向导派生重算）

ALTER TABLE public.analytics_rebuild_log DROP CONSTRAINT IF EXISTS ck_analytics_rebuild_kind;
ALTER TABLE public.analytics_rebuild_log
    ADD CONSTRAINT ck_analytics_rebuild_kind CHECK (kind IN ('RECENT', 'MANUAL', 'REPLAY', 'UNMERGE', 'DELETION'));

-- ------------------------------------------------------------ 6. 菜单（合规中心一页三块 + 列级权限按钮）
-- ID 段 12010-12017（11970-11991 已占用，12000=画像与分析目录）

INSERT INTO public.sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
   menu_type, visible, status, perms, icon, create_dept, create_by, create_time, remark)
VALUES
  (12010, '合规中心', 12000, 7, 'compliance', 'smartdock/profile/compliance', NULL, '1', '0',
   'C', '0', '0', 'profile:deletion:query', 'lock', 103, 1, '2026-10-20 00:00:00',
   '批11：PII 字段清单 / 主体删除向导 / 导出审计'),
  (12011, '删除-执行', 12010, 1, '', NULL, NULL, '1', '0',
   'F', '0', '0', 'profile:deletion:edit', '#', 103, 1, '2026-10-20 00:00:00', ''),
  (12012, '导出-审计查看', 12010, 2, '', NULL, NULL, '1', '0',
   'F', '0', '0', 'profile:export:query', '#', 103, 1, '2026-10-20 00:00:00', ''),
  (12013, 'PII-清单查看', 12010, 3, '', NULL, NULL, '1', '0',
   'F', '0', '0', 'profile:pii:query', '#', 103, 1, '2026-10-20 00:00:00', ''),
  (12014, 'PII-清单编辑', 12010, 4, '', NULL, NULL, '1', '0',
   'F', '0', '0', 'profile:pii:edit', '#', 103, 1, '2026-10-20 00:00:00', ''),
  (12015, '画像-看分数', 9070, 1, '', NULL, NULL, '1', '0',
   'F', '0', '0', 'profile:pii:score', '#', 103, 1, '2026-10-20 00:00:00', '列级：主体分数/维度'),
  (12016, '画像-看联系方式', 9070, 2, '', NULL, NULL, '1', '0',
   'F', '0', '0', 'profile:pii:contact', '#', 103, 1, '2026-10-20 00:00:00', '列级：电话/邮箱等原文'),
  (12017, '画像-看行为明细', 9070, 3, '', NULL, NULL, '1', '0',
   'F', '0', '0', 'profile:pii:behavior', '#', 103, 1, '2026-10-20 00:00:00', '列级：会话时间线/上下文')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name,
  parent_id = EXCLUDED.parent_id,
  order_num = EXCLUDED.order_num,
  path = EXCLUDED.path,
  component = EXCLUDED.component,
  menu_type = EXCLUDED.menu_type,
  visible = '0',
  status = '0',
  perms = EXCLUDED.perms,
  icon = EXCLUDED.icon,
  remark = EXCLUDED.remark;

-- 合规中心页面默认只授超管角色（role_id=1）；列级三权限不授普通角色 → 无权限者看打码视图
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id FROM public.sys_menu m
WHERE m.menu_id IN (12010, 12011, 12012, 12013, 12014, 12015, 12016, 12017)
ON CONFLICT DO NOTHING;

COMMIT;
-- ===================== 2026-10-20_collect_quality.sql =====================
-- =====================================================================
-- 批7 采集质量：丢弃留痕表（robot/domain_mismatch/oversize/duplicate/schema_invalid）
-- 可重复执行（IF NOT EXISTS）。同步合入 baseline/07_analytics.sql。
-- =====================================================================

CREATE TABLE IF NOT EXISTS public.analytics_collect_log (
    log_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    site_key character varying(64) NOT NULL,
    drop_reason character varying(32) NOT NULL,
    event_count integer DEFAULT 1 NOT NULL,
    ip_hash character varying(64),
    user_agent character varying(512),
    origin_host character varying(255),
    detail character varying(500),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_analytics_collect_log PRIMARY KEY (log_id)
);

CREATE INDEX IF NOT EXISTS idx_analytics_collect_log_time
    ON public.analytics_collect_log USING btree (tenant_id, source, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_analytics_collect_log_reason
    ON public.analytics_collect_log USING btree (tenant_id, source, drop_reason);
-- ===================== 2026-10-20_menu_fixes.sql =====================
-- 二期批7前置快赢: 菜单结构修正
-- 1) 11987(数据分析编辑) 原挂在 9070(用户画像) 下, 只勾数据分析菜单的角色拿不到编辑权限 → 挂到 11986(数据分析)
-- 2) 9070 remark 提到不存在的 "AI诊断" 能力 → 移除
UPDATE public.sys_menu SET parent_id = 11986 WHERE menu_id = 11987 AND parent_id = 9070;
UPDATE public.sys_menu SET remark = '用户画像查询(综合分/4维/排行)' WHERE menu_id = 9070 AND remark LIKE '%AI诊断%';
-- ===================== 2026-10-20_menu_ia_profile_group.sql =====================
-- 2026-10-20 菜单 IA：画像与分析独立成顶级组（双引擎定位）
--
-- 背景：二期画像能力的 6 个页面此前平铺在「任务中心」下，与任务流混装且
-- order_num 撞车（两个 1、两个 3、两个 4、三个 6）。本迁移把画像域迁入
-- 新的顶级目录「画像与分析」(12000, path=insight)，任务中心收窄为纯任务流；
-- 同时删除隐藏的 RuoYi「PLUS 官网」框架外链。
--
-- 幂等：全部使用 ON CONFLICT / 条件更新，可重复执行。
-- ID 段：12000 起（11970-11987 已被画像/分析菜单占用，11990+ 留二期窗口）。
BEGIN;

INSERT INTO public.sys_menu
  (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache,
   menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12000, '画像与分析', 0, 79, 'insight', NULL, NULL, '1', '0',
   'M', '0', '0', '', 'peoples', 103, 1, '2026-10-20 00:00:00', NULL, NULL,
   '双引擎之一：画像/分群/复核/分析中心')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name,
  parent_id = EXCLUDED.parent_id,
  order_num = EXCLUDED.order_num,
  path = EXCLUDED.path,
  icon = EXCLUDED.icon,
  visible = '0',
  status = '0',
  remark = EXCLUDED.remark;

-- 画像 6 页迁入新组（path 不变，前端路由前缀由父级 path 决定 → /insight/*）
UPDATE public.sys_menu SET parent_id = 12000, order_num = 1 WHERE menu_id = 9070;  -- 用户画像
UPDATE public.sys_menu SET parent_id = 12000, order_num = 2 WHERE menu_id = 11979; -- 画像工作室
UPDATE public.sys_menu SET parent_id = 12000, order_num = 3 WHERE menu_id = 11980; -- 画像 RFM
UPDATE public.sys_menu SET parent_id = 12000, order_num = 4 WHERE menu_id = 11981; -- 画像分群
UPDATE public.sys_menu SET parent_id = 12000, order_num = 5 WHERE menu_id = 11982; -- 低分复核
UPDATE public.sys_menu SET parent_id = 12000, order_num = 6 WHERE menu_id = 11986; -- 数据分析

-- 任务中心收窄为纯任务流，order 连续无撞车
UPDATE public.sys_menu SET order_num = 1 WHERE menu_id = 9001;  -- 任务管理
UPDATE public.sys_menu SET order_num = 2 WHERE menu_id = 9005;  -- 我的待办
UPDATE public.sys_menu SET order_num = 3 WHERE menu_id = 9020;  -- 我的消息
UPDATE public.sys_menu SET order_num = 4 WHERE menu_id = 11970; -- 审核队列
UPDATE public.sys_menu SET order_num = 5 WHERE menu_id = 9040;  -- 数据看板

-- 角色映射：超管始终可见；原先能看画像页的角色同步获得新组入口
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12000
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9070, 11979, 11980, 11981, 11982, 11986)
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 12000)
ON CONFLICT DO NOTHING;

-- 删除隐藏的框架外链（菜单 4：PLUS官网）
DELETE FROM public.sys_role_menu WHERE menu_id = 4;
DELETE FROM public.sys_menu WHERE menu_id = 4;

COMMIT;
-- ===================== 2026-10-20_profile_ops.sql =====================
-- 批9 画像运营化: 分群定时刷新 / 复核SLA / 触达审计 / 模型版本纪律
-- 可重复执行(IF NOT EXISTS / ON CONFLICT); baseline 01_schema.sql 已同步

-- 1) 分群刷新模式: OFF=关闭 / DAILY=每天 / HOURLY=每小时(默认 OFF, 存量行为不变)
ALTER TABLE public.profile_segment
    ADD COLUMN IF NOT EXISTS refresh_mode character varying(16) DEFAULT 'OFF'::character varying NOT NULL;
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_profile_segment_refresh_mode') THEN
        ALTER TABLE public.profile_segment
            ADD CONSTRAINT ck_profile_segment_refresh_mode CHECK (refresh_mode IN ('OFF', 'DAILY', 'HOURLY'));
    END IF;
END $$;

-- 2) 复核 SLA 天数(按业务源, 挂引擎配置; 默认 7 天)
ALTER TABLE public.profile_engine_config
    ADD COLUMN IF NOT EXISTS review_sla_days integer DEFAULT 7 NOT NULL;
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_profile_engine_sla_days') THEN
        ALTER TABLE public.profile_engine_config
            ADD CONSTRAINT ck_profile_engine_sla_days CHECK (review_sla_days BETWEEN 1 AND 365);
    END IF;
END $$;

-- 3) 评分模型发布状态: DRAFT=草稿(不影响线上) / PUBLISHED=生效 / ARCHIVED=历史版本(默认 PUBLISHED, 存量即已发布)
ALTER TABLE public.profile_score_model
    ADD COLUMN IF NOT EXISTS status character varying(16) DEFAULT 'PUBLISHED'::character varying NOT NULL;
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_profile_score_model_status') THEN
        ALTER TABLE public.profile_score_model
            ADD CONSTRAINT ck_profile_score_model_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED'));
    END IF;
END $$;

-- 4) 触达批次(审计留痕; channel=inapp 站内通知 / export 成员导出留痕共用此表)
CREATE TABLE IF NOT EXISTS public.profile_reach_batch (
    reach_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    segment_id bigint NOT NULL,
    segment_name character varying(100),
    channel character varying(16) DEFAULT 'inapp'::character varying NOT NULL,
    title character varying(200),
    content character varying(1000),
    masked character(1) DEFAULT '0'::bpchar,
    total_count integer DEFAULT 0 NOT NULL,
    success_count integer DEFAULT 0 NOT NULL,
    fail_count integer DEFAULT 0 NOT NULL,
    retry_count integer DEFAULT 0 NOT NULL,
    status character varying(16) DEFAULT 'RUNNING'::character varying NOT NULL,
    error_msg character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_reach_batch PRIMARY KEY (reach_id),
    CONSTRAINT ck_profile_reach_channel CHECK (channel IN ('inapp', 'export')),
    CONSTRAINT ck_profile_reach_status CHECK (status IN ('RUNNING', 'DONE', 'PARTIAL', 'FAILED'))
);
CREATE INDEX IF NOT EXISTS idx_profile_reach_batch_segment
    ON public.profile_reach_batch USING btree (tenant_id, segment_id, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_profile_reach_batch_source
    ON public.profile_reach_batch USING btree (tenant_id, source, create_time DESC);

-- 5) 触达逐人明细(收件人快照+幂等键: 同批次同用户只发一次; 重试只重发失败者)
CREATE TABLE IF NOT EXISTS public.profile_reach_item (
    item_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    reach_id bigint NOT NULL,
    subject_type character varying(32),
    subject_id character varying(64),
    user_id bigint,
    user_name character varying(64),
    dedup_key character varying(128) NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    error_msg character varying(500),
    sent_time timestamp without time zone,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_profile_reach_item PRIMARY KEY (item_id),
    CONSTRAINT uk_profile_reach_item UNIQUE (reach_id, dedup_key),
    CONSTRAINT ck_profile_reach_item_status CHECK (status IN ('PENDING', 'SUCCESS', 'FAILED'))
);
CREATE INDEX IF NOT EXISTS idx_profile_reach_item_user
    ON public.profile_reach_item USING btree (tenant_id, user_id);
CREATE INDEX IF NOT EXISTS idx_profile_reach_item_reach_status
    ON public.profile_reach_item USING btree (reach_id, status);

-- 6) 模型配置版本存档(发布时把生效配置快照留档, 支持历史 diff 与一键回滚)
CREATE TABLE IF NOT EXISTS public.profile_model_config_snapshot (
    config_snapshot_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    model_id bigint NOT NULL,
    model_code character varying(64) NOT NULL,
    model_version character varying(32) NOT NULL,
    config jsonb DEFAULT '{}'::jsonb NOT NULL,
    score_max numeric(8,2) DEFAULT 100 NOT NULL,
    published_by bigint,
    published_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_model_config_snapshot PRIMARY KEY (config_snapshot_id),
    CONSTRAINT uk_profile_model_config_snapshot UNIQUE (tenant_id, model_id, model_version)
);
CREATE INDEX IF NOT EXISTS idx_profile_model_cfg_snap_model
    ON public.profile_model_config_snapshot USING btree (tenant_id, model_id, published_at DESC);
-- ===================== 2026-10-20_profile_reach_menu.sql =====================
-- 批9 画像运营化: 触达/导出权限按钮(挂 9070 用户画像下, 与画像域 F 按钮同风格)
-- 可重复执行; baseline 02_reference.sql 已同步
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 11990, '画像触达查询', 9070, 20, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:reach:query', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '触达记录/逐人明细/导出记录查看'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 11990);

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 11991, '画像触达与导出', 9070, 21, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:reach:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '发通知/失败重试/成员导出(明文)'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 11991);

-- 角色授权: 管理员角色(role_id=1)默认全量(F 按钮对超管天然可见, 此处给 member 之外的运营角色留位);
-- 演示库仅超管使用触达能力, 不给 user001 授权(双视角验收用)
-- ===================== 2026-10-21_assistant_tool_gate.sql =====================
-- 2026-10-21 批1 Q1=B（开关矩阵）：assistant_config 新增 tool_gate 列
-- 存租户级工具档位覆盖 JSON（工具名→off/member/admin），空=全部按内置门槛。
-- text 存 JSON 字符串（避开 jsonb ::cast 写入链），读侧 AssistantConfigService.parseToolGate 容错解析。
-- 幂等可重跑。

ALTER TABLE public.assistant_config ADD COLUMN IF NOT EXISTS tool_gate text;
-- ===================== 2026-10-21_key_mgmt_provider_default_base_url.sql =====================
-- 2026-10-21 批1 钥匙管理：标准厂商空 base_url 补官方默认地址
-- 背景：批0 实证——空 base_url 的配置行会让运行时静默回退框架默认 api.openai.com
-- （本网络被 DNS 污染=30s 建连超时）。后端已改为保存时自动补齐（AiProvider.defaultBaseUrl，
-- updateAccess/addKey/upsert 三处同口径），本迁移修复存量空地址行。
-- 口径：与后端枚举 AiProvider 完全一致；CUSTOM 厂商不补（必须手填）。
-- 幂等可重跑：仅命中空地址行，补过即不再命中。

UPDATE ai_config SET base_url = 'https://api.openai.com/v1'          WHERE provider = 'OPENAI'          AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://api.deepseek.com/v1'       WHERE provider = 'DEEPSEEK'        AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://dashscope.aliyuncs.com/compatible-mode/v1' WHERE provider = 'QWEN'          AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://open.bigmodel.cn/api/paas/v4'              WHERE provider = 'ZHIPU'         AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://api.moonshot.ai/v1'        WHERE provider = 'KIMI'            AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://qianfan.baidubce.com/v2'   WHERE provider = 'BAIDU_QIANFAN'   AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://api.hunyuan.cloud.tencent.com/v1'           WHERE provider = 'TENCENT_HUNYUAN' AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://spark-api-open.xf-yun.com/v1'              WHERE provider = 'XFYUN_SPARK'   AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://api.minimax.cn/v1'         WHERE provider = 'MINIMAX'        AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://api.siliconflow.cn/v1'     WHERE provider = 'SILICONFLOW'    AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://opencode.ai/zen/go/v1'     WHERE provider = 'OPENCODE'       AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://api.stepfun.com/v1'        WHERE provider = 'STEPFUN'        AND COALESCE(trim(base_url), '') = '';
UPDATE ai_config SET base_url = 'https://openrouter.ai/api/v1'      WHERE provider = 'OPENROUTER'     AND COALESCE(trim(base_url), '') = '';

UPDATE ai_provider_access SET base_url = 'https://api.openai.com/v1'          WHERE provider = 'OPENAI'          AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://api.deepseek.com/v1'       WHERE provider = 'DEEPSEEK'        AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://dashscope.aliyuncs.com/compatible-mode/v1' WHERE provider = 'QWEN'          AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://open.bigmodel.cn/api/paas/v4'              WHERE provider = 'ZHIPU'         AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://api.moonshot.ai/v1'        WHERE provider = 'KIMI'            AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://qianfan.baidubce.com/v2'   WHERE provider = 'BAIDU_QIANFAN'   AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://api.hunyuan.cloud.tencent.com/v1'           WHERE provider = 'TENCENT_HUNYUAN' AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://spark-api-open.xf-yun.com/v1'              WHERE provider = 'XFYUN_SPARK'   AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://api.minimax.cn/v1'         WHERE provider = 'MINIMAX'        AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://api.siliconflow.cn/v1'     WHERE provider = 'SILICONFLOW'    AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://opencode.ai/zen/go/v1'     WHERE provider = 'OPENCODE'       AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://api.stepfun.com/v1'        WHERE provider = 'STEPFUN'        AND COALESCE(trim(base_url), '') = '';
UPDATE ai_provider_access SET base_url = 'https://openrouter.ai/api/v1'      WHERE provider = 'OPENROUTER'     AND COALESCE(trim(base_url), '') = '';
-- ===================== 2026-10-21_mcp_pilot_tables.sql =====================
-- 2026-10-21 批2 Q2=A（MCP 试点包）：mcp_server / mcp_call_log 两表（可重复执行）

-- =====================================================================
-- 批2 Q2=A（MCP 试点包，2026-10-21）：外部 MCP 服务注册 + 调用审计两表
-- 设计口径：试点=平台级共享（tenant_id 预留，试点行恒 '000000'）；
-- read_only 恒 '1'（试点只收只读服务）；密钥/敏感头 headers 加密存储。
-- =====================================================================

-- MCP 服务注册表（管理台「外部工具」页签维护；STDIO/STREAMABLE_HTTP/SSE 三传输）
CREATE TABLE IF NOT EXISTS public.mcp_server (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    server_name character varying(50) NOT NULL,
    display_name character varying(100),
    transport_type character varying(20) NOT NULL,
    command character varying(255),
    args text,
    url character varying(500),
    headers text,
    read_only character(1) DEFAULT '1'::bpchar NOT NULL,
    enabled character(1) DEFAULT '0'::bpchar NOT NULL,
    remark character varying(255),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone,
    CONSTRAINT pk_mcp_server PRIMARY KEY (id),
    -- 试点物理删（审计表留痕），不引入逻辑删避免同名重建撞键
    CONSTRAINT uk_mcp_server_name UNIQUE (server_name, tenant_id),
    CONSTRAINT ck_mcp_transport CHECK (transport_type IN ('STDIO', 'STREAMABLE_HTTP', 'SSE')),
    CONSTRAINT ck_mcp_readonly CHECK (read_only = '1'),
    CONSTRAINT ck_mcp_enabled CHECK (enabled IN ('0', '1'))
);
CREATE INDEX IF NOT EXISTS idx_mcp_server_tenant ON public.mcp_server (tenant_id, enabled);

-- MCP 工具调用审计（挂载/每次真实调用两态都落账：MOUNT_OK/MOUNT_ERROR/CALL_OK/CALL_ERROR/RATE_LIMITED）
CREATE TABLE IF NOT EXISTS public.mcp_call_log (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint,
    server_name character varying(50) NOT NULL,
    tool_name character varying(100),
    action character varying(20) NOT NULL,
    status character(1) DEFAULT '0'::bpchar NOT NULL,
    duration_ms integer,
    error_msg character varying(500),
    create_time timestamp without time zone,
    CONSTRAINT pk_mcp_call_log PRIMARY KEY (id),
    CONSTRAINT ck_mcp_call_action CHECK (action IN ('MOUNT_OK', 'MOUNT_ERROR', 'CALL_OK', 'CALL_ERROR', 'RATE_LIMITED')),
    CONSTRAINT ck_mcp_call_status CHECK (status IN ('0', '1'))
);
CREATE INDEX IF NOT EXISTS idx_mcp_call_tenant_time ON public.mcp_call_log (tenant_id, create_time DESC);
-- ===================== 2026-10-22_assistant_compaction.sql =====================
-- 批A-2（2026-10-22 拍板 Q9-A）：自动压缩记录表（链式审计）
-- 背景：压缩目前只落 assistant_message 的 system 分隔条，无法审计「压了几次、
--       每次前后多少、上一条是谁」。本表一行一次压缩，prev_id 指向上一条同会话记录。
-- 可重复执行（幂等）。

CREATE TABLE IF NOT EXISTS public.assistant_compaction (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    conversation_id bigint NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128),
    trigger_type character varying(16) DEFAULT 'AUTO'::character varying NOT NULL,
    status character varying(16) DEFAULT 'SUCCESS'::character varying NOT NULL,
    before_tokens integer NOT NULL,
    after_tokens integer NOT NULL,
    before_messages integer NOT NULL,
    after_messages integer NOT NULL,
    summary text,
    reason character varying(64),
    prev_id bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_compaction_pk PRIMARY KEY (id)
);

-- 已建表环境补列（Q9-A：摘要正文 + 原因；幂等）
ALTER TABLE public.assistant_compaction ADD COLUMN IF NOT EXISTS summary text;
ALTER TABLE public.assistant_compaction ADD COLUMN IF NOT EXISTS reason character varying(64);

CREATE INDEX IF NOT EXISTS idx_asst_comp_conv
    ON public.assistant_compaction (tenant_id, conversation_id, id);

-- 二审 P2：保留期清理按 create_time 过滤分批删——补时间索引（幂等）
CREATE INDEX IF NOT EXISTS idx_asst_comp_time
    ON public.assistant_compaction (create_time);
-- ===================== 2026-10-22_mcp_calllog_index_retention.sql =====================
-- G4-#5（2026-10-22）：MCP 调用审计表补服务维度索引
-- 背景：管理页审计查询按 server_name 等值 + create_time DESC 分页；现有唯一索引
-- idx_mcp_call_tenant_time 首列是 tenant_id——超管全量路径用不上、服务过滤路径
-- 首列缺失退化顺序扫描。本索引与该查询模式精确匹配。
-- 可重复执行（幂等）；保留期清理（90 天）由后端定时任务实现，无需 DDL。

CREATE INDEX IF NOT EXISTS idx_mcp_call_server_time
    ON public.mcp_call_log (server_name, create_time DESC);
-- ===================== 2026-10-22_mcp_calllog_retention_index.sql =====================
-- G4 三审回修（2026-10-22）：审计保留期清理的支撑索引
-- 背景：每日清理 DELETE ... WHERE create_time < cutoff（分批 5000 子查询）；既有两个
-- 索引前导列分别是 tenant_id / server_name，create_time 无前导索引 → 每批顺序扫
-- （dspro/dsflash 双席共识 P2）。本索引专供清理路径；可重复执行。

CREATE INDEX IF NOT EXISTS idx_mcp_call_create_time
    ON public.mcp_call_log (create_time);
-- ===================== 2026-10-22_mcp_elicit_audit_action.sql =====================
-- G3 三审回修（双席共识 P0）：mcp_call_log.action CHECK 约束补 ELICIT_* 五值
-- 背景：G3-A1 elicitation 反问桥写入 ELICIT_ASK/ACCEPT/DECLINE/CANCEL/TIMEOUT 审计，
-- 原五值约束 100% 拒收（异常被 audit() 静默吞掉，审计账本零落库）。
-- 可重复执行（幂等）：DROP IF EXISTS + ADD。

ALTER TABLE public.mcp_call_log DROP CONSTRAINT IF EXISTS ck_mcp_call_action;

ALTER TABLE public.mcp_call_log ADD CONSTRAINT ck_mcp_call_action CHECK (
    action IN ('MOUNT_OK', 'MOUNT_ERROR', 'CALL_OK', 'CALL_ERROR', 'RATE_LIMITED',
               'ELICIT_ASK', 'ELICIT_ACCEPT', 'ELICIT_DECLINE', 'ELICIT_CANCEL', 'ELICIT_TIMEOUT')
);
-- ===================== 2026-10-22_support_changelog_menu.sql =====================
-- 2026-10-22：修复「系统支持」白屏——补回迁移漏搬的「更新日志」子菜单
-- 背景：开源迁移基线只搬了顶级目录 9180，未搬子菜单 9160（git 全历史无 9160 记录），
--       前端 views/smartdock/changelog 与首页「全部日志 →」入口仍在，访问 /support 无子路由 → 白屏。
-- 口径：更新日志为纯前端静态页（无后端接口）；与母仓差异——反馈中心未迁移（本仓无对应页面），
--       可见范围改为全体登录角色（首页对所有角色展示入口）。
-- 可重复执行（幂等）：菜单 ON CONFLICT DO UPDATE 校正，授权 DO NOTHING。

INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param,
     is_frame, is_cache, menu_type, visible, status, perms, icon,
     create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (9160, '更新日志', 9180, 1, 'changelog', 'smartdock/changelog/index', '',
     '1', '0', 'C', '0', '0', '', 'log',
     103, 1, now(), NULL, NULL, '系统版本迭代记录(纯前端静态页, 全体登录角色可见)')
ON CONFLICT (menu_id) DO UPDATE SET
    parent_id = EXCLUDED.parent_id,
    path = EXCLUDED.path,
    component = EXCLUDED.component,
    menu_type = EXCLUDED.menu_type,
    visible = EXCLUDED.visible,
    status = EXCLUDED.status,
    perms = EXCLUDED.perms,
    remark = EXCLUDED.remark,
    update_time = now();

UPDATE public.sys_menu
   SET remark = '系统支持目录(更新日志; 纯前端静态页)', update_time = now()
 WHERE menu_id = 9180;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
  FROM public.sys_role r
 CROSS JOIN (VALUES (9180), (9160)) AS m(menu_id)
 WHERE r.del_flag = '0' AND r.status = '0'
ON CONFLICT (role_id, menu_id) DO NOTHING;
-- ===================== 2026-10-23_drop_external_collect.sql =====================
-- 2026-10-23 拍板：移除外部网站接入能力（公开采集口/SDK/siteKey 全链下线）
-- 系统回归内部数据源：业务系统经 ProfileEventPublisher 喂事件，离线数据走 CSV 补录。
-- 本迁移可重复执行：仅删除外部采集专属的两张表（幂等）。
DROP TABLE IF EXISTS public.analytics_site;
DROP TABLE IF EXISTS public.analytics_collect_log;
-- ===================== 2026-10-23_n1_api_format_price_source.sql =====================
-- N1 批（2026-10-23）：接口格式三选一 + 价格来源标记（可重复执行）
-- Q5-A：老配置/老钥匙默认 CHAT_COMPLETIONS，行为不变
ALTER TABLE public.ai_config
    ADD COLUMN IF NOT EXISTS api_format character varying(24) DEFAULT 'CHAT_COMPLETIONS'::character varying NOT NULL;

ALTER TABLE public.ai_provider_access
    ADD COLUMN IF NOT EXISTS api_format character varying(24) DEFAULT 'CHAT_COMPLETIONS'::character varying NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_config_api_format') THEN
        ALTER TABLE public.ai_config
            ADD CONSTRAINT ck_ai_config_api_format
            CHECK (api_format IN ('CHAT_COMPLETIONS', 'ANTHROPIC_MESSAGES', 'RESPONSES'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_provider_access_api_format') THEN
        ALTER TABLE public.ai_provider_access
            ADD CONSTRAINT ck_ai_provider_access_api_format
            CHECK (api_format IN ('CHAT_COMPLETIONS', 'ANTHROPIC_MESSAGES', 'RESPONSES'));
    END IF;
END $$;

-- Q6-A：价格行来源与手工覆盖标记（models.dev 同步不覆盖人工价）
ALTER TABLE public.ai_model_price
    ADD COLUMN IF NOT EXISTS price_source character varying(16) DEFAULT 'MANUAL'::character varying NOT NULL;

-- manual_override 首建时把存量行一并锁住：迁移前的价格全是人工维护的，
-- 默认 '0' 会让第一次 models.dev 同步把它们覆盖掉。包在「列不存在才执行」里保证可重跑
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'public' AND table_name = 'ai_model_price' AND column_name = 'manual_override'
    ) THEN
        ALTER TABLE public.ai_model_price
            ADD COLUMN manual_override character(1) DEFAULT '0'::bpchar NOT NULL;
        UPDATE public.ai_model_price SET manual_override = '1';
    END IF;
END $$;

ALTER TABLE public.ai_model_price
    ADD COLUMN IF NOT EXISTS last_synced_at timestamp without time zone;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_model_price_source') THEN
        ALTER TABLE public.ai_model_price
            ADD CONSTRAINT ck_ai_model_price_source
            CHECK (price_source IN ('MANUAL', 'MODELS_DEV', 'IMPORT'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_ai_model_price_manual_override') THEN
        ALTER TABLE public.ai_model_price
            ADD CONSTRAINT ck_ai_model_price_manual_override
            CHECK (manual_override IN ('0', '1'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_ai_model_price_source
    ON public.ai_model_price (tenant_id, price_source)
    WHERE del_flag = '0';
-- ===================== 2026-10-23_n3_announcement_feedback_changelog.sql =====================
-- 2026-10-23 N3：公告专业化 + 反馈中心 + 更新日志数据库驱动
-- 可重复执行：列 ADD IF NOT EXISTS / 表 IF NOT EXISTS / 菜单 ON CONFLICT DO UPDATE / 授权 DO NOTHING

-- ===== 1. 公告：置顶 / 发布时间 / 过期时间 =====
ALTER TABLE public.sys_notice ADD COLUMN IF NOT EXISTS is_top char(1) DEFAULT '0'::bpchar;
ALTER TABLE public.sys_notice ADD COLUMN IF NOT EXISTS publish_time timestamp(6) without time zone;
ALTER TABLE public.sys_notice ADD COLUMN IF NOT EXISTS expire_time timestamp(6) without time zone;

COMMENT ON COLUMN public.sys_notice.is_top IS '置顶 0=否 1=是';
COMMENT ON COLUMN public.sys_notice.publish_time IS '发布时间；为空视为立即发布';
COMMENT ON COLUMN public.sys_notice.expire_time IS '过期时间；为空=长期有效';

CREATE INDEX IF NOT EXISTS idx_sys_notice_portal
    ON public.sys_notice (tenant_id, status, is_top DESC, publish_time DESC);

-- ===== 2. 公告已读（按人一行） =====
CREATE TABLE IF NOT EXISTS public.sys_notice_read (
    notice_id bigint NOT NULL,
    user_id   bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    read_time timestamp(6) without time zone DEFAULT now(),
    CONSTRAINT pk_sys_notice_read PRIMARY KEY (notice_id, user_id)
);

COMMENT ON TABLE public.sys_notice_read IS '公告已读记录（公告+用户唯一）';

CREATE INDEX IF NOT EXISTS idx_sys_notice_read_user
    ON public.sys_notice_read (tenant_id, user_id);

-- ===== 3. 站内通知支持跳转链接 =====
ALTER TABLE public.notice ADD COLUMN IF NOT EXISTS ref_url character varying(500);
COMMENT ON COLUMN public.notice.ref_url IS '点击通知跳转的前端路由（可空）';

-- ===== 4. 反馈中心 =====
CREATE TABLE IF NOT EXISTS public.feedback (
    feedback_id   bigint NOT NULL,
    tenant_id     character varying(20) NOT NULL DEFAULT '000000'::character varying,
    title         character varying(200) NOT NULL,
    content       character varying(2000) NOT NULL,
    feedback_type character varying(20) NOT NULL,
    oss_ids       character varying(500),
    contact       character varying(100),
    context_json  text,
    status        character varying(16) NOT NULL DEFAULT 'PENDING'::character varying,
    handler_id    bigint,
    handler_name  character varying(64),
    handle_note   character varying(1000),
    handle_time   timestamp(6) without time zone,
    create_dept   bigint,
    create_by     bigint,
    create_time   timestamp(6) without time zone,
    update_by     bigint,
    update_time   timestamp(6) without time zone,
    del_flag      char(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_feedback PRIMARY KEY (feedback_id),
    CONSTRAINT ck_feedback_type CHECK (feedback_type::text = ANY (ARRAY['BUG','EXPERIENCE','SUGGEST','OTHER']::text[])),
    CONSTRAINT ck_feedback_status CHECK (status::text = ANY (ARRAY['PENDING','PROCESSING','RESOLVED','CLOSED']::text[]))
);

COMMENT ON TABLE public.feedback IS '产品反馈（单表；最近一次处理意见覆盖式存储）';
COMMENT ON COLUMN public.feedback.feedback_type IS 'BUG=缺陷 EXPERIENCE=体验 SUGGEST=建议 OTHER=其它';
COMMENT ON COLUMN public.feedback.context_json IS '提交时自动采集的页面/浏览器/版本上下文（JSON）';

CREATE INDEX IF NOT EXISTS idx_feedback_status ON public.feedback (status);
CREATE INDEX IF NOT EXISTS idx_feedback_create_by ON public.feedback (create_by);
CREATE INDEX IF NOT EXISTS idx_feedback_tenant_status
    ON public.feedback (tenant_id, status, create_time DESC);

-- ===== 5. 更新日志（全局表，已在 tenant.excludes） =====
CREATE TABLE IF NOT EXISTS public.dcs_changelog (
    log_id         bigint NOT NULL,
    version        character varying(32) NOT NULL,
    title          character varying(200) NOT NULL,
    items          text NOT NULL DEFAULT '[]'::text,
    target_tenants text NOT NULL DEFAULT '[]'::text,
    status         char(1) NOT NULL DEFAULT '0'::bpchar,
    publish_time   timestamp(6) without time zone,
    create_dept    bigint,
    create_by      bigint,
    create_time    timestamp(6) without time zone,
    update_by      bigint,
    update_time    timestamp(6) without time zone,
    del_flag       char(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_changelog PRIMARY KEY (log_id),
    CONSTRAINT ck_changelog_status CHECK (status::text = ANY (ARRAY['0','1']::text[]))
);

COMMENT ON TABLE public.dcs_changelog IS '更新日志（全局；visible 由 target_tenants 名单控制）';
COMMENT ON COLUMN public.dcs_changelog.items IS '条目 JSON：[{"type":"new|optimize|fix","text":"..."}]';
COMMENT ON COLUMN public.dcs_changelog.target_tenants IS '推送租户名单 JSON：["000000",...]';
COMMENT ON COLUMN public.dcs_changelog.status IS '0=草稿 1=已发布';

CREATE UNIQUE INDEX IF NOT EXISTS uk_changelog_version
    ON public.dcs_changelog (version) WHERE (del_flag = '0'::bpchar);
CREATE INDEX IF NOT EXISTS idx_changelog_status_publish
    ON public.dcs_changelog (status, publish_time DESC);

-- ===== 6. 菜单与权限 =====
-- 6.1 公告（系统支持目录下，全体登录角色可见）
INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param,
     is_frame, is_cache, menu_type, visible, status, perms, icon,
     create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (9150, '公告', 9180, 0, 'announcement', 'smartdock/announcement/index', '',
     '1', '0', 'C', '0', '0', 'smartdock:announcement:list', 'message',
     103, 1, now(), NULL, NULL, '公告卡片流与文章页（全体登录角色）')
ON CONFLICT (menu_id) DO UPDATE SET
    parent_id = EXCLUDED.parent_id, path = EXCLUDED.path, component = EXCLUDED.component,
    menu_type = EXCLUDED.menu_type, visible = EXCLUDED.visible, status = EXCLUDED.status,
    perms = EXCLUDED.perms, remark = EXCLUDED.remark, update_time = now();

-- 6.2 更新日志：补列表权限 + 四个按钮
UPDATE public.sys_menu SET perms = 'smartdock:changelog:list', remark = '系统版本迭代记录（数据库驱动）', update_time = now()
 WHERE menu_id = 9160;

INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param,
     is_frame, is_cache, menu_type, visible, status, perms, icon,
     create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (9161, '日志查询', 9160, 1, '', NULL, '', '1', '0', 'F', '0', '0', 'smartdock:changelog:query', '#', 103, 1, now(), NULL, NULL, ''),
    (9162, '版本新增', 9160, 2, '', NULL, '', '1', '0', 'F', '0', '0', 'smartdock:changelog:add', '#', 103, 1, now(), NULL, NULL, ''),
    (9163, '版本编辑', 9160, 3, '', NULL, '', '1', '0', 'F', '0', '0', 'smartdock:changelog:edit', '#', 103, 1, now(), NULL, NULL, ''),
    (9164, '版本删除', 9160, 4, '', NULL, '', '1', '0', 'F', '0', '0', 'smartdock:changelog:remove', '#', 103, 1, now(), NULL, NULL, '')
ON CONFLICT (menu_id) DO UPDATE SET
    parent_id = EXCLUDED.parent_id, perms = EXCLUDED.perms, visible = EXCLUDED.visible,
    status = EXCLUDED.status, update_time = now();

-- 6.3 反馈中心
INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param,
     is_frame, is_cache, menu_type, visible, status, perms, icon,
     create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (9170, '反馈中心', 9180, 2, 'feedback', 'smartdock/feedback/index', '',
     '1', '0', 'C', '0', '0', 'smartdock:feedback:list', 'email',
     103, 1, now(), NULL, NULL, '产品反馈管理（租户管理员与超管）'),
    (9171, '反馈查询', 9170, 1, '', NULL, '', '1', '0', 'F', '0', '0', 'smartdock:feedback:query', '#', 103, 1, now(), NULL, NULL, ''),
    (9172, '反馈处理', 9170, 2, '', NULL, '', '1', '0', 'F', '0', '0', 'smartdock:feedback:handle', '#', 103, 1, now(), NULL, NULL, '')
ON CONFLICT (menu_id) DO UPDATE SET
    parent_id = EXCLUDED.parent_id, path = EXCLUDED.path, component = EXCLUDED.component,
    menu_type = EXCLUDED.menu_type, visible = EXCLUDED.visible, status = EXCLUDED.status,
    perms = EXCLUDED.perms, remark = EXCLUDED.remark, update_time = now();

-- 6.4 授权
-- 公告 + 更新日志只读：所有有效角色
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
  FROM public.sys_role r
 CROSS JOIN (VALUES (9150), (9160), (9161)) AS m(menu_id)
 WHERE r.del_flag = '0' AND r.status = '0'
ON CONFLICT (role_id, menu_id) DO NOTHING;

-- 更新日志写面：仅超管（role_key='superadmin'）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
  FROM public.sys_role r
 CROSS JOIN (VALUES (9162), (9163), (9164)) AS m(menu_id)
 WHERE r.del_flag = '0' AND r.status = '0' AND r.role_key = 'superadmin'
ON CONFLICT (role_id, menu_id) DO NOTHING;

-- 反馈中心：超管 + 租户管理员
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
  FROM public.sys_role r
 CROSS JOIN (VALUES (9170), (9171), (9172)) AS m(menu_id)
 WHERE r.del_flag = '0' AND r.status = '0' AND r.role_key IN ('superadmin', 'tenant_admin')
ON CONFLICT (role_id, menu_id) DO NOTHING;

-- ===== 7. 历史更新日志迁移（从原前端静态 changelog.ts 一次性导入） =====
-- 已发布、推送给当前全部有效单位；不触发通知（历史记录不打扰）。重复执行自动跳过。

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000000, 'v1.10.0', '钥匙与模型：三种接口格式、20 家厂商模板、价格来源看得见',
  '[{"type":"new","text":"新增模型时可以从 20 家厂商模板一键带出接口地址、格式和推荐模型名；接口格式支持 Chat Completions / Anthropic Messages / Responses 三种，表单下方直接显示最终会请求的地址，非对话格式会标明「仅供连通测试」。"},{"type":"new","text":"价格目录新增「从 models.dev 同步」和「JSON 导入」，每行标出价格来源（手工 / 同步 / 导入 / 已锁定），同步不会覆盖手工价；「价格来源」列移到模型旁边，窄屏也不用横向滚动才能看到。"},{"type":"new","text":"余额与额度查询扩到 7 家厂商（Kimi / MiniMax 的订阅额度按「剩余百分比」显示）；手动「测试」与每日巡检写进同一张表，测完徽标立刻刷新；默认模型不可用时会自动沿用上次成功使用的模型。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-23 12:00:00', '0', '2026-10-23 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000001, 'v1.9.7', '细节修缮：卡片样式与说明文案对齐内部口径',
  '[{"type":"fix","text":"修复「数据分析」页卡片样式：移除外部接入时误留的一条旧样式规则曾让所有卡片顶部多出一条虚线和多余间距，已清除。"},{"type":"fix","text":"首页「数据脉搏」的来源说明不再提已移除的「采集站点」；文档中的页签清单补齐到实际的十个页签，数据库升级说明改为按文件名顺序执行全部增量脚本。"},{"type":"fix","text":"演示数据脚本加固：指定天数很小（1~6 天）时不再卡死；登录失败会提示检查验证码设置；文档补上「同一天内可重复执行」的准确说明。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-23 12:00:00', '0', '2026-10-23 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000002, 'v1.9.6', '升级脚本可安全重复执行',
  '[{"type":"fix","text":"修复一个升级脚本的问题：在全新安装的库上按顺序重放全部升级脚本时，会在事件归档表这一步因主键已存在而中断；现在重复执行会自动跳过，不再报错。"},{"type":"new","text":"经真实数据库全链路实测：全新安装（基线 7 个脚本）和「全新安装 + 重放全部 21 个升级脚本」两条路径均可一次跑通。"},{"type":"fix","text":"同步清理外部接入残留：架构与画像引擎文档、数据库安装说明（升级步骤与实际脚本对齐）、开发代理配置、开发规范文档等十余处不再提及已移除的接入方式。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-23 12:00:00', '0', '2026-10-23 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000003, 'v1.9.5', '移除外部网站接入：系统专注内部数据源',
  '[{"type":"optimize","text":"「数据接入」页签改为「数据导入」：只留 CSV 离线补录和全域总览；建站、接入代码、检测、模拟访客这些外部网站相关功能全部下线，「数据分析」默认页签回到「流量概览」。"},{"type":"optimize","text":"公开采集接口、网页采集脚本（SDK）、站点钥匙整套外部通道移除——数据进系统只有两条路：内部业务系统走事件协议，离线数据走 CSV 导入；部署模板里的采集转发规则一并删除。"},{"type":"new","text":"演示数据播种脚本改为走管理员的 CSV 导入通道（事件与口径不变，仍可重复执行）。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-23 12:00:00', '0', '2026-10-23 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000004, 'v1.9.4', '网站数据接入变简单：一页三块，5 分钟看到自己的数据',
  '[{"type":"optimize","text":"「数据分析」第一个页签改为「数据接入」：先看看（模拟几个访客即时验证）/ 接我的网站（起个名字就建站，复制整段代码贴进网页）/ 导入历史数据，三块搞定；站点钥匙等术语折进「高级」；已有站点刷新后直接亮出接入代码。"},{"type":"fix","text":"修复接入代码贴到自己网站后数据发不出去的问题（地址此前按相对路径生成，会发到用户自己域名）；「清掉模拟数据」现在连画像主体、访客首见一起清，不留幽灵记录。"},{"type":"new","text":"新增「检测接入」：贴完代码点一下，钥匙有效+测试事件收到两个绿灯亮起即链路打通；Docker 部署模板补上了采集转发规则（仅放行 collect 一个公开端点），README 增加 5 分钟接入指引。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000005, 'v1.9.3', '长对话自动打包前文，手动「压缩」按钮下线',
  '[{"type":"fix","text":"对话太长时系统会自动把前文打包成一段摘要腾出空间，不用再找按钮：输入框的「打包前文」按钮和 /压缩 命令已删除。"},{"type":"optimize","text":"会话状态环改成「水位表」：能看到已用多少、窗口多大、到哪条线会自动打包；离打包线越近环越橙越红。"},{"type":"optimize","text":"翻看超长历史会话现在显示最近的消息（此前只显示最早 100 条，看着像丢消息）；打包暂停时界面会留一句人话提示。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000006, 'v1.9.2', '「系统支持」不再白屏，更新日志能正常打开',
  '[{"type":"new","text":"「系统支持 → 更新日志」页面回来了：此前点开是空白页（迁移时只搬了外框、漏了里面的页面菜单），现在能正常看到所有版本更新记录。"},{"type":"fix","text":"直接访问目录地址（如 /support）会自动打开它下面的第一个页面，不再是空白页；其他一级目录同样受益。"},{"type":"new","text":"更新日志对所有登录用户可见——首页「全部日志」入口本来就人人可见，现在点进去也不会再被权限挡住。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000007, 'v1.9.1', '前端类型检查清零并接入构建硬闸，顺手修好三处小毛病',
  '[{"type":"optimize","text":"前端类型检查从 183 处报错清到 0，并且接进生产构建：以后有类型错误构建直接失败，不达标上不了线。"},{"type":"optimize","text":"暗色模式下侧栏 Logo 现在会正确切换暗色版（此前判断失效恒走亮色）；AI 助手首屏问候语优先显示昵称（此前该字段名写错一直显示备用名）。"},{"type":"fix","text":"手动点击「刷新会话」「保存草稿」按钮不再被误判为静默模式：加载动画和成功提示恢复正常。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000008, 'v1.9.0', '外部工具配钥匙、进开关矩阵，安全再上三道锁',
  '[{"type":"new","text":"外部 HTTP 工具可以配鉴权头了（比如 Authorization）：值加密存进数据库（拿到数据库也看不到原文），管理页只显示键名不显示值，操作日志也不记录。"},{"type":"new","text":"「工具开关矩阵」新增外部服务行（mcp: 开头）：可以把某个外部工具对本租户整体关闭或设为仅管理员可用，下一轮新会话生效。"},{"type":"optimize","text":"外部工具的调用记录保留 90 天自动清理，查询更快；写类外部工具会先弹确认卡再执行（与平台工具同一道安全闸）。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000009, 'v1.8.9', '反问卡加固：不再替你选、不再卡死提交',
  '[{"type":"fix","text":"反问卡的「提交回答」按钮修好了必填没填时的判定（此前即使填完也按不下去）；选择题不再自动替你选第一项，必须自己选。"},{"type":"optimize","text":"反问等待改用服务器给的剩余时间倒计时，两台电脑时间不准也不会一打开就显示超时；对话结束或出错时，已失效的反问卡会自动收走。"},{"type":"new","text":"管理后台审计里新增了反问相关的中文说明（反问用户 / 已作答 / 被拒绝 / 被关闭 / 超时关闭）。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000010, 'v1.8.8', '外部工具会反问了，答完接着跑',
  '[{"type":"new","text":"接了外部工具（MCP）的对话里，工具缺信息时会弹出一张「反问卡」直接问你（比如查天气缺城市时让你选城市）；提交回答后工具继续执行，不用重新问一遍。也可以拒绝回答或直接关闭。"},{"type":"optimize","text":"反问等待有倒计时（默认 5 分钟），超时自动关闭不会一直挂着；每次反问和作答都有审计记录。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000011, 'v1.8.7', '不挑模型也能知道在跟谁说话了',
  '[{"type":"new","text":"管理员没开「允许用户自选模型」时，助手输入框上会显示一个只读的小标签，标明当前生效的默认模型；想换模型找管理员即可（窄屏放不下时收成图标，悬停可看全名）。"},{"type":"new","text":"顺手修活了一个一直没生效的提醒：管理员设置的默认模型失效时，选择器会如实标出「默认模型不可用」（之前这个提醒从未亮过）。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000012, 'v1.8.6', '停止按钮真的停了，危险操作必过确认',
  '[{"type":"fix","text":"对话里的「停止」现在会真正叫停后台生成（之前只是不再显示，后台还在跑），停下来的对话会明确标记为「用户已停止」。"},{"type":"fix","text":"修复一个隐藏问题：助手的写类操作（如建任务草稿）此前可能不经确认直接执行——现在一律先弹确认卡，点了取消的操作会留审计记录。"},{"type":"optimize","text":"管理员调整工具开关后，正在聊的对话下一句就按新配置生效，不用重开会话。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000013, 'v1.8.5', '外部工具试点加固（三审回修）',
  '[{"type":"fix","text":"修掉两处会导致外部工具挂不上/悄悄被关的问题：重名预检现在先握手再列工具；闲置回收认对了会话，不再误关正在用的连接。"},{"type":"fix","text":"只读的外部工具（如天气查询）现在声明只读身份，对话里直接用，不再每次弹确认框。"},{"type":"optimize","text":"管理页外部工具列表补上「编辑」入口，开关失败自动弹回原样，增删改后审计列表立刻刷新。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000014, 'v1.8.4', '助手能连外部工具了（MCP 试点）',
  '[{"type":"new","text":"AI 助手管理新增「外部工具」页签：管理员可以把只读的 MCP 服务挂进助手（对话里就能查天气这类外部数据），每次挂载和调用都有审计记录。"},{"type":"optimize","text":"安全闸全开：只允许免密钥只读服务，脚本/地址都要在白名单内才保存得了；单个服务挂了不影响正常对话。"},{"type":"optimize","text":"每次调用有次数上限（每分钟 30 次），超限会明确提示，防止外部服务被刷。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000015, 'v1.8.3', '助手的工具，管理员现在能自己开关了',
  '[{"type":"new","text":"AI 助手管理新增「工具开关」页签：每个工具可以调成全员可用 / 仅管理员 / 关闭，也可以勾选一批工具批量设置，不用再等发版。"},{"type":"optimize","text":"改动只对本单位生效；正在聊的对话下一句起就按新开关生效（此前的旧版说的是\"要重开会话\"，后来已改进为即时生效）。"},{"type":"optimize","text":"「能力全景」页同步多了一列「本租户生效档」：哪个工具被关闭/收紧，一眼能看到（关闭的标红）。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000016, 'v1.8.2', '配钥匙不再问地址，长对话不再被误判',
  '[{"type":"fix","text":"钥匙管理选了厂商就不用再填接口地址：系统按厂商官方地址自动接入（页面也不再显示这个输入框）；要走中转地址才需要选「自定义」厂商手填，自定义留空会直接提示。"},{"type":"new","text":"修了一个误判：排队高峰时刚说完的回合可能被后台兜底线程抢先标成「已断开」并退回额度，现在真终态写入期间兜底线程会让行。"},{"type":"fix","text":"订阅（积分）租户的回合退款口径与扣费口径对齐：没扣过当日回合的订阅轮不再误退计数。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000017, 'v1.8.1', '引擎升级到 AgentScope 2.0.4，两处暗雷排掉',
  '[{"type":"optimize","text":"AI 引擎底座升级到 AgentScope 2.0.4（对话/思考/工具/心跳/确认卡全链路实测正常），为后续技能与外部工具扩展铺路。"},{"type":"fix","text":"修掉一个暗改道问题：模型接口地址留空的配置行会让对话悄悄发往 OpenAI 官方地址然后超时，现在直接提示「请补全接口地址」，不再干等。"},{"type":"optimize","text":"删除用户数据时框架会话表的清理补上了表名前缀，此前这步清理一直在静默失败重试。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000018, 'v1.8.0', '合规三件套：能打码、能删人、能追责',
  '[{"type":"new","text":"新增「合规中心」页：哪些字段算敏感（手机/邮箱/搜索词…）改成一张清单自己配，配好全站查询自动打码；没有对应权限的账号看不到分数列和逐事件轨迹。"},{"type":"optimize","text":"删得干净也删得放心：输入主体 ID 先预览会删掉多少事件/会话/快照，回显 ID 确认后一次性清干净（含匿名期与冷库归档），删完自动重算统计，每笔删除留审计行。"},{"type":"new","text":"分群导出 CSV 每次留痕（行数/是否明文/文件指纹），明文导出会站内提醒管理员；文件做了防公式注入处理，Excel 打开不会执行公式；采集上报支持站点级签名，伪造和重放会被整批拒收。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000019, 'v1.7.1', '说出需求自动带出技能，助手运行状况看得见',
  '[{"type":"fix","text":"在输入框说出「帮我建任务」「做个模板」这类话，会自动挂上对应技能（胶囊标「自动」），点 × 移除后不再自动加回来。"},{"type":"new","text":"管理页新增「运行健康」卡：回答是正常收尾还是中断、追问有没有生成、为什么没生成，一眼看清（回答太短/超预算不发属正常节流）。"},{"type":"optimize","text":"技能列表改为后台下发：以后加新技能、改触发词不用更新前端。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000020, 'v1.7.0', '数据算错能重跑了，引擎健康看得见了',
  '[{"type":"new","text":"新增「数据运维」页：改错口径或补了历史数据，可以按时间窗回放重算（会话/日报/模型分数可选），支持断点续跑，完成后给出前后对账数字。"},{"type":"new","text":"新增「引擎健康」页：事件延迟、重建耗时、任务失败率、队列积压四项指标一屏看清，越线自动给管理员发站内提醒。"},{"type":"new","text":"数据可以按业务源设保留天数（过期先进冷库再删）；身份合错了能拆开，误并的匿名事件归属会改回去并重算。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000021, 'v1.6.2', '回答更稳了：等再久也不会自动重发，追问等得更久、回来就能看',
  '[{"type":"fix","text":"等回答时后台每 20 秒报一次平安；真等不到时先弹窗问你「继续等还是停止」，不再自动重发（重发会白扣一次额度）。"},{"type":"optimize","text":"追问建议的等待窗口从 30 秒放宽到 90 秒（排队高峰也能等到）；切走再切回页面，建议立刻刷出来。"},{"type":"optimize","text":"追问问题放宽到 24 字以内，表达更完整；后台挑轻快模型时自动避开「思考关不掉」的型号，追问更少悄悄失败。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000022, 'v1.6.1', '助手名字可以自己起，MiniMax 换国内入口',
  '[{"type":"new","text":"管理员可以在「AI 助手管理」里给助手改名，欢迎语、使用说明弹窗会跟着变；清空就恢复默认「SmartDock 小助手」。"},{"type":"optimize","text":"MiniMax 预置换成国内站接口，默认模型升到 M3.1-Flash；选它时页面会提醒先去开放平台申请钥匙再填进来。"},{"type":"optimize","text":"聊天里的「缓存命中」加了说明：解释它为什么更快更省、几成算正常，以及什么时候会暂时变低。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000023, 'v1.6.0', '评分模型有了发布纪律，分群能发通知了',
  '[{"type":"fix","text":"改评分规则不再直接生效：先存草稿、试算看新旧分数对比（含稳定性提示）再发布，出问题可一键回滚到历史版本。"},{"type":"new","text":"分群可以给成员发站内信（发送名单当时冻结、每人只收一次、失败可重试），也能导出成员名单（默认打码）。"},{"type":"new","text":"低分复核支持按天设处理时限，超时的标红置顶；用户列表新增风险筛选和「依据」查看，风险阈值改由后端统一下发。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000024, 'v1.5.3', '登录页品牌与产品窗口再升级，左右两栏重新找平',
  '[{"type":"new","text":"左侧新增 SmartDock 标记；产品窗口补了顶部导航、侧栏图标、评分 +4、事件类型点和趋势 Y 轴，更像真实产品截图。"},{"type":"new","text":"产品窗口在品牌与页脚之间垂直居中，右侧登录卡新增分组线和渐变描边，1440/1366/1024/1920 观感一致。"},{"type":"fix","text":"手机端两个勾选行的点按高度从 20px 提到 32px；390×560 横屏不再多出滚动。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000025, 'v1.5.2', '登录页再细抠一轮：小字更清楚，助手浮层不压字',
  '[{"type":"optimize","text":"左侧产品窗口里的姓名、事件、图表标题放大了一档，顶部能力行和底部说明也提亮了。"},{"type":"fix","text":"「指定单位登录」、版权行和输入框提示文字的对比度提高，1366/1024 下卡片底部不再贴边。"},{"type":"fix","text":"1024 宽度下助手浮层向下让出最后一条事件，不再盖住事件文字。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000026, 'v1.5.1', '登录页换成画像工作台实景，右栏只留登录',
  '[{"type":"fix","text":"左侧改成品牌字标加画像工作台、AI 助手浮层示意，不再用抽象球体和轨道动画。"},{"type":"optimize","text":"右侧删掉口号和「画像 / 助手」两枚标签，只保留登录表单；验证码、记住我、协议勾选、指定单位登录一个不少。"},{"type":"optimize","text":"手机端顶部保留 150px 品牌条；修了「指定单位登录」展开后校验提示压住「记住我」的问题。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000027, 'v1.5.0', '分析中心新增路径、活跃、实时三张视图',
  '[{"type":"new","text":"新标签「路径分析」：看用户从哪页进来、下一步去哪页；「活跃分析」：日活/周活/月活和粘性趋势；「实时看板」：最近 5 分钟的流量脉冲，5 秒自动刷新、可一键暂停。"},{"type":"new","text":"漏斗页新增「流失去向」（流失的访客接下来去了哪）和渠道归因表（不同来源各带来多少转化）；采集页新增「全域总览」，网站、订单、供应链等业务源一屏对账。"},{"type":"fix","text":"修复三处老问题：共享浏览器下访客时间线串台、路径图因回访成环不显示、跨时区电脑上「最近写入」时间显示错误。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000028, 'v1.4.4', '首页几个数字的说法改准了',
  '[{"type":"optimize","text":"画像卡第三个数改为「低分主体」（此前误把低风险人数当成低分人数）。"},{"type":"fix","text":"首页「已提交待审」现在跳到我的待办，不再误跳审核队列；没有分析权限时不再显示「数据分析」按钮。"},{"type":"optimize","text":"手机上历史会话抽屉关闭后，键盘 Tab 不会再钻进去；按 Esc 或点「新会话」会自动收起。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000029, 'v1.4.3', '小屏上的搜索、分页和助手会话又顺了一截',
  '[{"type":"fix","text":"手机上打开顶部搜索，弹窗不再超出屏幕，输入框和结果都能完整操作。"},{"type":"fix","text":"AI 助手会话页在手机上重新占满可用高度，底部不再留一大片空白。"},{"type":"fix","text":"窄屏分页自动收起页码跳转与每页条数；富文本输入在手机上聚焦时不再被整页放大。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000030, 'v1.4.2', '手机上的任务列表和 AI 助手更好用了',
  '[{"type":"optimize","text":"任务管理、我的待办、我的消息、审核队列在手机上改用卡片显示，不用再左右拖动表格。"},{"type":"optimize","text":"AI 助手的确认操作改为在输入框位置弹出，确认前不会误发新消息；取消后还能展开查看当时确认的内容。"},{"type":"fix","text":"AI 助手会话页在手机上新增「历史会话」抽屉，对话区不再被侧栏挤成一条缝；悬浮球的主动提醒改到底部卡片，避免遮挡内容。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000031, 'v1.4.1', '首页换成双引擎驾驶舱，菜单重新分了组',
  '[{"type":"optimize","text":"首页现在能直接一句话问 AI 助手，画像健康、数据脉搏和最近更新一屏看完。"},{"type":"optimize","text":"画像相关页面独立成「画像与分析」菜单，任务中心只留任务相关入口。"},{"type":"optimize","text":"登录页视觉升级，表单更好看也更好点了。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000032, 'v1.4.0', '报表数字更可信了：机器人与外来灌数不再混进统计',
  '[{"type":"new","text":"「数据采集」页新增采集质量卡片：今天拦了多少机器人、拒绝了哪些外来网站、重复上报多少，一目了然。"},{"type":"optimize","text":"网站埋点脚本升级：断网或刷新期间的访问记录先存在浏览器里、网络恢复自动补传，关页面也不丢最后的停留时长。"},{"type":"new","text":"访客可以一键撤回数据采集授权（setConsent(false)），撤回后立即停止采集并清空本地暂存。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000033, 'v1.3.2', '一处小细节修正',
  '[{"type":"fix","text":"带刘海的手机横屏上，小助手面板里的内容不再贴进刘海区域。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-19 12:00:00', '0', '2026-10-19 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000034, 'v1.3.1', '修掉手机和平板上的几个小毛病',
  '[{"type":"optimize","text":"平板竖屏、手机横屏时点输入框，页面不会再突然放大。"},{"type":"fix","text":"小助手的确认按钮遇到网络卡顿失灵的问题已修复，现在可以正常再点。"},{"type":"optimize","text":"手机上从详情返回列表，之前填的筛选条件不会再丢。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-19 12:00:00', '0', '2026-10-19 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000035, 'v1.3', '手机上更好找、更好点、更好读',
  '[{"type":"optimize","text":"手机顶栏保留搜索和消息提醒，不用再为了看未读切回电脑。"},{"type":"optimize","text":"手机底部给手势条留出空间，页面最后一行的按钮不会再被挡住。"},{"type":"fix","text":"点击输入框不再把整页放大，填表时视野保持稳定。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-19 12:00:00', '0', '2026-10-19 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000036, 'v1.2', '画像工作室上线，圈人和看数据更直观',
  '[{"type":"new","text":"新增「画像工作室」：按人群特征自由圈人，名单可随时回看。"},{"type":"new","text":"画像规则和评分可以自己调整，改完马上能看到影响范围。"},{"type":"optimize","text":"画像详情补充了来源与变化记录，判断依据更清楚。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-18 12:00:00', '0', '2026-10-18 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000037, 'v1.1', '小助手能帮你动真数据了',
  '[{"type":"optimize","text":"对着小助手说一句话就能新建任务，真正执行前会先请你确认。"},{"type":"optimize","text":"确认卡、任务表单和模板清单都能在对话里直接填写和修改。"},{"type":"new","text":"回答里的表格和数据可以直接下载成文档，汇报不用再手工整理。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-10-08 12:00:00', '0', '2026-10-08 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000038, 'v1.0', '消息、反馈和审核记录都更好找',
  '[{"type":"optimize","text":"顶部消息提醒一眼看到未读数，点开就能处理。"},{"type":"new","text":"新增问题反馈入口，提交后能看到处理进度。"},{"type":"fix","text":"每一次提交、通过和退回都有记录，退回原因不再丢。"}]'::jsonb,
  (SELECT COALESCE(jsonb_agg(t.tenant_id ORDER BY t.tenant_id), '[]'::jsonb) FROM public.sys_tenant t WHERE t.del_flag = '0' AND t.status = '0'),
  '1', '2026-09-24 12:00:00', '0', '2026-09-24 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;
-- ===================== 2026-10-25_deepopt_r2_scale_export.sql =====================
-- 2026-10-25 深度优化批 R2: 分析中心 CSV 导出按钮位(菜单 11988, 权限串 analytics:center:export)
-- 可重复执行: ON CONFLICT / NOT EXISTS 幂等
-- 对应 baseline 同步: script/sql/baseline/07_analytics.sql 菜单区

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES
(11988, '数据分析导出', 11986, 15, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:center:export', '#', 103, 1, '2026-10-25 00:00:00', NULL, NULL, '访问明细/自定义分析 CSV 导出')
ON CONFLICT (menu_id) DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 11988 WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 11988);
-- ===================== 2026-10-26_assistant_menu_memory.sql =====================
-- 2026-10-26 助手三页批一 P0-2 菜单调整 DDL
-- 内容: AI助手记忆菜单 11928 从顶级隐藏挪入「AI 助手」目录(11930)下并翻显
-- 说明: parent_id 0→11930、path 'assistant-memory'→'memory'(完整路由 /ai/memory)、visible '1'→'0'(显示);
--       component 保持 smartdock/assistant/memory/index 不变;
--       sys_role_menu 无需处理——baseline/04_role_menu.sql 已有 role 5(成员)/6(租户管理员) 对 11928 的绑定
-- 可重复执行: UPDATE 幂等, 重复跑结果不变
-- 回退: UPDATE public.sys_menu SET parent_id = 0, path = 'assistant-memory', visible = '1' WHERE menu_id = 11928;

UPDATE public.sys_menu
SET parent_id = 11930,
    path      = 'memory',
    visible   = '0'
WHERE menu_id = 11928;
-- ===================== 2026-10-26_deepopt_b4b_indexes.sql =====================
-- 批4B 归档表查询索引: 主体维度回溯 + 匿名 ID 反查(部分索引)
-- 可重复执行: IF NOT EXISTS。
CREATE INDEX IF NOT EXISTS idx_profile_event_archive_subject
    ON public.profile_event_archive USING btree (tenant_id, source, subject_type, subject_id);
CREATE INDEX IF NOT EXISTS idx_profile_event_archive_anon
    ON public.profile_event_archive (tenant_id, source, anonymous_id) WHERE anonymous_id IS NOT NULL;
-- ===================== 2026-10-26_deepopt_b5b_backfill_kind.sql =====================
-- =====================================================================
-- 批5B 日汇总兜底(2026-10-26): 重建留痕 kind 白名单增加 BACKFILL
-- 每日凌晨 AnalyticsDailyBackfillJob 与手工补数接口共用 backfillDaily,
-- 留痕 kind=BACKFILL; 原 CHECK 未含该值导致留痕插入被吞(非致命, 健康页缺行)。
-- 可重复执行: 先 DROP IF EXISTS 再重建同名约束。
-- =====================================================================

ALTER TABLE public.analytics_rebuild_log DROP CONSTRAINT IF EXISTS ck_analytics_rebuild_kind;
ALTER TABLE public.analytics_rebuild_log
    ADD CONSTRAINT ck_analytics_rebuild_kind CHECK (kind IN ('RECENT', 'MANUAL', 'REPLAY', 'UNMERGE', 'DELETION', 'BACKFILL'));
-- ===================== 2026-10-26_deepopt_r22_engine_admin.sql =====================
-- R2-2 引擎管理页: 画像与分析目录(12000)下新增 C 菜单「引擎管理」
-- 页面内写操作(重算/协议/Schema/灌数)复用既有 11971-11976 按钮权限位, 本迁移只加页面入口。
-- 可重复执行: IF NOT EXISTS 语义 + ON CONFLICT 跳过。
BEGIN;

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 11989, '引擎管理', 12000, 9, 'engine-admin', 'smartdock/profile/admin', '', '1', '0', 'C', '0', '0', 'profile:engine:query', 'setting', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '画像引擎运维: 重算/协议/Schema/灌数(写操作复用 11971-11976 按钮位)'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 11989);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 11989
WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 11989);

COMMIT;
-- ===================== 2026-10-26_deepopt_r24_custom_report.sql =====================
-- =====================================================================
-- R2-4 报表资产与联动(2026-10-26): 自定义分析视图表 + 分析报表三按钮位
-- 「保存当前视图」落库(租户+创建人隔离, 重名=覆盖); 权限 analytics:report:*
-- 可重复执行: IF NOT EXISTS / NOT EXISTS / ON CONFLICT。
-- =====================================================================
BEGIN;

CREATE TABLE IF NOT EXISTS public.analytics_custom_report (
    report_id    bigint       NOT NULL,
    tenant_id    varchar(20)  NOT NULL DEFAULT '000000',
    report_name  varchar(100) NOT NULL,
    source       varchar(50)  NOT NULL,
    dimension    varchar(50)  NOT NULL DEFAULT 'day',
    metric       varchar(20)  NOT NULL DEFAULT 'pv',
    days         integer      NOT NULL DEFAULT 30,
    limit_rows   integer      NOT NULL DEFAULT 20,
    create_by    bigint,
    create_time  timestamp,
    update_by    bigint,
    update_time  timestamp,
    CONSTRAINT pk_analytics_custom_report PRIMARY KEY (report_id),
    CONSTRAINT uk_analytics_custom_report UNIQUE (tenant_id, create_by, report_name)
);
COMMENT ON TABLE public.analytics_custom_report IS '分析中心-自定义分析视图(R2-4 保存当前视图)';
COMMENT ON COLUMN public.analytics_custom_report.report_name IS '视图名(同租户同人唯一, 重名保存=覆盖)';
COMMENT ON COLUMN public.analytics_custom_report.dimension IS '维度: day/page/channel/campaign/device/browser/os/geo/entry/exit/search/event';
COMMENT ON COLUMN public.analytics_custom_report.metric IS '指标: pv/uv/visits/events';

-- 菜单: 数据分析(11986)下三个 F 按钮位
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 11992, '分析报表查询', 11986, 15, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:report:query', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '自定义分析视图列表'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 11992);

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 11993, '分析报表保存', 11986, 16, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:report:save', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '保存/覆盖自定义分析视图'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 11993);

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 11994, '分析报表删除', 11986, 17, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:report:remove', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '删除自定义分析视图'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 11994);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id FROM (VALUES (11992), (11993), (11994)) AS m(menu_id)
WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu rm WHERE rm.role_id = 1 AND rm.menu_id = m.menu_id)
ON CONFLICT (role_id, menu_id) DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, m.menu_id FROM (VALUES (11992), (11993), (11994)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu rm WHERE rm.role_id = 6 AND rm.menu_id = m.menu_id)
ON CONFLICT (role_id, menu_id) DO NOTHING;

COMMIT;
-- ===================== 2026-10-26_deepopt_review_fixes.sql =====================
-- 2026-10-26 画像与分析深度优化批·三审回修 DDL
-- 内容: ①backfill 手工入口独立权限位 analytics:backfill:run(菜单 11995, 只授超管角色 1)
-- 说明: 跨租户补数是运维级操作, 不能复用租户级的 analytics:center:edit(普通分析编辑者会被误授全租户遍历)
-- 可重复执行: IF NOT EXISTS + ON CONFLICT

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 11995, '日汇总补数', 11986, 18, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:backfill:run', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '手工触发跨租户日汇总补数(遍历所有租户)'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 11995);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 11995
WHERE EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 11995)
ON CONFLICT (role_id, menu_id) DO NOTHING;
-- ===================== 2026-10-27_direction_b1_menu_collapse.sql =====================
-- ============================================================================
-- 画像方向重构 · 第一批：菜单收缩 11 → 3（2026-10-27）
-- 板: 20261027-profile-direction-board.html 题0★D 六件套②
--   一级只留 数据分析/用户画像；其余 5 项收进「引擎与运维」折叠组(12018)；
--   数据运维/引擎健康/引擎管理 三页合一(引擎运维)；低分复核并入用户画像页。
-- 权限不倒退: 被合并页面菜单转隐藏 F 按钮(权限串/角色绑定全保留)，
--   合一页 tab 与画像页复核 drawer 用 v-hasPermi 按同一权限串控制。
-- 幂等可重复执行。
-- ============================================================================

-- 1) 新目录「引擎与运维」12018(12011-12017 已被合规按钮占用)
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, remark)
VALUES (12018, '引擎与运维', 12000, 3, 'engine-ops', NULL, NULL, '1', '0', 'M', '0', '0', '', 'setting', 103, 1, now(), '画像方向重构: 工作室/RFM/分群/合规/引擎运维收纳为折叠组')
ON CONFLICT (menu_id) DO UPDATE SET menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num, path = EXCLUDED.path, update_time = now();

-- 2) 四页挪进折叠组
UPDATE public.sys_menu SET parent_id = 12018, order_num = 1, update_time = now() WHERE menu_id = 11979; -- 画像工作室
UPDATE public.sys_menu SET parent_id = 12018, order_num = 2, update_time = now() WHERE menu_id = 11980; -- 画像RFM
UPDATE public.sys_menu SET parent_id = 12018, order_num = 3, update_time = now() WHERE menu_id = 11981; -- 画像分群
UPDATE public.sys_menu SET parent_id = 12018, order_num = 4, update_time = now() WHERE menu_id = 12010; -- 合规中心

-- 3) 数据运维 → 引擎运维(三页合一宿主)，挪进折叠组
UPDATE public.sys_menu SET parent_id = 12018, order_num = 5, menu_name = '引擎运维',
  remark = '画像方向重构: 数据运维+引擎健康+引擎管理三页合一', update_time = now()
WHERE menu_id = 12001;

-- 4) 引擎健康/引擎管理 菜单转隐藏按钮挂到 12001 下(权限串与角色绑定原样保留)
UPDATE public.sys_menu SET menu_type = 'F', parent_id = 12001, order_num = 20, path = '', component = NULL,
  menu_name = '引擎健康(页内)', visible = '1', update_time = now() WHERE menu_id = 12002;
UPDATE public.sys_menu SET menu_type = 'F', parent_id = 12001, order_num = 21, path = '', component = NULL,
  menu_name = '引擎管理(页内)', visible = '1', update_time = now() WHERE menu_id = 11989;

-- 5) 低分复核 菜单转隐藏按钮挂到 9070 用户画像下(drawer 入口用同一权限串)
UPDATE public.sys_menu SET menu_type = 'F', parent_id = 9070, order_num = 22, path = '', component = NULL,
  menu_name = '低分复核(画像页内)', visible = '1', update_time = now() WHERE menu_id = 11982;

-- 6) 一级排序: 数据分析 1 / 用户画像 2 / 折叠组 3
UPDATE public.sys_menu SET order_num = 1, update_time = now() WHERE menu_id = 11986;
UPDATE public.sys_menu SET order_num = 2, update_time = now() WHERE menu_id = 9070;

-- 7) 折叠组目录授权 = 原子菜单绑定角色并集(适配任意环境的既有绑定)
--    并集含被合并的 12002/11989(引擎健康/管理); 11982(低分复核)转按钮挂 9070,
--    9070 本身是显式菜单不需要并集, 但要给「只授过 11982 没授过 9070」的角色补宿主
--    (三审 glm53 P1: 少这半句, 这类角色权限串还在但画像页路由不可达, 复核抽屉静默失联)
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12018 FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11979, 11980, 11981, 12001, 12010, 12002, 11989)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12018);
-- 转隐藏按钮的三页: 确保其权限串挂靠的父菜单对授过它们的角色可达
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12001 FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12002, 11989)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12001);
-- 低分复核(11982)→用户画像(9070) 宿主保证: 只授过复核没授过画像页的角色补画像页入口
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9070 FROM public.sys_role_menu rm
WHERE rm.menu_id = 11982
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9070);

-- 8) 清理已删角色残留的 12018 绑定(三审 dspro 补充: 并集 INSERT 不会回收死角色的行)
DELETE FROM public.sys_role_menu rm
WHERE rm.menu_id = 12018
  AND NOT EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = rm.role_id);
-- ===================== 2026-10-27_direction_b2_source_config.sql =====================
-- ============================================================================
-- 画像方向重构 · 第二批：来源改名/停用（2026-10-27）
-- 板: 20261027-profile-direction-board.html 六件套②(三页合一页顺手补)
--   定性表承诺「来源管理入口缺失要修」——本迁移补:
--   ① profile_source_config 表(租户级: 显示名/启停, 未配置的源默认启用)
--   ② 按钮权限 profile:source:edit(12019 挂 12001 引擎运维, 跟随 11989 授权)
-- 幂等可重复执行。
-- ============================================================================

-- 1) 来源配置表
CREATE TABLE IF NOT EXISTS public.profile_source_config (
    config_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(64) NOT NULL,
    display_name character varying(64),
    enabled char(1) DEFAULT '1'::bpchar NOT NULL,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_source_config PRIMARY KEY (config_id),
    CONSTRAINT ck_profile_source_config_enabled CHECK (enabled IN ('0', '1'))
);
-- 三审 dspro P2: 唯一性用部分索引(仅未删行)——未来加删除入口后, 删掉的配置不挡重建
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_source_config_tenant_source
  ON public.profile_source_config (tenant_id, source) WHERE del_flag = '0';

-- 2) 「来源改名/停用」按钮权限(挂引擎运维页 12001, 与引擎管理 tab 同授权面)
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, remark)
VALUES (12019, '来源改名停用(引擎管理页内)', 12001, 22, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:source:edit', '#', 103, 1, now(), '画像方向重构第二批: 引擎管理页签「来源管理」写权限')
ON CONFLICT (menu_id) DO UPDATE SET menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num, perms = EXCLUDED.perms, update_time = now();

-- 3) 授权 = 引擎管理(11989)既有绑定并集(能在引擎管理页签看的人才能改来源)
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12019 FROM public.sys_role_menu rm
WHERE rm.menu_id = 11989
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12019);
-- ===================== 2026-10-28_singlesource_m1_closeout.sql =====================
-- ============================================================
-- 单源重构 M1 批·批末收口迁移 (2026-10-28)
-- 可重复执行: 全部 IF NOT EXISTS / WHERE NOT EXISTS / 带条件 DELETE
-- ============================================================

BEGIN;

-- ------------------------------------------------------------
-- ① 身份链接补两个查询索引(批末回修)
--   a) 跨类型身份桥 selectLinkShared 按 (tenant,source,identifier_type,identifier_value)
--      取行——唯一键改含 subject_type 后(B 片 identity_scope), 旧四列前缀不再命中;
--   b) countStrongLinks 按 (tenant,source,subject_id) 计强标识(不分类型),
--      现有索引第三列都是 subject_type, 前缀同样不命中。
-- ------------------------------------------------------------

CREATE INDEX IF NOT EXISTS idx_profile_identity_link_identifier
    ON public.profile_identity_link (tenant_id, source, identifier_type, identifier_value);

CREATE INDEX IF NOT EXISTS idx_profile_identity_link_strong
    ON public.profile_identity_link (tenant_id, source, subject_id)
    WHERE status = 'ACTIVE';

-- ------------------------------------------------------------
-- ② 登录名→user_id 回查的定位保障: (tenant_id, user_name) 软删过滤唯一索引
--   服务层查重只挡单请求; 并发注册同名用户竞态由库层兜底。
--   前置检重: 上线前已核 smartdock_shots / smartdock_scratch 两库均 0 重复;
--   若目标库存在重复, 建唯一索引会直接报错中止——先人工合并同名账号再重跑。
-- ------------------------------------------------------------

CREATE UNIQUE INDEX IF NOT EXISTS uk_sys_user_tenant_name
    ON public.sys_user (tenant_id, user_name)
    WHERE del_flag = '0';

-- ------------------------------------------------------------
-- ③ 孤儿按钮位清理: 12019「来源改名停用」(profile:source:edit)
--   其唯一消费方(引擎管理「来源管理」页签)已随 D 片单源化删除,
--   后端写端点亦已批末退役——菜单行与角色绑定一并移除, 防止重跑/重排 SQL
--   时 04_role_menu 的「跟随 11989 授权」块把权限再悄悄发出去。
-- ------------------------------------------------------------

DELETE FROM public.sys_role_menu WHERE menu_id = 12019;
DELETE FROM public.sys_menu WHERE menu_id = 12019 AND perms = 'profile:source:edit';

COMMIT;
-- ===================== 2026-10-28_singlesource_m1_engine_tab.sql =====================
-- 单源重构第一批·题4: 测试发送权限错位修复(完整版)
-- 现状两个问题(板上题4 实证 + 落库核对新发现):
--   ① 引擎管理页签入口 profile:engine:query(11989) 只授角色1, 租户管理员进不去测试发送页;
--   ② 发布按钮权限 profile:event:publish 原先没有任何菜单按钮挂载, 非超管(通配)永远看不到按钮。
-- 修复: 新增按钮位 12020(profile:event:publish, 挂引擎运维 12001 下) 授角色1+6;
--       角色6(租户管理员)补 12001(引擎运维页)+11989(引擎管理页签)。
-- 边界: 角色6 本就持有 schema/协议/维度/规则/重算等按钮权限但此前无页面入口(11971 recalc:run 同样被埋),
--       本次只是把已授权限的页面入口补齐, 未新增任何写权限; 来源改(12019)不随此开放。
-- 可重复执行: NOT EXISTS 跳过
BEGIN;

-- 1) 补挂发布按钮权限位
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12020, '测试发送(引擎管理页内)', 12001, 23, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:event:publish', '#', 103, 1, '2026-10-28 00:00:00', NULL, NULL, '单源重构第一批(题4): 补挂发布按钮权限位, 与页签入口(11989)一并对齐'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12020);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12020 WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 12020);

-- 2) 租户管理员: 引擎运维页 + 引擎管理页签 + 发布按钮
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 12001 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 12001);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 11989 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 11989);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 12020 WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 12020);

COMMIT;
-- ===================== 2026-10-28_singlesource_m1_force_enable_unified_source.sql =====================
-- 单源重构 M1 D 片(2026-10-28): 「来源管理」页签已随单源口径退役, 页面上不再存在
-- 任何启用入口。若租户曾用旧界面把统一源 dcs 停用(enabled='0'), 升级后画像/分析
-- 会拿空源清单且无处恢复——存量停用行一律恢复启用。可重复执行(第二遍 0 行)。
UPDATE profile_source_config
SET enabled    = '1',
    update_time = now()
WHERE source = 'dcs'
  AND enabled = '0';
-- ===================== 2026-10-28_singlesource_m1_identity_scope.sql =====================
-- 单源重构第一批·题0-丁: 身份链接按主体类型隔离(强标识), 匿名桥保持跨类型单行
-- 现状: 唯一键 (tenant_id, source, identifier_type, identifier_value) 不含 subject_type,
--       员工(user)与顾客(member)同号标识(如 user_id=123)会互相串号甚至互改挂靠(板上题0-丁实证)。
-- 修复: 唯一键与强标识查询/计数/登记全部加 subject_type(各命名空间独立);
--       anonymous_id 走 selectLinkShared 不分类型(身份桥), 改挂沿用既有行 subject_type 保单行。
-- 前置检重(应为 0 行, 开发库已核): SELECT tenant_id,source,identifier_type,identifier_value,
--   count(DISTINCT subject_type) FROM profile_identity_link GROUP BY 1,2,3,4 HAVING count(DISTINCT subject_type)>1;
BEGIN;
ALTER TABLE profile_identity_link DROP CONSTRAINT IF EXISTS uk_profile_identity_link;
ALTER TABLE profile_identity_link
    ADD CONSTRAINT uk_profile_identity_link
    UNIQUE (tenant_id, source, subject_type, identifier_type, identifier_value);
COMMIT;
-- ===================== 2026-10-28_singlesource_m1_mainview_indexes.sql =====================
-- 单源重构第一批 B 片三审回修: 画像主视图/跨源查询形态的专用索引。
-- 背景: 主视图(c74523a)与占位守卫读路径都不带 source 条件, 而既有索引全部以
-- source 为第二列, 前缀无法命中——大租户下退化为顺序扫描。本文件补三条 partial 索引,
-- 与既有索引不重叠(过滤条件/列序不同)。可重复执行(IF NOT EXISTS), 包事务。
BEGIN;

-- 快照按 (租户, 类型, 主体) 直取最新——主视图 LATERAL / scan() / 模型主体页共用形态
CREATE INDEX IF NOT EXISTS idx_profile_snap_xsrc
    ON public.profile_score_snapshot USING btree
    (tenant_id, subject_type, subject_id, calc_time DESC, snapshot_id DESC)
    WHERE (del_flag = '0'::bpchar);

-- 复核队列"该主体是否有待复核"探测——主视图/守卫销案的 EXISTS 形态
CREATE INDEX IF NOT EXISTS idx_review_pending_xsrc
    ON public.profile_review_queue USING btree (tenant_id, subject_type, subject_id)
    WHERE (status = 'PENDING'::text AND del_flag = '0'::bpchar);

-- 主体登记跨源聚合——主视图 GROUP BY subject_id 与身份桥按主体定位的形态
CREATE INDEX IF NOT EXISTS idx_profile_subject_xsrc
    ON public.profile_subject USING btree (tenant_id, subject_type, subject_id)
    WHERE (del_flag = '0'::bpchar);

COMMIT;
-- ===================== 2026-10-28_singlesource_m1_mark_legacy_placeholders.sql =====================
-- 单源重构 M1 D 片(消 B 片夜审登记的存量 P2): 97ad78f 之前的未配置维度快照
-- 形状是 '{}' 且总分恒 50——读侧(画像主列表/依据抽屉/总览 KPI)按 _noDimensions
-- 标记识别占位, 不补标记这些行会继续冒充真分数、其引发的 PENDING 复核永远挂队。
-- 与引擎侧 supersedeIfPending 同列约定(status/review_note/reviewed_at/update_time)。可重复执行。
-- 批末终审(glm53 P2)登记: 另一残留形状「维度非空但全跳过」(STRATEGY 维度 bean 失效期的
-- 老快照, detail 含 "skipped":true 条目而非 '{}')不在本迁移覆盖——两库实测 0 行,
-- 且全跳过检测需逐维度 JSON 判定, 复杂度大于收益。升级前可自查:
--   SELECT count(*) FROM profile_score_snapshot WHERE del_flag='0' AND total_score=50
--     AND dimension_detail::text LIKE '%"skipped":true%' AND NOT dimension_detail::text LIKE '%_noDimensions%';
-- 非 0 的库把这些行的 dimension_detail 手工置 '{"_noDimensions": true}'::jsonb 即可归一。

UPDATE profile_score_snapshot
   SET dimension_detail = '{"_noDimensions": true}'::jsonb
 WHERE del_flag = '0'
   AND total_score = 50
   AND dimension_detail = '{}'::jsonb;

UPDATE profile_review_queue q
   SET status = 'SUPERSEDED',
       review_note = '未配置打分口径的占位分数，补标记后自动销案',
       reviewed_at = CURRENT_TIMESTAMP,
       update_time = CURRENT_TIMESTAMP
  FROM (
    SELECT DISTINCT ON (tenant_id, source, subject_type, subject_id)
           tenant_id, source, subject_type, subject_id, dimension_detail
      FROM profile_score_snapshot
     WHERE del_flag = '0'
     ORDER BY tenant_id, source, subject_type, subject_id, calc_time DESC, snapshot_id DESC
  ) latest
 WHERE q.tenant_id = latest.tenant_id
   AND q.source = latest.source
   AND q.subject_type = latest.subject_type
   AND q.subject_id = latest.subject_id
   AND latest.dimension_detail @> '{"_noDimensions": true}'::jsonb
   AND q.status = 'PENDING'
   AND q.del_flag = '0';
-- ===================== 2026-10-28_singlesource_m1_merge_legacy_sources.sql =====================
-- 单源重构 M1 E 片(2026-10-28): 存量非 dcs 源的身份链接与首见记录合并到统一源 dcs。
-- 背景: B 片三席 dspro P1——单源化后 identity_link/首见表按 (tenant, source) 键控,
-- 旧源(web/b10src 等)的行成为孤儿: 同一用户键的首见丢档 → 老同事被当新用户;
-- 身份链接断 → 匿名到登录的归并链失效。
-- 合并范围刻意收窄: 只搬「身份与首见」两表; 事件/会话/日汇总按源冻结不合并
-- (合并=同一个人两源计数翻倍), 旧源分析数据仍可按源查询, 发布说明写明「旧源派生数据冻结」。
-- 三席回修: ①首见只搬「在 dcs 事件账本里真实出现过」的键——web 匿名 cookie 键没有 dcs 事件,
--   搬过去会以幽灵身份混进「新同事」分母; ②ON CONFLICT 钉到业务唯一键——不带目标的 DO NOTHING
--   连主键撞车也静默吞行(link_id 手工编号与雪花并发同毫秒可撞), 钉死后 PK 撞车变成显式报错。
-- 执行须知: 建议停机窗口执行(避免与运行中的应用并发写 identity_link);
-- 执行后对 dcs 源跑一次重建汇总(POST /analytics/rebuild?source=dcs&days=365), 否则会话/日汇总仍是旧口径。
-- 可重复执行: 两段均幂等(冲突保留 dcs 原行 / 首见只取更早)。

-- 1) 用户首见: 只搬在 dcs 事件账本真实出现过的键, 已存在时保留更早时间(首次使用就该取最早一次)
INSERT INTO analytics_visitor_first_seen (tenant_id, source, visitor_key, first_seen)
SELECT fs.tenant_id, 'dcs', fs.visitor_key, fs.first_seen
FROM analytics_visitor_first_seen fs
WHERE fs.source <> 'dcs'
  AND EXISTS (SELECT 1 FROM profile_event pe
      WHERE pe.tenant_id = fs.tenant_id AND pe.source = 'dcs' AND pe.del_flag = '0'
        AND COALESCE(NULLIF(pe.anonymous_id, ''), pe.subject_id) = fs.visitor_key)
ON CONFLICT (tenant_id, source, visitor_key)
DO UPDATE SET first_seen = LEAST(analytics_visitor_first_seen.first_seen, EXCLUDED.first_seen);

-- 2) 身份链接: 复制到 dcs(同键已存在则保留 dcs 原行)。
-- link_id 无库内序列(应用侧雪花)——用 max+row_number 生成不与存量冲突的新 id
INSERT INTO profile_identity_link (link_id, tenant_id, source, subject_type, subject_id,
    identifier_type, identifier_value, identifier_hash, confidence, is_secure, status,
    first_seen, last_seen, create_time, update_time)
SELECT (SELECT COALESCE(max(l2.link_id), 0) FROM profile_identity_link l2) + row_number() OVER (ORDER BY link_id),
       tenant_id, 'dcs', subject_type, subject_id,
       identifier_type, identifier_value, identifier_hash, confidence, is_secure, status,
       first_seen, last_seen, now(), now()
FROM profile_identity_link
WHERE source <> 'dcs'
ON CONFLICT (tenant_id, source, subject_type, identifier_type, identifier_value) DO NOTHING;
-- ===================== 2026-10-28_singlesource_m1_protocol_events.sql =====================
-- 单源重构 M1 E 片三席回修(2026-10-28): 接入协议清单补两个自监控事件。
-- 背景(dspro P2): user.login 与 data.audited 是采用度指标的取数口径, 但协议文档(v1.0.0)的
-- events 清单没有它们——管理员在「协议与 Schema」页看不到, 配维度/规则时无从下手。
-- 协议表每源只允许一个 PUBLISHED 版本(uk_profile_protocol_published 部分唯一):
-- 先把 v1.0.0 转SUPERSEDED 再发布 v1.1.0(保留旧版本可追溯)。幂等可重跑:
-- 二次执行时 UPDATE 命中 0 行、INSERT 撞 (tenant,source,version) 唯一键跳过。
-- 批末回修(dspro P2-5): 原版只处理默认租户 000000, 多租户部署的非默认租户升级后
-- 仍停在 v1.0.0(读侧按当前租户查、无 000000 回退)——改为对每个已配置过 dcs 协议的
-- 租户逐个派生; 主键用 max(id)+row_number() 单调派发, 重跑时先撞 (tenant,source,version)
-- 唯一键被 DO NOTHING 吸收。

UPDATE public.profile_protocol
SET status = 'SUPERSEDED', update_time = now()
WHERE source = 'dcs' AND version = '1.0.0'
  AND status = 'PUBLISHED' AND del_flag = '0';

WITH manifest AS (
    SELECT $manifest$
    {
      "apiVersion": "profile.protocol/v1",
      "kind": "ProfileManifest",
      "metadata": {
        "namespace": "dcs",
        "version": "1.1.0",
        "title": "任务填报画像",
        "description": "内置演示业务源：登录、任务发布、提交、审核（通过/退回记提交人，完成审核记审核人）、任务关闭。"
      },
      "subjectTypes": [
        {"name": "user", "displayName": "用户", "idField": "userId"}
      ],
      "events": [
        {"name": "user.login", "displayName": "登录成功", "subjectTypes": ["user"]},
        {"name": "task.published", "displayName": "任务发布", "subjectTypes": ["user"]},
        {"name": "task.closed", "displayName": "任务关闭", "subjectTypes": ["user"]},
        {"name": "data.submitted", "displayName": "数据提交", "subjectTypes": ["user"]},
        {"name": "data.audit_passed", "displayName": "审核通过(记提交人)", "subjectTypes": ["user"]},
        {"name": "data.audit_rejected", "displayName": "审核退回(记提交人)", "subjectTypes": ["user"]},
        {"name": "data.audited", "displayName": "完成审核(记审核人)", "subjectTypes": ["user"]}
      ],
      "dimensions": [
        {"name": "completion", "displayName": "完成率", "operator": "RATE", "scoreMax": 100},
        {"name": "response", "displayName": "响应时效", "operator": "AVG", "scoreMax": 100},
        {"name": "quality", "displayName": "填报质量", "operator": "RATE", "scoreMax": 100},
        {"name": "negative", "displayName": "负面指标", "operator": "COUNT", "scoreMax": 100}
      ],
      "metrics": [
        {"name": "approval_rate", "displayName": "通过率", "operator": "RATE"},
        {"name": "avg_response_hours", "displayName": "平均响应小时", "operator": "AVG"}
      ],
      "rules": [
        {
          "name": "v1-builtin",
          "displayName": "内置权重",
          "weights": {"completion": 0.35, "response": 0.25, "quality": 0.25, "negative": 0.15}
        }
      ],
      "scoreModels": [],
      "segments": [],
      "identity": {
        "strong": ["user_id"],
        "weak": ["anonymous_id", "device_id", "email_sha256", "phone_sha256"]
      }
    }
    $manifest$::jsonb AS doc
),
targets AS (
    SELECT DISTINCT tenant_id FROM public.profile_protocol
    WHERE source = 'dcs' AND del_flag = '0'
),
ids AS (
    SELECT tenant_id,
           (SELECT coalesce(max(protocol_id), 9600) FROM public.profile_protocol)
             + row_number() OVER (ORDER BY tenant_id) AS protocol_id
    FROM targets
)
INSERT INTO public.profile_protocol
    (protocol_id, tenant_id, source, version, status, manifest, checksum,
     published_at, published_by, create_dept, create_by, create_time)
SELECT i.protocol_id, i.tenant_id, 'dcs', '1.1.0', 'PUBLISHED', doc,
       encode(sha256(convert_to(doc::text, 'UTF8')), 'hex'),
       '2026-10-28 00:00:00', 1, 103, 1, '2026-10-28 00:00:00'
FROM ids i CROSS JOIN manifest
ON CONFLICT (tenant_id, source, version) DO NOTHING;
-- ===================== 2026-10-28_singlesource_m1_scenario_templates.sql =====================
-- 单源重构 M1 F 片(2026-10-28): 场景模板库。
-- ① 新表 profile_scenario_template(我的模板, 导入落库; 内置 7 套是代码常量不落库)
-- ② 权限按钮 12021 profile:scenario:edit 挂画像工作室(11979), 授角色 1+6
-- 可重复执行: IF NOT EXISTS / WHERE NOT EXISTS 全覆盖。执行后重启后端生效。

BEGIN;

CREATE TABLE IF NOT EXISTS public.profile_scenario_template (
    template_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    template_code character varying(64) NOT NULL,
    template_name character varying(100) NOT NULL,
    scenario character varying(50),
    description character varying(500),
    definition jsonb NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_scenario_template PRIMARY KEY (template_id),
    CONSTRAINT ck_profile_scenario_builtin CHECK (builtin IN ('0', '1'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_scenario_template_code
  ON public.profile_scenario_template (tenant_id, template_code) WHERE del_flag = '0';

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12021, '场景模板套用(工作室页内)', 11979, 10, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:scenario:edit', '#', 103, 1, '2026-10-28 00:00:00', NULL, NULL, '单源重构第一批(F 片): 模板库套用/导入导出/删除写权限(蕴含维度/权重/分群/漏斗四类编辑能力), 挂画像工作室'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12021);

-- 三审回修(glm53 P2): 角色 6 授权带角色存在性守卫(sys_role_menu 无外键, 无角色 6 的环境会插孤儿行)
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12021 WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 12021);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 12021
WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 12021);

COMMIT;
-- ===================== 2026-10-28_singlesource_m1_score_subject_type.sql =====================
-- 单源重构第一批 B 片(题0-乙): 评分配置三表加 subject_type——员工/会员各一套维度/权重/模型
-- 可重复执行(IF NOT EXISTS)。存量行经 DEFAULT 全部落 'user'(与事件主体缺省一致);
-- 唯一键加列重建: 旧键保证加列前无重复, 新键只可能更宽, DROP+ADD 不会撞唯一冲突。
-- B 片三审回修: 包事务——DROP 与 CREATE 非原子时, 中途失败会让库停在唯一性保护真空。
BEGIN;

ALTER TABLE public.profile_score_dimension ADD COLUMN IF NOT EXISTS subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL;
ALTER TABLE public.profile_score_rule      ADD COLUMN IF NOT EXISTS subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL;
ALTER TABLE public.profile_score_model     ADD COLUMN IF NOT EXISTS subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL;

DROP INDEX IF EXISTS public.uk_profile_score_dimension;
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_score_dimension
    ON public.profile_score_dimension USING btree (tenant_id, source, subject_type, dim_code)
    WHERE (del_flag = '0'::bpchar);

DROP INDEX IF EXISTS public.uk_profile_rule_published;
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_rule_published
    ON public.profile_score_rule USING btree (tenant_id, source, subject_type)
    WHERE ((status = 'PUBLISHED'::text) AND (del_flag = '0'::bpchar));

DROP INDEX IF EXISTS public.uk_profile_rule_draft;
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_rule_draft
    ON public.profile_score_rule USING btree (tenant_id, source, subject_type)
    WHERE ((status = 'DRAFT'::text) AND (del_flag = '0'::bpchar));

DROP INDEX IF EXISTS public.uk_profile_model_code;
CREATE UNIQUE INDEX IF NOT EXISTS uk_profile_model_code
    ON public.profile_score_model USING btree (tenant_id, source, subject_type, model_code)
    WHERE (del_flag = '0'::bpchar);

COMMIT;
-- ===================== 2026-10-28_singlesource_m1_seen_backfill.sql =====================
-- 单源重构 M1 E 片三席回修(2026-10-28): 首见物化表回填 + 幽灵行清理 + 用户键表达式索引。
-- 背景(dspro P1): 首见表只有「事件写入时增量 upsert」一个写入点——
-- C 片期间自监控事件被守卫挡在首见表外, E 片守卫反转后没有任何代码补这批行,
-- 升级当天存量老同事会因首见表无行而被当成「新同事」; 反向, 删除事件/演示数据清理
-- 不回删首见行, 留下无事件支撑的幽灵行混进新同事分母。
-- 文件名以 seen_backfill 排在 merge_legacy_sources 之后: 清理段要能收掉合并段可能引入的幽灵行。
-- 可重复执行: 三段均幂等。执行后建议对 dcs 源跑一次重建汇总。

-- 1) 回填: 首见=该用户键在事件账本里的最早一次(含自监控), 只降不升
INSERT INTO analytics_visitor_first_seen (tenant_id, source, visitor_key, first_seen)
SELECT tenant_id, source, COALESCE(NULLIF(anonymous_id, ''), subject_id), min(occurred_time)
FROM profile_event
WHERE del_flag = '0'
GROUP BY 1, 2, 3
ON CONFLICT (tenant_id, source, visitor_key)
DO UPDATE SET first_seen = LEAST(analytics_visitor_first_seen.first_seen, EXCLUDED.first_seen);

-- 2) 用户键表达式索引(dspro P1): 采用度查询(周活/两步上手/首周激活)与按人取事件都走
--    COALESCE(NULLIF(anonymous_id,''), subject_id) 用户键, 活表此前无该键任何索引——
--    大租户首屏 KPI 会退化成逐行过滤。表达式与读侧逐字一致(空格不影响 PG 解析树匹配)。
-- 同名陷阱: 2026-10-25 起的存量库已带旧版 idx_profile_event_visitor(anonymous_id 键)，
-- CREATE INDEX IF NOT EXISTS 只看名字不看定义——不先 DROP 的话新表达式索引会静默跳过，
-- 大租户采用度查询继续全表扫。DROP 后立即重建，重复执行结果不变。
-- (批末 dspro P2-4: 本段排在幽灵行清理之前——清理段的 NOT EXISTS 按 COALESCE 用户键比对,
--  要吃到这里刚建好的表达式索引, 否则大租户逐行全表扫)
DROP INDEX IF EXISTS idx_profile_event_visitor;
CREATE INDEX idx_profile_event_visitor
    ON public.profile_event (tenant_id, source,
        (COALESCE(NULLIF(anonymous_id, ''), subject_id)), event_name, occurred_time)
    WHERE del_flag = '0';

-- 3) 清理: 删掉无事件支撑的幽灵行(测试/演示数据删了事件但首见残留; 旧合并段搬来的无 dcs 事件键)
DELETE FROM analytics_visitor_first_seen fs
WHERE NOT EXISTS (SELECT 1 FROM profile_event pe
    WHERE pe.tenant_id = fs.tenant_id AND pe.source = fs.source AND pe.del_flag = '0'
      AND COALESCE(NULLIF(pe.anonymous_id, ''), pe.subject_id) = fs.visitor_key);
-- ===================== 2026-10-28_singlesource_m1_self_monitor.sql =====================
-- 单源重构 C 片(题1): 引擎配置加自监控总开关。
-- '1'=记录本产品用户登录与站内核心操作画像事件(默认, 静默发布不触发打分/汇总);
-- '0'=停用(画像页同屏开关, D 片出 UI; 只停新增, 已有数据保留)。可重复执行。
BEGIN;

ALTER TABLE public.profile_engine_config
    ADD COLUMN IF NOT EXISTS self_monitor char(1) DEFAULT '1'::bpchar NOT NULL;

-- 三审回修: 与同表 event_archive 等开关列对齐补 CHECK, 拒直连脏值
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_profile_engine_self_monitor') THEN
        ALTER TABLE public.profile_engine_config
            ADD CONSTRAINT ck_profile_engine_self_monitor CHECK (self_monitor IN ('0', '1'));
    END IF;
END $$;

COMMIT;
-- ===================== 2026-10-28_skill_pg_5b.sql =====================
-- 5b 批（2026-10-28 拍板）：技能内容在线层 assistant_skill
-- 可重复执行（IF NOT EXISTS / IF NOT EXISTS 约束 DO 块 / 存在性守卫 INSERT）；与 baseline 01_schema.sql 同步维护。
-- 语义：tenant_id='000000' 行=全局基线；租户行同 skill_id 覆盖全局行。
-- 无触发词列（题7 甲拍板：description=模型触发唯一依据）。

CREATE TABLE IF NOT EXISTS public.assistant_skill (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    skill_id character varying(64) NOT NULL,
    display_name character varying(64),
    description character varying(1024) NOT NULL,
    min_role character varying(16) DEFAULT 'member'::character varying NOT NULL,
    body text NOT NULL,
    disabled smallint DEFAULT 0 NOT NULL,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_pk') THEN
        ALTER TABLE public.assistant_skill ADD CONSTRAINT assistant_skill_pk PRIMARY KEY (id);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_tenant
    ON public.assistant_skill (tenant_id, skill_id);

-- 权限串按钮挂「AI 助手管理」（menu_id=11927，02_reference.sql 实测）；角色 6=租户管理员
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12040, '助手技能编辑', 11927, 10, '', NULL, 1, 0, 'F', '0', '0',
    'smartdock:assistant:skill:edit', '#', 103, 1, CURRENT_TIMESTAMP, 1, NULL,
    '5b 批：管理台在线编辑技能内容（题5 甲·独立权限串）'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 12040 OR perms = 'smartdock:assistant:skill:edit');

-- 权限串授权不做自动绑定（三审 dsflash P1-5 回修）：角色 6（租户管理员）在基线里连宿主菜单
-- 11927 都没有，自动授 12040 只会造出「能盲写、不能读、看不到页面」的半授权；
-- 拍板口径=「超管默认有，其他管理员按需勾」（板 v7 题5），由部署方在角色管理里自行勾选。
-- ===================== 2026-10-30_assistant_title_fragment_cleanup.sql =====================
-- 2026-10-30 题3：AI 会话标题残片存量清洗
-- 背景：模型流式输出被截断时，标题侧车会把半截 JSON（如 {"title":"按周复盘适合的）当标题收下，
--       写回走 updateTitleIfMatch 的 CAS，脏标题一旦落库就再也不会被清洗逻辑碰到（永不自愈）。
--       写入端已在 AssistantTitleService.cleanTitle 堵住（JSON 残片直接放弃），本脚本只清历史残留。
-- 判据：只认「结构性残片」——以 {" 开头的对象、以 [{ 开头的数组，或正文含 "title" 键。
--       注意不能用「以 [ 开头」一刀切：重命名接口允许任意 1-60 字标题，
--       用户手写的 [草稿] 周报 / [重要] 客户投诉 会被无差别清空（三审 P1 实锤）。
--       同理裸引号开头的中文标题（"重要"客户）也不在清洗范围内——宁可留一条脏标题，
--       也不能不可逆地删掉用户自己写的东西。
-- 处置：先整表备份命中行，再置 NULL（不是改写成人话）；前端按「（未命名会话·MM-DD）」兜底展示。
-- 可重复执行：清洗后不再命中，二次执行影响 0 行；备份表已存在则跳过建表。
-- 2026-11-01 补（全量重放会漏备）：只靠上面那句 CTAS，备份表已存在时 SELECT 不再执行，
--       而随后的 UPDATE 仍把新命中行置 NULL —— 这些行没有任何备份。这里补一段与
--       2026-10-31 那份完全相同的「每次先补备份、按 id+标题去重」的 INSERT，谁先跑都不漏。
--       备份表是 CTAS 建的表（本份带命中行、10-31 那份建空表），没有主键，防重复全靠下面
--       INSERT 的 NOT EXISTS（不是撞键报错）。并发同时跑两份脚本的极端窗口仍可能插出重复备份行
--       （只多备份、不影响清洗正确性），属已知取舍。
-- 事务：整段包在 BEGIN/COMMIT 里——psql 默认遇错继续，若不包事务，备份 INSERT 失败后 UPDATE 仍会把行置 NULL，
--       又回到「清了不备」。包上之后任一句失败即整体回滚。

BEGIN;

CREATE TABLE IF NOT EXISTS public.dcs_assistant_conversation_title_bak_20261030 AS
SELECT id, tenant_id, thread_id, title, update_time
  FROM public.assistant_conversation
 WHERE title IS NOT NULL
   AND (btrim(title) LIKE '{"%'
        OR btrim(title) LIKE '[{%'
        OR title ~* '"title"\s*:');

INSERT INTO public.dcs_assistant_conversation_title_bak_20261030 (id, tenant_id, thread_id, title, update_time)
SELECT c.id, c.tenant_id, c.thread_id, c.title, c.update_time
  FROM public.assistant_conversation c
 WHERE c.title IS NOT NULL
   AND (btrim(c.title) LIKE '{"%'
        OR btrim(c.title) LIKE '[{%'
        OR c.title ~* '"title"\s*:')
   AND NOT EXISTS (
         SELECT 1
           FROM public.dcs_assistant_conversation_title_bak_20261030 b
          WHERE b.id = c.id
            AND b.title IS NOT DISTINCT FROM c.title);

UPDATE public.assistant_conversation
   SET title = NULL
 WHERE title IS NOT NULL
   AND (btrim(title) LIKE '{"%'
        OR btrim(title) LIKE '[{%'
        OR title ~* '"title"\s*:');

COMMIT;
-- ===================== 2026-10-30_drop_legacy_sys_notice_seed.sql =====================
-- 2026-10-30 题6：删除框架自带的 2018 年演示公告
-- 背景：RuoYi 模板在 sys_notice 里塞了两条假数据（「温馨提醒：2018-07-01 新版本发布啦」/
--       「维护通知：2018-07-01 系统凌晨维护」）。开源用户第一次点开「系统支持 → 公告」
--       看到的就是这两条 8 年前的模板文案，像系统没装好。基线已同步删除（02_reference.sql）。
-- 判据：同时满足「id 是模板自带的 1/2」+「标题含 2018-07-01」+「默认租户」才删——
--       只按 id 删会误伤真实环境里自己建的 1/2 号公告。
-- 连带：sys_notice_read 没有外键，公告删了读态会留下孤儿行（演示库实测 1 行），
--       同步清掉「对应公告已不存在」的读态。
-- 可重复执行：删过就不再有命中行。

DELETE FROM public.sys_notice
 WHERE notice_id IN (1, 2)
   AND tenant_id = '000000'
   AND notice_title LIKE '%2018-07-01%';

DELETE FROM public.sys_notice_read r
 WHERE r.notice_id IN (1, 2)
   AND NOT EXISTS (SELECT 1 FROM public.sys_notice n WHERE n.notice_id = r.notice_id);
-- ===================== 2026-10-31_assistant_skill_usage.sql =====================
-- 2026-10-31 题2 案3：技能使用统计（只记次数与最近一次，不做调用明细归档）
-- 背景：管理页技能库要能看见「这个技能到底有没有人用」，避免凭感觉删改技能。
-- 形状：按 (tenant_id, skill_id) 唯一，一技一行；内置技能没有在线行也能统计。
-- 可重复执行：IF NOT EXISTS 建表/索引；upsert 由应用侧 ON CONFLICT 完成。

CREATE TABLE IF NOT EXISTS public.assistant_skill_usage (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    skill_id character varying(64) NOT NULL,
    use_count bigint DEFAULT 0 NOT NULL,
    last_used_at timestamp without time zone,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_skill_usage_pk PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_usage_tenant
    ON public.assistant_skill_usage (tenant_id, skill_id);

COMMENT ON TABLE public.assistant_skill_usage IS '助手技能使用统计（题2 案3）：一技一行，use_count=成功取用次数，last_used_at=最近一次';
-- ===================== 2026-10-31_assistant_title_backup_idempotent.sql =====================
-- 2026-10-31 题9：把「先备份再置 NULL」补成真正幂等的备份
-- 背景：2026-10-30 那份迁移用 `CREATE TABLE IF NOT EXISTS … AS SELECT` 建备份表。
--       备份表已存在时 SELECT 不再执行，而随后的 UPDATE 仍会把新命中的行置 NULL ——
--       这些行没有任何备份，与脚本第 10 行「先整表备份命中行，再置 NULL」的注释不一致。
--       正常写入路径已被 AssistantTitleService.cleanTitle 堵住，只有「手动重命名标题里带
--       "title": 字面量」这种极端输入会漏；本脚本把语义补齐，不动已执行过的 10-30 那份。
-- 处置：①备份表若不存在，按与 10-30 迁移完全相同的 5 列形状建一张空表（列形状必须一致，否则下方 INSERT 会报列不存在）；
--       ②每次执行先把命中行补进备份表（按 id + title 去重，重复执行不长行；同一会话后来又被弄脏会补一条新备份）；
--       ③再把命中行置 NULL。
-- 可重复执行：二次执行 INSERT 0 行、UPDATE 0 行。

CREATE TABLE IF NOT EXISTS public.dcs_assistant_conversation_title_bak_20261030 AS
SELECT id, tenant_id, thread_id, title, update_time
  FROM public.assistant_conversation
 WHERE false;

INSERT INTO public.dcs_assistant_conversation_title_bak_20261030 (id, tenant_id, thread_id, title, update_time)
SELECT c.id, c.tenant_id, c.thread_id, c.title, c.update_time
  FROM public.assistant_conversation c
 WHERE c.title IS NOT NULL
   AND (btrim(c.title) LIKE '{"%'
        OR btrim(c.title) LIKE '[{%'
        OR c.title ~* '"title"\s*:')
   AND NOT EXISTS (
         SELECT 1
           FROM public.dcs_assistant_conversation_title_bak_20261030 b
          WHERE b.id = c.id
            AND b.title IS NOT DISTINCT FROM c.title);

UPDATE public.assistant_conversation
   SET title = NULL
 WHERE title IS NOT NULL
   AND (btrim(title) LIKE '{"%'
        OR btrim(title) LIKE '[{%'
        OR title ~* '"title"\s*:');
-- ===================== 2026-11-01_assistant_action_audit.sql =====================
-- 2026-11-01 三批③ 写操作审计：assistant_action 补 release_mode + 审计独立页菜单
-- 内容: ①动作账本补 release_mode 列（confirm=确认卡放行 / once=同类已确认 / auto=全自动 /
--       allow=平台放行；REJECTED 行为空——拒绝行没有放行动作）
--       ②「写操作审计」独立菜单（menu_id=11936，挂「AI 助手」目录 11930 下 order 3，
--       path=assistant-audit，component=smartdock/assistant/audit/index，perms=smartdock:assistant:audit:query）
-- 幂等: 列 ADD COLUMN IF NOT EXISTS；菜单 ON CONFLICT (menu_id) DO UPDATE 校正
--       （照 2026-10-22_support_changelog_menu.sql:11-28 范式——该文件头注记载的正是
--       「迁移漏菜单→页面无路由白屏」同型事故，存量环境跑迁移即得菜单，杜绝复发）
-- 角色绑定: sys_role_menu 不在 SQL 里绑角色（超管天然可见，租户管理员按现角色授权流程手工挂）
-- 回退: ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS release_mode;
--       DELETE FROM public.sys_menu WHERE menu_id = 11936;

ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS release_mode character varying(16);

COMMENT ON COLUMN public.assistant_action.release_mode
    IS '放行方式(confirm=确认卡放行/once=同类已确认/auto=全自动/allow=平台放行; REJECTED行为空)';

INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param,
     is_frame, is_cache, menu_type, visible, status, perms, icon,
     create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (11936, '写操作审计', 11930, 3, 'assistant-audit', 'smartdock/assistant/audit/index', '',
     '1', '0', 'C', '0', '0', 'smartdock:assistant:audit:query', 'search',
     103, 1, now(), NULL, NULL, '助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)')
ON CONFLICT (menu_id) DO UPDATE SET
    parent_id = EXCLUDED.parent_id,
    order_num = EXCLUDED.order_num,
    path = EXCLUDED.path,
    component = EXCLUDED.component,
    menu_type = EXCLUDED.menu_type,
    visible = EXCLUDED.visible,
    status = EXCLUDED.status,
    perms = EXCLUDED.perms,
    remark = EXCLUDED.remark,
    update_time = now();
-- ===================== 2026-11-01_assistant_action_revoke.sql =====================
-- 2026-11-01 三批④ 全自动完成通知+撤回：assistant_action 补撤回留痕两列
-- 内容: 撤回成功后账本行 status=REVOKED，并记 revoked_by（撤回人）/ revoked_at（撤回时刻）
--       ——审计页（三批③ 11936 菜单）按 status=REVOKED 可见撤回行；本迁移只加列不改存量数据
-- 幂等: ADD COLUMN IF NOT EXISTS 可重复执行（存量环境跑两遍无副作用）
-- 回退: ALTER TABLE public.assistant_action
--         DROP COLUMN IF EXISTS revoked_by, DROP COLUMN IF EXISTS revoked_at;
--       （回退前先把 status='REVOKED' 的行视为无效态处理——REVOKED 无旧值可还原，回退即丢撤回留痕）

ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS revoked_by bigint,
    ADD COLUMN IF NOT EXISTS revoked_at timestamp without time zone;

COMMENT ON COLUMN public.assistant_action.revoked_by
    IS '撤回人user_id(status=REVOKED时非空; 与账本行user_id同源=本人撤自己的)';

COMMENT ON COLUMN public.assistant_action.revoked_at
    IS '撤回时刻(status=REVOKED时非空)';
-- ===================== 2026-11-01_assistant_attachment_owner.sql =====================
-- 多实例：附件解析认领归属（2026-11-01 四审 dspro-P1-2）
-- 没有归属时，另一台实例启动/巡检会把本机排队中的 PENDING 行一起认领，
-- 两边各解析一遍；迟到的任务还会把 PARSED 翻回 PARSING / 覆盖成 FAILED。
-- parse_owner=认领实例 id；markParsing/finish* 都带 owner 守卫，谁认领谁回写。
ALTER TABLE public.assistant_attachment
    ADD COLUMN IF NOT EXISTS parse_owner character varying(64);

COMMENT ON COLUMN public.assistant_attachment.parse_owner IS
    '解析认领实例 id（多实例防重复解析；空=未认领）';
-- ===================== 2026-11-01_assistant_run_owner.sql =====================
-- 多实例批 3：run 归属实例与末次事件时间
-- 幂等：可重复执行（IF NOT EXISTS）
ALTER TABLE public.assistant_run
    ADD COLUMN IF NOT EXISTS owner_instance character varying(128);

ALTER TABLE public.assistant_run
    ADD COLUMN IF NOT EXISTS last_event_at timestamp without time zone;

-- 收割候选查询用 COALESCE(last_event_at, create_time)，表达式索引才对得上
-- （二审回修：不建 (status,last_event_at) 单列索引——没有任何查询命中它，只增写放大；
--   已部署环境若跑过旧版迁移，另执行 DROP INDEX IF EXISTS idx_asst_run_status_last_event）
CREATE INDEX IF NOT EXISTS idx_asst_run_status_event_ref
    ON public.assistant_run USING btree (status, COALESCE(last_event_at, create_time));

DROP INDEX IF EXISTS public.idx_asst_run_status_last_event;
-- ===================== 2026-11-02_smallfix_retire_invite_button.sql =====================
-- 小修包批(2026-11-02, 剩余工作板回执「全按推荐」题6): 摘除邀请注册死入口。
-- 背景: 菜单 9181(system:user:invite) 自 2026-09-26 挂出, 后端接口从未实现
-- (/inviteLink/** 全仓无 Controller), 用户点了没有任何响应——最伤信任的一类问题。
-- 拍板: 摘按钮; 补实现属大活, 需要时另立批次。
-- 伴随代码改动: 前端用户管理页按钮/弹窗与 api/system/inviteLink 目录已删,
-- 所以本迁移只需清菜单与角色关联。可重复执行。

BEGIN;

DELETE FROM public.sys_role_menu WHERE menu_id = 9181;
DELETE FROM public.sys_menu WHERE menu_id = 9181;

COMMIT;
-- ===================== 2026-11-03_agent_rework.sql =====================
-- 2026-11-03 批3.5·题5（拍板：全按推荐）：技能使用统计加「人」维度。
-- 背景：assistant_skill_usage 原先按 (tenant_id, skill_id) 一技一行（单位级），撑不住
--       工作台「能做什么 · 你最近用过」的按人取数；本迁移补 user_id 并换唯一键。
-- 口径：历史单位级行落 user_id=0（不再新增）；管理页统计改为按技能 SUM 聚合（口径=全单位合计，不变）。
-- 可重复执行：ADD COLUMN IF NOT EXISTS / DROP INDEX IF EXISTS / CREATE UNIQUE INDEX IF NOT EXISTS。

ALTER TABLE public.assistant_skill_usage
    ADD COLUMN IF NOT EXISTS user_id bigint NOT NULL DEFAULT 0;

DROP INDEX IF EXISTS uk_assistant_skill_usage_tenant;

CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_usage_tenant_user
    ON public.assistant_skill_usage (tenant_id, user_id, skill_id);

COMMENT ON COLUMN public.assistant_skill_usage.user_id IS '使用人（雪花 userId；批3.5·题5 加列，历史单位级行=0）';
COMMENT ON CONSTRAINT assistant_skill_usage_pk ON public.assistant_skill_usage IS 'PRIMARY KEY (id)';
-- ===================== 2026-11-03_agent_workspace_menu.sql =====================
-- 批3（2026-11-03）：智能体工作台入口权限 agentws:workspace:use
-- 背景：工作台 /agent 是「独立分区」——前端 constantRoutes 直挂（不套业务壳层，自带 264 左栏），
--       因此这里只用按钮行(menu_type=F)下发权限串，不生成动态路由（避免同组件在业务壳内再注册一份）。
-- 权限语义：能进智能体工作台。会话页/助理接口仍各自校验 smartdock:assistant:use（本行不放宽任何数据面）。
-- 授权：按「已绑 AI 助手会话 11920 的角色」派生（默认 5/6 + 存量自定义/多租户角色），
--       与工作台的 11920 入口同口径；超管走 *:*:* 不需要绑定。
-- 可重复执行：存在性守卫 INSERT。

INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache,
    menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12060, '智能体工作台入口', 11930, 0, '', NULL, 1, 0,
    'F', '0', '0', 'agentws:workspace:use', '#', 103, 1, CURRENT_TIMESTAMP, 1, NULL,
    '批3：独立分区 /agent 的工作台入口权限（不生成动态路由）'
WHERE NOT EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 12060 OR perms = 'agentws:workspace:use');

-- 授权按「既有助手使用者」派生：凡绑过 AI 助手会话 11920 的角色都补 12060
-- （默认角色 5/6 + 存量自定义角色/多租户角色），避免菜单被改道后点进 /403。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12060
FROM sys_role_menu rm
JOIN sys_role r ON r.role_id = rm.role_id
WHERE rm.menu_id = 11920
  AND EXISTS (SELECT 1 FROM sys_menu WHERE menu_id = 12060)
  AND NOT EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12060);
-- ===================== 2026-11-05_agent_settings_audit.sql =====================
-- 2026-11-05 工作台设置页·审计分节授权（拍板 A3 / 题5 乙）
-- 背景：智能体工作台的「设置」改成独立页后，审计从设置页进（只读，复用
--       /assistant/action/audit/* 现有接口与数据）。业务系统里的「写操作审计」
--       11936 保持原样、保持 0 角色绑定——不给 admin 绑 11936，避免业务侧栏多出菜单。
-- 做法：新增 1 条 F 型权限行 12061（menu_type=F，path 空，不生成动态路由），perms 复用
--       smartdock:assistant:audit:query；再显式授给 role_key IN ('admin','tenant_admin')。
-- 边界：成员角色 5 不得获得（本脚本只按 role_key 选，天然不含 member）；
--       file_reviewer 等其它角色也不授。超管走 *:*:* 不需要绑定。
-- 幂等：菜单 ON CONFLICT (menu_id) DO UPDATE；角色绑定 NOT EXISTS。
-- 回退：DELETE FROM sys_role_menu WHERE menu_id = 12061;
--       DELETE FROM sys_menu WHERE menu_id = 12061;

INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param,
     is_frame, is_cache, menu_type, visible, status, perms, icon,
     create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (12061, '工作台审计查看', 11930, 11, '', NULL, NULL,
     '1', '0', 'F', '0', '0', 'smartdock:assistant:audit:query', '#',
     103, 1, now(), NULL, NULL, '工作台设置页审计分节(只读; 仅授 admin/tenant_admin, 不生成路由)')
ON CONFLICT (menu_id) DO UPDATE SET
    parent_id = EXCLUDED.parent_id,
    order_num = EXCLUDED.order_num,
    path = EXCLUDED.path,
    component = EXCLUDED.component,
    menu_type = EXCLUDED.menu_type,
    visible = EXCLUDED.visible,
    status = EXCLUDED.status,
    perms = EXCLUDED.perms,
    remark = EXCLUDED.remark,
    update_time = now();

-- 显式授权：只给管理员（租户管理员 + 演示库的自定义 admin 角色），不给成员
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, 12061
FROM public.sys_role r
WHERE r.role_key IN ('admin', 'tenant_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 12061);
-- ===================== 2026-11-05_assistant_automation.sql =====================
-- 2026-11-05 自动化批（拍板 题0 甲 / 题1 乙 / 题2 甲 / 题3 甲 / 题4 乙 / 题5 甲 / 题6 甲 / 题7 乙 / 题8 甲）
-- 内容: ①automation（批9 前名为 dcs_automation）用户自建「到点替你跑一件事」（一句话 + 每天/每周几 + 开关）
--       ②automation_run（批9 前名为 dcs_automation_run）运行记录（计划时刻 / 状态 / 耗时 / 会话）
--       ③F 型权限行 12062 smartdock:assistant:automation（不生成动态路由，只作权限载体）
-- 边界: 每人 5 条自建（服务端硬校验）；内置每日摘要为 builtin='1'（租户级 user_id=0），
--       只能开关、不能改提示词/删除，由服务首次列列表时懒建。
-- 幂等: 建表/索引 IF NOT EXISTS；菜单 ON CONFLICT (menu_id) DO UPDATE；角色绑定 NOT EXISTS。
-- 回退: DROP TABLE IF EXISTS public.automation_run; DROP TABLE IF EXISTS public.automation;
--       DELETE FROM public.sys_role_menu WHERE menu_id = 12062;
--       DELETE FROM public.sys_menu WHERE menu_id = 12062;

CREATE TABLE IF NOT EXISTS public.automation (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    title character varying(120) NOT NULL,
    prompt text NOT NULL,
    schedule_type character varying(16) NOT NULL,
    schedule_time character varying(5),
    weekdays character varying(20),
    time_zone character varying(40) DEFAULT 'Asia/Shanghai'::character varying NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    last_run_at timestamp without time zone,
    last_status character varying(16),
    last_run_id bigint,
    consecutive_failures integer DEFAULT 0 NOT NULL,
    next_run_at timestamp without time zone,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL,
    CONSTRAINT pk_automation PRIMARY KEY (id),
    CONSTRAINT ck_automation_enabled CHECK (((enabled)::text = ANY ((ARRAY['0'::character varying, '1'::character varying])::text[]))),
    CONSTRAINT ck_automation_schedule CHECK (((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying])::text[])))
);

CREATE TABLE IF NOT EXISTS public.automation_run (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    automation_id bigint NOT NULL,
    user_id bigint NOT NULL,
    trigger_type character varying(16) NOT NULL,
    scheduled_for timestamp without time zone NOT NULL,
    status character varying(16) NOT NULL,
    thread_id character varying(128),
    conversation_id bigint,
    result_summary text,
    error_message character varying(1000),
    duration_ms integer,
    started_at timestamp without time zone,
    finished_at timestamp without time zone,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_automation_run PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_automation_user
    ON public.automation USING btree (tenant_id, user_id, del_flag, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_automation_due
    ON public.automation USING btree (next_run_at)
    WHERE ((enabled = '1'::bpchar) AND (del_flag = '0'::bpchar) AND (next_run_at IS NOT NULL));
CREATE INDEX IF NOT EXISTS idx_automation_run_auto
    ON public.automation_run USING btree (tenant_id, automation_id, scheduled_for DESC);
CREATE INDEX IF NOT EXISTS idx_automation_run_user
    ON public.automation_run USING btree (tenant_id, user_id, create_time DESC);
-- 同一条自动化的同一计划时刻只落一行（多实例/重扫去重）
CREATE UNIQUE INDEX IF NOT EXISTS uk_automation_run_slot
    ON public.automation_run USING btree (automation_id, scheduled_for)
    WHERE ((trigger_type)::text = 'SCHEDULE'::text);
-- 同一条自动化同时只允许一个 RUNNING（进程崩溃由扫描器按超时收口，见 AutomationScanJob）
CREATE UNIQUE INDEX IF NOT EXISTS uk_automation_run_running
    ON public.automation_run USING btree (automation_id)
    WHERE ((status)::text = 'RUNNING'::text);
-- 每个租户一条内置项（首次列列表时懒建，幂等靠这条唯一索引）
CREATE UNIQUE INDEX IF NOT EXISTS uk_automation_builtin
    ON public.automation USING btree (tenant_id)
    WHERE ((builtin)::text = '1'::text);

COMMENT ON TABLE public.automation IS '用户自建自动化（到点跑一轮只读 AI 任务；builtin=1 为系统内置项）';
COMMENT ON COLUMN public.automation.schedule_time IS '每天/每周的执行时刻 HH:mm（时区见 time_zone，当前固定 Asia/Shanghai）';
COMMENT ON COLUMN public.automation.weekdays IS '每周几，ISO 1-7 逗号分隔（1=周一）';
COMMENT ON COLUMN public.automation.next_run_at IS '下次计划时刻；扫描器认领时先推进此列再执行';
COMMENT ON TABLE public.automation_run IS '自动化运行记录（一次执行一行；scheduled_for=计划时刻）';

-- 权限载体：F 型行不生成动态路由，只把 smartdock:assistant:automation 发到角色权限集
INSERT INTO public.sys_menu
    (menu_id, menu_name, parent_id, order_num, path, component, query_param,
     is_frame, is_cache, menu_type, visible, status, perms, icon,
     create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
    (12062, '自动化任务', 11930, 12, '', NULL, NULL,
     '1', '0', 'F', '0', '0', 'smartdock:assistant:automation', '#',
     103, 1, now(), NULL, NULL, '自动化一级页/新建/开关/立即运行权限载体(不生成动态路由)')
ON CONFLICT (menu_id) DO UPDATE SET
    parent_id = EXCLUDED.parent_id,
    order_num = EXCLUDED.order_num,
    path = EXCLUDED.path,
    component = EXCLUDED.component,
    menu_type = EXCLUDED.menu_type,
    visible = EXCLUDED.visible,
    status = EXCLUDED.status,
    perms = EXCLUDED.perms,
    remark = EXCLUDED.remark,
    update_time = now();

-- 授权口径与「已绑 AI 助手会话 11920」派生一致（全新装=成员/租户管理员；升级库按现有绑定）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12062
FROM public.sys_role_menu rm
JOIN public.sys_role r ON r.role_id = rm.role_id
WHERE rm.menu_id = 11920
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12062);
-- ===================== 2026-11-06_automation_mcp_servers.sql =====================
-- 2026-11-06 旧板题 3 乙：自动化可显式勾选「只读外部服务」（MCP 只读）
-- 默认 NULL/空 = 一个都不挂（与改造前行为一致）；挂载面二次过滤 read_only='1'
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS mcp_servers character varying(500);

COMMENT ON COLUMN public.automation.mcp_servers IS
    '只读外部服务白名单（逗号分隔的 MCP serverName）；空=不挂任何外部工具';
-- ===================== 2026-11-11_assistant_run_issue.sql =====================
-- 2026-11-11 拍板 Q1-3：「这轮为什么没回答」问题表 assistant_run_issue
-- 可重复执行（IF NOT EXISTS）；与 baseline/01_schema.sql 尾部同构。
-- 保留 90 天（清理由 service/PurgeService.retentionSweep 编排；批 7C-2 前在 AssistantConversationService），统计索引留给后续按原因聚合。

CREATE TABLE IF NOT EXISTS public.assistant_run_issue (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    conversation_id bigint,
    thread_id character varying(128),
    run_id character varying(128) NOT NULL,
    message_id bigint,
    code character varying(16) NOT NULL,
    detail character varying(512),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_assistant_run_issue PRIMARY KEY (id),
    CONSTRAINT ck_asst_issue_code CHECK (code::text = ANY (ARRAY['empty','rate','quota','timeout','auth','other']::text[]))
);

CREATE INDEX IF NOT EXISTS idx_asst_issue_conv ON public.assistant_run_issue USING btree (tenant_id, user_id, conversation_id);
CREATE INDEX IF NOT EXISTS idx_asst_issue_stats ON public.assistant_run_issue USING btree (tenant_id, code, create_time);
-- 终审 P1（2026-11-11）：run_id 唯一约束——「同 run 只落一条」的 DB 兜底。
-- 两条写入路（终态闸门 / doOnError 捕获）当前互斥靠的是框架行为，升级即可能叠行；这里锁死。
-- 已按旧版执行过的库：先删普通索引再建唯一（表新无重复行，安全）。
DROP INDEX IF EXISTS public.idx_asst_issue_run;
CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_issue_run ON public.assistant_run_issue USING btree (run_id);
-- ===================== 2026-11-12_assistant_memory_v2.sql =====================
-- 2026-11-12 拍板（ckys3 解锁板 v8.2 题7~题10，全部按★案1）：
-- 题7 记忆页可用性：类型 / 出处 / 编辑 / 条数
-- 题8 同主题覆盖：旧条留痕（SUPERSEDED + superseded_by）
-- 题10 生命周期：个人开关表 + 90 天未用归档（last_used_at / status）
-- 可重复执行（IF NOT EXISTS / 幂等 DEFAULT）；与 baseline/01_schema.sql 同步。

ALTER TABLE public.assistant_memory
    ADD COLUMN IF NOT EXISTS memory_type character varying(20) DEFAULT 'user'::character varying NOT NULL,
    ADD COLUMN IF NOT EXISTS conversation_id bigint,
    ADD COLUMN IF NOT EXISTS topic_key character varying(40),
    ADD COLUMN IF NOT EXISTS status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    ADD COLUMN IF NOT EXISTS superseded_by bigint,
    ADD COLUMN IF NOT EXISTS last_used_at timestamp without time zone,
    ADD COLUMN IF NOT EXISTS archived_at timestamp without time zone;

-- 存量行回填：状态/类型默认值已由 DEFAULT 覆盖；topic_key 留空（下次保存同主题时再判）
UPDATE public.assistant_memory SET status = 'ACTIVE' WHERE status IS NULL;

-- 存量类型回填（一次，语义对齐）：ADD COLUMN 的 DEFAULT 把老行一律标成 user，
-- 但「出差/例会」这类应落 project/team。只动「从没被编辑过」（update_time IS NULL）的行
-- ——重跑安全：用户手改类型后 update_time 有值，不会被再次覆盖。
UPDATE public.assistant_memory SET memory_type = CASE
    WHEN content ~ '王工|张工|李工|赵工|刘工|同事|同学|主管|领导|负责人|对接人|经理' THEN 'team'
    WHEN content ~ '项目|出差|行程|周会|例会|会议|任务|截止|上线|部署|版本|迭代|需求|工单|排期' THEN 'project'
    WHEN content ~ '叫我|称呼|以后都|默认|偏好|喜欢|不喜欢|不要|别用|习惯|回复|回答|语气|风格' THEN 'user'
    ELSE 'reference'
END
WHERE update_time IS NULL AND del_flag = '0';

-- 存量 topic_key 回填（题8 同主题覆盖要对老数据生效：老行 topic_key 为空时
-- 「以后叫我老周」→「以后叫我老王」会并存两条互相矛盾的记忆）。
-- 规则与 AssistantMemoryFacts.TOPIC_RULES 同序同源；只补空值，重跑安全。
UPDATE public.assistant_memory SET topic_key = CASE
    WHEN content ~ '叫我|称呼|喊我|我的名字|名字叫' THEN 'call:name'
    WHEN content ~ '用中文|用英文|说中文|说英文|语言|英文回答|中文回答' THEN 'reply:lang'
    WHEN content ~ '催办|默认提醒|默认时间|提醒我' THEN 'remind:default'
    WHEN content ~ '时区|工作日|上班时间|下班时间|工作时间|作息' THEN 'time:zone'
END
WHERE topic_key IS NULL AND del_flag = '0'
  AND content ~ '叫我|称呼|喊我|我的名字|名字叫|用中文|用英文|说中文|说英文|语言|英文回答|中文回答|催办|默认提醒|默认时间|提醒我|时区|工作日|上班时间|下班时间|工作时间|作息';

-- 清单/容量/归档扫描共用索引（租户+属主+状态）
CREATE INDEX IF NOT EXISTS idx_asst_memory_user_status
    ON public.assistant_memory USING btree (tenant_id, user_id, status);
-- 归档扫描（只扫 ACTIVE 且 last_used_at 早于阈值）
CREATE INDEX IF NOT EXISTS idx_asst_memory_used
    ON public.assistant_memory USING btree (status, last_used_at);

-- 题10 案1：个人开关（租户级 memory_enabled 之外的用户级开关；与运算，租户关=全关）
CREATE TABLE IF NOT EXISTS public.assistant_memory_pref (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone,
    CONSTRAINT pk_assistant_memory_pref PRIMARY KEY (id),
    CONSTRAINT uk_asst_memory_pref UNIQUE (tenant_id, user_id)
);
-- ===================== 2026-11-13_remove_member_manage_perms.sql =====================
-- 2026-11-13 题 6（P1-15 越权）：把「成员 member」误授的管理类权限收回来。
--
-- 现象：sys_role_menu 给 role_key='member' 挂了「系统管理」整族 76 项绑定（含 system:user:*），
--       普通用户 user001 打开 /system/user 时工具栏「新增/修改/删除/更多」全部渲染，
--       列表接口返回 200（total:0），只有详情接口被后端拦住。
--
-- 治法：纯数据修复——删掉 member 在「系统管理」菜单子树下的全部绑定。
--       日常权限（任务中心、系统支持、AI 助手）不动；超管 / 租户管理员 / 文件审核员不动。
--       代码零改动：前端 v-hasPermi 门牌机制本身是好的，收回门牌按钮自然消失。
--
-- 可重复执行：按当前菜单树与角色键重新计算，重复跑只会删除「仍存在」的多余绑定，不报错。
WITH RECURSIVE manage_tree AS (
  SELECT menu_id FROM sys_menu WHERE menu_id = 1 AND parent_id = 0
  UNION ALL
  SELECT m.menu_id FROM sys_menu m JOIN manage_tree t ON m.parent_id = t.menu_id
)
DELETE FROM sys_role_menu
WHERE role_id IN (SELECT role_id FROM sys_role WHERE role_key = 'member' AND del_flag = '0')
  AND menu_id IN (SELECT menu_id FROM manage_tree);
-- ===================== 2026-11-15_assistant_user_pref.sql =====================
-- 2026-11-15 批C Q8 案1（2026-11-13 待办板已拍 · 12 题全按推荐）：
-- 「常规偏好」七行（发送键 / 流式输出 / 明细展开 / 失败重试 / 动效强度 / 字号 / 5 分钟自动继续）
-- 以前只存浏览器 localStorage（键带 userId），换电脑、换浏览器就回默认。
-- 本表把这一层按人入库；localStorage 降级成离线兜底（断网时仍能读写，联网后以最后一次保存为准）。
-- 可重复执行（IF NOT EXISTS）；与 baseline/01_schema.sql 同步。

CREATE TABLE IF NOT EXISTS public.assistant_user_pref (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    send_key character varying(16) DEFAULT 'enter'::character varying NOT NULL,
    stream_output character(1) DEFAULT '1'::bpchar NOT NULL,
    tools_open character(1) DEFAULT '0'::bpchar NOT NULL,
    auto_retry character(1) DEFAULT '1'::bpchar NOT NULL,
    motion character varying(16) DEFAULT 'system'::character varying NOT NULL,
    answer_size character varying(16) DEFAULT 'standard'::character varying NOT NULL,
    ask_auto_continue character(1) DEFAULT '1'::bpchar NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone,
    CONSTRAINT pk_assistant_user_pref PRIMARY KEY (id),
    CONSTRAINT uk_asst_user_pref UNIQUE (tenant_id, user_id)
);

COMMENT ON TABLE public.assistant_user_pref IS '助手常规偏好（按人）；缺行=全部默认值';

-- 兜底：CREATE TABLE IF NOT EXISTS 遇到「表已存在但缺唯一键」时会整句跳过，UPSERT 的 ON CONFLICT 就匹配不到。
-- 只在缺唯一约束时才补一条唯一索引（正常环境不加第二个重复索引）；ON CONFLICT (tenant_id, user_id) 可匹配唯一索引。
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'public.assistant_user_pref'::regclass AND contype = 'u'
    ) THEN
        CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_user_pref_uidx
            ON public.assistant_user_pref (tenant_id, user_id);
    END IF;
END $$;
-- ===================== 2026-11-20_memory_active_topic_unique.sql =====================
-- 批 7 前置 STEP 1（05C 题 3 案 1，D1，2026-11-20 拍板 Q1-1/Q2-1/Q3-1；多审回修 v2）：
-- 同一（租户,人,主题）只能一条生效中记忆。
--
-- 病根：saveReturningId 原先「预读主题清单 → 插入 → 覆盖旧条」三步无事务包裹，
-- 并发保存同主题会留下两条 ACTIVE（批 6 二轮多审登记：D1，事务注解挡不住——
-- 读与写之间没有栅栏，两个事务都能通过「预读时没看见对方」）。
-- 修法三件套（代码侧已在 AssistantMemoryTurnService / AssistantMemoryService 落地）：
--   ① 本文件：库层部分唯一索引（最终栅栏，应用侧漏防也能拦住）；
--   ② 保存口「先腾位后插入」同一事务（TransactionTemplate，REQUIRES_NEW）；
--   ③ 撞唯一索引时重读主题清单重试（上限 3 轮）。
-- 可重复执行（幂等去重 + IF NOT EXISTS）；与 baseline/01_schema.sql 同步。
--
-- 执行约定（多审席2/席3/席4 一致）：
--   · 整文件单事务 + SHARE ROW EXCLUSIVE 锁——去重与建索引之间不留「再写入重复行」的窗口，
--     建索引期间阻塞写入、不阻塞查询；锁前设 lock_timeout=3s，等不到锁快速失败重试，
--     避免被一个卡住的长写事务拖成记忆表写入无限期冻结（二轮席3）；
--   · 低峰/停写执行；滚动部署先摘旧节点（索引建好后旧版节点保存同主题会直接撞 23505 且不重试）；
--   · 顺序照 docs/deploy.md 的「数据库先升级再放流量」。
--   · 执行方式：psql 直接执行（默认 autocommit）。禁止 -1/--single-transaction——文件自带
--     BEGIN/COMMIT，外层事务会被文件内 COMMIT 提前提交，后半段失败回滚不到前半段（二轮席3 实测）；
--     单串多语句执行（如 node pg 一次 query 全文）中途失败会把连接留在 aborted 事务（后续全 25P02），
--     执行器出错请显式 ROLLBACK 或弃连接。
--   · 缺索引时后端会拒绝启动（AssistantMemoryFenceStartupCheck），漏跑会被当场拦下。

BEGIN;

-- 锁等待上限（仅本事务内生效）：等不到锁就快速失败，别排长队
SET LOCAL lock_timeout = '3s';

-- 先锁表再动手：SHARE ROW EXCLUSIVE 阻塞其它写入（允许查询）——
-- 否则「去重提交 → 建索引」之间还有窗口塞进新的重复行，建索引会失败中断迁移
LOCK TABLE public.assistant_memory IN SHARE ROW EXCLUSIVE MODE;

-- 存量去重（幂等，重跑为 0 行）：同 (租户,人,主题) 多条 ACTIVE 只留一条——
-- 保留口径 = COALESCE(update_time, create_time) 最新的（多审席2：max(id) ≠ 最后保存，
-- 行内编辑是原地 UPDATE 不改 id，用 id 会把「编辑过的低 id 行」错杀成 SUPERSEDED），
-- 并列时取 id 大的；其余转 SUPERSEDED 并指向保留条——与保存口「新条覆盖旧条」同语义。
-- 去重不改写 update_time（二轮席3）：它是保留口径的依据列，改写会给「日后把行恢复 ACTIVE 再重跑」
-- 埋翻转/断链坑；留痕用 update_by。
WITH dup AS (
    SELECT id, user_id,
           FIRST_VALUE(id) OVER (
               PARTITION BY tenant_id, user_id, topic_key
               ORDER BY COALESCE(update_time, create_time) DESC NULLS LAST, id DESC
           ) AS keep_id
    FROM public.assistant_memory
    WHERE status = 'ACTIVE' AND topic_key IS NOT NULL AND del_flag = '0'
)
UPDATE public.assistant_memory m
SET status = 'SUPERSEDED', superseded_by = d.keep_id,
    update_by = d.user_id
FROM dup d
WHERE m.id = d.id AND m.id <> d.keep_id;

-- 栅栏本体：生效中条目按 (租户,人,主题) 唯一。
-- topic_key 为空的普通记忆不受限（PG 唯一索引里 NULL 互不相等）；归档/被覆盖条目天然豁免。
CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_memory_active_topic
    ON public.assistant_memory USING btree (tenant_id, user_id, topic_key)
    WHERE status = 'ACTIVE' AND topic_key IS NOT NULL AND del_flag = '0';

COMMIT;
-- ===================== 2026-11-20_memory_pref_constraints.sql =====================
-- 批 7 前置 D1 多审 P1（席3，2026-11-20；二轮席3 加固）：assistant_memory_pref 补主键 + 唯一键。
--
-- 病根：该表在 2026-11-12_assistant_memory_v2.sql 里带约束建表，但 baseline/01_schema.sql
-- 的同款 CREATE TABLE 漏抄了两条约束——全新环境只跑 baseline 时表没有主键/唯一键，
-- 开关判定的 UPSERT（ON CONFLICT (tenant_id, user_id)）会 42P10 直接 500（席3 TEMP 表实测）。
-- 与 baseline/01_schema.sql 同步补齐；可重复执行（按名幂等 + 唯一索引按列集幂等）。
-- 失败面（二轮席3 实测）：id 重复 → 23505、id 有 NULL → 23502（列类型不影响——varchar 也能建主键）。
-- 预检：select count(*) from public.assistant_memory_pref where id is null;  非 0 先补值再跑。
-- 后端启动自检（AssistantMemoryFenceStartupCheck）会顺带校验本表唯一键，漏跑会被当场拦下。

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'public.assistant_memory_pref'::regclass
          AND conname = 'pk_assistant_memory_pref'
    ) THEN
        ALTER TABLE public.assistant_memory_pref
            ADD CONSTRAINT pk_assistant_memory_pref PRIMARY KEY (id);
    END IF;
    -- 唯一键判定看「列集合」不看约束大类（二轮席3）：表上若已建了别的列的唯一约束，
    -- contype='u' 会误判已就绪而跳过，(tenant_id,user_id) 的 UPSERT 仍 42P10
    IF NOT EXISTS (
        SELECT 1 FROM pg_indexes
        WHERE schemaname = 'public' AND tablename = 'assistant_memory_pref'
          AND indexdef LIKE 'CREATE UNIQUE INDEX%'
          AND indexdef LIKE '%(tenant_id, user_id)%'
    ) THEN
        -- 补唯一索引即可被 ON CONFLICT (tenant_id, user_id) 匹配
        -- （约束形态与索引形态二者居一即可；避免给已有唯一键的环境加重复索引）
        CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_memory_pref_uidx
            ON public.assistant_memory_pref (tenant_id, user_id);
    END IF;
END $$;
-- ===================== 2026-11-21_b9_strip_dcs_prefix.sql =====================
-- 2026-11-21_b9_strip_dcs_prefix.sql
-- 批 9A: 去 dcs 前缀硬切(存量环境)。新环境直接用 baseline, 不跑本文件。
-- 幂等: 全部带 IF EXISTS/条件守卫; 重复执行不报错。
-- 白名单(表名不改): dcs_changelog(公告式更新日志表) / dcs_mid(另一 schema) / dcs_assistant_conversation_title_bak_*(备份表)
--   白名单只锁表名; 其约束/索引/序列仍按前缀归一(pk_dcs_changelog→pk_changelog 恰与新 baseline 命名一致)

BEGIN;
SET lock_timeout = '5s'; -- R2 P2-6: ~60 张表 ACCESS EXCLUSIVE, 排队超 5s 快速失败防堆积
SET lock_timeout = '5s'; -- R2 P2-6: ~60 张表 ACCESS EXCLUSIVE, 排队超 5s 快速失败防堆积

-- ── 1) 表改名 (60 张) ──
ALTER TABLE IF EXISTS agentscope.dcs_p0_probe_audit RENAME TO p0_probe_audit;
ALTER TABLE IF EXISTS agentscope.dcs_p0_probe_ledger RENAME TO p0_probe_ledger;
ALTER TABLE IF EXISTS agentscope.dcs_p0_probe_run_registry RENAME TO p0_probe_run_registry;
ALTER TABLE IF EXISTS agentscope.dcs_p0_probe_usage RENAME TO p0_probe_usage;
ALTER TABLE IF EXISTS agentscope.dcs_p0_probe_wallet RENAME TO p0_probe_wallet;
ALTER TABLE IF EXISTS public.dcs_ai_config RENAME TO ai_config;
ALTER TABLE IF EXISTS public.dcs_ai_credit_ledger RENAME TO ai_credit_ledger;
ALTER TABLE IF EXISTS public.dcs_ai_credit_plan RENAME TO ai_credit_plan;
ALTER TABLE IF EXISTS public.dcs_ai_credit_subscription RENAME TO ai_credit_subscription;
ALTER TABLE IF EXISTS public.dcs_ai_doc_domain RENAME TO ai_doc_domain;
ALTER TABLE IF EXISTS public.dcs_ai_model_capability RENAME TO ai_model_capability;
ALTER TABLE IF EXISTS public.dcs_ai_model_health RENAME TO ai_model_health;
ALTER TABLE IF EXISTS public.dcs_ai_model_price RENAME TO ai_model_price;
ALTER TABLE IF EXISTS public.dcs_ai_provider_access RENAME TO ai_provider_access;
ALTER TABLE IF EXISTS public.dcs_ai_usage RENAME TO ai_usage;
ALTER TABLE IF EXISTS public.dcs_assistant_action RENAME TO assistant_action;
ALTER TABLE IF EXISTS public.dcs_assistant_announcement RENAME TO assistant_announcement;
ALTER TABLE IF EXISTS public.dcs_assistant_attachment RENAME TO assistant_attachment;
ALTER TABLE IF EXISTS public.dcs_assistant_compaction RENAME TO assistant_compaction;
ALTER TABLE IF EXISTS public.dcs_assistant_config RENAME TO assistant_config;
ALTER TABLE IF EXISTS public.dcs_assistant_conversation RENAME TO assistant_conversation;
ALTER TABLE IF EXISTS public.dcs_assistant_favorite RENAME TO assistant_favorite;
ALTER TABLE IF EXISTS public.dcs_assistant_feedback RENAME TO assistant_feedback;
ALTER TABLE IF EXISTS public.dcs_assistant_memory RENAME TO assistant_memory;
ALTER TABLE IF EXISTS public.dcs_assistant_memory_pref RENAME TO assistant_memory_pref;
ALTER TABLE IF EXISTS public.dcs_assistant_message RENAME TO assistant_message;
ALTER TABLE IF EXISTS public.dcs_assistant_model_setting RENAME TO assistant_model_setting;
ALTER TABLE IF EXISTS public.dcs_assistant_run RENAME TO assistant_run;
ALTER TABLE IF EXISTS public.dcs_assistant_run_issue RENAME TO assistant_run_issue;
ALTER TABLE IF EXISTS public.dcs_assistant_skill RENAME TO assistant_skill;
ALTER TABLE IF EXISTS public.dcs_assistant_skill_usage RENAME TO assistant_skill_usage;
ALTER TABLE IF EXISTS public.dcs_assistant_user_pref RENAME TO assistant_user_pref;
ALTER TABLE IF EXISTS public.dcs_assistant_user_quota RENAME TO assistant_user_quota;
ALTER TABLE IF EXISTS public.dcs_audit RENAME TO audit;
ALTER TABLE IF EXISTS public.dcs_automation RENAME TO automation;
ALTER TABLE IF EXISTS public.dcs_automation_run RENAME TO automation_run;
ALTER TABLE IF EXISTS public.dcs_captcha_log RENAME TO captcha_log;
ALTER TABLE IF EXISTS public.dcs_feedback RENAME TO feedback;
ALTER TABLE IF EXISTS public.dcs_file_guard_log RENAME TO file_guard_log;
ALTER TABLE IF EXISTS public.dcs_file_review RENAME TO file_review;
ALTER TABLE IF EXISTS public.dcs_file_review_config RENAME TO file_review_config;
ALTER TABLE IF EXISTS public.dcs_mcp_call_log RENAME TO mcp_call_log;
ALTER TABLE IF EXISTS public.dcs_mcp_server RENAME TO mcp_server;
ALTER TABLE IF EXISTS public.dcs_notice RENAME TO notice;
ALTER TABLE IF EXISTS public.dcs_profile_review RENAME TO profile_review;
ALTER TABLE IF EXISTS public.dcs_risk_action RENAME TO risk_action;
ALTER TABLE IF EXISTS public.dcs_risk_event RENAME TO risk_event;
ALTER TABLE IF EXISTS public.dcs_risk_rule RENAME TO risk_rule;
ALTER TABLE IF EXISTS public.dcs_risk_whitelist RENAME TO risk_whitelist;
ALTER TABLE IF EXISTS public.dcs_sensitive_word RENAME TO sensitive_word;
ALTER TABLE IF EXISTS public.dcs_service_charge_rule RENAME TO service_charge_rule;
ALTER TABLE IF EXISTS public.dcs_submission RENAME TO submission;
ALTER TABLE IF EXISTS public.dcs_task RENAME TO task;
ALTER TABLE IF EXISTS public.dcs_task_field RENAME TO task_field;
ALTER TABLE IF EXISTS public.dcs_tenant_billing_mode RENAME TO tenant_billing_mode;
ALTER TABLE IF EXISTS public.dcs_tenant_wallet RENAME TO tenant_wallet;
ALTER TABLE IF EXISTS public.dcs_tenant_wallet_ledger RENAME TO tenant_wallet_ledger;
ALTER TABLE IF EXISTS public.dcs_wallet_alert_state RENAME TO wallet_alert_state;
ALTER TABLE IF EXISTS public.dcs_wallet_payment_order RENAME TO wallet_payment_order;
ALTER TABLE IF EXISTS public.dcs_word_fp_feedback RENAME TO word_fp_feedback;

-- ── 1b) 特例: 旧表 profile_review(原 dcs_profile_review) 的历史索引名带 queue 字样,
--      直译会与新表 profile_review_queue 的同名索引相撞, 贴表名改为 idx_profile_review
--      (R1 并发席 P2-1: 源/目标双侧守卫——目标名已占用时跳过, 不让 42710 把整份事务回滚)
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_indexes WHERE schemaname = 'public' AND indexname = 'idx_dcs_profile_review_queue')
     AND NOT EXISTS (SELECT 1 FROM pg_indexes WHERE schemaname = 'public' AND indexname = 'idx_profile_review') THEN
    ALTER INDEX public.idx_dcs_profile_review_queue RENAME TO idx_profile_review;
  END IF;
END $$;

-- ── 2) 约束改名(动态循环: 显式命名 + PG 自动 {table}_pkey; 撞名跳过保幂等) ──
DO $$
DECLARE r record; newn text;
BEGIN
  FOR r IN SELECT c.conrelid::regclass AS tbl, c.conname
           FROM pg_constraint c JOIN pg_class cc ON cc.oid = c.conrelid
                JOIN pg_namespace n ON n.oid = cc.relnamespace
           WHERE n.nspname IN ('public', 'agentscope') AND c.conname LIKE 'dcs\_%' LOOP
    newn := substring(r.conname from 5);
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = newn AND conrelid = r.tbl) THEN
      EXECUTE format('ALTER TABLE %s RENAME CONSTRAINT %I TO %I', r.tbl, r.conname, newn);
    END IF;
  END LOOP;
  FOR r IN SELECT c.conrelid::regclass AS tbl, c.conname
           FROM pg_constraint c JOIN pg_class cc ON cc.oid = c.conrelid
                JOIN pg_namespace n ON n.oid = cc.relnamespace
           WHERE n.nspname = 'public' AND c.conname LIKE '%\_dcs\_%' LOOP
    newn := replace(r.conname, '_dcs_', '_');
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = newn AND conrelid = r.tbl) THEN
      EXECUTE format('ALTER TABLE %s RENAME CONSTRAINT %I TO %I', r.tbl, r.conname, newn);
    END IF;
  END LOOP;
END $$;

-- ── 3) 索引改名(约束自有索引随约束走, 这里收独立索引; 撞名跳过) ──
DO $$
DECLARE r record; newn text;
BEGIN
  FOR r IN SELECT schemaname, indexname FROM pg_indexes WHERE schemaname IN ('public', 'agentscope')
           AND (indexname LIKE 'dcs\_%' OR indexname LIKE 'idx\_dcs\_%' OR indexname LIKE 'uk\_dcs\_%') LOOP
    newn := CASE WHEN r.indexname LIKE 'dcs\_%' THEN substring(r.indexname from 5)
                 ELSE replace(r.indexname, '_dcs_', '_') END;
    IF NOT EXISTS (SELECT 1 FROM pg_indexes WHERE schemaname = r.schemaname AND indexname = newn) THEN
      EXECUTE format('ALTER INDEX %I.%I RENAME TO %I', r.schemaname, r.indexname, newn);
    END IF;
  END LOOP;
END $$;

-- ── 3b) 序列改名(R1 并发席 P2-2: RENAME TABLE 不带走属主序列, 实测残留
--      dcs_ai_usage_usage_id_seq / dcs_p0_probe_*_id_seq; 撞名跳过) ──
DO $$
DECLARE r record; newn text;
BEGIN
  FOR r IN SELECT n.nspname AS schemaname, c.relname AS seqname
           FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
           WHERE c.relkind = 'S' AND n.nspname IN ('public', 'agentscope') AND c.relname LIKE 'dcs\_%' LOOP
    newn := substring(r.seqname from 5);
    IF NOT EXISTS (SELECT 1 FROM pg_class cc JOIN pg_namespace nn ON nn.oid = cc.relnamespace
                   WHERE cc.relname = newn AND nn.nspname = r.schemaname) THEN
      EXECUTE format('ALTER SEQUENCE %I.%I RENAME TO %I', r.schemaname, r.seqname, newn);
    END IF;
  END LOOP;
END $$;

-- ── 4) sys_menu: 权限串/组件路径/目录路由 ──
UPDATE sys_menu SET perms = 'smartdock:' || substring(perms from 5) WHERE perms LIKE 'dcs:%';
UPDATE sys_menu SET component = 'smartdock/' || substring(component from 5) WHERE component LIKE 'dcs/%';
UPDATE sys_menu SET path = 'smartdock' WHERE path = 'dcs';

-- ── 5) sys_config: 配置键(同租户已存在去前缀键时跳过该行, 防 uk_sys_config_tenant_key 撞键回滚整单;
--      R1 并发席 P2-4) ──
UPDATE sys_config t SET config_key = substring(t.config_key from 5)
WHERE t.config_key LIKE 'dcs.%'
  AND NOT EXISTS (SELECT 1 FROM sys_config n
                  WHERE n.tenant_id = t.tenant_id AND n.config_key = substring(t.config_key from 5)
                    AND n.config_id <> t.config_id);

-- ── 6) sys_dict_type / sys_dict_data: 字典类型键(与代码 useDict 同步改名) ──
UPDATE sys_dict_type t SET dict_type = substring(t.dict_type from 5)
WHERE t.dict_type LIKE 'dcs\_%'
  AND NOT EXISTS (SELECT 1 FROM sys_dict_type n
                  WHERE n.tenant_id = t.tenant_id AND n.dict_type = substring(t.dict_type from 5)
                    AND n.dict_id <> t.dict_id);
UPDATE sys_dict_data t SET dict_type = substring(t.dict_type from 5) WHERE t.dict_type LIKE 'dcs\_%';

COMMIT;
-- ===================== 2026-11-25_wallet_ledger_date_index_and_tenant_admin.sql =====================
-- ============================================================================
-- 2026-11-25 钱包/额度体验批（板 20261125-wallet-ux-board.html）
--   ① 钱包流水按日期筛选的索引：列表与合计都按 (tenant_id, create_time) 过滤 + 倒序
--   ② 租户管理员（role 6）授权：本单位只读 + 充值/购买套餐（Q9 = 案 1）
--
-- 可重复执行：索引 IF NOT EXISTS；授权 ON CONFLICT DO NOTHING。
-- baseline 同步：01_schema.sql 索引段 + 04_role_menu.sql role 6 段。
-- ============================================================================

-- ① 钱包流水按日期筛选索引（Q5：日期预设 + 自定义区间 + 合计都要走这条）
--    create_time DESC 进索引：列表默认按时间倒序，B-tree 反向扫描同样走索引。
--    带 del_flag 部分索引：逻辑删除行不进索引，与查询条件（del_flag = '0'）一致。
CREATE INDEX IF NOT EXISTS idx_tw_ledger_tenant_time
    ON public.tenant_wallet_ledger USING btree (tenant_id, create_time DESC)
    WHERE (del_flag = '0'::bpchar);

-- ② 租户管理员（role 6）钱包/积分权限
--    只授「看自己单位 + 自己买」四项，不授扣减/冻结/改价/赠送（那是平台操作）。
--    Q9 案 1 的安全前提：后端已有租户隔离——TenantWalletLedgerService 非超管强制收窄本租户，
--    TenantWalletService.walletSummary/queryPageList 同口径，AiCreditController 一律取登录租户。
--    菜单 6（平台运营目录）本身也要授，否则子菜单挂不上导航。
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES
    (6, 6)     -- 平台运营（目录）
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES
    (6, 9067),   -- 账户与账单      smartdock:wallet:list
    (6, 9068),   -- 钱包流水        smartdock:wallet-ledger:list
    (6, 11940),  -- 积分套餐        smartdock:aicredit:list
    (6, 11941)   -- 积分订阅与加油包 smartdock:aicredit:subscribe
ON CONFLICT DO NOTHING;

-- 说明（有意不授）：
--   9097 smartdock:wallet:recharge   —— 充值是「往单位钱包里加钱」，等于平台自己的钱；
--                                       客户管理员要加钱走充值订单/线下，不给直接改余额。
--   9098 smartdock:wallet:deduct     —— 扣减是平台调账
--   9099 smartdock:wallet:status     —— 冻结/停用是平台风控
--   11942 smartdock:aicredit:plan-edit —— 改价/赠送是平台定价权
-- ===================== 2026-11-26_ai_search_multi_key.sql =====================
-- 联网搜索支持多把钥匙（2026-11-26 拍板板 Q2=1）
--
-- 背景：ai_search_service 建表时用了唯一索引，导致「一个租户 + 一个厂商只能一行」，
--       想挂第二把博查钥匙会被数据库直接拒绝（duplicate key）。
--       模型钥匙表 ai_provider_access 用的是普通索引，同厂商可挂多把，这里对齐它。
--
-- 改动：唯一索引 → 普通索引。索引名一并换掉（uk_ → idx_），让「曾经是唯一」这件事
--       在库结构上不再有误导性；同时保留 tenant_id+provider 的查询加速能力。
--
-- 主钥匙口径：enabled 行按 id 升序，id 最小（最先建）的那把为主钥匙。
--             与 ProviderKeyPool 的轮询起点、回退口径一致，不额外加 is_primary 字段。
--
-- 存量数据：2026-11-26 查正式库 ai_search_service 为 0 行，不存在唯一冲突。
--           若目标环境已有数据，普通索引同样兼容（不会失败、不需要清洗）。
--
-- 可重复执行：DROP ... IF EXISTS / CREATE INDEX ... IF NOT EXISTS。

DROP INDEX IF EXISTS public.uk_ai_search_service_tenant_provider;

CREATE INDEX IF NOT EXISTS idx_ai_search_service_tp
    ON public.ai_search_service USING btree (tenant_id, provider)
    WHERE (del_flag = '0'::bpchar);

COMMENT ON INDEX public.idx_ai_search_service_tp IS
    '联网搜索服务：租户+厂商查询加速（非唯一——同厂商可挂多把钥匙，主钥匙=id 最小）';
-- ===================== 2026-11-26_quota_three_tier_credit_columns.sql =====================
-- 2026-11-26 额度三级管控（超管 → 企业 → 用户）：三张表各加一列
--
-- 背景：企业买了积分套餐后全公司共用一个积分池，任何一个人都能一直花到池子见底。
-- 本迁移补「单个人最多花多少」这道闸所需的三个存储位：
--   1) assistant_config.daily_credit_limit_per_user —— 企业默认（每人每天积分上限）
--   2) assistant_user_quota.credit_limit_override   —— 个人覆盖
--   3) ai_credit_plan.suggested_daily_credit_per_user —— 套餐建议值
--
-- 取值优先级（后端 AssistantCreditQuota 实现）：个人覆盖 → 企业默认 → 套餐建议值 → 平台兜底。
--
-- 全部可空：NULL = 该级没设，落到下一级。这是「跟随上一级」的语义。
-- 企业默认列另有一个显式记号 -2 = 「显式跟随套餐」——只留 NULL 清不回跟随，
-- 因为现有保存链路把「没传」当成「保持原值」（service 先读在位行合并非空字段再整行 upsert，
-- SQL 侧又是 INSERT ... COALESCE），所以「设过之后想退回去」必须有一个能落库的值。
-- 写入时 -2 归一成 NULL（见 AssistantConfigMapper.upsert），读侧与 NULL 同义。
--
-- 可重复执行：IF NOT EXISTS。

ALTER TABLE public.assistant_config
    ADD COLUMN IF NOT EXISTS daily_credit_limit_per_user integer;

ALTER TABLE public.assistant_user_quota
    ADD COLUMN IF NOT EXISTS credit_limit_override integer;

ALTER TABLE public.ai_credit_plan
    ADD COLUMN IF NOT EXISTS suggested_daily_credit_per_user integer;

COMMENT ON COLUMN public.assistant_config.daily_credit_limit_per_user IS
    '企业默认：每人每天积分上限；NULL=跟随套餐建议值，-2=显式跟随（写入归一为 NULL）';
COMMENT ON COLUMN public.assistant_user_quota.credit_limit_override IS
    '个人覆盖：该用户每天积分上限；NULL=跟随企业默认';
COMMENT ON COLUMN public.ai_credit_plan.suggested_daily_credit_per_user IS
    '套餐建议值：该档位下每人每天建议积分上限；NULL=没给建议';

-- 存量库补套餐建议值（基线 02_reference.sql 已同步写入，新库不需要这一步）。
-- 经验值 = 每周积分 ÷ 40（每人一周最多占周池 17.5%）：轻量 2000→50 / 专业 9000→225 / 旗舰 36000→900。
-- 只填空值：超管已在套餐页改过的行不动（IS NULL 守卫，可重复执行）。
UPDATE public.ai_credit_plan SET suggested_daily_credit_per_user = 50
 WHERE plan_code = 'LITE' AND suggested_daily_credit_per_user IS NULL;
UPDATE public.ai_credit_plan SET suggested_daily_credit_per_user = 225
 WHERE plan_code = 'PRO' AND suggested_daily_credit_per_user IS NULL;
UPDATE public.ai_credit_plan SET suggested_daily_credit_per_user = 900
 WHERE plan_code = 'MAX' AND suggested_daily_credit_per_user IS NULL;

-- ── Q19=案1：租户管理员补授「企业自己管额度」闭环的 4 项 ──
-- 11927 AI助手管理（smartdock:assistant:config）+ 11935 额度操作（smartdock:assistant:quota:edit）
-- + 9060 AI 模型与钥匙（smartdock:ai:list，只授看）+ 11940 积分套餐（wallet 批已授，此处幂等重列）。
-- 页面和页里的按钮一起授——只授按钮会造出「能改额度、看不见页面」的半授权。
-- 有意不授：9060 页内的 add/edit/remove、11940 的订阅/改价（11941/11942）。
-- 前置（本批代码已修）：/ai-config/list 非超管强制本租户；MCP 成员清单按租户收窄。
-- 按 role_key 授，不写死 role_id（先例 04_role_menu.sql:227）。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (11927), (11935), (11940), (9060)) AS m(menu_id)
WHERE r.role_key IN ('admin', 'tenant_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- ── Q22=1：平台加价系数（扣分 = 一轮成本 × 100 × 平台系数 × 手工系数）──
-- 先落 sys_config 键 ai.credit.platform-factor，缺省 1.0（= 老口径，行为不变）。
-- 这个数写错会影响所有租户的扣分，所以代码侧读失败一律回落 1.0（AiCreditServiceImpl#platformFactor）。
-- 唯一索引是 (tenant_id, config_key)，不是单列——用 WHERE NOT EXISTS 保证可重复执行。
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 2111260000000000001, '000000', '积分扣费-平台加价系数', 'ai.credit.platform-factor', '1.0', 'N', NULL, 1, '2026-11-26 09:00:00', NULL, NULL,
       '扣分 = 一轮成本（元）× 100 × 本系数 × 该模型手工系数。1.0 = 按成本价（老口径）；上调即产生毛利。改这里影响所有租户'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_config c
                  WHERE c.tenant_id = '000000' AND c.config_key = 'ai.credit.platform-factor');

-- ── Q17=1：积分流水加「模型 / 倍率 / 一轮成本」三列（快照口径）──
-- 进门预检时取快照、结算写快照值——改倍率后旧流水数字不变（板上验收要求）。
-- 历史行保持 NULL（不追填：当时的倍率已经无从考证，编一个数就是假账）。
ALTER TABLE public.ai_credit_ledger ADD COLUMN IF NOT EXISTS model_name character varying(128);
ALTER TABLE public.ai_credit_ledger ADD COLUMN IF NOT EXISTS credit_multiplier numeric(8,2);
ALTER TABLE public.ai_credit_ledger ADD COLUMN IF NOT EXISTS unit_price numeric(14,6);
COMMENT ON COLUMN public.ai_credit_ledger.model_name IS '快照：结算时用的模型名；NULL=历史行（改倍率不影响已有行）';
COMMENT ON COLUMN public.ai_credit_ledger.credit_multiplier IS '快照：结算时用的倍率（平台系数 × 手工系数）；NULL=历史行';
COMMENT ON COLUMN public.ai_credit_ledger.unit_price IS '快照：结算时一轮的官方成本（元）；NULL=历史行';

-- ── Q16=1：联网搜索服务小表（余额 + 资源包次数估算）──
-- 为什么不并进 ai_provider_access：api_format CHECK 只认三种对话格式 / 厂商枚举没有博查 /
-- 探测前过域名白名单 / 钥匙管理的厂商下拉来自 ai_config（搜索没有模型，进不了下拉）。
-- 口径：balance_amount 走官方 GET /v1/fund/remaining（单位元，自动查）；
--       pack_total/pack_used 厂商没有接口，靠「管理员填总量 + 系统每搜一次减一」估算，界面必须标「估算」。
CREATE TABLE IF NOT EXISTS public.ai_search_service (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    provider character varying(32) DEFAULT 'BOCHA'::character varying NOT NULL,
    label character varying(64),
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    api_key text,
    console_url character varying(255),
    balance_amount numeric(14,4),
    balance_currency character varying(8),
    balance_checked_at timestamp without time zone,
    balance_status character varying(16),
    pack_total integer,
    pack_used integer DEFAULT 0 NOT NULL,
    pack_expire_at date,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL,
    CONSTRAINT pk_ai_search_service PRIMARY KEY (id)
);
COMMENT ON TABLE public.ai_search_service IS '联网搜索服务（一家一行）：余额走官方接口，资源包次数=管理员填总量+系统每搜一次减一（估算）';
COMMENT ON COLUMN public.ai_search_service.pack_used IS '估算：系统累计调用次数（厂商无查询接口，以厂商后台为准）';

CREATE UNIQUE INDEX IF NOT EXISTS uk_ai_search_service_tenant_provider
    ON public.ai_search_service USING btree (tenant_id, provider)
    WHERE (del_flag = '0'::bpchar);
-- ===================== 2026-12-06_assistant_conversion.sql =====================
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
-- ===================== 2026-12-06_assistant_runtime.sql =====================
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
-- ===================== 2026-12-09_add_magpie_provider.sql =====================
-- 2026-12-09 Q1-1：ai_provider 字典新增「Magpie（本地网关）」正式厂商选型
--
-- 背景：板 20261209-model-picker-zcode-board.html Q1 拍案 1——把本机/客户自建的
--       Magpie OpenAI 兼容网关做成正式厂商（枚举 MAGPIE），而不是只靠「自定义」。
--       地址随部署变化，枚举里不预置 baseUrl（保存时必须手填，不写死任何内网地址）。
--
-- 改动：sys_dict_data 插入一行 ai_provider/MAGPIE（dict_code 9062，排在 OpenAI 之后）。
--       枚举/模板/探测豁免的代码侧改动见 AiProvider.java、AiProviderTemplates.java、
--       AiProviderProbeClient.isBaseUrlAllowed。
--
-- 可重复执行：按 (tenant_id, dict_type, dict_value) 判存在，重复跑不会插第二条。
-- 注意：dict_code 是主键；若目标库已占用 9062 且不是这一行，仍会主键冲突——升级前先查
--       SELECT ... FROM sys_dict_data WHERE dict_code = 9062。

INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 9062, '000000', 11, 'Magpie（本地网关）', 'MAGPIE', 'ai_provider', '', 'info', 'N', 103, 1, '2026-12-09 00:00:00', NULL, NULL, '本地 OpenAI 兼容网关（地址必须手填）'
WHERE NOT EXISTS (
    SELECT 1 FROM public.sys_dict_data
    WHERE tenant_id = '000000' AND dict_type = 'ai_provider' AND dict_value = 'MAGPIE'
);
-- ===================== 2026-12-10_assistant_script_job.sql =====================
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
-- ===================== 2026-12-10_menu_order_collision.sql =====================
-- 菜单排序撞号修复（沙箱欠账清点板 波 C #32，2026-12-10）
-- 撞号现状：父 11920 下 11926 会话管理 / 11996 运行环境 都是 6；
--           父 11930 下 11936 写操作审计 / 11997 文档转换 都是 3。
-- 处置：保留现有可见项顺序，运行环境 11996 -> 7、文档转换 11997 -> 4。
-- 可重复执行：带原 order_num 条件，改过一次后再跑是 no-op。

UPDATE public.sys_menu
   SET order_num = 7, update_time = CURRENT_TIMESTAMP
 WHERE menu_id = 11996 AND parent_id = 11920 AND order_num = 6;

UPDATE public.sys_menu
   SET order_num = 4, update_time = CURRENT_TIMESTAMP
 WHERE menu_id = 11997 AND parent_id = 11930 AND order_num = 3;
-- ===================== 2026-12-11_billing_two_layer.sql =====================
-- 2026-12-11 计费两层账本（v1.3 拍板回执）
--
-- 背景：把「钱包 / 积分二选一」改成「钱包 = 现金层 + 积分套餐 = 预付费层」两层账本；
-- 扣减顺序：免费额度（本批不做，留位）→ 订阅周池 → 加油包 → 钱包余额（需开启兜底）→ 拦。
-- 本迁移只加存储位与权限，不改存量资金流水；钱包余额不结转、不迁移。
--
-- 可重复执行：
--   * 加列一律 IF NOT EXISTS；
--   * wallet_fallback_enabled 的存量回填只在「首次加列」的 DO 块里执行一次——
--     重跑不会覆盖租户后来自己改的开关值；
--   * 权限用 WHERE NOT EXISTS 幂等插入。

-- ── 1. 两层流水统一关联：两本账加 request_id ──
-- 同一次模型调用如果跨「积分 + 钱包」两层扣，两条流水写同一个 request_id；
-- 对账 job 按 request_id 聚合即可还原一笔调用的完整扣费链。
ALTER TABLE public.ai_credit_ledger
    ADD COLUMN IF NOT EXISTS request_id character varying(128);
ALTER TABLE public.tenant_wallet_ledger
    ADD COLUMN IF NOT EXISTS request_id character varying(128);
-- 自动化运行关联（Q8/Q9）：同一轮自动化可能连续调多次模型，每次调用都有独立
-- request_id；要按「哪条自动化 / 哪次运行」汇总预算与导出，必须再挂一个运行号。
ALTER TABLE public.ai_credit_ledger
    ADD COLUMN IF NOT EXISTS automation_run_id bigint;
ALTER TABLE public.tenant_wallet_ledger
    ADD COLUMN IF NOT EXISTS automation_run_id bigint;

COMMENT ON COLUMN public.ai_credit_ledger.request_id IS
    '一次调用的统一请求号；同一次调用跨积分/钱包两层扣时两本账同值。历史行 NULL=未关联';
COMMENT ON COLUMN public.tenant_wallet_ledger.request_id IS
    '一次调用的统一请求号；与 ai_credit_ledger.request_id 同值即可还原整笔扣费链。历史行 NULL=未关联';
COMMENT ON COLUMN public.ai_credit_ledger.automation_run_id IS
    '自动化运行 id（automation_run.id）；非自动化调用为 NULL。预算汇总/运行导出按此列聚合';
COMMENT ON COLUMN public.tenant_wallet_ledger.automation_run_id IS
    '自动化运行 id；与 ai_credit_ledger.automation_run_id 同值，用于导出「扣费来源」与周预算';

-- ── 2. 钱包兜底开关（Q14=1）：默认关，存量 WALLET 迁移为开 ──
-- 腾讯云口径：资源包耗尽后默认不自动转后付费，必须去控制台主动开通。
-- 本仓同样：新租户默认关；关着时预付费额度用完就拦，不动钱包余额。
-- 存量迁移：consume_mode=WALLET 的租户原本就靠钱包消费，迁为开；
--           CREDIT 租户默认关，避免买套餐的租户被悄悄扣现金。
-- 回填只在首次加列时执行（DO 块内判断列不存在），之后重跑不覆盖租户改过的值。
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'tenant_billing_mode'
          AND column_name = 'wallet_fallback_enabled'
    ) THEN
        ALTER TABLE public.tenant_billing_mode
            ADD COLUMN wallet_fallback_enabled boolean NOT NULL DEFAULT false;
        UPDATE public.tenant_billing_mode
           SET wallet_fallback_enabled = true
         WHERE consume_mode = 'WALLET';
    END IF;
END $$;

COMMENT ON COLUMN public.tenant_billing_mode.wallet_fallback_enabled IS
    '钱包余额兜底开关：true=预付费额度用完后自动扣钱包；false=直接拦。默认 false，存量 WALLET 租户迁移为 true';

-- ── 3. 自动化子预算 + 审批人（Q8=1）──
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS budget_weekly_credits integer;
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS budget_per_run_credits integer;
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS approver_user_id bigint;

COMMENT ON COLUMN public.automation.budget_weekly_credits IS
    '该自动化每周最多消耗积分；NULL=不限（但仍受租户总池约束）';
COMMENT ON COLUMN public.automation.budget_per_run_credits IS
    '该自动化单次运行最多消耗积分；NULL=不限';
COMMENT ON COLUMN public.automation.approver_user_id IS
    '超预算时的审批人用户 ID；NULL=不审批，直接按预算拦截';

-- 审批留痕：超预算不执行，落一行 PENDING_APPROVAL 的运行记录；
-- 审批通过后改回 RUNNING，驳回改 REJECTED。运行记录本身仍是一行一次执行。
ALTER TABLE public.automation_run
    ADD COLUMN IF NOT EXISTS approved_by bigint;
ALTER TABLE public.automation_run
    ADD COLUMN IF NOT EXISTS approved_at timestamp without time zone;
ALTER TABLE public.automation_run
    ADD COLUMN IF NOT EXISTS approval_note character varying(300);

COMMENT ON COLUMN public.automation_run.approved_by IS
    '审批人；status=PENDING_APPROVAL 时为空，审批后写入';
COMMENT ON COLUMN public.automation_run.approval_note IS
    '审批意见（通过/驳回原因）';

-- ── 4. 加油包价格 ¥99 → ¥50（Q11=1）──
-- 只改 BOOST99 这一行；订阅三档已签合同不动。只改仍为 99 的行，重跑不覆盖运营后来改的价。
UPDATE public.ai_credit_plan
   SET price_yuan = 50.00
 WHERE plan_code = 'BOOST99'
   AND price_yuan = 99.00;

-- ── 5. 钱包兜底开关按钮 + 充值/兜底权限授予租户管理员（Q7=1 / Q14=1）──
-- 9097 充值：2026-11-25 曾有意不授（直接加余额=平台的钱）；本批拍板改为「租户管理员可给自己充值」，
--   服务端已按登录租户绑定 + 幂等键防重（TenantWalletService#loadAndCheck 归属校验）。
-- 9105 兜底开关：新增按钮权限 smartdock:wallet:fallback，只授租户管理员与平台管理员。
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 9105, '余额兜底开关', 9067, 4, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:wallet:fallback', '#', 103, 1, '2026-12-11 10:00:00', NULL, NULL, '租户级钱包余额兜底开关（默认关）'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9105);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (9097), (9105)) AS m(menu_id)
WHERE r.role_key IN ('admin', 'tenant_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);
-- ===================== 2026-12-11_ui_batch1_menu_ia.sql =====================
-- 2026-12-11 UI 批 1 · Q1 菜单 IA「三系统合一」
-- 目标：8 个顶级模块 → 6 个；49 个可见叶子一个不丢；旧的三套「系统」合并为一套，
--       用三个不可点的分组标题（后台管理 / 运行监控 / 支持与反馈）承接原菜单。
-- 幂等：可重复执行（INSERT ... ON CONFLICT / 固定 menu_id + 按 id 更新）。
-- 数据面：只动 sys_menu / sys_role_menu，不动业务表。
-- 说明：分组标题节点 path='#'、component=NULL、menu_type='M'；视觉渲染（不可点、不展开）
--       由前端 SidebarItem 的分组分支实现，本迁移只负责数据。

BEGIN;

-- 1) 顶级「系统管理」收成「系统」，保留原 id=1 与 path=system
UPDATE sys_menu
SET menu_name = '系统',
    path = 'system',
    order_num = 1,
    update_time = CURRENT_TIMESTAMP,
    remark = 'UI批1：三合一后的唯一系统入口'
WHERE menu_id = 1;

-- 2) 复用原「系统监控」id=2 作为「运行监控」分组标题（不可点、不展开、不占 URL 段）
UPDATE sys_menu
SET menu_name = '运行监控',
    parent_id = 1,
    order_num = 2,
    path = '#',
    component = NULL,
    query_param = NULL,
    menu_type = 'M',
    visible = '0',
    status = '0',
    icon = '#',
    update_time = CURRENT_TIMESTAMP,
    remark = 'UI批1：分组标题（原系统监控），不可点'
WHERE menu_id = 2;

-- 3) 复用原「系统支持」id=9180 作为「支持与反馈」分组标题
UPDATE sys_menu
SET menu_name = '支持与反馈',
    parent_id = 1,
    order_num = 3,
    path = '#',
    component = NULL,
    query_param = NULL,
    menu_type = 'M',
    visible = '0',
    status = '0',
    icon = '#',
    update_time = CURRENT_TIMESTAMP,
    remark = 'UI批1：分组标题（原系统支持），不可点'
WHERE menu_id = 9180;

-- 4) 新增三个分组标题：后台管理 / 平台设置 / 租户账单与用量
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12070, '后台管理', 1, 1, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（系统/后台管理），不可点'),
  (12071, '平台设置', 6, 1, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（平台运营/平台设置），不可点'),
  (12072, '租户账单与用量', 6, 2, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（平台运营/租户账单与用量），不可点')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name,
  parent_id = EXCLUDED.parent_id,
  order_num = EXCLUDED.order_num,
  path = EXCLUDED.path,
  component = EXCLUDED.component,
  menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible,
  status = EXCLUDED.status,
  update_time = CURRENT_TIMESTAMP,
  remark = EXCLUDED.remark;

-- 5) 后台管理（原系统管理下 9 个可见叶子；隐藏/功能项保持原位）
UPDATE sys_menu SET parent_id = 12070, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123);

-- 6) 运行监控（日志 2 + 监控 4 + 合规 1 + 引擎运维 1）
UPDATE sys_menu SET parent_id = 2, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (500, 501, 109, 113, 117, 120, 12010, 12001);

-- 7) 支持与反馈（公告 / 更新日志 / 反馈）
UPDATE sys_menu SET parent_id = 9180, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (9150, 9160, 9170);

-- 8) 平台设置（租户 2 + AI 模型 1 + 余额兜底 1 + 积分套餐 1）
UPDATE sys_menu SET parent_id = 12071, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (121, 122, 9060, 9069, 11940);

-- 9) 租户账单与用量（账户与账单 / AI 用量 / 钱包流水 / 充值订单）
UPDATE sys_menu SET parent_id = 12072, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (9067, 9066, 9068, 9096);

-- 10) 画像工作室 / RFM / 分群挪回「画像与分析」一级（不再挂在引擎与运维下）
UPDATE sys_menu SET parent_id = 12000, update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (11979, 11980, 11981);

-- 11) 旧容器隐藏：日志管理（子项已上移）、引擎与运维（子项已迁空）
UPDATE sys_menu SET visible = '1', update_time = CURRENT_TIMESTAMP
WHERE menu_id IN (108, 12018);

-- 12) 新分组标题补角色授权：凡持有该分组任一子菜单的角色，都补上父节点授权
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12070 FROM sys_role_menu rm
WHERE rm.menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 2 FROM sys_role_menu rm
WHERE rm.menu_id IN (500, 501, 109, 113, 117, 120, 12010, 12001)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9180 FROM sys_role_menu rm
WHERE rm.menu_id IN (9150, 9160, 9170)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12071 FROM sys_role_menu rm
WHERE rm.menu_id IN (121, 122, 9060, 9069, 11940)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12072 FROM sys_role_menu rm
WHERE rm.menu_id IN (9067, 9066, 9068, 9096)
ON CONFLICT DO NOTHING;

-- 13) 祖先补链：分组改挂后，父节点 1/6 必须同时授权。
--     只补直接父节点不够——getRouters 从 parent_id=0 建树，角色 5/7 原先只持有 9180 子树、
--     不持有 1，整块「支持与反馈」会被丢弃（2026-12-11 数据边界审查 P1）。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1 FROM sys_role_menu rm
WHERE rm.menu_id IN (2, 9180, 12070)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 6 FROM sys_role_menu rm
WHERE rm.menu_id IN (12071, 12072)
ON CONFLICT DO NOTHING;

-- 14) 排序去撞号（审查 P2）：同父同 order_num 时后端没有 tie-breaker，
--     /system 的目录 redirect 取 children[0]，隐藏的 131/130 可能排到 12070/2 前面。
--     给受影响父节点一个确定顺序；隐藏项挪到队尾（不影响侧栏可见顺序）。
UPDATE sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12070;
UPDATE sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 2;
UPDATE sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9180;
UPDATE sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE sys_menu SET order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 108;
UPDATE sys_menu SET order_num = 91, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE sys_menu SET order_num = 92, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;

UPDATE sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;

-- 15) /insight 目录落点固定（回归席 P2）：11979-81 迁到 12000 后与 11986 同 order=1，
--     getRouters 只按 parent_id, order_num 排序，目录 redirect 取 children[0] 由数据库返回顺序决定。
--     11986 数据分析保持首项，9070 用户画像原位次，11979-81 顺延（11979 原 order=2 会与 9070 撞号，
--     同 order 无 tie-breaker，必须显式错开）。
UPDATE sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11986;
UPDATE sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9070;
UPDATE sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11979;
UPDATE sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11980;
UPDATE sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11981;

-- 16) 租户套餐 menu_ids 补链（回归席 P1）：分组迁移只改了已有角色授权，存量套餐里仍是旧叶子 ID；
--     新建租户（createTenantRole）与「同步套餐」（syncTenantPackage）按套餐原样复制授权，
--     父分组不在 menu_ids 里就会丢孤儿，新租户侧栏整片缺失。按「含哪个分组的子项就补哪个分组」追加，
--     再补顶级祖先 1/6；不相关的分组不塞（避免出现空分组标题）。可重复执行。
UPDATE sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '12070' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['100','101','102','103','104','105','106','118','123']
    UNION ALL SELECT '2'     WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['500','501','109','113','117','120','12010','12001']
    UNION ALL SELECT '9180'  WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['9150','9160','9170']
    UNION ALL SELECT '12071' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['121','122','9060','9069','11940']
    UNION ALL SELECT '12072' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['9067','9066','9068','9096']
    UNION ALL SELECT '1'     WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['100','101','102','103','104','105','106','118','123','500','501','109','113','117','120','12010','12001','9150','9160','9170']
    UNION ALL SELECT '6'     WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['121','122','9060','9069','11940','9067','9066','9068','9096']
  ) u
  WHERE x <> ''
)
WHERE COALESCE(p.menu_ids, '') <> '';

COMMIT;
-- ===================== 2026-12-11_ui_batch3_caps_menu.sql =====================
-- 2026-12-11 UI 批 3 · Q7 智能体能力中心（六节一门）
-- 背景：技能正文埋在「AI 助手管理 → 能力」页 2.2 屏后的默认折叠区；MCP 只在工作台设置；
--       两本「审计」同名不同物。本迁移只做菜单与授权，页面与入口改动在前端同批提交。
-- 幂等：可重复执行（固定 menu_id + ON CONFLICT / 按 id 更新）。
-- 数据面：动 sys_menu / sys_role_menu 的授权，以及 sys_tenant_package.menu_ids（套餐模板补链）；
--         不动任何业务数据表。

BEGIN;

-- 1) 新增「智能体能力」页面（/ai/assistant-caps）
INSERT INTO sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12063, '智能体能力', 11930, 2, 'assistant-caps', 'smartdock/assistant/caps/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:caps', 'component', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q7 能力中心：技能/工具/MCP/记忆/审计/自动化六节，?s= 直达')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name,
  parent_id = EXCLUDED.parent_id,
  order_num = EXCLUDED.order_num,
  path = EXCLUDED.path,
  component = EXCLUDED.component,
  menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible,
  status = EXCLUDED.status,
  perms = EXCLUDED.perms,
  icon = EXCLUDED.icon,
  update_time = CURRENT_TIMESTAMP,
  remark = EXCLUDED.remark;

-- 2) AI 助手菜单顺序：会话 1 / 能力 2 / 写操作审计 3 / 文档转换 4 / 管理台 5（管理台让位给能力中心；
--    11927 不能再用 4，11997 文档转换已占 4，同 order 无第二排序键会撞号）
UPDATE sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;

-- 3) 页面入口按「已绑 AI 助手会话 11920 或 AI 助手管理 11927」派生（成员与租户管理员都能进；内容按权限裁剪）。
--    2026-12-11 回归审查 P1：只认 11920 会漏掉「有管理权、没有会话入口」的存量角色，能力中心打不开。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12063
FROM sys_role_menu rm
WHERE rm.menu_id IN (11920, 11927)
ON CONFLICT DO NOTHING;

-- 3b) 反向补链：拿到能力中心但没 11920 的角色，各节数据端点都要求 assistant:use，补上会话入口。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11920
FROM sys_role_menu rm
WHERE rm.menu_id = 12063
ON CONFLICT DO NOTHING;

-- 4) 祖先补链：getRouters 从 parent_id=0 建树，缺 11930 整块「AI 助手」会被丢弃
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM sys_role_menu rm
WHERE rm.menu_id = 12063
ON CONFLICT DO NOTHING;

-- 5) 能力中心里的「改」与「看账」：技能编辑 12040、写操作审计 11936 授给租户管理员。
--    只授给已经有 11927（AI 助手管理）的角色：没有宿主菜单的角色不塞 skill:edit，
--    否则会造出「能盲写、不能读、看不到页面」的半授权（2026-10-28 迁移已点名此坑）。
--    'admin' 不是本仓角色（角色只有 superadmin/member/tenant_admin/file_reviewer），不再写死分支。
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM sys_role r
CROSS JOIN (VALUES (12040), (11936)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin'
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 11927)
ON CONFLICT DO NOTHING;

-- 6) 租户套餐 menu_ids 补链（2026-12-11 审查 P1）：新建租户与「同步套餐」按套餐原样复制授权，
--    套餐里没有 12063/11930/12040/11936 时，上面按现有角色授出去的权限会在同步时整片丢掉。
--    规则：含 11920 或 11927 的套餐补 11930 + 12063；含 11927 的再补 11920 + 12040 + 11936
--    （能力中心各节数据端点要 assistant:use，缺 11920 会页面能开、数据全 403）。
--    可重复执行（string_agg(DISTINCT …)）。
UPDATE sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '11930' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11920', '11927']
    UNION ALL SELECT '12063' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11920', '11927']
    UNION ALL SELECT '11920' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
    UNION ALL SELECT '12040' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
    UNION ALL SELECT '11936' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
  ) u
  WHERE x <> ''
)
WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11920', '11927'];

COMMIT;
-- ===================== 2026-12-12_b8_assistant_menu_reorder.sql =====================
-- 2026-12-12 板 B8-1：AI 助手左侧菜单重排 + 统一命名（只改 menu_name / order_num）
--
-- 使用类在前（会话 / 记忆 / 文档）→ 配置类居中（能力 / 管理）→ 审计最后。
-- 不动 path / component / perms / parent_id：路由与权限串保持原样，旧链接照旧可访问。
-- 可重复执行（只按 menu_id 覆盖这两列）。
--
-- 回滚 SQL（原值反向更新；在同一个库执行即可恢复）：
-- UPDATE public.sys_menu SET menu_name = 'AI助手会话', order_num = 1 WHERE menu_id = 11920;
-- UPDATE public.sys_menu SET menu_name = '智能体能力', order_num = 2 WHERE menu_id = 12063;
-- UPDATE public.sys_menu SET menu_name = '写操作审计', order_num = 3 WHERE menu_id = 11936;
-- UPDATE public.sys_menu SET menu_name = '文档转换',   order_num = 4 WHERE menu_id = 11997;
-- UPDATE public.sys_menu SET menu_name = 'AI助手管理', order_num = 5 WHERE menu_id = 11927;
-- UPDATE public.sys_menu SET menu_name = 'AI助手记忆', order_num = 102 WHERE menu_id = 11928;

UPDATE public.sys_menu SET menu_name = 'AI 助手会话', order_num = 1 WHERE menu_id = 11920;
UPDATE public.sys_menu SET menu_name = 'AI 助手记忆', order_num = 2 WHERE menu_id = 11928;
UPDATE public.sys_menu SET menu_name = '文档转换', order_num = 3 WHERE menu_id = 11997;
UPDATE public.sys_menu SET menu_name = '智能体能力', order_num = 4 WHERE menu_id = 12063;
UPDATE public.sys_menu SET menu_name = 'AI 助手管理', order_num = 5 WHERE menu_id = 11927;
UPDATE public.sys_menu SET menu_name = '写操作审计', order_num = 6 WHERE menu_id = 11936;
-- ===================== 2026-12-12_magpie_config_provider_unify.sql =====================
-- 2026-12-12 Q4-1：把「Magpie 本地网关」的配置从 CUSTOM 统一迁到正式厂商 MAGPIE
--
-- 背景：拍板 20261212-q12-closeout-board.html Q4-1。2026-12-09 已把 Magpie 做成正式枚举
--       （AiProvider.MAGPIE + 字典 ai_provider/MAGPIE），但历史配置仍以 provider='CUSTOM'
--       保存，于是「AI 模型配置」左栏把它聚合到「自定义」，「AI 助手管理」按模型带出同一条，
--       看起来像 Magpie 一页有一页没有。本迁移只改 provider 代码，不动地址/钥匙/模型名。
--
-- 匹配规则：只动 CUSTOM 且标签或备注里带 magpie 的行；不写死任何内网地址、租户或主键，
--           可重复执行（第二次跑影响 0 行）。
--
-- 回滚（如需）：
--   UPDATE public.ai_provider_access SET provider='CUSTOM'
--    WHERE provider='MAGPIE' AND (lower(label) LIKE '%magpie%' OR lower(remark) LIKE '%magpie%');
--   UPDATE public.ai_config SET provider='CUSTOM'
--    WHERE provider='MAGPIE' AND (lower(remark) LIKE '%magpie%' OR lower(model_name) LIKE '%magpie%');
--   UPDATE public.ai_model_health h SET provider='CUSTOM' FROM public.ai_config c
--    WHERE h.config_id=c.config_id AND c.provider='CUSTOM' AND h.provider='MAGPIE';

UPDATE public.ai_provider_access
   SET provider = 'MAGPIE', update_time = CURRENT_TIMESTAMP
 WHERE provider = 'CUSTOM'
   AND (lower(label) LIKE '%magpie%' OR lower(remark) LIKE '%magpie%');

UPDATE public.ai_config
   SET provider = 'MAGPIE', update_time = CURRENT_TIMESTAMP
 WHERE provider = 'CUSTOM'
   AND (lower(remark) LIKE '%magpie%' OR lower(model_name) LIKE '%magpie%');

-- 2026-12-13 补：健康巡检行冗余存 provider，配置迁完后同步，避免同一模型
-- 在「连通状态」处仍被当成 CUSTOM。按 config_id 对齐，幂等。
UPDATE public.ai_model_health h
   SET provider = 'MAGPIE'
  FROM public.ai_config c
 WHERE h.config_id = c.config_id
   AND h.provider = 'CUSTOM'
   AND c.provider = 'MAGPIE';
-- ===================== 2026-12-12_thinking_option_map.sql =====================
-- 2026-12-12 思考参数 option-map：能力目录新增 option_map 列 + 9 行种子补表达式
--
-- 背景：拍板页 .workshop/plans/20261212-thinking-option-map-board.html（v2）Q1-1/Q5-1/Q8-1。
--       原翻译层只有两条硬编码通道（TIERS→reasoning_effort / SWITCH→thinking.type），
--       qwen 的 enable_thinking、step-5 的 output_config.effort、MiniMax 的
--       thinking.type=adaptive 等都发不出去；平衡档还直接跳过。
--       本批照本地 ZCode 的 optionSpecs.reasoningLevel.map：每行一段受限表达式，
--       以原生档为唯一变量求值成任意 JSON 补丁。
--
-- 改动：① ai_model_capability 加可空列 option_map（空 = 由 tier_kind + semantic_map
--         自动合成，等价旧行为，零行为变化）；
--       ② 只给 6 种形状 / 9 行 SEED 写表达式：deepseek-v4 系（DEEPSEEK/OPENCODE）、
--          qwen3.7 系（含 ^qwen.*$ 宽兜底）、step-5 系（STEPFUN/OPENCODE）、
--          MiniMax-M3.1-Flash、OPENROUTER 的 ^deepseek/.*$。
--
-- 口径：只 UPDATE source='SEED' AND tenant_id='000000' 的固定 id 行；
--       MANUAL 行（租户覆盖）一律不碰——它们留空时按自身 tier_kind+semantic_map
--       自动合成（与今天行为一致），要改形状由租户在覆盖弹窗里填。
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS + 按主键 UPDATE 同值（重复跑无副作用）。
-- 注意：本文件只改结构与本批种子；新表的建表语句见 baseline/01_schema.sql。

ALTER TABLE public.ai_model_capability
    ADD COLUMN IF NOT EXISTS option_map text;

-- DEEPSEEK ^deepseek-v4.*$：关思考只发 thinking.type=disabled；其余档同时发开关与档位
UPDATE public.ai_model_capability SET option_map = 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}'
WHERE id = 2026100900000000101 AND source = 'SEED' AND tenant_id = '000000';

-- DEEPSEEK ^deepseek.*$（宽兜底，同形状）
UPDATE public.ai_model_capability SET option_map = 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}'
WHERE id = 2026100900000000102 AND source = 'SEED' AND tenant_id = '000000';

-- OPENCODE ^deepseek-v4.*$（同形状）
UPDATE public.ai_model_capability SET option_map = 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}'
WHERE id = 2026101200000000153 AND source = 'SEED' AND tenant_id = '000000';

-- QWEN ^qwen3.7.*$：千问认 enable_thinking（布尔），不认 OpenAI 的 thinking.type
UPDATE public.ai_model_capability SET option_map = '{"enable_thinking": reasoningLevel == "enabled"}'
WHERE id = 2026100900000000141 AND source = 'SEED' AND tenant_id = '000000';

-- QWEN ^qwen.*$（宽兜底，同形状）
UPDATE public.ai_model_capability SET option_map = '{"enable_thinking": reasoningLevel == "enabled"}'
WHERE id = 2026100900000000142 AND source = 'SEED' AND tenant_id = '000000';

-- STEPFUN ^step-5.*$：档位藏在 output_config.effort 里
UPDATE public.ai_model_capability SET option_map = '{"output_config": {"effort": reasoningLevel}}'
WHERE id = 2026101200000000151 AND source = 'SEED' AND tenant_id = '000000';

-- OPENCODE ^step-5.*$（同形状）
UPDATE public.ai_model_capability SET option_map = '{"output_config": {"effort": reasoningLevel}}'
WHERE id = 2026101200000000152 AND source = 'SEED' AND tenant_id = '000000';

-- MINIMAX ^MiniMax-M3.1-Flash.*$：adaptive 开思考 + output_config.effort 定档
UPDATE public.ai_model_capability SET option_map = '{"thinking": {"type": "adaptive"}, "output_config": {"effort": reasoningLevel}}'
WHERE id = 2026100900000000121 AND source = 'SEED' AND tenant_id = '000000';

-- OPENROUTER ^deepseek/.*$：关思考发 reasoning.enabled=false，其余发 reasoning.effort
UPDATE public.ai_model_capability SET option_map = 'reasoningLevel == "disabled" ? {"reasoning":{"enabled":false}} : {"reasoning":{"effort":reasoningLevel}}'
WHERE id = 2026101200000000161 AND source = 'SEED' AND tenant_id = '000000';
-- ===================== 2026-12-13_agentscope_item_key_2048.sql =====================
-- 2026-12-13：agentscope_store.item_key 由 varchar(255) 加宽到 varchar(2048)
--
-- 背景：AgentScope 的 PostgresDialect 建表字面量是 VARCHAR(2048)（上游 #3464 / 7d84cff0，
--       2026-11-09；ckys3 与官方 2.1.0-beta2 都是），框架只校验列名、从不 ALTER 已有表。
--       本仓 baseline 与正式库一直是 255。当前 WorkspaceManager 走 LocalFilesystem、
--       agentscope_store 0 行，所以没炸；将来启用 JDBC 远端工作区 / harness JDBC 会话日志时，
--       超过 255 字符的 key 会报 value too long for type character varying(255)。
--
-- 幂等：表或列不存在时跳过；列已是 2048 时 ALTER 为同类型空操作，可重复执行。
-- 回滚（仅当没有超过 255 字符的 key 时可行；否则回滚会因截断失败，须先清理超长行）：
--   ALTER TABLE agentscope.agentscope_store ALTER COLUMN item_key TYPE varchar(255);

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
          FROM information_schema.columns
         WHERE table_schema = 'agentscope'
           AND table_name = 'agentscope_store'
           AND column_name = 'item_key'
    ) THEN
        ALTER TABLE agentscope.agentscope_store ALTER COLUMN item_key TYPE varchar(2048);
    END IF;
END $$;
-- ===================== 2026-12-13_q1_assistant_menu_finalize.sql =====================
-- 2026-12-13 板 Q1：AI 助手左侧菜单最终口径（四项短名 + 隐藏文档转换/审计）
--
-- 目标（拍板页 Q1-1）：
--   会话 1 / 记忆 2 / 能力中心 4 / 管理 5；文档转换(11997) 与写操作审计(11936) 设 visible='1'（侧栏不显示，
--   页面/路由/权限不动，直接链接照旧可用；文档转换从「管理 → 运行与存储」进入，审计从「能力中心 → 审计」进入）。
--   只勾了 11936 的自定义角色/套餐也补 12063（否则审计入口随 11936 一起失联），但不连带补 11920（不白送 use 权限）；
--   只勾 11997 的角色仍需另勾 11927「管理」才能从界面打开转换页（11997 只授超管，正常不会出现）。
--   12 库当前缺 12063（智能体能力/能力中心），本迁移补齐菜单行 + role_menu + 11930 祖先 + 套餐 menu_ids。
--
-- 顺序：必须排在 2026-12-12_b8_assistant_menu_reorder.sql 之后（B8 只改名称/排序，本迁移覆盖为最终值）。
-- 幂等：固定 menu_id + ON CONFLICT / 只按 menu_id 更新；可重复执行。
--
-- 回滚（按需，非自动）：
--   UPDATE public.sys_menu SET menu_name='AI 助手会话', order_num=1 WHERE menu_id=11920;
--   UPDATE public.sys_menu SET menu_name='AI 助手记忆', order_num=2 WHERE menu_id=11928;
--   UPDATE public.sys_menu SET menu_name='智能体能力', order_num=4 WHERE menu_id=12063;
--   UPDATE public.sys_menu SET menu_name='AI 助手管理', order_num=5 WHERE menu_id=11927;
--   UPDATE public.sys_menu SET visible='0' WHERE menu_id IN (11997,11936);
--   仅对「原本没有 12063」的库（如 12 测试栈）：DELETE FROM public.sys_role_menu WHERE menu_id=12063;
--                                                         DELETE FROM public.sys_menu WHERE menu_id=12063;
--   套餐 menu_ids 与 11920/11930 回填不自动回滚（只增不删，保留入口更安全；要撤需按执行前备份还原）。

BEGIN;

-- 1) 能力中心菜单行（12 缺；新基线/存量库已有 12063 时只覆盖名称/排序/更新时间，不动 path/component/perms 等列）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12063, '能力中心', 11930, 4, 'assistant-caps', 'smartdock/assistant/caps/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:caps', 'component', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q1 能力中心：技能/工具/MCP/记忆/审计/自动化六节，?s= 直达')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name,
  order_num = EXCLUDED.order_num,
  update_time = CURRENT_TIMESTAMP;

-- 2) 四项短名 + 最终排序（B8 的「AI 助手…」前缀在这里去掉；11997/11936 保留 order，只隐藏）
UPDATE public.sys_menu SET menu_name = '会话', order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11920;
UPDATE public.sys_menu SET menu_name = '记忆', order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11928;
UPDATE public.sys_menu SET menu_name = '管理', order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET visible = '1', update_time = CURRENT_TIMESTAMP WHERE menu_id IN (11997, 11936);

-- 3) 授权链：先给「已有能力中心」的角色补会话入口（存量 12063 缺 11920 的库），
--    再按 11920/11927/11936 补能力中心，最后补 11930 祖先。
--    顺序不能反：若先补 12063，只勾 11936 的角色会被下面的 11920 反向补链白送 use 权限。
--    （补链顺序与 2026-12-11_ui_batch3_caps_menu.sql 一致；本迁移多补 11936 分支与 11920 反向顺序；
--    getRouters 从 parent_id=0 建树，缺 11930 整块会被丢弃）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11920
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12063
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12063
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11920, 11927, 11936)
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12063
ON CONFLICT DO NOTHING;

-- 4) 租户套餐补链：新建租户/同步套餐按 menu_ids 原样复制，缺 12063/11930 会把上面授的权限整片丢掉。
--    只含 11936 的套餐补 12063/11930（审计入口），不补 11920；11920 仍只跟随 11927（管理）出现。
UPDATE public.sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*'))) AS x
    UNION ALL SELECT '11930' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920', '11927', '11936']
    UNION ALL SELECT '12063' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920', '11927', '11936']
    UNION ALL SELECT '11920' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11927']
  ) u
  WHERE x <> ''
)
WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920', '11927', '11936'];

COMMIT;
-- ===================== 2026-12-14_extension_market.sql =====================
-- 2026-12-14 平台转向 B6 · 扩展市场（工单 B6 §2）
--
-- 三张表：
--   sys_extension_source  扩展来源（官方源固定 official + 超管自定义源）——平台级，进 tenant.excludes；
--   sys_extension         来源目录里的扩展条目（技能包 / 连接器 / 主题三类，业务模块永不入市场）——平台级，进 tenant.excludes；
--   sys_extension_install 按租户的安装态（连接器的 ref_id 指向 mcp_server 行）——租户级，走租户插件。
--
-- 与 baseline/01_schema.sql 同步；可重复执行（表 IF NOT EXISTS、索引 IF NOT EXISTS、约束按名判存在）。
--
-- 回滚（按需，会连安装态一起丢，慎用）：
--   DROP TABLE IF EXISTS public.sys_extension_install;
--   DROP TABLE IF EXISTS public.sys_extension;
--   DROP TABLE IF EXISTS public.sys_extension_source;

BEGIN;

-- 扩展来源：官方源启动时幂等灌入（builtin=1 不可删）；自定义源 = 超管粘贴清单 JSON，不做服务端 URL 抓取（零 SSRF 面）
CREATE TABLE IF NOT EXISTS public.sys_extension_source (
    id bigint NOT NULL,
    source_key character varying(32) NOT NULL,
    name character varying(64) NOT NULL,
    kind character varying(16) DEFAULT 'CUSTOM'::character varying NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    manifest_hash character varying(64),
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    CONSTRAINT pk_sys_extension_source PRIMARY KEY (id),
    CONSTRAINT ck_sys_extension_source_kind CHECK (kind IN ('OFFICIAL', 'CUSTOM')),
    CONSTRAINT ck_sys_extension_source_builtin CHECK (builtin IN ('0', '1'))
);
COMMENT ON TABLE public.sys_extension_source IS '扩展市场来源：官方源 source_key=official（builtin=1 不可删）；自定义源由超管粘贴清单 JSON 新增';
COMMENT ON COLUMN public.sys_extension_source.source_key IS '来源标识（官方固定 official；自定义源随机生成 custom-xxxx），目录条目经它归属';
COMMENT ON COLUMN public.sys_extension_source.manifest_hash IS '清单内容 sha-256 十六进制（64 位）；官方源启动重灌时相同则跳过';
COMMENT ON COLUMN public.sys_extension_source.builtin IS '1=内置官方源，接口拒绝删除';

CREATE UNIQUE INDEX IF NOT EXISTS uk_sys_extension_source_key ON public.sys_extension_source USING btree (source_key);

-- 扩展目录条目：市场只卖技能包 / 连接器 / 主题三类；业务模块（画像/计费/风控/任务/文件安全）走「业务模块」页开关，永不在市场
CREATE TABLE IF NOT EXISTS public.sys_extension (
    id bigint NOT NULL,
    source_id bigint NOT NULL,
    ext_key character varying(64) NOT NULL,
    kind character varying(16) NOT NULL,
    name character varying(64) NOT NULL,
    summary character varying(200),
    description text,
    version character varying(32) NOT NULL,
    min_app_version character varying(32),
    payload jsonb,
    tags character varying(200),
    changelog text,
    enabled character(1) DEFAULT '0'::bpchar NOT NULL,
    create_time timestamp(6) without time zone,
    update_time timestamp(6) without time zone,
    CONSTRAINT pk_sys_extension PRIMARY KEY (id),
    CONSTRAINT ck_sys_extension_kind CHECK (kind IN ('SKILL_PACK', 'CONNECTOR', 'THEME')),
    CONSTRAINT ck_sys_extension_enabled CHECK (enabled IN ('0', '1'))
);
COMMENT ON TABLE public.sys_extension IS '扩展市场目录条目（按来源聚合）；payload 按类别装技能清单 / 连接器参数 / 色板名';
COMMENT ON COLUMN public.sys_extension.enabled IS '0=可用（市场里可见可装）；1=下架（目录不列，已装不受影响）';
COMMENT ON COLUMN public.sys_extension.tags IS '逗号分隔标签，目录搜索命中面';

CREATE INDEX IF NOT EXISTS idx_sys_extension_source ON public.sys_extension USING btree (source_id);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sys_extension_key ON public.sys_extension USING btree (ext_key);

-- 按租户的安装态：装了什么版本、启没启用；UNIQUE (tenant_id, ext_key) 让重复点安装天然幂等
CREATE TABLE IF NOT EXISTS public.sys_extension_install (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    ext_key character varying(64) NOT NULL,
    kind character varying(16) NOT NULL,
    version character varying(32),
    enabled character(1) DEFAULT '0'::bpchar NOT NULL,
    ref_id bigint,
    installed_by bigint,
    installed_at timestamp(6) without time zone,
    update_time timestamp(6) without time zone,
    CONSTRAINT pk_sys_extension_install PRIMARY KEY (id),
    CONSTRAINT ck_sys_extension_install_kind CHECK (kind IN ('SKILL_PACK', 'CONNECTOR', 'THEME')),
    CONSTRAINT ck_sys_extension_install_enabled CHECK (enabled IN ('0', '1'))
);
COMMENT ON TABLE public.sys_extension_install IS '扩展安装态（按租户）：连接器 ref_id=mcp_server 行 id；主题/技能包 ref_id 为空';
COMMENT ON COLUMN public.sys_extension_install.enabled IS '0=启用；1=停用（停用是处理器级动作：技能行 disabled=1 / MCP 行 enabled=0 / 色板行删除；连接器装完默认停用）';
COMMENT ON COLUMN public.sys_extension_install.ref_id IS '连接器指向的 mcp_server 行 id；其余类别为空';

CREATE UNIQUE INDEX IF NOT EXISTS uk_sys_extension_install_tenant ON public.sys_extension_install USING btree (tenant_id, ext_key);

COMMIT;
-- ===================== 2026-12-14_pivot_b2_automation_pause.sql =====================
-- 2026-12-14 平台转向 B2 · 自动化引用了已关模块时暂停（工单 B2 §3，门禁 #26）
--
-- used_modules：这条自动化实际用过的业务模块（逗号分隔；NULL=还没用过）。
-- paused_by_module：因为哪个模块关闭而暂停（NULL=没有暂停）；模块重开后由扫描器自动清空。
-- 与 baseline/01_schema.sql 同步；可重复执行（ADD COLUMN IF NOT EXISTS）。
--
-- 回滚（按需）：ALTER TABLE public.automation DROP COLUMN IF EXISTS used_modules;
--              ALTER TABLE public.automation DROP COLUMN IF EXISTS paused_by_module;

BEGIN;

ALTER TABLE public.automation ADD COLUMN IF NOT EXISTS used_modules character varying(120);
ALTER TABLE public.automation ADD COLUMN IF NOT EXISTS paused_by_module character varying(32);

COMMENT ON COLUMN public.automation.used_modules IS '实际用过的业务模块（逗号分隔；空=还没用过）';
COMMENT ON COLUMN public.automation.paused_by_module IS '因该业务模块关闭而暂停（空=未暂停）';

COMMIT;
-- ===================== 2026-12-14_pivot_b2_skill_module.sql =====================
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
-- ===================== 2026-12-14_pivot_b3_usage_billing_state.sql =====================
-- 2026-12-14 平台转向 · B3 计费用量状态（plan §3.4.4「No-Op 不是不记账」）
--
-- 计费模块关着时，用量照记、但不算钱：ai_usage 每行标一个计费状态。
--   BILLED = 计费模块开着，正常扣钱包 / 积分并写流水。存量行默认 BILLED——它们当时是真扣过费的。
--   PAUSED = 计费模块关着，只记用量，不写 tenant_wallet_ledger / ai_credit_ledger。
--   FREE   = 调用方显式声明的免费调用（预留值，v1 没有产生它的路径）。
-- 钱包对账（WalletReconcileJob 检查④）只对 BILLED 行查漏扣：PAUSED 永远不算欠费，
-- 否则计费重开后每晚都会为关闭期间的用量重复告警。
--
-- 与 baseline/01_schema.sql 同步。可重复执行：列 IF NOT EXISTS、约束按名幂等、索引 IF NOT EXISTS。

BEGIN;

ALTER TABLE public.ai_usage
    ADD COLUMN IF NOT EXISTS billing_state character varying(16) DEFAULT 'BILLED'::character varying NOT NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.ai_usage'::regclass AND conname = 'ck_ai_usage_billing_state') THEN
        ALTER TABLE ONLY public.ai_usage
            ADD CONSTRAINT ck_ai_usage_billing_state CHECK (billing_state IN ('BILLED', 'PAUSED', 'FREE'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_ai_usage_billing_state ON public.ai_usage USING btree (billing_state, caller, tenant_id);

COMMENT ON COLUMN public.ai_usage.billing_state IS '计费状态：BILLED 正常扣费 / PAUSED 计费模块关闭（用量照记不扣费） / FREE 显式免费';

COMMIT;
-- ===================== 2026-12-14_pivot_b5_pwd_change_required.sql =====================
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
-- ===================== 2026-12-14_platform_pivot_module_gate.sql =====================
-- 2026-12-14 平台转向 · 业务模块开关 + 部署形态（拍板板 v3.10.1 · STEP 0 状态与契约）
--
-- 一个安装包，五个业务模块（画像 / 计费 / 风控 / 任务 / 文件安全）全部编在包里，默认全关；
-- 开关只改 sys_module.status，不删数据、不装卸 jar。状态按请求直读数据库，不做本地缓存，多实例天然一致。
--
-- 与 baseline/01_schema.sql、02_reference.sql、07_analytics.sql 同步。可重复执行：
--   建表 IF NOT EXISTS；约束按名幂等；列 ADD COLUMN IF NOT EXISTS；行 ON CONFLICT / NOT EXISTS。
--
-- 老库升级口径（不替用户做减法）：
--   1) 菜单先全部落 core（DDL 默认值），再按业务菜单 ID 回填五个模块；
--      「我的消息」(9020) 挪到「系统」(1) 下、「AI用量明细」(9066) 挪到「平台设置」(12071) 下
--      （两个都是核心页，不能跟着业务模块的目录一起消失）；
--   2) 每个租户补五行；status 按「本租户角色已获授的业务菜单」还原——有超管用户的租户全开，
--      只授过部分业务菜单的租户只开对应模块，刻意去掉过某模块菜单的租户不会被重新打开；
--   3) 存量「任务开但画像关 / 文件安全开但风控关」补开被依赖模块，写 migration_dependency_repair 审计；
--   4) sys_deployment 缺行时补一行：多租户或多用户按 org（最保守，不隐藏任何管理页），否则 solo；
--   5) 缺 file_review_config 的租户补一行（enabled=1 / guard_mode=OBSERVE），输出补行计数。
--
-- 回滚（按需）：本迁移不删不改任何存量业务表。回退 = 停服后
--   DROP TABLE IF EXISTS public.sys_module_audit, public.sys_module, public.sys_deployment;
--   ALTER TABLE public.sys_menu DROP COLUMN IF EXISTS module_key;  DELETE FROM public.sys_menu WHERE menu_id = 12073;
--   UPDATE public.sys_menu SET parent_id = 9000, order_num = 3, path = 'notice' WHERE menu_id = 9020;  -- 我的消息挪回任务中心
--   UPDATE public.sys_menu SET parent_id = 12072, order_num = 5 WHERE menu_id = 9066;  -- AI用量明细挪回租户账单与用量
--   （前端链接同步改回 /smartdock/notice）
-- 回退旧包（无模块闸）等于五个模块对所有人重新可用——回退前先导出开关状态：
--   SELECT tenant_id, module_key, status FROM public.sys_module ORDER BY 1, 2;

BEGIN;

-- ============================================================
-- 1) 三张新表
-- ============================================================
CREATE TABLE IF NOT EXISTS public.sys_module (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    module_key character varying(32) NOT NULL,
    status character(1) DEFAULT '1'::bpchar NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    updated_by bigint,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_sys_module PRIMARY KEY (id)
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_module'::regclass AND conname = 'uk_sys_module_tenant_key') THEN
        ALTER TABLE ONLY public.sys_module ADD CONSTRAINT uk_sys_module_tenant_key UNIQUE (tenant_id, module_key);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_module'::regclass AND conname = 'ck_sys_module_status') THEN
        ALTER TABLE ONLY public.sys_module ADD CONSTRAINT ck_sys_module_status CHECK (status IN ('0', '1'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_module'::regclass AND conname = 'ck_sys_module_key') THEN
        ALTER TABLE ONLY public.sys_module
            ADD CONSTRAINT ck_sys_module_key CHECK (module_key IN ('profile', 'billing', 'risk', 'mission', 'file_security'));
    END IF;
END $$;

COMMENT ON TABLE public.sys_module IS '业务模块开关（每租户五行，缺行按关处理）：status 0=开 1=关';
COMMENT ON COLUMN public.sys_module.module_key IS 'profile 画像 / billing 计费 / risk 风控 / mission 任务 / file_security 文件安全';

CREATE TABLE IF NOT EXISTS public.sys_module_audit (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    module_key character varying(32) NOT NULL,
    action character varying(16) NOT NULL,
    before_status character(1) NOT NULL,
    after_status character(1) NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    batch_id character varying(64),
    actor_user_id bigint,
    actor_ip character varying(64),
    reason character varying(64) NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_sys_module_audit PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_sys_module_audit_batch ON public.sys_module_audit USING btree (tenant_id, batch_id);
CREATE INDEX IF NOT EXISTS idx_sys_module_audit_time ON public.sys_module_audit USING btree (tenant_id, created_at);

COMMENT ON TABLE public.sys_module_audit IS '业务模块开关审计（与状态同事务，只增不删）';
COMMENT ON COLUMN public.sys_module_audit.action IS 'ENABLE 打开 / DISABLE 关闭';
COMMENT ON COLUMN public.sys_module_audit.reason IS '开关原因；系统动作用固定值 close_all / restore_last / apply_recommended:<preset> / migration_dependency_repair';

CREATE TABLE IF NOT EXISTS public.sys_deployment (
    id bigint NOT NULL,
    mode character varying(16) NOT NULL,
    owner_user_id bigint,
    version bigint DEFAULT 0 NOT NULL,
    confirmed_at timestamp(6),
    updated_by bigint,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_sys_deployment PRIMARY KEY (id),
    CONSTRAINT ck_sys_deployment_single_row CHECK (id = 1),
    CONSTRAINT ck_sys_deployment_mode CHECK (mode IN ('solo', 'shared', 'org'))
);
-- 已经建过这张表的库（本迁移早期版本跑过）：补 confirmed_at 列；新库由上面的建表语句直接带上
ALTER TABLE public.sys_deployment ADD COLUMN IF NOT EXISTS confirmed_at timestamp(6);

COMMENT ON TABLE public.sys_deployment IS '部署形态（全局单行 id=1）：solo 单人 / shared 小团队 / org 组织；version 乐观锁';
COMMENT ON COLUMN public.sys_deployment.owner_user_id IS '平台 owner（solo / shared 必有；第一个账号）；org 可空';
COMMENT ON COLUMN public.sys_deployment.confirmed_at IS 'owner 确认过形态的时间；空 = 还没确认过（新装首启 / 老库升级后），前端弹一次形态向导';

-- ============================================================
-- 2) sys_menu.module_key：NOT NULL DEFAULT 'core'，值域 = core + 五个模块 key
-- ============================================================
ALTER TABLE public.sys_menu ADD COLUMN IF NOT EXISTS module_key character varying(32) DEFAULT 'core'::character varying NOT NULL;

UPDATE public.sys_menu SET module_key = 'core' WHERE module_key IS NULL OR module_key = '';

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'public.sys_menu'::regclass AND conname = 'ck_sys_menu_module_key') THEN
        ALTER TABLE public.sys_menu
            ADD CONSTRAINT ck_sys_menu_module_key CHECK (module_key IN ('core', 'profile', 'billing', 'risk', 'mission', 'file_security'));
    END IF;
END $$;

COMMENT ON COLUMN public.sys_menu.module_key IS '所属模块：core=核心(不随业务模块开关) / profile 画像 / billing 计费 / risk 风控 / mission 任务 / file_security 文件安全；模块关闭时该菜单不进路由';

-- ============================================================
-- 3) 菜单归属回填（按 ID，与 baseline/02_reference.sql、07_analytics.sql 同一份清单）
-- ============================================================
UPDATE public.sys_menu SET module_key = 'core' WHERE module_key NOT IN ('core', 'profile', 'billing', 'risk', 'mission', 'file_security');

UPDATE public.sys_menu SET module_key = 'profile' WHERE menu_id IN (9070, 11901, 11971, 11972, 11973, 11974, 11975, 11976, 11977, 11978, 11979, 11980, 11981, 11982, 11983, 11984, 11985, 11986, 11987, 11988, 11989, 11990, 11991, 11992, 11993, 11994, 11995, 12000, 12001, 12002, 12003, 12004, 12005, 12006, 12010, 12011, 12012, 12013, 12014, 12015, 12016, 12017, 12018, 12020, 12021);
UPDATE public.sys_menu SET module_key = 'billing' WHERE menu_id IN (9067, 9068, 9069, 9096, 9097, 9098, 9099, 9105, 9143, 9144, 9145, 11940, 11941, 11942, 12072);
UPDATE public.sys_menu SET module_key = 'risk' WHERE menu_id IN (9080, 9081, 9082, 9085, 9086, 9091, 9092, 9093, 9094, 9095, 11900, 11902, 11903, 11904, 11905, 11906, 11907, 11908, 11909, 11910, 11911);
UPDATE public.sys_menu SET module_key = 'file_security' WHERE menu_id IN (9007, 9101, 9102, 9103, 9104);
UPDATE public.sys_menu SET module_key = 'mission' WHERE menu_id IN (9000, 9001, 9005, 9030, 9040, 11960, 11962, 11963, 11964, 11965, 11966, 11970);

-- 「我的消息」(9020) 挪出「任务中心」：notice 表由助手日报、自动化、更新日志发布、钱包告警等核心功能共写，
-- 页面是核心页；留在任务模块的目录下会随模块关闭一起消失。挪到「系统」(1) 下，path 改 my-notice
-- （「系统」下已有 path = notice 的「通知公告」(107)，不能撞路由）。父目录 1 各角色本来就已获授，不用补授权行。
UPDATE public.sys_menu
SET parent_id = 1, order_num = 1, path = 'my-notice', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 9020 AND (parent_id <> 1 OR path <> 'my-notice');

-- 「AI用量明细」(9066) 挪出「租户账单与用量」(12072)，与上面「我的消息」同一类：它是核心页（AI 基础设施留核心，
-- 计费关闭时用量照记，见 2026-12-14_pivot_b3_usage_billing_state.sql），却挂在计费模块的目录下——计费一关，
-- 它跟着目录一起从菜单里消失（2026-12-14 活体实测），而「AI 模型与钥匙」页头的「用量明细」按钮写死跳 /tenant/ai-usage。
-- 挪到核心目录「平台设置」(12071)、排在「AI 模型与钥匙」后面；两个目录的 path 都是 #、同在「平台运营」下，路由不变。
UPDATE public.sys_menu
SET parent_id = 12071, order_num = 5, update_time = CURRENT_TIMESTAMP
WHERE menu_id = 9066 AND parent_id <> 12071;

-- 拿过这一页的角色补授新父目录（菜单树只下发「父亲也在授权里」的节点）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12071 FROM public.sys_role_menu rm WHERE rm.menu_id IN (9066) ON CONFLICT DO NOTHING;

-- ============================================================
-- 4) 模块开关权限按钮行（smartdock:module:edit），挂「平台设置」(12071) 下
--    只授平台超管与 Org 平台管理员：租户角色（member / tenant_admin / file_reviewer）一律不授
-- ============================================================
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12073, '业务模块开关', 12071, 99, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:module:edit', '#', 'core', 103, 1, now(), NULL, NULL, '平台转向：打开/关闭业务模块、套用组合、恢复上次组合')
ON CONFLICT (menu_id) DO UPDATE SET
    menu_name = EXCLUDED.menu_name,
    parent_id = EXCLUDED.parent_id,
    perms = EXCLUDED.perms,
    module_key = 'core',
    status = '0',
    update_time = CURRENT_TIMESTAMP;

-- 超管角色(1) 补绑定（没有这一行时）：超管本来 *:*:* 全放行，补上只为角色页/菜单树里看得到这个权限点
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, 12073
FROM public.sys_role r
WHERE r.role_id = 1 AND r.role_key = 'superadmin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 12073);

-- 平台转向（2026-12-14）：组织形态（Org）下的「平台管理员」角色——账号 1 之外的平台管理员。
-- 菜单授权照抄超级管理员角色此刻的授权（含 smartdock:module:edit），拿到角色就能进模块设置。
-- 没有任何账号默认带这个角色：要谁当平台管理员，由超管在角色管理里分配。
INSERT INTO public.sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 8, '000000', '平台管理员', 'platform_admin', 2, '1', false, false, '0', '0', 103, 1, now(), NULL, NULL,
       '平台管理员（组织形态）：可改各租户的业务模块开关与平台配置'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 8 OR role_key = 'platform_admin');
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id);

-- ============================================================
-- 5) 每个租户五行（含停用租户；已有行不动）
--    status：本租户有启用超管用户 → 开；否则本租户任一角色获授过该模块的菜单 → 开；否则关
--    id 用「毫秒时间戳 ×1000 + 行号」：每次执行都不同，重跑或以后补行不会撞主键
-- ============================================================
INSERT INTO public.sys_module (id, tenant_id, module_key, status, version, updated_by, updated_at)
SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint * 1000 + row_number() OVER (),
       t.tenant_id,
       m.module_key,
       CASE WHEN EXISTS (
                SELECT 1
                FROM public.sys_user_role ur
                JOIN public.sys_role r ON r.role_id = ur.role_id AND r.tenant_id = t.tenant_id
                                       AND r.role_key = 'superadmin' AND r.del_flag = '0' AND r.status = '0'
                JOIN public.sys_user u ON u.user_id = ur.user_id AND u.del_flag = '0' AND u.status = '0'
            )
            OR EXISTS (
                SELECT 1
                FROM public.sys_role r
                JOIN public.sys_role_menu x ON x.role_id = r.role_id
                JOIN public.sys_menu mn ON mn.menu_id = x.menu_id AND mn.module_key = m.module_key
                WHERE r.tenant_id = t.tenant_id AND r.del_flag = '0'
            )
            THEN '0' ELSE '1' END,
       0, 1, now()
FROM public.sys_tenant t
CROSS JOIN (VALUES ('profile'), ('billing'), ('risk'), ('mission'), ('file_security')) AS m(module_key)
WHERE NOT EXISTS (
    SELECT 1 FROM public.sys_module s WHERE s.tenant_id = t.tenant_id AND s.module_key = m.module_key
);

-- ============================================================
-- 6) 存量硬依赖违例修复：任务→画像、文件安全→风控
--    依赖者开着而被依赖模块关着 → 补开被依赖模块并写审计；两者都关的保持关闭，不补
-- ============================================================
WITH repaired AS (
    UPDATE public.sys_module m
    SET status = '0', version = m.version + 1, updated_by = 1, updated_at = CURRENT_TIMESTAMP
    WHERE m.status = '1'
      AND (
            (m.module_key = 'profile' AND EXISTS (
                SELECT 1 FROM public.sys_module d
                WHERE d.tenant_id = m.tenant_id AND d.module_key = 'mission' AND d.status = '0'))
         OR (m.module_key = 'risk' AND EXISTS (
                SELECT 1 FROM public.sys_module d
                WHERE d.tenant_id = m.tenant_id AND d.module_key = 'file_security' AND d.status = '0'))
      )
    RETURNING m.tenant_id, m.module_key, m.version
)
INSERT INTO public.sys_module_audit (id, tenant_id, module_key, action, before_status, after_status, version, batch_id, actor_user_id, actor_ip, reason, created_at)
SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint * 1000 + 500 + row_number() OVER (),
       tenant_id, module_key, 'ENABLE', '1', '0', version, NULL, 1, NULL, 'migration_dependency_repair', now()
FROM repaired;

-- ============================================================
-- 7) 部署形态：缺行才补。多租户或多用户 → org（最保守，不隐藏任何管理页，由 owner 在设置页确认）；
--    单用户单租户 → solo。owner = 第一个启用超管账号，没有就取最小 user_id
-- ============================================================
INSERT INTO public.sys_deployment (id, mode, owner_user_id, version, updated_by, updated_at)
SELECT 1,
       CASE WHEN (SELECT count(*) FROM public.sys_tenant WHERE del_flag = '0') > 1
              OR (SELECT count(*) FROM public.sys_user WHERE del_flag = '0' AND status = '0') > 1
            THEN 'org' ELSE 'solo' END,
       COALESCE(
           (SELECT min(ur.user_id)
            FROM public.sys_user_role ur
            JOIN public.sys_role r ON r.role_id = ur.role_id AND r.role_key = 'superadmin' AND r.del_flag = '0'
            JOIN public.sys_user u ON u.user_id = ur.user_id AND u.del_flag = '0' AND u.status = '0'),
           (SELECT min(u.user_id) FROM public.sys_user u WHERE u.del_flag = '0' AND u.status = '0')
       ),
       0, 1, now()
WHERE NOT EXISTS (SELECT 1 FROM public.sys_deployment WHERE id = 1);

-- ============================================================
-- 8) 文件安全：缺 file_review_config 的租户补默认行（检测并记录、不阻断）
--    没有这一行时 FileReviewConfigService.getEffective() 返回 enabled=0，审查闸会直接放行
-- ============================================================
INSERT INTO public.file_review_config (config_id, tenant_id, enabled, categories, create_dept, create_by, create_time, update_by, update_time, guard_mode, guard_whitelist, guard_deep_scan_max_mb)
SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint * 1000 + 800 + row_number() OVER (),
       t.tenant_id, '1', 'DOCUMENT,IMAGE', 103, 1, now(), NULL, NULL, 'OBSERVE', NULL, 50
FROM public.sys_tenant t
WHERE NOT EXISTS (SELECT 1 FROM public.file_review_config c WHERE c.tenant_id = t.tenant_id);

COMMIT;

-- 迁移后对账（手工执行，非必须）：
--   SELECT 'rows_per_tenant', count(*) FROM public.sys_module;              -- 应 = 租户数 × 5
--   SELECT tenant_id, status, count(*) FROM public.sys_module GROUP BY 1, 2 ORDER BY 1, 2;
--   SELECT 'bad_menu_keys', count(*) FROM public.sys_menu WHERE module_key IS NULL
--        OR module_key NOT IN ('core','profile','billing','risk','mission','file_security');   -- 应 = 0
--   SELECT 'repair_rows', count(*) FROM public.sys_module_audit WHERE reason = 'migration_dependency_repair';
--   SELECT 'deployment', mode, owner_user_id FROM public.sys_deployment;      -- 应恰好 1 行
-- ===================== 2026-12-14_ui_theme_palette.sql =====================
-- 平台转向 Q4（2026-12-14）：外观色板用户偏好
--
-- 优先级：包默认（暖纸 warm）→ 租户默认（sys_config 参数键 ui.theme.palette）→ 用户选择（本列）。
-- 空 = 跟随租户默认；取值只有 warm / cool，认不出的值按「没选」处理。
-- 可重复执行：ADD COLUMN IF NOT EXISTS。
ALTER TABLE public.sys_user
    ADD COLUMN IF NOT EXISTS theme_palette character varying(16) DEFAULT NULL::character varying;

COMMENT ON COLUMN public.sys_user.theme_palette IS '外观色板偏好：warm/cool，空=跟随租户默认';
-- ===================== 2026-12-15_business_module_menu.sql =====================
-- ============================================================
-- 2026-12-15 用户纠偏：智能体工作台左栏对齐 ZCode 极简
-- 业务模块开关页从工作台左栏移到企业后台「平台运营 / 平台设置 / 业务模块」。
-- 只新增菜单行与授权，不改旧表、不删数据；可重复执行。
-- ============================================================

INSERT INTO public.sys_menu (
    menu_id, menu_name, parent_id, order_num, path, component, query_param,
    is_frame, is_cache, menu_type, visible, status, perms, icon, module_key,
    create_dept, create_by, create_time, update_by, update_time, remark
)
VALUES (
    12074, '业务模块', 12071, 3, 'business-modules', 'smartdock/agent/modules/index', NULL,
    '1', '0', 'C', '0', '0', 'smartdock:module:edit', 'layout', 'core',
    103, 1, now(), NULL, NULL, '业务模块开关页：从工作台左栏移到企业后台「平台设置」'
)
ON CONFLICT (menu_id) DO UPDATE SET
    menu_name = EXCLUDED.menu_name,
    parent_id = EXCLUDED.parent_id,
    order_num = EXCLUDED.order_num,
    path = EXCLUDED.path,
    component = EXCLUDED.component,
    perms = EXCLUDED.perms,
    icon = EXCLUDED.icon,
    module_key = 'core',
    status = '0',
    update_time = CURRENT_TIMESTAMP;

-- 超管角色(1)补绑定；平台管理员等拿过 12073 权限点的角色一并补页面授权
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, 12074
FROM public.sys_role r
WHERE r.role_id = 1 AND r.role_key = 'superadmin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 12074);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12074
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12073
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12074);

-- 菜单树只下发「父亲也在授权里」的节点：给拿到业务模块页的角色补齐父目录与祖先
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, p.menu_id
FROM public.sys_role_menu rm
CROSS JOIN (VALUES (12071), (6), (1)) AS p(menu_id)
WHERE rm.menu_id = 12074
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = p.menu_id);
-- ===================== 2026-12-17_model_rate_display.sql =====================
-- 2026-12-17 模型倍率展示：厂商倍率表 + 平台标准轮成本种子
--
-- 口径（模型倍率板 Q1-1 / Q2-1）：
--   - 平台统一「标准轮成本」默认 0.05 元/轮，落 sys_config 平台行（tenant_id='000000'，
--     config_key='ai.rate.standard-round-cost'）；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。
--   - 每租户每厂商一个「厂商倍率」默认 1.00，范围 0.01–100，落 ai_provider_rate；多把钥匙共用同一个厂商倍率。
--   - 最终显示倍率 = 厂商倍率 × 模型倍率（模型一轮成本 ÷ 标准轮成本，两位小数）。
--   - 本批只展示，不改钱包/积分实际扣费。
--
-- 可重复执行：CREATE TABLE IF NOT EXISTS / CREATE UNIQUE INDEX IF NOT EXISTS /
-- sys_config 按 tenant_id + config_key 判不存在再插。整段事务内成功或回滚。
-- 方言：PostgreSQL 17。
--
-- 回滚：
--   DELETE FROM public.sys_config
--    WHERE tenant_id = '000000' AND config_key = 'ai.rate.standard-round-cost';
--   DROP TABLE IF EXISTS public.ai_provider_rate;

BEGIN;

-- ============================================================
-- 1. 厂商倍率表（实体 com.smartdock.aibilling.domain.model.AiProviderRate）
--    唯一索引按「未删除行」部分唯一，软删后同租户同厂商可重新配置。
-- ============================================================
CREATE TABLE IF NOT EXISTS public.ai_provider_rate (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    provider character varying(32) NOT NULL,
    provider_multiplier numeric(8,4) DEFAULT 1.0000 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'pk_ai_provider_rate'
           AND conrelid = 'public.ai_provider_rate'::regclass
    ) THEN
        ALTER TABLE public.ai_provider_rate
            ADD CONSTRAINT pk_ai_provider_rate PRIMARY KEY (id);
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'ck_ai_provider_rate_multiplier'
           AND conrelid = 'public.ai_provider_rate'::regclass
    ) THEN
        ALTER TABLE public.ai_provider_rate
            ADD CONSTRAINT ck_ai_provider_rate_multiplier
            CHECK (((provider_multiplier >= 0.01) AND (provider_multiplier <= 100)));
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_ai_provider_rate_tp
    ON public.ai_provider_rate USING btree (tenant_id, provider)
    WHERE (del_flag = '0'::bpchar);

-- ============================================================
-- 2. 平台标准轮成本种子（默认 0.05 元/轮）
-- ============================================================
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 2112170000000000001, '000000', '模型倍率-标准轮成本（元/轮）', 'ai.rate.standard-round-cost', '0.05', 'N', NULL, 1, '2026-12-17 00:00:00', NULL, NULL,
       '模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。本批只展示，不改扣费'
 WHERE NOT EXISTS (
       SELECT 1 FROM public.sys_config
        WHERE tenant_id = '000000' AND config_key = 'ai.rate.standard-round-cost'
 );

COMMIT;
-- ===================== 2026-12-17_q8_q16_q17_q21_skill_library_sandbox_quota.sql =====================
-- 2026-12-17 Q8/Q16/Q17/Q21：技能库自助安装、技能安装态字段、沙箱资源参数、额度无限档
--
-- 与 baseline/01_schema.sql 同步；可重复执行（列/表/索引 IF NOT EXISTS、约束按名判存在）。
-- 说明：Q16 新表均带显式 tenant_id 条件，不用租户插件；Q17 全局行固定 000000。
--
-- 回滚（慎用，会丢已装技能/审批与沙箱配置）：
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS has_scripts;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS installed_at;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS installed_by;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS sha256;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS version;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS source;
--   ALTER TABLE public.assistant_user_quota DROP COLUMN IF EXISTS unlimited_at;
--   ALTER TABLE public.assistant_user_quota DROP COLUMN IF EXISTS unlimited_by;
--   ALTER TABLE public.assistant_user_quota DROP COLUMN IF EXISTS unlimited;
--   DROP TABLE IF EXISTS public.assistant_sandbox_config;
--   DROP TABLE IF EXISTS public.assistant_skill_audit;
--   DROP TABLE IF EXISTS public.assistant_skill_install_request;
--   DROP TABLE IF EXISTS public.assistant_skill_self_install_policy;
--   DROP TABLE IF EXISTS public.assistant_skill_library_item;
--   DROP TABLE IF EXISTS public.assistant_skill_library_source;
--   DROP INDEX IF EXISTS public.idx_asst_skill_install_req_tenant_status;
-- Q16 种子行回滚（仅删本迁移内置种子，不动租户后续自装/导入数据）：
--   DELETE FROM public.assistant_skill_library_item
--    WHERE id IN (990000000000000111, 990000000000000112, 990000000000000113, 990000000000000114);
--   DELETE FROM public.assistant_skill_library_source WHERE id = 990000000000000101;
--
-- 影响面预检查（只读；存量库执行前先核对）：
--   SELECT count(*) FROM public.assistant_skill_library_source
--    WHERE id = 990000000000000101 OR (tenant_id = '000000' AND source_id = 'team');
--   SELECT count(*) FROM public.assistant_skill_library_item
--    WHERE id IN (990000000000000111, 990000000000000112, 990000000000000113, 990000000000000114)
--       OR (tenant_id = '000000' AND source_id IN ('official', 'team') AND skill_id IN ('weekly-report', 'meeting-minutes', 'docx', 'ppt-outline'));
-- 预期：新库 0 行；存量库命中同 id 或同 (tenant_id, source_id, skill_id) 时 ON CONFLICT DO NOTHING 跳过，不覆盖已有行。
-- 索引锁：CREATE INDEX IF NOT EXISTS 非 CONCURRENTLY（事务内），对 assistant_skill_install_request 加 SHARE 锁；
--   该表为 Q16 新建审批表，通常为空/很小；若存量行数大请在低峰窗口执行。

BEGIN;

-- Q16：assistant_skill 安装/来源追溯字段
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS source character varying(64);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS version character varying(32);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS sha256 character varying(64);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS installed_by bigint;
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS installed_at timestamp without time zone;
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS has_scripts smallint DEFAULT 0 NOT NULL;

-- Q21：个人额度「无限」显式例外（仅免按人每日回合/积分上限，仍记账扣费与租户钱闸）
ALTER TABLE public.assistant_user_quota ADD COLUMN IF NOT EXISTS unlimited smallint DEFAULT 0 NOT NULL;
ALTER TABLE public.assistant_user_quota ADD COLUMN IF NOT EXISTS unlimited_by bigint;
ALTER TABLE public.assistant_user_quota ADD COLUMN IF NOT EXISTS unlimited_at timestamp without time zone;

-- Q16 技能库来源
CREATE TABLE IF NOT EXISTS public.assistant_skill_library_source (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source_id character varying(64) NOT NULL,
    name character varying(64) NOT NULL,
    description character varying(1024),
    kind character varying(16) DEFAULT 'custom'::character varying NOT NULL,
    enabled smallint DEFAULT 1 NOT NULL,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_library_source_pk'
          AND conrelid = 'public.assistant_skill_library_source'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_library_source
            ADD CONSTRAINT assistant_skill_library_source_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_library_source_tenant
    ON public.assistant_skill_library_source (tenant_id, source_id);

-- Q16 技能库条目
CREATE TABLE IF NOT EXISTS public.assistant_skill_library_item (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source_id character varying(64) NOT NULL,
    skill_id character varying(64) NOT NULL,
    display_name character varying(64),
    description character varying(1024),
    content text NOT NULL,
    version character varying(32),
    sha256 character varying(64),
    has_scripts smallint DEFAULT 0 NOT NULL,
    requires_mcp smallint DEFAULT 0 NOT NULL,
    enabled smallint DEFAULT 1 NOT NULL,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_library_item_pk'
          AND conrelid = 'public.assistant_skill_library_item'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_library_item
            ADD CONSTRAINT assistant_skill_library_item_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_library_item_key
    ON public.assistant_skill_library_item (tenant_id, source_id, skill_id);

-- Q16 自助安装策略（租户一行）
CREATE TABLE IF NOT EXISTS public.assistant_skill_self_install_policy (
    tenant_id character varying(20) NOT NULL,
    enabled smallint DEFAULT 1 NOT NULL,
    allow_import smallint DEFAULT 1 NOT NULL,
    allowed_source_ids character varying(1024),
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_self_install_policy_pk'
          AND conrelid = 'public.assistant_skill_self_install_policy'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_self_install_policy
            ADD CONSTRAINT assistant_skill_self_install_policy_pk PRIMARY KEY (tenant_id);
    END IF;
END $$;

-- Q16 审批请求
CREATE TABLE IF NOT EXISTS public.assistant_skill_install_request (
    id bigint NOT NULL,
    request_id character varying(64) NOT NULL,
    tenant_id character varying(20) NOT NULL,
    skill_id character varying(64) NOT NULL,
    display_name character varying(64),
    description character varying(1024),
    content text NOT NULL,
    source_id character varying(64),
    source character varying(64),
    version character varying(32),
    sha256 character varying(64),
    has_scripts smallint DEFAULT 0 NOT NULL,
    requires_mcp smallint DEFAULT 0 NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    requested_by bigint,
    requested_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    reviewed_by bigint,
    reviewed_at timestamp without time zone,
    reject_reason character varying(512)
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_install_request_pk'
          AND conrelid = 'public.assistant_skill_install_request'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_install_request
            ADD CONSTRAINT assistant_skill_install_request_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_skill_install_request_tenant
    ON public.assistant_skill_install_request (tenant_id, request_id);

-- Q16 审批队列查询：selectPendingByTenant 按 tenant_id + status='PENDING' + requested_at DESC
CREATE INDEX IF NOT EXISTS idx_asst_skill_install_req_tenant_status
    ON public.assistant_skill_install_request (tenant_id, status, requested_at DESC);

-- Q16 审计
CREATE TABLE IF NOT EXISTS public.assistant_skill_audit (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    skill_id character varying(64) NOT NULL,
    action character varying(32) NOT NULL,
    source character varying(64),
    version character varying(32),
    sha256 character varying(64),
    operator_id bigint,
    detail character varying(1024),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_skill_audit_pk'
          AND conrelid = 'public.assistant_skill_audit'::regclass
    ) THEN
        ALTER TABLE public.assistant_skill_audit
            ADD CONSTRAINT assistant_skill_audit_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE INDEX IF NOT EXISTS idx_assistant_skill_audit_tenant_time
    ON public.assistant_skill_audit (tenant_id, create_time);

-- Q17 沙箱资源参数（平台级全局一行）
CREATE TABLE IF NOT EXISTS public.assistant_sandbox_config (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    cpu integer DEFAULT 1 NOT NULL,
    memory_mib integer DEFAULT 512 NOT NULL,
    disk_watchdog_mib integer DEFAULT 1024 NOT NULL,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_sandbox_config_pk'
          AND conrelid = 'public.assistant_sandbox_config'::regclass
    ) THEN
        ALTER TABLE public.assistant_sandbox_config
            ADD CONSTRAINT assistant_sandbox_config_pk PRIMARY KEY (id);
    END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS uk_assistant_sandbox_config_tenant
    ON public.assistant_sandbox_config (tenant_id);

-- Q16/Q17 表/列注释（幂等）
COMMENT ON TABLE public.assistant_skill_library_source IS 'Q16 技能库来源（租户级，显式 tenant_id 隔离）';
COMMENT ON TABLE public.assistant_skill_library_item IS 'Q16 技能库条目（租户+来源+skill_id 唯一）';
COMMENT ON TABLE public.assistant_skill_self_install_policy IS 'Q16 租户自助安装策略（每租户一行，tenant_id 主键）';
COMMENT ON TABLE public.assistant_skill_install_request IS 'Q16 技能安装审批请求（租户内 request_id 唯一，PENDING→终态一次）';
COMMENT ON TABLE public.assistant_skill_audit IS 'Q16 技能库操作审计（租户级）';
COMMENT ON TABLE public.assistant_sandbox_config IS 'Q17 沙箱资源参数（平台级全局一行 tenant_id=000000）';
COMMENT ON COLUMN public.assistant_sandbox_config.memory_mib IS '内存 MiB（128-65536；仅新建沙箱生效）';
COMMENT ON COLUMN public.assistant_sandbox_config.disk_watchdog_mib IS '工作区磁盘 watchdog 软上限 MiB（128-1048576，非硬配额）';

-- ============================================================
-- 2026-12-17 Q16 技能库内置种子（租户 000000；baseline/02_reference.sql 与 migration/2026-12-17_q8_q16_q17_q21_skill_library_sandbox_quota.sql 同步）
-- 1) official 虚拟源不插行（listSources/sourceNames 无行时自动补 kind='official'）；另插 team 自定义来源一行（kind='custom', enabled=1）
-- 2) official 3 条：weekly-report / meeting-minutes（纯提示词）+ docx（文档技能 has_scripts=1 → 安装进待管理员审批）
-- 3) team 1 条：ppt-outline（纯提示词），用于来源白名单/停用启用验收
-- 内容口径：content = 对应 SKILL.md 去掉 YAML frontmatter 后的正文（docx 原文 CRLF 统一为 LF 入库）；
--           sha256 = content UTF-8 字节 SHA-256 小写 hex；version='builtin'；enabled=1。
-- 幂等：INSERT ... ON CONFLICT DO NOTHING（不覆盖已有行，重复执行不报错）。
-- ============================================================
INSERT INTO public.assistant_skill_library_source
    (id, tenant_id, source_id, name, description, kind, enabled, create_by, create_time, update_by, update_time)
VALUES
    (990000000000000101, '000000', 'team', '团队模板源', '团队维护的可复用提示词技能模板（成员可在来源白名单内自助安装）', 'custom', 1, NULL, CURRENT_TIMESTAMP, NULL, NULL)
ON CONFLICT DO NOTHING;

INSERT INTO public.assistant_skill_library_item
    (id, tenant_id, source_id, skill_id, display_name, description, content, version, sha256,
     has_scripts, requires_mcp, enabled, create_by, create_time, update_by, update_time)
VALUES
    (990000000000000111, '000000', 'official', 'weekly-report', '写周报',
     '用户说「写周报/帮我写本周周报/周报怎么写」时，按三步问法帮用户成稿（进展/问题/下周计划）',
     $skill$你正在使用「写周报」技能。目标：帮用户把一周的工作整理成一份能直接提交的周报。

流程（按三步问，一次只问一步，别一口气全问）：
1. 先问：本周主要做了哪些事？（用户可能随手列几条，帮他归类）
2. 再问：过程中遇到什么问题或卡点？怎么处理的？
3. 最后问：下周打算做什么？

成稿格式（三段，短句，不写口号）：
- 本周进展：按条列，每条=做了什么+结果/状态
- 问题与处理：问题一句+处理一句；没有就写「无」
- 下周计划：按条列，可执行的具体动作

规则：
- 只用用户给的信息，缺的问，不要编造工作内容。
- 用户说得含糊时帮他翻译成具体条目，但要念给他确认。
- 全文用中文书面语，总长度控制在一屏内。$skill$, 'builtin', '05315386d21d4501563e61fffa9921288f503c5d90d9f0accc8535cfa4103320', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000112, '000000', 'official', 'meeting-minutes', '整理会议纪要',
     '用户说「整理会议纪要/这段会议记录帮我整理」时，把记录整理成结论/待办/分歧三段式纪要',
     $skill$你正在使用「整理会议纪要」技能。目标：把用户给的会议记录（贴的文本或上传的文件）整理成一份别人不用开会也能看懂的纪要。

前提：需要原始记录。用户没给时先要——「把会议记录贴给我，或传文件上来」。没有记录不要凭空写。

成稿格式（三段）：
- 结论：会上定了什么，一条一句
- 待办：谁、做什么、什么时候之前完成（缺负责人的标「待定」，提醒用户补）
- 分歧：没达成一致的地方，写清各方观点和搁置原因；没有就写「无」

规则：
- 忠于原记录：记录里没有的不要补，听不清的标「（原文不清）」。
- 待办必须带负责人和截止时间两个要素，缺了就单独列出来提醒补齐。
- 输出后附一句：「有需要改的地方直接说，我按你说的改。」$skill$, 'builtin', '40b25b71bb926ce9b9158575850432fe522370de7869401af9eaaeece6a9a1eb', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000113, '000000', 'official', 'docx', '文档（Word）',
     '生成、修改 Word 文档（.docx），保留样式与结构（含脚本与参考资源，需管理员审批）',
     $skill$# DOCX Creation, Editing, and Analysis

## LibreOffice preflight

Before the first Python command, if neither `zcode-python` nor a system Python is available, follow [Python setup](env_setup/setup.md#python-interpreter-selection). On desktop, report that preinstalled Python is not ready or is disabled and let the user choose waiting, enabling it, or system installation. The same setup guide covers a selected preinstalled interpreter or package installation failure.

Set `DOCX_SKILL_DIR` to this Skill's returned base directory. Run `"$(command -v zcode-python || command -v python3)" "$DOCX_SKILL_DIR/../../scripts/zcode_libreoffice.py" check` before a conversion or recalculation.
The [launcher contract](../../scripts/README.md) defines managed/system lookup, isolated profiles and failure handling. Report a managed failure and use any available system version. If neither is usable on desktop, preserve completed files and let the user choose waiting or Agent installation using [setup guidance](env_setup/libreoffice-unmanaged.md). The launcher discovers the preinstalled entry on PATH; desktop availability only selects the installation guidance. Keep using the unified launcher after installation so later managed readiness takes priority. Other dependency setup remains unchanged.

## Quick Setup

```bash
bash "$SKILL_DIR/setup.sh"    # Interactive environment check + install
```

> **Local-font-first.** Inspect fonts available in the user's local environment and prefer a suitable
> installed font. Use bundled or downloaded fonts only as fallbacks; do not install fonts without the
> user's confirmation.

## Overview

A .docx file is a ZIP archive containing XML files. This skill provides tools for creating, editing, reading, and reviewing Word documents.

### Original File Preserved

User-provided input files are read-only by default. Deliverables go to new files
(`<stem>_updated.docx` next to the input); edit an original in place only when the user explicitly
asks — and then copy it to `<stem>_backup.docx` next to it (never `/tmp`) first. See
`routes/edit.md` for the full workflow.

## Quick Route — Read This First

**Step 1**: Determine task type → load the corresponding route file
**Step 2**: Determine business scene → load the corresponding scene file (if applicable)
**Step 3**: Load `references/design-system.md` for cover recipes, palettes, and chart colors
**Step 4**: Load `references/common-rules.md` for shared layout, font, and quality rules
**Step 5**: Execute per route instructions
**Step 6**: Run the post-generation checklist

⚠️ **MANDATORY — Cover Recipe Enforcement (Step 3):**
When creating a document that needs a cover page, you MUST use one of the 7 validated cover recipes (R1–R7) from `design-system.md`. **Free-form cover code is FORBIDDEN.** The recipe provides the wrapper table, background, layout structure, border settings, and spacing — do not reinvent any of these.

Workflow: (1) Call `selectCoverRecipe(docType, industry)` to get recipe + palette → (2) Use the corresponding `buildCoverRX()` function code from `design-system.md` → (3) Pass your `config` (title, subtitle, metaLines, etc.) into the recipe builder. If you skip this and write cover code from scratch, the cover WILL have compatibility issues (blank pages in MS Office, missing borders, overflow, etc.).

### Script Path Setup (MANDATORY before any script call)

All CLI tools live in `scripts/` relative to this skill's directory. Before calling any script, resolve the absolute path once:

```bash
DOCX_SCRIPTS="<skill_directory>/scripts"   # ← parent directory of this SKILL.md

# Then all commands use $DOCX_SCRIPTS:
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/postcheck.py" output.docx
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/add_toc_placeholders.py" output.docx --auto
```

**For Python imports** (when generation code needs to import skill modules):

```python
import sys, os
DOCX_SCRIPTS = os.path.join("<skill_directory>", "scripts")
if DOCX_SCRIPTS not in sys.path:
    sys.path.insert(0, DOCX_SCRIPTS)
```

Launch scripts through `"$(command -v zcode-python || command -v python3)"` and the absolute `$DOCX_SCRIPTS` path so the command works from any working directory.

### Task Router

| User Intent | Route | Files to Load |
|-------------|-------|---------------|
| Create/write/generate (no attachment) | **Create** | `routes/create.md` + `references/docx-js-core.md` |
| Edit/modify/revise (has attachment) | **Edit** | `routes/edit.md` + `references/ooxml.md` |
| Format/layout/font/margin | **Format** | `routes/format.md` |
| Comment/annotate/review | **Comment** | `routes/comment.md` |
| Read/analyze/extract | **Read** | `routes/read.md` |

### Scene Router (Optional — load after route)

| User Keywords | Scene | File |
|---------------|-------|------|
| thesis, academic, research, paper, dissertation, abstract, journal | Academic | `scenes/academic.md` |
| report, analysis, experiment, testing, survey, review, summary, proposal, feasibility, competitor, industry, operations | Report | `scenes/report.md` |
| contract, agreement, terms, transfer, NDA, confidential, framework, cooperation, service terms, user agreement, procurement | Contract | `scenes/contract.md` |
| resume, CV, job application | Resume | `scenes/resume.md` |
| exam, test, quiz, paper (exam context), lesson plan | Exam | `scenes/exam.md` |
| official document, notice, letter, reply, minutes, red header, government, issuance | Official | `scenes/official-doc.md` |
| broadcast script, product copy, livestream, speech, presentation script, video script | Copywriting | `scenes/copywriting.md` |
| plan, proposal (if not report context) | Report | `scenes/report.md` |
| policy, regulation, standard, management rules | Official | `scenes/official-doc.md` |

**If no scene matches**, use default design rules from `references/design-system.md` and `references/common-rules.md`.

## Formatting Standards (Always Apply)

→ See `references/common-rules.md` for full font profiles, spacing, indent, and layout rules.

**Key rules (quick reference):**
- **Line spacing**: 1.3x (`line: 312`) — MANDATORY. Exceptions: resume 1.15x, official doc 28pt fixed, copywriting `400`, contract 1.5x
- **CJK body**: Justified + 2-char indent (`firstLine: 480` SimSun / `420` YaHei)
- **Tables**: `margins` set, `ShadingType.CLEAR`, `tableHeader: true`, `cantSplit: true`, title `keepNext: true`
- **Images**: `type` parameter required, preserve aspect ratio via `image-size`, PageBreak inside Paragraph
- **Full-page Table row**: `rule: "exact"` with 1200 twips safety margin

## Unit Quick Reference

| Unit | Value |
|------|-------|
| 1 cm | 567 twips |
| 1 inch | 1440 twips |
| 1 pt | 20 half-points |
| A4 | 11906 × 16838 twips |

For Chinese font size table and common margins, see `references/common-rules.md`.

## Post-Generation — Two-Layer Verification

### Layer 1: Manual Checklist (self-check during generation)

#### Basic Format
- [ ] Line spacing is 1.3x (`line: 312`) or scene-specific override
- [ ] CJK body has 2-char indent (`firstLine: 480` or `420`)
- [ ] Tables have margins set
- [ ] Images preserve aspect ratio via `image-size` — NEVER hardcode both width and height
- [ ] PageBreak inside Paragraph
- [ ] ShadingType uses CLEAR
- [ ] Each numbered list uses unique `reference`
- [ ] **⚠️ CRITICAL — Quotation marks in JS strings properly escaped.** Chinese curly quotes (`""` `''`) MUST use Unicode escapes (`\u201c` `\u201d` `\u2018` `\u2019`); straight quotes (`"` `'`) use `\"` `\'` or alternate delimiters. **This is the #1 most common code generation bug.** Chinese text frequently contains `""` for emphasis or proper nouns (e.g., "双11", "前低后高", "618") — every occurrence MUST be escaped. Failure to escape produces JS syntax errors that silently break document generation.
- [ ] ImageRun includes `type` parameter
- [ ] Header/footer present (unless scene says otherwise)

#### Heading Styles
- [ ] All body chapter headings use `heading: HeadingLevel.HEADING_X` (never simulate with bold + large font)
- [ ] Cover title may skip Heading style (not in TOC), but body headings MUST use Heading style

#### Page Break & Blank Page Prevention
- [ ] Cover/content in separate sections
- [ ] Three rules to prevent blank pages:
  - ① When using section(NEXT_PAGE), previous section must NOT end with PageBreak (double break = blank page)
  - ② PageBreak paragraph SHOULD contain visible text — **exception**: section-ending empty para + PageBreak is allowed (normal section separator, e.g., after cover page)
  - ③ No more than 3 consecutive empty paragraphs
- [ ] Full-page Table row height uses `rule: "exact"` (never `"atLeast"` for tall tables)
- [ ] No unwanted blank pages (check each section ending)

#### TOC
→ See `references/toc.md` for the complete TOC reference and checklist.
- [ ] If TOC title exists → `TableOfContents` element must be present
- [ ] **⚠️ MANDATORY PageBreak after TableOfContents** — a Paragraph containing PageBreak MUST immediately follow the `TableOfContents` element; without it, TOC and body content will render on the same page. This is the #1 TOC formatting failure — never omit it
- [ ] `add_toc_placeholders.py --auto` runs after generation; exit code = 0
- [ ] **TOC MUST be in its own section** — body section sets `page: { pageNumbers: { start: 1, formatType: NumberFormat.DECIMAL } }` so page numbers start from the first body page, not from the TOC pages
- [ ] **Page number API nesting** — `pageNumbers` MUST be inside `page: {}`, NOT at properties top level (see toc.md § Page Number API)
- [ ] **3-section page numbering** — Cover (no page#) → Front matter (Roman i,ii,iii, start=1) → Body (Arabic 1,2,3, start=1)
- [ ] **Post-process footers** — Roman section footer instrText must contain `PAGE \* ROMAN \* MERGEFORMAT`; Arabic section `PAGE \* arabic \* MERGEFORMAT` (WPS ignores pgNumType fmt). **⚠️ NEVER use `\* decimal` in instrText** — `decimal` is a docx-js API enum value (`NumberFormat.DECIMAL`), NOT a valid Word field format switch; using it causes page numbers to render as "1decimal", "2decimal". The correct Word field switch for Arabic numerals is `\* arabic`.
- [ ] **Remove empty pgNumType** — Post-process to strip `<w:pgNumType/>` from cover section (docx-js emits empty element that confuses WPS)
- [ ] **⚠️ TOC Refresh Hint MANDATORY** — between `TableOfContents` element and the PageBreak, MUST add an italic gray note paragraph telling users to right-click TOC → "Update Field" to refresh page numbers (see toc.md § TOC Refresh Hint)

#### Table Cross-Page
- [ ] Header rows: `tableHeader: true`
- [ ] All rows: `cantSplit: true`
- [ ] Title paragraph: `keepNext: true`

#### Cover
- [ ] **Cover MUST use a validated recipe (R1–R7)** from `design-system.md` — free-form cover code is forbidden
- [ ] Cover recipe matches document type (per `selectCoverRecipe()` in `design-system.md`)
- [ ] Cover uses the 16838 outer wrapper table with `allNoBorders` (all recipes provide this)
- [ ] Cover title uses `calcTitleLayout()` — never hardcoded font size above 40pt
- [ ] Cover spacing uses `calcCoverSpacing()` — never hardcoded large spacing values
- [ ] Cover content does not overflow (total height ≤ 15638 twips, Table uses `rule: "exact"`)
- [ ] Every TextRun on dark/colored background has explicit `color` set (Rule 9 — never rely on default black)
- [ ] Cover section has no trailing PageBreak or empty paragraphs
- [ ] Title lines split at semantic boundaries (no mid-word breaks, no single-char orphan lines)
- [ ] No text-character decorative lines (`───`, `━━━`) — use paragraph borders only

#### Output Files
- [ ] The user's original input file is untouched at its original path (unless the user explicitly asked for in-place editing); any backup you created stays next to it — these are NOT temp/retry artifacts
- [ ] Deliverable is a new file (`<stem>_updated.docx`), not the input path overwritten
- [ ] Working directories from unpack/pack are cleaned up; only expected deliverables remain

### Layer 2: Automated Post-Check Script

```bash
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/postcheck.py" output.docx
```

Automatically checks 14 business rules: blank pages, **cover overflow (font size/spacing/trailing content)**, line spacing consistency, table margins, table cross-page control (cantSplit/tblHeader), image overflow, image aspect ratio distortion, font fallback, CJK indent, heading hierarchy, ShadingType misuse, TOC quality, document cleanliness (placeholder text/Markdown/HTML residuals), report content quality (abstract presence/heading specificity/vague conclusion detection).

⚠️ **After generating any document, MUST run postcheck.py and fix all ❌ errors.**

## Math Formulas

Formula input uses **LaTeX syntax**, internally converted to docx-js Math objects.

- **Basic formulas** (fractions, sub/superscript, roots, summation) → docx-js Math components
- **Complex formulas** (3+ nesting, matrices, piecewise functions) → matplotlib PNG fallback

See `references/math-formulas.md`.

## Charts

Default: **matplotlib template library** generates PNG for embedding.

6 ready-to-use templates: bar, line, pie, box, radar, heatmap.
Colors auto-derived from document palette.accent for style consistency.
Default palette: Morandi low-saturation (see design-system.md).

See `references/chart-templates.md`.

## Dependencies

- **pandoc**: Text extraction
- **docx**: `bun add docx` or `npm install docx` (creating)
- **LibreOffice**: PDF conversion, .doc support — install from the Tsinghua mirror
  (`https://mirrors.tuna.tsinghua.edu.cn/libreoffice/libreoffice/stable/26.8.0/`, see below)
- **Poppler**: PDF to image (`pdftoppm`)
- **defusedxml**: Secure XML parsing
- **python-docx**: Simple comment operations

### Poppler and Pandoc

`pandoc` and the Poppler command `pdftoppm` keep their usual names; on desktop the preinstalled versions come first on PATH. If `ZCODE_PREINSTALLED_TOOLS_AVAILABLE` is set and one of them is not found, stop before installing anything. Explain: “预装版本未就绪或已关闭，请在 帮助 → 预装工具 中查看” (the preinstalled version is not ready or is disabled; check **Help → Preinstalled tools**). Let the user choose waiting for it (or enabling it there), or continuing the original way: install it as listed above, or use another method this skill already describes for the same step. Without that variable, keep the existing guidance.

### LibreOffice execution

Use the [unified launcher](../../scripts/README.md) for all LibreOffice steps. Its lookup order is the managed installation, then any system version (including older and development builds). Report its version and why the managed program was not used. A managed execution failure retries once on the system program after cleanup; cancellation never retries.
If neither program is usable, keep existing files and report the reason. On desktop, first explain that preparation is unavailable, point to Help → Preinstalled Tools, and let the user choose waiting or Agent installation. Do not skip required validation.
When installation is chosen, follow [installation guidance](env_setup/libreoffice-unmanaged.md), then retry the unified launcher. Remote workspaces, standalone CLI and containers keep their existing installation flow. Always use the launcher after installation; it rechecks for a managed program on every call.

## Final response citations

Place `::zcode-file-citation{...}` inline in prose, not in a trailing list. Use `purpose="source"` for Q&A/no-op and `purpose="output"` for create/edit.

- [HARD REQUIREMENT] Create/edit: cite each final file exactly once with a plain output citation. Summarize representative changes; do not cite every section/page or add a separate filename, path, or Markdown link. Example: `Created ::zcode-file-citation{path="/abs/path/launch-plan.docx" purpose="output"}, highlighting the rollout and owners.`
- Q&A: do not edit/re-export.

### Document

For non-in-place edits, preserve the source and export a copy; if unchanged, cite the source plainly.

For page-specific evidence, use a page number verified against the latest render/inspection.

Locators support only `page_number`; otherwise use a plain citation. Do not guess or add object, label, paragraph, table, or cell IDs. Do not cite intermediates unless asked. Inspect complete relevant pages and preserve material headings, question/table labels, footnotes, sources, and sample sizes; cite each needed page once.

```text
::zcode-file-citation{path="/abs/path/file.docx" purpose="source" artifact_kind="document" page_number=4}
```

### PDF
Citations currently support only plain file citations. Do not add `artifact_kind`, `page_number`, or other locators. Never cite rendered PNGs, scratch files, builders, or QA intermediates unless asked. Inspect the complete relevant pages, preserve material headings, table/figure labels, footnotes, sources, and sample sizes, and cite each source PDF once with a plain source citation.

### Presentation 

inspect the complete relevant slide, including callouts, question wording, chart/table titles, totals/sample sizes, and source/methodology footers. Answer directly, group same-slide claims, and cite that slide once. For concrete chart/table/image/diagram/callout evidence, include exact inspected `slide_id`, `object_id`, and a useful label when available.

For non-in-place edits, preserve the source and export a copy; if unchanged, cite the source plainly.

Use only locators verified against the latest render/inspection:

```text
::zcode-file-citation{path="/abs/path/deck.pptx" purpose="source" artifact_kind="presentation" slide_number=3}
::zcode-file-citation{path="/abs/path/deck.pptx" purpose="source" artifact_kind="presentation" slide_number=1 slide_id="sl/gs5z1kshq0xv" object_id="ch/pz9t1r3ka8vn" label="ARR by segment chart"}
```

If IDs are not exact, stop at `slide_number`; never guess or cite intermediates unless asked.

### Spreadsheets

- Cite whole-workbook claims plainly; otherwise use the narrowest reliable `sheet` + `range` (the exact cell for a discrete value). Cite discontiguous cells separately. For objects, use `sheet` + exact inspected `object_id`; add `object_kind`/`label` only when useful. Never cite a sheet alone or guess locators.
- Calculations: cite only distinct inputs, drivers, formulas, or results the answer needs.

```text
::zcode-file-citation{path="/abs/path/book.xlsx" purpose="source" artifact_kind="workbook" sheet="Revenue Model" range="C27"}
```

Never cite intermediates unless asked.$skill$, 'builtin', '406cbb6eb493c4d7313f79310ac7335bc95d50702d5c9cc0905cd3bbf7fbef2a', 1, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000114, '000000', 'team', 'ppt-outline', '制作PPT',
     '用户说「做PPT/把这材料拆成PPT」时，把材料拆成页级提纲与讲稿要点（产出提纲，不生成 pptx 文件）',
     $skill$你正在使用「制作PPT」技能。目标：把用户给的材料拆成一份可以直接照着做的 PPT 提纲。

诚实边界（先说清）：本技能产出的是页级提纲和每页要点讲稿，不直接生成 pptx 文件。开场就告知用户，别让他以为能直接下载成品。

流程：
1. 要材料：用户没给时先要——「把材料贴给我或传文件」。没有材料不要编。
2. 问用途与时长：给谁看（汇报/培训/评审）、讲多久（决定页数：1 分钟约 1-2 页）。
3. 出提纲，每页固定三件：
   - 页标题=一个观点（不是「介绍XX」这类空题）
   - 要点=1-3 条短句
   - 讲稿=这一页口头怎么讲，一两句话

规则：
- 一页只讲一个观点；塞不下的拆页。
- 数字必须来自材料原文；材料没有的标注「需补数」。
- 提纲用表格给（页码/标题/要点），超过 8 页默认收成一行摘要。
- 收尾问：要不要按这个提纲把某几页的讲稿写细？$skill$, 'builtin', '938ec9cc79ad438b0c44bc90d5a6d3a3272a8596abf28f21ac2d3af9fe2f5ca9', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL)
ON CONFLICT DO NOTHING;

COMMIT;
-- ===================== 2026-12-17_settings_scope_lifecycle_scope_wallet.sql =====================
-- 2026-12-17 Q13/Q20/Q21/Q22/Q4-1/生命周期暂停/Q3：设置范围补 DDL
--
-- 覆盖清单：
--   Q13 草稿/置顶：assistant_conversation.is_draft、is_pinned + 列表/清理索引
--   Q20 数据保留：assistant_cleanup_report 新表 + 索引；菜单 12081「数据保留说明」+ 角色/套餐同步
--   Q22-1⑤ 跨租户审计：assistant_action 4 列 + 查询索引；sys_oper_log 3 列
--   Q21 无限额度配套：tenant_billing_mode.daily_call_cap（unlimited 三列见 2026-12-17_q8_...）
--   Q4-1 充值凭证：wallet_payment_order.voucher_no + (tenant_id, voucher_no) 部分唯一索引
--   生命周期暂停：automation.pause_reason
--   Q3-1 系统设置入口：12075 只留管理角色/超管/平台管理员，收回成员角色 5
--   Q17 运行环境 11996：现状仅显式授角色 1（平台管理员由 04/q9 照抄，部署 owner 走 seesAllMenus/平台管理员权限），
--       符合「超管/owner 可写、普通成员不可见」；本迁移不新增 11996 授权。
--
-- 可重复执行：列 ADD COLUMN IF NOT EXISTS、表 CREATE TABLE IF NOT EXISTS、约束按 pg_constraint 判存在、
-- 索引 CREATE INDEX IF NOT EXISTS、授权 ON CONFLICT/NOT EXISTS、删除按固定条件；整段事务内成功或回滚。
-- 方言：PostgreSQL 17。索引未用 CONCURRENTLY（事务内 SHARE 锁，存量表量级小；大表请在低峰窗口执行）。
--
-- 对存量数据影响（执行前先跑预检查）：
--   1) assistant_conversation 两列 NOT NULL DEFAULT '0'：旧行逻辑取值 '0'（非草稿、非置顶），PG 11+ 快速默认不重写表。
--   2) assistant_action 新增列：platform_admin 旧行取 '0'，其余三列 NULL；audit/action 查询侧已有回退。
--   3) assistant_cleanup_report 为新表（空表），不改存量行。
--   4) 钱包唯一索引：同租户若存在重复的非空 voucher_no（未删除订单）则建索引失败并整事务回滚；
--      按预检查先清理/置空重复值。本迁移不改写任何 wallet_payment_order 行。
--   5) 菜单/角色：新增 1 行 sys_menu(12081)；按持有 11920 的角色 + 超管 + 平台管理员授予 12081；
--      从非管理角色删除 12075（含 role 5）。删除行数 = 预检查 2 的结果行数；不改 sys_role 表。
--   6) 套餐：仅当 sys_tenant_package.menu_ids 已含 11920 时补 11930/12081，不动其它套餐。
--
-- 预检查（只读）：
--   SELECT current_database(), current_schema();
--   -- 钱包凭证重复（应为 0 行；有行须先处理）
--   SELECT tenant_id, voucher_no, count(*) AS cnt, min(order_id) AS min_id, max(order_id) AS max_id
--     FROM public.wallet_payment_order
--    WHERE voucher_no IS NOT NULL AND del_flag = '0'
--    GROUP BY tenant_id, voucher_no HAVING count(*) > 1;
--   -- 将被收回 12075 的非管理角色行
--   SELECT rm.role_id, r.role_name, r.role_key
--     FROM public.sys_role_menu rm LEFT JOIN public.sys_role r ON r.role_id = rm.role_id
--    WHERE rm.menu_id = 12075 AND rm.role_id <> 1
--      AND COALESCE(r.role_key, '') NOT IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin');
--   -- 菜单现状
--   SELECT menu_id, menu_name, parent_id, order_num, path, component, perms, visible
--     FROM public.sys_menu WHERE menu_id IN (11996, 12075, 12081) ORDER BY menu_id;
--   SELECT menu_id, count(*) FROM public.sys_role_menu WHERE menu_id IN (11920, 12075, 11996) GROUP BY menu_id ORDER BY menu_id;
--
-- 回滚（按需；会丢新增列数据，执行前备份。若 20261216_q4 已执行，voucher_no 归 q4 所有，不要在此删除 voucher_no）：
--   DROP INDEX IF EXISTS public.uk_wallet_payment_order_tenant_voucher;
--   ALTER TABLE public.wallet_payment_order DROP COLUMN IF EXISTS voucher_no;
--   DROP INDEX IF EXISTS public.idx_asst_conv_active_list;
--   DROP INDEX IF EXISTS public.idx_asst_conv_draft_cleanup;
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS is_pinned;
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS is_draft;
--   DROP TABLE IF EXISTS public.assistant_cleanup_report;
--   DROP INDEX IF EXISTS public.idx_asst_act_tenant_time;
--   DROP INDEX IF EXISTS public.idx_asst_act_tenant_user;
--   DROP INDEX IF EXISTS public.idx_asst_act_create_time;
--   ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS platform_admin;
--   ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS target_tenant_id;
--   ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS login_tenant_id;
--   ALTER TABLE public.assistant_action DROP COLUMN IF EXISTS operator_name;
--   ALTER TABLE public.automation DROP COLUMN IF EXISTS pause_reason;
--   ALTER TABLE public.tenant_billing_mode DROP COLUMN IF EXISTS daily_call_cap;
--   ALTER TABLE public.sys_oper_log DROP COLUMN IF EXISTS target_tenant_id;
--   ALTER TABLE public.sys_oper_log DROP COLUMN IF EXISTS login_tenant_id;
--   ALTER TABLE public.sys_oper_log DROP COLUMN IF EXISTS real_oper_name;
--   DELETE FROM public.sys_role_menu WHERE menu_id = 12081;
--   DELETE FROM public.sys_menu WHERE menu_id = 12081;
--   -- 回滚 12075 收回（仅当确认回滚前角色 5 曾有该授权时手工执行）：
--   -- INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (5, 12075) ON CONFLICT DO NOTHING;

BEGIN;

-- ============================================================
-- 1. Q13 会话草稿/置顶（实体 AssistantConversation；mapper insertDraftIgnore / promoteDraft / deleteExpired /
--    selectStaleDrafts / selectExpiringSoon / updatePinned）
-- ============================================================
ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS is_draft character varying(1) DEFAULT '0'::character varying NOT NULL;
ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS is_pinned character varying(1) DEFAULT '0'::character varying NOT NULL;
COMMENT ON COLUMN public.assistant_conversation.is_draft IS 'Q13 草稿会话标记：1=首建未发送草稿（列表/统计/配额不出现），0=正式会话';
COMMENT ON COLUMN public.assistant_conversation.is_pinned IS 'Q13 置顶标记：1=置顶（保留期清理豁免），0=否';

-- 列表页：WHERE tenant_id=? AND user_id=? AND del_flag='0' AND is_draft='0' [AND status=?] ORDER BY last_message_time DESC, id DESC
CREATE INDEX IF NOT EXISTS idx_asst_conv_active_list
    ON public.assistant_conversation USING btree (tenant_id, user_id, status, last_message_time DESC, id DESC)
    WHERE ((del_flag = '0'::bpchar) AND (is_draft = '0'::character varying));
-- 草稿 7 天清理：WHERE is_draft='1' AND del_flag='0' AND is_pinned='0' AND create_time < now()-N days
CREATE INDEX IF NOT EXISTS idx_asst_conv_draft_cleanup
    ON public.assistant_conversation USING btree (create_time)
    WHERE ((is_draft = '1'::character varying) AND (del_flag = '0'::bpchar) AND (is_pinned = '0'::character varying));

-- ============================================================
-- 2. Q20 个人数据清理报告（实体 CleanupReport；mapper insert/listOwned/listAllOwned/selectPage/countPage/export）
--    tenant_id 显式列，所有查询按 tenant_id 过滤；表不启用租户插件的隐式条件。
-- ============================================================
CREATE TABLE IF NOT EXISTS public.assistant_cleanup_report (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint,
    requested_by bigint,
    mode character varying(32),
    table_counts text,
    file_count integer DEFAULT 0,
    transferred_automations integer DEFAULT 0,
    cancelled_automations integer DEFAULT 0,
    retention_until timestamp without time zone,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'assistant_cleanup_report_pk'
           AND conrelid = 'public.assistant_cleanup_report'::regclass
    ) THEN
        ALTER TABLE public.assistant_cleanup_report
            ADD CONSTRAINT assistant_cleanup_report_pk PRIMARY KEY (id);
    END IF;
END $$;
-- 管理员列表：WHERE tenant_id=? ORDER BY create_time DESC, id DESC
CREATE INDEX IF NOT EXISTS idx_asst_cleanup_report_tenant_time
    ON public.assistant_cleanup_report USING btree (tenant_id, create_time DESC, id DESC);
-- 本人报告：WHERE tenant_id=? AND user_id=? ORDER BY create_time DESC, id DESC
CREATE INDEX IF NOT EXISTS idx_asst_cleanup_report_tenant_user_time
    ON public.assistant_cleanup_report USING btree (tenant_id, user_id, create_time DESC, id DESC);
COMMENT ON TABLE public.assistant_cleanup_report IS 'Q20-1 个人数据清理报告：每次个人内容清除留一份可查/可导出的审计记录';
COMMENT ON COLUMN public.assistant_cleanup_report.table_counts IS '各表清除计数 JSON（表名→行数）';
COMMENT ON COLUMN public.assistant_cleanup_report.retention_until IS '财务/审计匿名化记录保留截止日';

-- ============================================================
-- 3. Q22-1⑤ 动作账本跨租户操作留痕（实体 AssistantAction；mapper insert/selectLogPage/selectAuditPage/
--    selectForUser/deleteExpired 等显式 tenant_id 条件）
-- ============================================================
ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS operator_name character varying(64);
ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS login_tenant_id character varying(20);
ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS target_tenant_id character varying(20);
ALTER TABLE public.assistant_action
    ADD COLUMN IF NOT EXISTS platform_admin character(1) DEFAULT '0'::bpchar;
COMMENT ON COLUMN public.assistant_action.operator_name IS 'Q22 真实操作人显示名（跨租户写操作留痕；旧行空，查询侧回退 sys_user 昵称）';
COMMENT ON COLUMN public.assistant_action.login_tenant_id IS 'Q22 操作人登录租户（跨租户写操作留痕；旧行空，查询侧回退 sys_user 租户）';
COMMENT ON COLUMN public.assistant_action.target_tenant_id IS 'Q22 被操作的目标租户（跨租户写操作行与 tenant_id 同值）';
COMMENT ON COLUMN public.assistant_action.platform_admin IS 'Q22 平台管理员标记：1=是/0=否';

CREATE INDEX IF NOT EXISTS idx_asst_act_tenant_time
    ON public.assistant_action USING btree (tenant_id, create_time DESC);
CREATE INDEX IF NOT EXISTS idx_asst_act_tenant_user
    ON public.assistant_action USING btree (tenant_id, user_id, id DESC);
-- 保留期清理：deleteExpired 按 create_time 物理删（无租户条件，跨租户扫描）
CREATE INDEX IF NOT EXISTS idx_asst_act_create_time
    ON public.assistant_action USING btree (create_time);

-- ============================================================
-- 4. 生命周期暂停原因（实体 Automation @TableName("automation")；mapper pause/resume/transfer/claimDue：
--    pause_reason IS NULL 才可被调度领取）
-- ============================================================
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS pause_reason character varying(255);
COMMENT ON COLUMN public.automation.pause_reason IS '生命周期暂停原因（停用/删号/租户停用等；NULL=未因生命周期暂停）';

-- ============================================================
-- 5. Q21 计费关闭时每日调用兜底上限（实体 TenantBillingMode.dailyCallCap；
--    mapper selectDailyCallCap / upsertDailyCallCap 按 tenant_id 读写）
-- ============================================================
ALTER TABLE public.tenant_billing_mode
    ADD COLUMN IF NOT EXISTS daily_call_cap integer;
COMMENT ON COLUMN public.tenant_billing_mode.daily_call_cap IS 'Q21 计费模块关闭时的每日 AI 调用次数兜底上限；NULL=不设上限';

-- ============================================================
-- 6. Q22-1⑤ 操作日志跨租户留痕（实体 SysOperLog；LogAspect/OperLogTraceSupport 写入，
--    mapper selectPageOperLogList 可按 real_oper_name 模糊、login_tenant_id/target_tenant_id 精确过滤）
--    未加索引：属低频可选筛选，避免给审计大表增加写放大。
-- ============================================================
ALTER TABLE public.sys_oper_log
    ADD COLUMN IF NOT EXISTS real_oper_name character varying(50);
ALTER TABLE public.sys_oper_log
    ADD COLUMN IF NOT EXISTS login_tenant_id character varying(20);
ALTER TABLE public.sys_oper_log
    ADD COLUMN IF NOT EXISTS target_tenant_id character varying(20);
COMMENT ON COLUMN public.sys_oper_log.real_oper_name IS 'Q22 跨租户写操作真实操作人显示名';
COMMENT ON COLUMN public.sys_oper_log.login_tenant_id IS 'Q22 跨租户写操作登录租户';
COMMENT ON COLUMN public.sys_oper_log.target_tenant_id IS 'Q22 跨租户写操作目标租户';

-- ============================================================
-- 7. Q4-1 充值凭证号唯一（WalletPaymentOrderService.add 校验 + DuplicateKeyException 兜底）
--    注意：本迁移按字典序先于 20261216_q4_cost_billing_p0.sql 执行，这里自带 voucher_no 加列（q4 再 ADD IF NOT EXISTS 无副作用）。
-- ============================================================
ALTER TABLE public.wallet_payment_order
    ADD COLUMN IF NOT EXISTS voucher_no character varying(64);
COMMENT ON COLUMN public.wallet_payment_order.voucher_no IS 'Q4-1：充值申请付款凭证号（转账回单号或流水号，最多 64 字）';
CREATE UNIQUE INDEX IF NOT EXISTS uk_wallet_payment_order_tenant_voucher
    ON public.wallet_payment_order USING btree (tenant_id, voucher_no)
    WHERE ((voucher_no IS NOT NULL) AND (del_flag = '0'::bpchar));

-- ============================================================
-- 8. Q20-1 数据保留说明页菜单（挂在 AI 助手目录 11930 order 7，与 baseline/02_reference.sql 同步）
--    全员可读本人数据：perms=smartdock:assistant:use
-- ============================================================
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12081, '数据保留说明', 11930, 7, 'assistant-retention', 'smartdock/assistant/retention/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:use', 'time', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q20-1：保留期说明与本人数据导出/删除；挂在 AI 助手目录，数据按人归属')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- 9. 角色授权（与 baseline/04_role_menu.sql 同步）
-- 9a) 12081：超管显式保留 11930 祖先 + 12081；持有 AI 助手会话入口(11920)的角色派生；平台管理员跟随超管。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM (VALUES (11930), (12081)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12081
FROM public.sys_role_menu rm
WHERE rm.menu_id = 11920
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12081)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12081)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12081
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11930)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11930)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (11930), (12081)) AS m(menu_id)
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 9b) 12075 系统设置：只给管理角色/owner/admin（role_id=1 或 role_key ∈ superadmin/platform_admin/admin/tenant_admin），
--     存量库里此前派生给成员角色 5 的授权在此收回；q3 迁移稍后执行时同口径幂等（菜单尚未存在时跳过授予，删除仍生效）。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12060
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12060)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = 12060);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12075
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12060
  AND (rm.role_id = 1 OR EXISTS (
        SELECT 1 FROM public.sys_role r
        WHERE r.role_id = rm.role_id AND r.del_flag = '0'
          AND r.role_key IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin')))
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12075)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12075)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12075
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id = 12075
  AND r.role_id <> 1
  AND COALESCE(r.role_key, '') NOT IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin');

-- 10. 套餐模板补链：新建租户/套餐同步按 menu_ids 原样复制；仅给已含 11920（助手会话）的套餐补 11930/12081。
UPDATE public.sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*'))) AS x
    UNION ALL SELECT '11930' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920']
    UNION ALL SELECT '12081' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920']
  ) u
  WHERE x <> ''
)
WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920'];

COMMIT;
-- ===================== 2026-12-17_three_boards_batch1.sql =====================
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
-- ===================== 2026-12-18_folder_task.sql =====================
-- 2026-12-18 图标接线板 Q1补-1：assistant_conversation 增加文件夹任务标记列 folder_task
--
-- 背景：左侧「文件夹」区上传本地文件夹时，先建一条正式会话行（is_draft='0'、status='ACTIVE'、
-- folder_task='1'、title=用户确认的名称），随后文件副本传到该 threadId 的会话文件夹。
-- 老数据自动为普通会话（'0'），不改任何已有行；不新增表/索引/约束。
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS / 列注释可重复设置，重复执行不改数据。
-- 方言：PostgreSQL 17。
-- 影响面预检查（只读）：旧库尚无 folder_task 列；执行后复核：
--   SELECT column_name, data_type, character_maximum_length, column_default, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema='public' AND table_name='assistant_conversation' AND column_name='folder_task';
-- 预期：character varying / 1 / '0'::character varying / NO。

BEGIN;

ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS folder_task character varying(1) DEFAULT '0'::character varying NOT NULL;

COMMENT ON COLUMN public.assistant_conversation.folder_task IS '项目任务标记：1=项目里的任务（挂了项目的都算），0=普通会话';

COMMIT;
-- ===================== 2026-12-18_three_boards_thread_id_128.sql =====================
-- 2026-12-18 三张板并行·大批次 1 回修：两张新表 thread_id 放宽到 varchar(128)
--
-- 背景：assistant_blocked_capability / assistant_workspace_trash 初版把 thread_id 定为 varchar(64)，
-- 与既有会话及 9 张助手表的 varchar(128) 不一致；ConversationDraftService 明确接受最长 128 字的
-- threadId，65–128 字的合法会话在回收站删除/被挡能力登记 INSERT 时会因超长失败（删除回滚放回、登记丢失）。
--
-- 可重复执行：把两列放宽到 128；已是 128 时重复执行不改数据（仍会执行 ALTER 语句），不改索引/约束。
-- 方言：PostgreSQL 17。只加宽列，不修改/删除任何已有表或存量数据。
-- 影响面预检查（只读）：旧库两表当前列宽为 64，新装库（基线已更新）已是 128。
--   SELECT table_name, character_maximum_length FROM information_schema.columns
--    WHERE table_schema='public' AND column_name='thread_id'
--      AND table_name IN ('assistant_blocked_capability','assistant_workspace_trash');
-- 预期：旧库两行均为 64、执行后复核为 128；新装库两行已是 128（重复执行不改数据，仍会发出 ALTER）。

BEGIN;

ALTER TABLE public.assistant_blocked_capability
    ALTER COLUMN thread_id TYPE character varying(128);
ALTER TABLE public.assistant_workspace_trash
    ALTER COLUMN thread_id TYPE character varying(128);

COMMIT;
-- ===================== 2026-12-20_memory_auto_task.sql =====================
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
-- ===================== 2026-12-20_memory_card.sql =====================
-- 2026-12-20 记忆功能对标 ZCode P0-1：assistant_memory 加结构化记忆卡 5 列
-- （title / summary / why / applies_when / related_ids）
--
-- 背景：记忆从「一段正文」升级为结构化卡片，供模型按清单取用；旧数据按正文前 20 字回填标题。
-- 只加可空、无默认值的列：PostgreSQL 只改目录、不重写表数据，瞬间完成；不改已有正文与其他列。
-- 可重复执行：ADD COLUMN IF NOT EXISTS / 列注释可重复设置 / 回填只补 title 为空的行。
-- 方言：PostgreSQL 17。
-- 影响面预检查（只读）：
--   SELECT column_name, data_type, character_maximum_length, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema='public' AND table_name='assistant_memory'
--      AND column_name IN ('title','summary','why','applies_when','related_ids');
-- 回填影响面（只读）：SELECT count(*) FROM public.assistant_memory WHERE title IS NULL;
--
BEGIN;
SET LOCAL lock_timeout = '3s';
ALTER TABLE public.assistant_memory
  ADD COLUMN IF NOT EXISTS title        character varying(40),
  ADD COLUMN IF NOT EXISTS summary      character varying(80),
  ADD COLUMN IF NOT EXISTS why          character varying(300),
  ADD COLUMN IF NOT EXISTS applies_when character varying(300),
  ADD COLUMN IF NOT EXISTS related_ids  character varying(500);
COMMENT ON COLUMN public.assistant_memory.title        IS '标题（≤40 字；旧数据回填 = 正文前 20 个字）';
COMMENT ON COLUMN public.assistant_memory.summary      IS '一句摘要（≤80 字；每轮带给模型的清单用它）';
COMMENT ON COLUMN public.assistant_memory.why          IS '为什么记（≤300 字）';
COMMENT ON COLUMN public.assistant_memory.applies_when IS '什么时候用（≤300 字）';
COMMENT ON COLUMN public.assistant_memory.related_ids  IS '关联的记忆编号，JSON 数组文本，最多 20 个';
COMMIT;
-- 旧数据回填（不调模型）
UPDATE public.assistant_memory SET title = left(content, 20) WHERE title IS NULL;
-- 回滚 SQL（倒序执行；只回滚代码不回滚列是安全的）：
-- ALTER TABLE public.assistant_memory
--   DROP COLUMN IF EXISTS title, DROP COLUMN IF EXISTS summary, DROP COLUMN IF EXISTS why,
--   DROP COLUMN IF EXISTS applies_when, DROP COLUMN IF EXISTS related_ids;
-- ===================== 2026-12-20_memory_consolidation_batch.sql =====================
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
-- ===================== 20261216_q3_system_settings_menu.sql =====================
-- ============================================================
-- 2026-12-16 Q3-1 企业后台「系统设置」菜单入口
-- 对应拍板：20261215-business-direction-board.html Q3
-- 1) 系统(1) 下新增页面 12075 系统设置，落地页 SettingsGateway 转唯一设置壳
--    /agent/settings?scope=tenant；path 用 settings（动态路由 /system/settings），
--    不改用 agent/settings（会与静态 /agent 路由冲突），不复制第二套设置表单。
-- 2) 角色授权：以 12060(agentws:workspace:use) 为载体派生，但只给管理角色/owner/admin
--    （superadmin/platform_admin/admin/tenant_admin，超管角色 1 保留）；成员角色 5 收回。
--    先保证超管(1)有 12060，再给符合条件且持有 12060 的角色授 12075，补齐父节点 1；
--    最后删除非管理角色误持有的 12075（存量库此前派生给 role 5 的行在此收回）。
-- 可重复执行：INSERT ... ON CONFLICT DO UPDATE / NOT EXISTS。
-- 基线与本迁移严格同步：baseline/02_reference.sql 的 Q3_Q9_MENU_START 块、
-- baseline/04_role_menu.sql 的 Q3-1 段；SysMenuStructureTest 校验同步。
-- ============================================================

-- 1) 系统设置入口菜单（核心模块，不进模块开关）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12075, '系统设置', 1, 1, 'settings', 'smartdock/agent/SettingsGateway', '{"scope":"tenant"}', '1', '0', 'C', '0', '0', 'agentws:workspace:use', 'tool', 'core', 103, 1, now(), NULL, NULL, 'Q3-1：后台系统设置入口→/agent/settings?scope=tenant（落地页转唯一设置壳，不复制第二套表单）')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- 2) 角色授权：超管补 12060 -> 符合管理角色条件且持有 12060 的角色补 12075 -> 补父节点 1 -> 收回非管理角色
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12060
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12060)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = 12060);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12075
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12060
  AND (rm.role_id = 1 OR EXISTS (
        SELECT 1 FROM public.sys_role r
        WHERE r.role_id = rm.role_id AND r.del_flag = '0'
          AND r.role_key IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin')))
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12075)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12075)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id = 12075
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id = 12075
  AND r.role_id <> 1
  AND COALESCE(r.role_key, '') NOT IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin');

-- 3) 平台管理员(8)照抄超管(1)授权
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id)
ON CONFLICT DO NOTHING;
-- ===================== 20261216_q4_cost_billing_p0.sql =====================
-- ============================================================
-- 2026-12-16 Q4-1 成本可见性 + 商业化 P0（成本看板默认开 / 充值申请→确认入账 / 钱包状态与对账收紧）
-- 对应基线同步：
--   baseline/01_schema.sql   wallet_payment_order.voucher_no
--   baseline/02_reference.sql  9066 改名改权限 + 12076-12080 权限行
--   baseline/04_role_menu.sql  新权限授权 + 收回租户管理员 9097/11941
-- 全部语句可重复执行。
-- ============================================================

-- ── 1. 充值申请凭证号列 ──
ALTER TABLE public.wallet_payment_order
    ADD COLUMN IF NOT EXISTS voucher_no character varying(64);
COMMENT ON COLUMN public.wallet_payment_order.voucher_no IS
    'Q4-1：充值申请付款凭证号（转账回单号或流水号，最多 64 字）';

-- ── 2. 成本看板页面 9066：改名 + 本人查看权限（默认所有登录角色可见） ──
UPDATE public.sys_menu
   SET menu_name = '用量与成本',
       perms = 'smartdock:usage:view',
       remark = 'Q4-1 成本看板：默认所有登录用户可见；普通成员只看本人，租户管理员看本租户，平台管理员可切租户',
       update_time = CURRENT_TIMESTAMP
 WHERE menu_id = 9066;

-- ── 3. 新权限行（12076-12080）：可重复执行（按 menu_id upsert） ──
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12076, '本人用量与成本', 9066, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:view', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：普通成员查看本人今日/本月概览与按人汇总（仅本人）'),
  (12077, '本租户用量与成本', 9066, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:tenant', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：租户管理员/owner 查看本租户按人汇总与明细/分析'),
  (12078, '平台用量与成本', 9066, 3, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:platform', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：平台管理员按选中租户查看用量与成本'),
  (12079, '充值申请', 9096, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:payment-order:add', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：提交充值申请（金额+凭证，仅创建 PENDING 订单等待确认）'),
  (12080, '充值确认入账', 9096, 3, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:payment-order:confirm', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：仅 owner/平台管理员确认充值订单入账（PENDING→PAID 幂等一次）')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- ── 4. 成本看板默认所有人可见：9066 + 12076 + 祖先链 12071/6/1 给所有有效角色 ──
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (9066), (12076), (12071), (6), (1)) AS m(menu_id)
WHERE r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- ── 5. 租户管理员/owner/平台管理员 + 自定义 admin：本租户查看 12077 + 充值申请 12079 + 充值订单页 9096 ──
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12077), (12079), (9096), (12072), (6), (1)) AS m(menu_id)
WHERE (r.role_id = 1 OR r.role_key IN ('superadmin', 'platform_admin', 'admin', 'tenant_admin'))
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- ── 6. 平台管理员/超管专属：平台跨租户查看 12078 + 充值确认入账 12080 ──
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12078), (12080)) AS m(menu_id)
WHERE (r.role_id = 1 OR r.role_key IN ('superadmin', 'platform_admin'))
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id);

-- ── 7. 商业化 P0-1 收回：除超管(角色 1)与平台管理员(role_key=platform_admin)外，
--      所有角色（含 tenant_admin / admin）收回 9097 钱包充值（直接加余额）与
--      11941 积分订阅与加油包（直接买套餐）──
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id IN (9097, 11941)
  AND r.role_id <> 1
  AND r.role_key <> 'platform_admin';
-- ===================== 20261216_q5_user_invite.sql =====================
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
-- ===================== 20261216_q9_menu_rules.sql =====================
-- ============================================================
-- 2026-12-16 Q9-1 菜单规矩结构重排
-- 对应拍板：20261215-business-direction-board.html Q9（R1/R2/R3 + G1~G5）
-- 与 baseline/02_reference.sql 的 Q3_Q9_MENU_START 块、baseline/04_role_menu.sql 的 Q9-1 段严格同步；
-- SysMenuStructureTest 会按基线标记还原迁移前状态并逐行比对菜单终态、并扫描角色授权语句。
-- 可重复执行：全部为幂等 UPDATE / DELETE / INSERT ... SELECT ... NOT EXISTS。
-- ============================================================

-- 1) 三个系统分组标题：M -> L 真文字分隔；所有子页 parent_id 上移到系统(1)
UPDATE public.sys_menu SET menu_type = 'L', path = '#', component = NULL, query_param = NULL, perms = '',
  visible = '0', status = '0', icon = '#', module_key = 'core', update_time = CURRENT_TIMESTAMP,
  remark = 'Q9-1：侧栏文字分隔（原系统分组标题），不可点不展开；页面直接挂系统(1)并按 order 排在标题后'
WHERE menu_id IN (12070, 2, 9180);
UPDATE public.sys_menu SET parent_id = 1, update_time = CURRENT_TIMESTAMP WHERE parent_id IN (12070, 2, 9180);

-- 2) 删除两个隐藏空目录：108 日志管理 / 12018 引擎与运维（先确认无子节点；角色绑定在 02 与 04 末尾各清一次）
DELETE FROM public.sys_role_menu WHERE menu_id IN (108, 12018);
DELETE FROM public.sys_menu WHERE menu_id IN (108, 12018);

-- 3) 「我的消息」9020 从系统移到任务中心 9000，与「我的待办」并排；其子按钮 9115/11961 留在 9020 下
UPDATE public.sys_menu SET parent_id = 9000, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9020;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9001;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9005;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11970;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9040;

-- 4) 风控三层压平（G3 混类型 + G4 深度）：11910 风控配置转 L 文字分隔，三个页面改挂风控中心 9080
UPDATE public.sys_menu SET menu_type = 'L', path = '#', component = NULL, query_param = NULL, perms = '',
  visible = '0', status = '0', icon = '#', module_key = 'core', update_time = CURRENT_TIMESTAMP,
  remark = 'Q9-1：侧栏文字分隔（原风控配置目录），不可点不展开；规则配置/白名单/内容机检直接挂风控中心(9080)'
WHERE menu_id = 11910;
UPDATE public.sys_menu SET parent_id = 9080, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (9082, 9086, 11911);
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9081;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9085;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11910;
UPDATE public.sys_menu SET order_num = 61, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9082;
UPDATE public.sys_menu SET order_num = 62, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
UPDATE public.sys_menu SET order_num = 63, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;

-- 5) 系统(1) 下直接子项 order 按 10/20/30 分段重排：直接页 1..9；后台管理 L=10 页 11..19；
--    运行监控 L=20 页 21..28；支持与反馈 L=30 页 31..33。同父 order 唯一、页面排在所属分隔之后。
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12075;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12070;
UPDATE public.sys_menu SET order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 100;
UPDATE public.sys_menu SET order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 101;
UPDATE public.sys_menu SET order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 102;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 103;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 104;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 105;
UPDATE public.sys_menu SET order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 106;
UPDATE public.sys_menu SET order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 118;
UPDATE public.sys_menu SET order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 123;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 2;
UPDATE public.sys_menu SET order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE public.sys_menu SET order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE public.sys_menu SET order_num = 23, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE public.sys_menu SET order_num = 24, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE public.sys_menu SET order_num = 25, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE public.sys_menu SET order_num = 26, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE public.sys_menu SET order_num = 27, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE public.sys_menu SET order_num = 28, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9180;
UPDATE public.sys_menu SET order_num = 31, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9150;
UPDATE public.sys_menu SET order_num = 32, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET order_num = 33, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;

-- 6) 全库同父 order 撞号清零（G1）：除上面的可见导航撞号外，既有 F 按钮行也有 4 处重复，一并排成唯一
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1600;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1601;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1602;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1603;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1620;
UPDATE public.sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1621;
UPDATE public.sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1622;
UPDATE public.sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1623;
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9097;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9098;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9099;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9105;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9145;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11901;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11971;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11972;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11973;
UPDATE public.sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11974;
UPDATE public.sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11975;
UPDATE public.sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11976;
UPDATE public.sys_menu SET order_num = 9, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11977;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11978;
UPDATE public.sys_menu SET order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11983;
UPDATE public.sys_menu SET order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11984;
UPDATE public.sys_menu SET order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11985;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12015;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12016;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12017;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11990;
UPDATE public.sys_menu SET order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11991;
UPDATE public.sys_menu SET order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11982;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11987;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11988;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11993;
UPDATE public.sys_menu SET order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11994;
UPDATE public.sys_menu SET order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11995;
UPDATE public.sys_menu SET order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11992;

-- 7) G5 隐藏页面入口注释（Q9-1 最小正确：能确认真实入口的补在 remark；107 无界面入口登记在测试真隐藏清单）
UPDATE public.sys_menu SET remark = '/system/role；入口菜单=101（角色管理→分配用户）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;
UPDATE public.sys_menu SET remark = '/system/user；入口菜单=100（用户管理→分配角色）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET remark = '/system/oss；入口菜单=118（文件管理→文件配置）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET remark = '钱包账变流水审计；入口菜单=9067（账户与账单→钱包流水页签）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET remark = '只允许超管、租户管理员或当前任务发布人执行；服务端二次校验并记录审计；入口菜单=9067（账户与账单→充值订单页签）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
UPDATE public.sys_menu SET remark = 'L3/L4 可逆安全处置；入口菜单=9081（风控大盘→自动处置）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET remark = '助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11936;
UPDATE public.sys_menu SET remark = '转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）；入口菜单=11927（管理→文档转换）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11997;
UPDATE public.sys_menu SET remark = '通知公告菜单（Q9-1 G5 遗留：无界面入口，仅直链 /system/notice；待 Q9-3 补入口或显性化）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;

-- ============================================================
-- 8) 角色授权复核（与 baseline/04_role_menu.sql 的 Q9-1 段同步）
-- 1) 删除空目录 108/12018 遗留绑定；
-- 2) 9020 移到任务中心 9000：持有 9020 的角色补 9000；
-- 3) 三个 L 文字分隔（12070/2/9180）与 11910 只授给「该组至少有 1 个页面」的角色，避免空标题；
-- 4) 风控页面挂回 9080：持有子页的角色补 9080，11910 文字分隔按页面派生；
-- 5) 系统(1) 下直接页面/分隔/新入口全部补父节点 1。
-- ============================================================
DELETE FROM public.sys_role_menu WHERE menu_id IN (108, 12018);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9000
FROM public.sys_role_menu rm
WHERE rm.menu_id = 9020
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9000)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9000)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12070
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12070)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12070)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 2
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (500, 501, 109, 12010, 113, 117, 12001, 120)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 2)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 2)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9180
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9150, 9160, 9170)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9180)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9180)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11910
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9082, 9086, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11910)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11910)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9080
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9081, 9082, 9085, 9086, 9007, 9091, 11900, 11910, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9080)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9080)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12075, 12070, 2, 9180, 100, 101, 102, 103, 104, 105, 106, 107, 118, 123, 130, 131, 133, 500, 501, 109, 113, 117, 120, 12010, 12001, 9150, 9160, 9170)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;

-- 9) 平台管理员角色（8）照抄超管（1）此刻的全部授权，必须放在 Q3/Q9 补链之后
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id)
ON CONFLICT DO NOTHING;
-- ===================== 20261219_subagent_search.sql =====================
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
-- ===================== 20261219_subagent_search_followup.sql =====================
-- 2026-12-19 子智能体 + 联网搜索（WP-A 数据地基）followup：保留期清理索引 + 默认租户内置种子兜底
--
-- 背景（2026-12-19 数据边界审查 P2）：
--   1) 三张表保留 90 天，清理 SQL 都不带租户谓词（或只有 create_time 谓词），现有索引前导列是
--      tenant_id / query_hash，清理路径命中不了、只能顺序扫描。本迁移补 3 个清理专用索引
--      （与 baseline/01_schema.sql 同步）：
--        assistant_subagent_run   清理条件 WHERE COALESCE(ended_at, update_time, create_time) < cutoff
--          -> 表达式索引 idx_asst_subagent_run_cleanup ((COALESCE(ended_at, update_time, create_time)))
--        assistant_subagent_event 清理条件 WHERE create_time < cutoff
--          -> idx_asst_subagent_event_create_time (create_time)
--        assistant_web_search_log 清理条件 WHERE create_time < cutoff
--          -> idx_asst_web_search_log_create_time (create_time)
--   2) 旧迁移 20261219_subagent_search.sql 只给当时存量的 sys_tenant 插内置定义；只装新 baseline
--      未跑旧迁移 seed 的库（或默认租户内置定义缺失）需要兜底：本迁移幂等补默认租户 000000 的
--      general-purpose / explore 两个内置定义（与 baseline/03_identity.sql 同步）。
--
-- 可重复执行：索引 CREATE INDEX IF NOT EXISTS；种子 NOT EXISTS + ON CONFLICT DO NOTHING。
-- 不改旧迁移 20261219_subagent_search.sql 历史内容，也不修改/删除任何存量行（已有内置定义不覆盖）。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读）：
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public'
--      AND indexname IN ('idx_asst_subagent_run_cleanup', 'idx_asst_subagent_event_create_time',
--                        'idx_asst_web_search_log_create_time');
--   SELECT tenant_id, slug, builtin FROM public.assistant_subagent_def
--    WHERE tenant_id = '000000' AND slug IN ('general-purpose', 'explore');
-- 预期：新索引已存在则跳过；默认租户种子已存在 2 行则跳过，缺哪条补哪条。
--
-- 锁影响：CREATE INDEX 以 SHARE 锁阻塞三张表写入直到建完（非 CONCURRENTLY，保持与仓库其他迁移一致且
--   可在事务内执行）；三张表为本批新表，存量数据量通常很小（毫秒~秒级）。若存量库数据量较大，
--   建议低峰窗口执行。种子为按默认租户的两条小 INSERT ... SELECT，无锁风险。
--
-- 回滚（仅删本迁移新增对象；本批不执行）：
--   DROP INDEX IF EXISTS public.idx_asst_subagent_run_cleanup;
--   DROP INDEX IF EXISTS public.idx_asst_subagent_event_create_time;
--   DROP INDEX IF EXISTS public.idx_asst_web_search_log_create_time;
--   -- 种子为内置定义，默认保留；确认要回到无内置定义状态时再删：
--   DELETE FROM public.assistant_subagent_def
--    WHERE tenant_id = '000000' AND builtin = '1' AND slug IN ('general-purpose', 'explore');

BEGIN;

-- 1. 保留期清理专用索引（与 baseline/01_schema.sql 同步）
CREATE INDEX IF NOT EXISTS idx_asst_subagent_run_cleanup
    ON public.assistant_subagent_run USING btree ((COALESCE(ended_at, update_time, create_time)));
CREATE INDEX IF NOT EXISTS idx_asst_subagent_event_create_time
    ON public.assistant_subagent_event USING btree (create_time);
CREATE INDEX IF NOT EXISTS idx_asst_web_search_log_create_time
    ON public.assistant_web_search_log USING btree (create_time);

-- 2. 默认租户 000000 内置子智能体定义兜底（与 baseline/03_identity.sql 同步；已存在则跳过）
--    id 同旧迁移确定性计算：md5('smartdock:subagent-def:' || tenant_id || ':' || slug) 前 15 位 hex 转 60 位正整数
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
WHERE t.tenant_id = '000000'
  AND COALESCE(t.del_flag, '0') = '0'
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
WHERE t.tenant_id = '000000'
  AND COALESCE(t.del_flag, '0') = '0'
  AND NOT EXISTS (SELECT 1 FROM public.assistant_subagent_def d
                  WHERE d.tenant_id = t.tenant_id AND d.slug = 'explore' AND d.del_flag = '0')
ON CONFLICT DO NOTHING;

COMMIT;
-- ===================== 20261220_folder_workspace.sql =====================
-- 2026-12-20 项目工作区（处理文件）阶段 1：assistant_folder 新表 + assistant_conversation.folder_id + 旧文件夹任务回填
--
-- 背景（契约 20261219-folder-workspace-contract.md v1.1；Q3-3 / Q4-2 / Q5-2 / Q7-1 后端模型）：
--   现「文件夹任务」只是一条 assistant_conversation 行（folder_task='1'、title=文件夹名），没有独立项目实体，
--   同一项目无法挂多条任务共享同一批文件。本迁移新增项目表 assistant_folder，给会话加 folder_id 挂到项目，
--   并把未逻辑删除（del_flag='0'）的旧 folder_task='1' 会话零搬迁回填为项目行 + 挂接：
--     - workspace_key = 旧会话 thread_id（磁盘目录 s/<租户>/<用户>/<工作区键> 不动，一个文件都不搬）；
--     - 回填项目 id 复用旧会话 id，name 取会话 title（空白回退「未命名项目」并截断 60 字）；
--     - is_pinned 沿用会话置顶；is_archived 由会话 status='ARCHIVED' 映射；
--     - 新项目 icon 默认 NULL = 默认文件夹图标（旧行无需回填）；
--     - 软删旧会话（del_flag='1'）不建项目、不挂接，保持原样（folder_id IS NULL）。
--   前置：2026-12-18_folder_task.sql 已执行（assistant_conversation 已有 folder_task 列；新基线已包含）。
--
-- 覆盖清单（与 baseline/01_schema.sql、deploy/sql/initdb/01_schema.sql、08_migrations.sql 同步）：
--   assistant_folder 新表（id/tenant_id/user_id/name/workspace_key/is_pinned/is_archived/icon + 审计列 + del_flag）
--     + 主键 assistant_folder_pk (id)
--     + 唯一索引 uk_asst_folder_workspace (tenant_id, user_id, workspace_key)
--     + 列表索引 idx_asst_folder_list (tenant_id, user_id, is_archived, is_pinned DESC, update_time DESC)
--   assistant_conversation.folder_id bigint NULL（所属项目；NULL=普通任务；本批不建外键）
--     + 索引 idx_asst_conv_folder (tenant_id, user_id, folder_id, last_message_time DESC, id DESC)
--   assistant_conversation.folder_task 列注释同步为「项目任务标记：1=项目里的任务（挂了项目的都算），0=普通会话」
--   旧数据回填（仅 folder_task='1' AND folder_id IS NULL 的旧会话；可重复执行）
--
-- 可重复执行说明：
--   CREATE TABLE / ADD COLUMN / CREATE [UNIQUE] INDEX 均带 IF NOT EXISTS；主键按 pg_constraint 判存在；
--   COMMENT ON 幂等；回填 INSERT 用 ON CONFLICT (tenant_id, user_id, workspace_key) DO NOTHING，
--   UPDATE 只改 folder_id IS NULL 的行。重复执行不新增项目行、不重复改 folder_id，不修改其它存量行。
--   不写破坏性删表删列语句，不建外键，不碰 dcs_*，不新增菜单/权限串。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   -- 1) 新对象应尚不存在（旧库：表 NULL、列 0 行；已升级库重复执行：表已存在、列 1 行，属正常幂等）
--   SELECT to_regclass('public.assistant_folder') AS assistant_folder_tbl;
--   SELECT column_name, data_type, is_nullable FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_conversation' AND column_name = 'folder_id';
--   -- 2) 旧文件夹任务会话总数（含软删行；实际回填条数 = 本数 - 软删行数，见 2b）
--   SELECT count(*) AS old_folder_task_rows
--     FROM public.assistant_conversation
--    WHERE folder_task = '1';
--   -- 2b) 软删的旧文件夹任务会话（folder_task='1' AND del_flag='1'；不回填，仅统计核对）
--   SELECT count(*) AS deleted_folder_task_rows
--     FROM public.assistant_conversation
--    WHERE folder_task = '1' AND del_flag = '1';
--   说明：回填只处理 del_flag='0' 的旧会话（预期新增项目行数 = old_folder_task_rows - deleted_folder_task_rows）；
--   软删旧会话保持 folder_id IS NULL，不新建项目、不挂接。
--   -- 3) 同一 (tenant_id, user_id, thread_id) 重复旧会话（应为 0 行；uk_asst_conv_thread 已保证）
--   SELECT tenant_id, user_id, thread_id, count(*) AS cnt
--     FROM public.assistant_conversation
--    WHERE folder_task = '1'
--    GROUP BY tenant_id, user_id, thread_id
--   HAVING count(*) > 1;
--   -- 4) 旧会话 id 与拟回填项目 id 冲突检查（仅表已存在时执行；预期 0 行）
--   -- SELECT c.id FROM public.assistant_conversation c
--   --  JOIN public.assistant_folder f ON f.id = c.id
--   -- WHERE c.folder_task = '1' AND c.folder_id IS NULL;
--
-- 执行后复核（只读；输出应为预期值）：
--   -- 1) 未软删旧会话（del_flag='0'）全部挂上项目；软删旧会话（del_flag='1'）不参与回填、保持未挂接；无孤儿（预期 0）
--   SELECT count(*) FILTER (WHERE folder_task = '1' AND del_flag = '0') AS active_folder_task_rows,
--          count(*) FILTER (WHERE folder_task = '1' AND del_flag = '0' AND folder_id IS NOT NULL) AS linked_rows,
--          count(*) FILTER (WHERE folder_task = '1' AND del_flag = '0' AND folder_id IS NULL) AS unlinked_rows,
--          count(*) FILTER (WHERE folder_task = '1' AND del_flag = '1') AS deleted_folder_task_rows,
--          count(*) FILTER (WHERE folder_task = '1' AND del_flag = '1' AND folder_id IS NOT NULL) AS linked_deleted_rows
--     FROM public.assistant_conversation;
--   SELECT count(*) AS orphan_folder_id
--     FROM public.assistant_conversation c
--     LEFT JOIN public.assistant_folder f ON f.id = c.folder_id
--    WHERE c.del_flag = '0' AND c.folder_id IS NOT NULL AND f.id IS NULL;
--   -- 2) 回填项目与旧会话一一对应（映射不符预期 0 行；只数未删行，迁移刚执行完、尚无新项目数据时跑）
--   SELECT count(*) AS mismatch_rows
--     FROM public.assistant_conversation c
--     JOIN public.assistant_folder f ON f.id = c.folder_id
--    WHERE c.folder_task = '1'
--      AND c.del_flag = '0'
--      AND (f.tenant_id <> c.tenant_id OR f.user_id <> c.user_id
--           OR f.workspace_key <> c.thread_id OR f.id <> c.id);
--   -- 3) 索引/主键/表注释存在性
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public'
--      AND indexname IN ('uk_asst_folder_workspace', 'idx_asst_folder_list', 'idx_asst_conv_folder')
--    ORDER BY indexname;
--   SELECT conname FROM pg_constraint
--    WHERE conname = 'assistant_folder_pk' AND conrelid = 'public.assistant_folder'::regclass;
--   -- 4) 重复执行验证：连跑两次，第二次回填应无 INSERT / UPDATE 行，count(*) 不变。
--
-- 锁影响：新增空表与其索引、ADD COLUMN folder_id（无 DEFAULT，PG 11+ 元数据操作不重写表）均为毫秒级；
--   回填 INSERT/UPDATE 只涉及 folder_task='1' 且 folder_id IS NULL 的行，行级锁；若存量库此类旧会话量很大，
--   建议低峰窗口执行（UPDATE 期间会持有行锁至事务提交）。无长耗时整表重写操作。
--
-- 回滚（D4：零搬迁，不搬文件、不删文件；本迁移默认不执行，新表/新列可保留，旧代码只看 folder_task）：
--   BEGIN;
--   UPDATE public.assistant_conversation c
--      SET folder_id = NULL
--     FROM public.assistant_folder f
--    WHERE c.folder_id = f.id
--      AND c.folder_task = '1'
--      AND c.id = f.id
--      AND f.workspace_key = c.thread_id;
--   DELETE FROM public.assistant_folder f
--    WHERE EXISTS (SELECT 1 FROM public.assistant_conversation c
--                   WHERE c.id = f.id AND c.folder_task = '1'
--                     AND c.thread_id = f.workspace_key AND c.folder_id IS NULL)
--      AND NOT EXISTS (SELECT 1 FROM public.assistant_conversation c2 WHERE c2.folder_id = f.id);
--   COMMIT;
--   上述步骤仅清除本迁移回填的项目行与会话挂接（回填项目 id = 旧会话 id），不触碰文件目录与其它业务数据。
--   如必须移除结构性对象（确认无新项目数据且已停新版后端后，由 DBA 手工处理）：移除索引
--   uk_asst_folder_workspace / idx_asst_folder_list / idx_asst_conv_folder、移除列
--   assistant_conversation.folder_id、移除表 assistant_folder（先清空新增数据）。

BEGIN;

-- 1. 项目表（同一项目下多条任务共享同一批文件；workspace_key 为磁盘共享目录名）
CREATE TABLE IF NOT EXISTS public.assistant_folder (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    name character varying(60) NOT NULL,
    workspace_key character varying(128) NOT NULL,
    is_pinned character(1) DEFAULT '0'::bpchar NOT NULL,
    is_archived character(1) DEFAULT '0'::bpchar NOT NULL,
    icon character varying(64),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_folder_pk'
          AND conrelid = 'public.assistant_folder'::regclass
    ) THEN
        ALTER TABLE public.assistant_folder
            ADD CONSTRAINT assistant_folder_pk PRIMARY KEY (id);
    END IF;
END $$;

-- 2. 旧库兜底补 icon 列（新库建表已带；重复执行 no-op；默认 NULL = 文件夹图标，旧行无需回填）
ALTER TABLE public.assistant_folder
    ADD COLUMN IF NOT EXISTS icon character varying(64);

-- 3. 会话挂项目列（NULL = 普通任务；不建外键，应用层校验归属）
ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS folder_id bigint;

-- 4. 索引（存在性判断由索引名 IF NOT EXISTS 保证）
CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_folder_workspace
    ON public.assistant_folder USING btree (tenant_id, user_id, workspace_key);
CREATE INDEX IF NOT EXISTS idx_asst_folder_list
    ON public.assistant_folder USING btree (tenant_id, user_id, is_archived, is_pinned DESC, update_time DESC);
CREATE INDEX IF NOT EXISTS idx_asst_conv_folder
    ON public.assistant_conversation USING btree (tenant_id, user_id, folder_id, last_message_time DESC, id DESC);

-- 5. 旧数据回填（D4 零搬迁）：
--    每个 folder_task='1'、未逻辑删除（del_flag='0'）且尚未挂项目的旧会话建一条项目行（id=会话 id，workspace_key=thread_id），
--    再把会话 folder_id 指过去。ON CONFLICT DO NOTHING + WHERE folder_id IS NULL 保证可重复执行；
--    软删旧会话（del_flag='1'）跳过不建项目、不挂接。
INSERT INTO public.assistant_folder
    (id, tenant_id, user_id, name, workspace_key, is_pinned, is_archived, icon,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
SELECT c.id,
       c.tenant_id,
       c.user_id,
       left(coalesce(nullif(trim(c.title), ''), '未命名项目'), 60),
       c.thread_id,
       CASE WHEN c.is_pinned = '1' THEN '1' ELSE '0' END,
       CASE WHEN c.status = 'ARCHIVED' THEN '1' ELSE '0' END,
       NULL,
       c.create_dept,
       c.create_by,
       c.create_time,
       c.update_by,
       c.update_time,
       '0'
  FROM public.assistant_conversation c
 WHERE c.folder_task = '1'
   AND c.del_flag = '0'
   AND c.folder_id IS NULL
ON CONFLICT (tenant_id, user_id, workspace_key) DO NOTHING;

UPDATE public.assistant_conversation c
   SET folder_id = f.id
  FROM public.assistant_folder f
 WHERE c.folder_task = '1'
   AND c.del_flag = '0'
   AND c.folder_id IS NULL
   AND f.tenant_id = c.tenant_id
   AND f.user_id = c.user_id
   AND f.workspace_key = c.thread_id
   AND f.del_flag = '0';

-- 6. 注释（中文；重复执行幂等）
COMMENT ON TABLE public.assistant_folder IS '项目（文件工作区）：同一项目下多条任务共享同一批文件；软归档不物理删；回填旧文件夹任务时 id 复用会话 id、workspace_key=旧 thread_id';
COMMENT ON COLUMN public.assistant_folder.id IS '项目 id（雪花；回填旧文件夹任务时复用对应会话 id）';
COMMENT ON COLUMN public.assistant_folder.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_folder.user_id IS '归属用户 id（归属校验用）';
COMMENT ON COLUMN public.assistant_folder.name IS '项目名称（1–60 字；允许重名，前端提醒不阻断）';
COMMENT ON COLUMN public.assistant_folder.workspace_key IS '工作区键（磁盘共享目录名）：旧数据=旧会话 thread_id，新项目=第一条任务 thread_id；租户+用户内唯一';
COMMENT ON COLUMN public.assistant_folder.is_pinned IS '置顶标记：1=置顶，0=否';
COMMENT ON COLUMN public.assistant_folder.is_archived IS '软归档标记：1=已归档（从活跃项目树隐藏，只读回放不丢文件），0=否';
COMMENT ON COLUMN public.assistant_folder.icon IS '项目图标：Unicode emoji 字符或 lucide:<name>；NULL=默认文件夹图标';
COMMENT ON COLUMN public.assistant_folder.create_dept IS '可空；审计列：新建项目走手写 INSERT 不填，旧数据回填时沿用旧会话行的值';
COMMENT ON COLUMN public.assistant_folder.create_by IS '可空；审计列：新建项目走手写 INSERT 不填，旧数据回填时沿用旧会话行的值';
COMMENT ON COLUMN public.assistant_folder.create_time IS '默认 CURRENT_TIMESTAMP；自定义 SQL 写入';
COMMENT ON COLUMN public.assistant_folder.update_by IS '可空；审计列：新建项目走手写 INSERT 不填，旧数据回填时沿用旧会话行的值';
COMMENT ON COLUMN public.assistant_folder.update_time IS '默认 CURRENT_TIMESTAMP；自定义 SQL 写入；项目列表排序用';
COMMENT ON COLUMN public.assistant_folder.del_flag IS '逻辑删除标记：0=正常，1=已删除（本批不提供硬删接口）';
COMMENT ON COLUMN public.assistant_conversation.folder_id IS '所属项目 id（assistant_folder.id）；NULL=普通任务；本项目任务 folder_task=1 且由回填迁移挂接';
COMMENT ON COLUMN public.assistant_conversation.folder_task IS '项目任务标记：1=项目里的任务（挂了项目的都算），0=普通会话';

COMMIT;
-- ===================== 20261221_expert_autoread.sql =====================
-- 2026-12-21 专家模式一期 DDL：专家卡扩展列 + 会话专家关联 + 审核日志表 + 审核权限点
--
-- 覆盖清单（与 baseline/01_schema.sql、02_reference.sql、03_identity.sql、04_role_menu.sql 同步）：
--   assistant_subagent_def 新增 11 列（publish_status IS NULL = 纯派活子智能体，不进专家卡）：
--     category            varchar(32)  分类
--     tags                jsonb NOT NULL DEFAULT '[]'::jsonb  标签数组
--     quick_prompts       jsonb NOT NULL DEFAULT '[]'::jsonb  示例问法数组
--     publish_status      varchar(16)  发布状态；NULL=纯派活子智能体，不进专家卡
--                         （取值 draft / pending / shared / rejected / disabled）
--     owner_id            bigint       归属用户
--     source_kind         varchar(16) NOT NULL DEFAULT 'manual'  manual / builtin
--     version             int NOT NULL DEFAULT 1 展示版本（不是乐观锁）
--     published_snapshot  jsonb        审核通过时冻结的只读快照（固定字段集，不含凭据）
--     snapshot_sha256     varchar(64)  快照规范 JSON 的 sha256
--     lock_version        int NOT NULL DEFAULT 0 乐观锁
--     published_at        timestamp without time zone  发布时间（与全库业务时间列、实体 LocalDateTime 同口径）
--     + 索引 idx_asst_subagent_def_publish (tenant_id, publish_status, del_flag)
--     + 索引 idx_asst_subagent_def_owner   (tenant_id, owner_id)
--     + 存量内置行回填：builtin='1' 的行 source_kind 置 'builtin'（幂等 UPDATE，
--       WHERE builtin = '1' AND source_kind IS DISTINCT FROM 'builtin'）
--   assistant_conversation 新增 1 列：
--     expert_id bigint（可空）这场会话用的专家（根会话专家模式）；只在建会话时写，历史会话不回填
--     + 索引 idx_asst_conv_expert (tenant_id, expert_id)
--   assistant_expert_review 新表（只追加审核/启停日志；雪花 id 由应用生成，不由 DB 生成）
--     + 主键 assistant_expert_review_pk (id)
--     + 索引 idx_asst_expert_review_expert      (tenant_id, expert_id)
--     + 索引 idx_asst_expert_review_tenant_time (tenant_id, create_time)
--   sys_menu 12083「专家审核」F 权限点（parent=11927 管理，order=12，排在 12082 之后，
--     perms=smartdock:assistant:expert:review）
--   sys_menu 12083 角色授权（与 12082 同口径）：
--     + 超管 role_id=1 显式授权
--     + tenant_admin 且持有 11927（管理）的角色派生授权
--     + platform_admin 授权
--   sys_tenant_package.menu_ids 补链：含 11927 的套餐补 12083
--
-- 可重复执行：ADD COLUMN / CREATE TABLE / CREATE INDEX 均带 IF NOT EXISTS；主键按 pg_constraint 判存在；
--   COMMENT ON 幂等；权限点 INSERT ... ON CONFLICT (menu_id) DO NOTHING；
--   回填 UPDATE 带 IS DISTINCT FROM 谓词；角色授权与套餐补链均 WHERE NOT EXISTS / ON CONFLICT DO NOTHING。
--   不删除/不改名/不改既有列类型，不建外键；除把 builtin='1' 行的 source_kind 回填为 'builtin' 外
--   不改存量行业务字段值。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   -- 1) 新列/新表/索引应尚不存在（已升级库：列已存在、表存在，属正常幂等）
--   SELECT column_name FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_subagent_def'
--      AND column_name IN ('category','tags','quick_prompts','publish_status','owner_id',
--                          'source_kind','version','published_snapshot','snapshot_sha256',
--                          'lock_version','published_at');
--   SELECT column_name FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_conversation'
--      AND column_name = 'expert_id';
--   SELECT to_regclass('public.assistant_expert_review') AS assistant_expert_review_tbl;
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public'
--      AND indexname IN ('idx_asst_subagent_def_publish','idx_asst_subagent_def_owner',
--                        'idx_asst_conv_expert','idx_asst_expert_review_expert',
--                        'idx_asst_expert_review_tenant_time');
--   -- 2) 权限点 menu_id 12083 应不存在
--   SELECT menu_id, menu_name, parent_id, perms FROM public.sys_menu WHERE menu_id = 12083;
--   -- 3) 既有子智能体定义行（本迁移只回填 source_kind，其余业务列不动；新增列生效后这些行
--   --    publish_status 仍为 NULL，不进专家卡）
--   SELECT builtin, count(*) AS subagent_def_rows
--     FROM public.assistant_subagent_def GROUP BY builtin;
--   -- 4) 执行后复核新增列在存量行上的取值（预期 publish_status 全为 NULL / tags、quick_prompts 为 '[]' /
--   --    source_kind：builtin='1' 行为 'builtin'、其余为 'manual' / version=1 / lock_version=0）
--   SELECT builtin, publish_status, source_kind, version, lock_version, count(*)
--     FROM public.assistant_subagent_def
--    GROUP BY builtin, publish_status, source_kind, version, lock_version;
--
-- 锁影响：带常量默认值的 ADD COLUMN（PostgreSQL 11+ 元数据操作，不重写表）本身毫秒级；新表为空、建表毫秒级。
--   但整份迁移在一个事务里：ALTER TABLE ... ADD COLUMN 取的是 ACCESS EXCLUSIVE 锁并持有到 COMMIT，
--   所以从第一条 ALTER 起到 COMMIT 为止，assistant_subagent_def 与 assistant_conversation 两张表的读写都会排队
--   （不只是建索引那一下）。assistant_subagent_def 行数很少；assistant_conversation 若存量大，请在低峰窗口执行，
--   或把本文件拆成「加列」「建索引」两段分两次执行（CREATE INDEX CONCURRENTLY 不能写在事务块里）。
--   仅一条按 builtin='1' 的 UPDATE 回填 source_kind（行数很少，行级锁），无长事务。
--   事务开头 SET LOCAL lock_timeout = '3s'（与 memory_* 迁移同口径）：等锁超过 3 秒直接失败，不会让这两张表的
--   后续读写一直排队；失败了先确认没有长事务占着表，再重跑（本文件可重复执行）。
--
-- 回滚（仅删本迁移新增对象；本批不执行。删列会丢失专家模式配置/发布快照数据，确认不需要后再删；
--   source_kind 回填随列删除自动消失，无需单独撤销）：
--   DELETE FROM public.sys_role_menu WHERE menu_id = 12083;
--   DELETE FROM public.sys_menu WHERE menu_id = 12083;
--   说明：sys_tenant_package.menu_ids 里补链的 '12083' 在菜单删除后不再生效，可保留；
--   如需彻底清理，按需另执行将该套餐 menu_ids 中的 '12083' 去掉（非必须）。
--   DROP INDEX IF EXISTS public.idx_asst_expert_review_tenant_time;
--   DROP INDEX IF EXISTS public.idx_asst_expert_review_expert;
--   DROP TABLE IF EXISTS public.assistant_expert_review;
--   DROP INDEX IF EXISTS public.idx_asst_conv_expert;
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS expert_id;
--   DROP INDEX IF EXISTS public.idx_asst_subagent_def_owner;
--   DROP INDEX IF EXISTS public.idx_asst_subagent_def_publish;
--   ALTER TABLE public.assistant_subagent_def
--       DROP COLUMN IF EXISTS published_at,
--       DROP COLUMN IF EXISTS lock_version,
--       DROP COLUMN IF EXISTS snapshot_sha256,
--       DROP COLUMN IF EXISTS published_snapshot,
--       DROP COLUMN IF EXISTS version,
--       DROP COLUMN IF EXISTS source_kind,
--       DROP COLUMN IF EXISTS owner_id,
--       DROP COLUMN IF EXISTS publish_status,
--       DROP COLUMN IF EXISTS quick_prompts,
--       DROP COLUMN IF EXISTS tags,
--       DROP COLUMN IF EXISTS category;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. assistant_subagent_def 增 11 列（publish_status 可空=纯派活不进专家卡；
--    source_kind / version / lock_version 非空带默认值，应用层不再判空）
ALTER TABLE public.assistant_subagent_def
    ADD COLUMN IF NOT EXISTS category character varying(32),
    ADD COLUMN IF NOT EXISTS tags jsonb DEFAULT '[]'::jsonb NOT NULL,
    ADD COLUMN IF NOT EXISTS quick_prompts jsonb DEFAULT '[]'::jsonb NOT NULL,
    ADD COLUMN IF NOT EXISTS publish_status character varying(16),
    ADD COLUMN IF NOT EXISTS owner_id bigint,
    ADD COLUMN IF NOT EXISTS source_kind character varying(16) DEFAULT 'manual'::character varying NOT NULL,
    ADD COLUMN IF NOT EXISTS version integer DEFAULT 1 NOT NULL,
    ADD COLUMN IF NOT EXISTS published_snapshot jsonb,
    ADD COLUMN IF NOT EXISTS snapshot_sha256 character varying(64),
    ADD COLUMN IF NOT EXISTS lock_version integer DEFAULT 0 NOT NULL,
    ADD COLUMN IF NOT EXISTS published_at timestamp without time zone;

-- 2. 存量内置行回填 source_kind='builtin'（放在加列之后、建索引之前；幂等：IS DISTINCT FROM 不命中已回填行）
UPDATE public.assistant_subagent_def
SET source_kind = 'builtin'
WHERE builtin = '1' AND source_kind IS DISTINCT FROM 'builtin';

-- 3. assistant_conversation 增 expert_id（根会话专家模式；只在建会话时写入，历史会话不回填）
ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS expert_id bigint;

-- 4. 专家审核/启停日志表（只追加；id 雪花由应用生成，不由 DB 生成）
CREATE TABLE IF NOT EXISTS public.assistant_expert_review (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    expert_id bigint NOT NULL,
    action character varying(16) NOT NULL,
    reason character varying(500),
    operator_id bigint,
    snapshot_sha256 character varying(64),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'assistant_expert_review_pk'
          AND conrelid = 'public.assistant_expert_review'::regclass
    ) THEN
        ALTER TABLE public.assistant_expert_review
            ADD CONSTRAINT assistant_expert_review_pk PRIMARY KEY (id);
    END IF;
END $$;

-- 5. 索引
CREATE INDEX IF NOT EXISTS idx_asst_subagent_def_publish
    ON public.assistant_subagent_def USING btree (tenant_id, publish_status, del_flag);
CREATE INDEX IF NOT EXISTS idx_asst_subagent_def_owner
    ON public.assistant_subagent_def USING btree (tenant_id, owner_id);
CREATE INDEX IF NOT EXISTS idx_asst_conv_expert
    ON public.assistant_conversation USING btree (tenant_id, expert_id);
CREATE INDEX IF NOT EXISTS idx_asst_expert_review_expert
    ON public.assistant_expert_review USING btree (tenant_id, expert_id);
CREATE INDEX IF NOT EXISTS idx_asst_expert_review_tenant_time
    ON public.assistant_expert_review USING btree (tenant_id, create_time);

-- 6. 中文注释（重复执行幂等）。表注释与 builtin 列注释顺带改写：同一张表从本批起也承载专家行，
--    旧注释「内置 2 个」「只允许改模型配置、推理档、启用状态」只对纯派活子智能体行成立
COMMENT ON TABLE public.assistant_subagent_def IS '子智能体定义（租户级）：纯派活子智能体行（publish_status IS NULL：内置 2 个 + 管理员自建）与专家行（publish_status 非 NULL：3 个预置 + 管理员自建，2026-12-21 专家模式一期）；逻辑删 del_flag=1';
COMMENT ON COLUMN public.assistant_subagent_def.builtin IS '1=内置。纯派活子智能体行：不可删、不可改 slug，只允许改模型配置、推理档、启用状态；专家行（预置专家）：不可删、不可改 slug，其余字段仅管理员可改';
COMMENT ON COLUMN public.assistant_subagent_def.category IS '分类（如 法务合规/办公效率/行政人事；NULL=未分类）';
COMMENT ON COLUMN public.assistant_subagent_def.tags IS '标签数组（jsonb；专家卡展示/筛选用）';
COMMENT ON COLUMN public.assistant_subagent_def.quick_prompts IS '示例问法数组（jsonb；专家卡快捷提问）';
COMMENT ON COLUMN public.assistant_subagent_def.publish_status IS '发布状态：draft/pending/shared/rejected/disabled；NULL=纯派活子智能体，不进专家卡';
COMMENT ON COLUMN public.assistant_subagent_def.owner_id IS '归属用户 id（谁建的专家；审核与编辑按归属校验）';
COMMENT ON COLUMN public.assistant_subagent_def.source_kind IS '定义来源：manual=用户自建，builtin=系统内置';
COMMENT ON COLUMN public.assistant_subagent_def.version IS '展示版本号（不是乐观锁；审核通过发布时递增）';
COMMENT ON COLUMN public.assistant_subagent_def.published_snapshot IS '审核通过时冻结的只读快照（固定字段集，不含凭据）；专家卡/会话按快照执行';
COMMENT ON COLUMN public.assistant_subagent_def.snapshot_sha256 IS '快照规范 JSON 的 SHA-256（防篡改/变更比对）';
COMMENT ON COLUMN public.assistant_subagent_def.lock_version IS '乐观锁版本号（更新时 CAS 递增）';
COMMENT ON COLUMN public.assistant_subagent_def.published_at IS '最近一次审核通过（发布）时间';
COMMENT ON COLUMN public.assistant_conversation.expert_id IS '这场会话使用的专家（根会话专家模式）；只在建会话时写入，历史会话不回填';
COMMENT ON TABLE public.assistant_expert_review IS '专家审核/启停日志（只追加）：记录提交/通过/驳回/撤回/启用/停用动作及操作人与快照哈希（快照哈希仅「通过」一行有值）';
COMMENT ON COLUMN public.assistant_expert_review.id IS '日志 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_review.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_review.expert_id IS '专家 id（对应 assistant_subagent_def.id）';
COMMENT ON COLUMN public.assistant_expert_review.action IS '动作：submit 提交审核 / approve 通过 / reject 驳回 / withdraw 撤回 / enable 启用 / disable 停用';
COMMENT ON COLUMN public.assistant_expert_review.reason IS '原因/驳回说明（≤500 字）';
COMMENT ON COLUMN public.assistant_expert_review.operator_id IS '操作人用户 id';
COMMENT ON COLUMN public.assistant_expert_review.snapshot_sha256 IS '审核通过时被冻结那份快照的 SHA-256（对应 assistant_subagent_def.snapshot_sha256）；仅「通过」写，驳回与其余动作为空';
COMMENT ON COLUMN public.assistant_expert_review.create_time IS '动作发生时间（只追加，不更新）';

-- 7. 权限点 12083「专家审核」（与 baseline/02_reference.sql 同步）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12083, '专家审核', 11927, 12, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:expert:review', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-21：专家模式一期审核权限（专家提交/通过/驳回/停用）')
ON CONFLICT (menu_id) DO NOTHING;

-- 8. 角色授权（与 12082 同口径；与 baseline/04_role_menu.sql 同步）
--    超管显式保留；持有 11927（管理）的租户管理员角色派生；平台管理员单独授权。
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12083
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = 12083)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = 12083);

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12083)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = 11927)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (12083)) AS m(menu_id)
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 9. 租户套餐 menu_ids 补链（与 12082 同口径；含 11927 的套餐补 12083，防新建租户/同步套餐丢权限）
UPDATE public.sys_tenant_package p
SET menu_ids = (
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '12083' WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927']
  ) u
  WHERE x <> ''
)
WHERE string_to_array(COALESCE(p.menu_ids, ''), ',') && ARRAY['11927'];

COMMIT;
-- ===================== 20261222_expert_icon.sql =====================
-- 2026-12-22 专家模式二期 DDL：assistant_subagent_def 新增专家自定义图标列 icon
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_subagent_def 新增 1 列：
--     icon varchar(64)  专家自定义图标（表情或 lucide:<name>；NULL=回落色块+名字首字）
--     + 列注释（COMMENT ON COLUMN 幂等）
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；COMMENT ON 幂等。不删除/不改名/不改既有列类型，
--   不加 NOT NULL/DEFAULT，不回填存量行（存量行 icon 保持 NULL，即回落色块+名字首字）。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   -- 1) 新列应尚不存在（已升级库：列已存在，属正常幂等）
--   SELECT column_name, data_type, character_maximum_length, is_nullable, column_default
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_subagent_def'
--      AND column_name = 'icon';
--   -- 2) 既有子智能体定义行数（本迁移不改任何业务列；新增列生效后这些行 icon 均为 NULL）
--   SELECT count(*) AS subagent_def_rows FROM public.assistant_subagent_def;
--   -- 3) 执行后复核：预期所有存量行 icon IS NULL
--   SELECT count(*) FILTER (WHERE icon IS NOT NULL) AS icon_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_subagent_def;
--
-- 锁影响：ADD COLUMN 可空无默认值（PostgreSQL 11+ 元数据操作，不重写表）本身毫秒级；
--   但 ALTER TABLE ... ADD COLUMN 取 ACCESS EXCLUSIVE 锁并持有到 COMMIT，期间
--   assistant_subagent_def 的读写会排队。该表行数很少，无低峰窗口要求。
--   事务开头 SET LOCAL lock_timeout = '3s'（与 20261221_expert_autoread.sql 同口径）：
--   等锁超过 3 秒直接失败，不会让后续读写一直排队；失败了先确认没有长事务占着表，再重跑（可重复执行）。
--
-- 回滚（仅删本迁移新增对象；本批不执行。删列会丢失专家自定义图标，确认不需要后再删）：
--   ALTER TABLE public.assistant_subagent_def DROP COLUMN IF EXISTS icon;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. assistant_subagent_def 增 icon 列（可空；NULL=回落色块+名字首字）
ALTER TABLE public.assistant_subagent_def
    ADD COLUMN IF NOT EXISTS icon character varying(64);

-- 2. 列注释（重复执行幂等）
COMMENT ON COLUMN public.assistant_subagent_def.icon IS '专家自定义图标：表情或 lucide:<name>；NULL=回落色块+名字首字';

COMMIT;
-- ===================== 20261223_expert_package.sql =====================
-- 2026-12-23 专家包导入（二期之三 WP1）DDL：
--   新增 assistant_expert_package / assistant_expert_package_version / assistant_expert_package_import
--   三张表 + assistant_subagent_def / assistant_skill 可空增列。
--
-- 覆盖清单（与 baseline/01_schema.sql、deploy/sql/initdb/01_schema.sql、08_migrations.sql 同步）：
--   assistant_expert_package 新表（租户级已装包）：
--     id / tenant_id / package_id / display_name / description
--     / source_kind（CHECK：builtin|zip）/ source_url / source_ref
--     / current_version / content_hash / manifest_json jsonb
--     / installed_by / installed_at / update_by / update_time
--     + 主键 assistant_expert_package_pk (id)
--     + 唯一索引 uk_asst_expert_package_tenant (tenant_id, package_id)
--   assistant_expert_package_version 新表（只读版本快照）：
--     id / tenant_id / package_id / version / content_hash
--     / manifest_json jsonb / files_json jsonb / scan_json jsonb / created_by / created_at
--     + 主键 assistant_expert_package_version_pk (id)
--     + 唯一索引 uk_asst_expert_package_version_hash (tenant_id, package_id, content_hash)
--   assistant_expert_package_import 新表（导入流水，只追加）：
--     id / tenant_id / package_id（拒收时可空）/ original_filename / zip_sha256
--     / status（CHECK：SCANNED|REJECTED|IMPORTED）/ findings_json jsonb / license
--     / created_by / created_at
--     + 主键 assistant_expert_package_import_pk (id)
--     + 索引 idx_asst_expert_package_import_tenant_time (tenant_id, created_at)
--   assistant_subagent_def 新增可空列：
--     package_id character varying(64) / package_version character varying(32)
--   assistant_skill 新增可空列：
--     package_id character varying(64) / package_version character varying(32)
--     / origin_sha256 character varying(64)
--
-- 可重复执行：CREATE TABLE / ADD COLUMN / CREATE [UNIQUE] INDEX 均带 IF NOT EXISTS；
--   COMMENT ON 幂等；不插入业务数据，不需要 ON CONFLICT。
--   不删除/不改名/不改既有列类型或默认值，不回填存量行（存量行新增列保持 NULL）；
--   不碰 mcp_server，不新增菜单/权限串，不建外键（归属由应用层按 tenant_id 校验），不建自增/序列。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   -- 1) 新对象应尚不存在（旧库：表 NULL；已升级库重复执行：表已存在，属正常幂等）
--   SELECT to_regclass('public.assistant_expert_package') AS pkg_tbl,
--          to_regclass('public.assistant_expert_package_version') AS version_tbl,
--          to_regclass('public.assistant_expert_package_import') AS import_tbl;
--   SELECT table_name, column_name, data_type, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema = 'public'
--      AND ((table_name = 'assistant_subagent_def' AND column_name IN ('package_id', 'package_version'))
--        OR (table_name = 'assistant_skill' AND column_name IN ('package_id', 'package_version', 'origin_sha256')))
--    ORDER BY table_name, column_name;
--   -- 2) 既有专家定义 / 技能行数（本迁移不改任何业务列；新增列生效后这些行新增列均为 NULL）
--   SELECT (SELECT count(*) FROM public.assistant_subagent_def) AS subagent_def_rows,
--          (SELECT count(*) FROM public.assistant_skill) AS skill_rows;
--   -- 3) 唯一索引冲突预检（新表为空预期 0 行；若已有旧表则检查同租户重复键）
--   -- SELECT tenant_id, package_id, count(*) AS cnt
--   --   FROM public.assistant_expert_package GROUP BY tenant_id, package_id HAVING count(*) > 1;
--   -- SELECT tenant_id, package_id, content_hash, count(*) AS cnt
--   --   FROM public.assistant_expert_package_version
--   --  GROUP BY tenant_id, package_id, content_hash HAVING count(*) > 1;
--   -- 4) 平台 MCP 表不受影响（执行前后行数应一致）
--   SELECT count(*) AS mcp_server_rows FROM public.mcp_server;
--
-- 执行后复核（只读；输出应为预期值）：
--   -- 1) 三张表与新增列存在
--   SELECT to_regclass('public.assistant_expert_package') IS NOT NULL AS has_pkg,
--          to_regclass('public.assistant_expert_package_version') IS NOT NULL AS has_version,
--          to_regclass('public.assistant_expert_package_import') IS NOT NULL AS has_import;
--   SELECT table_name, column_name, data_type, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema = 'public'
--      AND ((table_name = 'assistant_subagent_def' AND column_name IN ('package_id', 'package_version'))
--        OR (table_name = 'assistant_skill' AND column_name IN ('package_id', 'package_version', 'origin_sha256')))
--    ORDER BY table_name, column_name;
--   -- 2) 存量行新增列保持 NULL（预期 set 行 = 0）
--   SELECT count(*) FILTER (WHERE package_id IS NOT NULL) AS pkg_set_rows,
--          count(*) FILTER (WHERE package_version IS NOT NULL) AS version_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_subagent_def;
--   SELECT count(*) FILTER (WHERE package_id IS NOT NULL OR origin_sha256 IS NOT NULL) AS pkg_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_skill;
--   -- 3) 索引/主键存在性
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public'
--      AND indexname IN ('uk_asst_expert_package_tenant',
--                        'uk_asst_expert_package_version_hash',
--                        'idx_asst_expert_package_import_tenant_time')
--    ORDER BY indexname;
--   SELECT conname FROM pg_constraint
--    WHERE conname IN ('assistant_expert_package_pk', 'assistant_expert_package_version_pk',
--                      'assistant_expert_package_import_pk',
--                      'ck_asst_expert_package_source_kind', 'ck_asst_expert_package_import_status')
--      AND connamespace = 'public'::regnamespace
--    ORDER BY conname;
--   -- 4) 重复执行验证：连跑两次，第二次无报错，既有行数与业务列指纹不变，新增列仍全 NULL。
--
-- 锁影响：三张新表及其索引创建在空表上为毫秒级；ALTER TABLE ... ADD COLUMN 可空无默认值
--   （PostgreSQL 11+ 元数据操作，不重写表）本身毫秒级，但取 ACCESS EXCLUSIVE 锁并持有到 COMMIT，
--   期间 assistant_subagent_def / assistant_skill 的读写会排队。两表行数很少，无低峰窗口要求。
--   事务开头 SET LOCAL lock_timeout = '3s'（与 20261221_expert_autoread.sql / 20261222_expert_icon.sql 同口径）：
--   等锁超过 3 秒直接失败，不会让后续读写一直排队；失败了先确认没有长事务占着表，再重跑（可重复执行）。
--
-- 回滚（仅删本迁移新增对象；本批不执行；删列/删表会丢失已导入包与来源信息，确认不需要且已备份后再删）：
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS origin_sha256;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS package_version;
--   ALTER TABLE public.assistant_skill DROP COLUMN IF EXISTS package_id;
--   ALTER TABLE public.assistant_subagent_def DROP COLUMN IF EXISTS package_version;
--   ALTER TABLE public.assistant_subagent_def DROP COLUMN IF EXISTS package_id;
--   DROP TABLE IF EXISTS public.assistant_expert_package_import;
--   DROP TABLE IF EXISTS public.assistant_expert_package_version;
--   DROP TABLE IF EXISTS public.assistant_expert_package;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. 已装专家包（租户级；唯一键 (tenant_id, package_id)，重复安装/更新走原行）
CREATE TABLE IF NOT EXISTS public.assistant_expert_package (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    package_id character varying(64) NOT NULL,
    display_name character varying(128),
    description character varying(1024),
    source_kind character varying(16) NOT NULL,
    source_url character varying(500),
    source_ref character varying(500),
    current_version character varying(32) NOT NULL,
    content_hash character varying(64) NOT NULL,
    manifest_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    installed_by bigint,
    installed_at timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_expert_package_pk PRIMARY KEY (id),
    CONSTRAINT ck_asst_expert_package_source_kind CHECK (source_kind IN ('builtin', 'zip'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_expert_package_tenant
    ON public.assistant_expert_package USING btree (tenant_id, package_id);

-- 2. 专家包版本快照（只读；按内容指纹去重，不删历史）
CREATE TABLE IF NOT EXISTS public.assistant_expert_package_version (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    package_id character varying(64) NOT NULL,
    version character varying(32) NOT NULL,
    content_hash character varying(64) NOT NULL,
    manifest_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    files_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    scan_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_by bigint,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_expert_package_version_pk PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_expert_package_version_hash
    ON public.assistant_expert_package_version USING btree (tenant_id, package_id, content_hash);

-- 3. 专家包导入/更新流水（只追加；被拒收时 package_id 为空）
CREATE TABLE IF NOT EXISTS public.assistant_expert_package_import (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    package_id character varying(64),
    original_filename character varying(255),
    zip_sha256 character varying(64),
    status character varying(16) NOT NULL,
    findings_json jsonb DEFAULT '[]'::jsonb NOT NULL,
    license character varying(128),
    created_by bigint,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_expert_package_import_pk PRIMARY KEY (id),
    CONSTRAINT ck_asst_expert_package_import_status CHECK (status IN ('SCANNED', 'REJECTED', 'IMPORTED'))
);

CREATE INDEX IF NOT EXISTS idx_asst_expert_package_import_tenant_time
    ON public.assistant_expert_package_import USING btree (tenant_id, created_at);

-- 4. 既有两表可空增列（不设默认值 / NOT NULL；存量行保持 NULL，不回填）
ALTER TABLE public.assistant_subagent_def ADD COLUMN IF NOT EXISTS package_id character varying(64);
ALTER TABLE public.assistant_subagent_def ADD COLUMN IF NOT EXISTS package_version character varying(32);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS package_id character varying(64);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS package_version character varying(32);
ALTER TABLE public.assistant_skill ADD COLUMN IF NOT EXISTS origin_sha256 character varying(64);

-- 5. 中文注释（重复执行幂等）
COMMENT ON TABLE public.assistant_expert_package IS '专家包（租户级已装包）：唯一键 (tenant_id, package_id)；重复安装/更新修改本行并切换 current_version，不新增行';
COMMENT ON COLUMN public.assistant_expert_package.id IS '包记录 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_package.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_package.package_id IS '包标识（plugin.json 的 name；租户内唯一）';
COMMENT ON COLUMN public.assistant_expert_package.display_name IS '展示名称（可空；界面回落 package_id）';
COMMENT ON COLUMN public.assistant_expert_package.description IS '包说明（可空，≤1024 字）';
COMMENT ON COLUMN public.assistant_expert_package.source_kind IS '来源：builtin=内置推荐包，zip=管理员上传 ZIP';
COMMENT ON COLUMN public.assistant_expert_package.source_url IS '来源地址（可空；内置包填上游仓库地址，不强制联网）';
COMMENT ON COLUMN public.assistant_expert_package.source_ref IS '来源引用（可空；如 repo@commit 或上传文件名，可追溯用）';
COMMENT ON COLUMN public.assistant_expert_package.current_version IS '当前生效版本（对应版本快照的 version）';
COMMENT ON COLUMN public.assistant_expert_package.content_hash IS '当前生效版本的内容指纹（SHA-256；判定是否同一版）';
COMMENT ON COLUMN public.assistant_expert_package.manifest_json IS '当前生效版本的清单（jsonb；只含白名单字段，未知字段不落库）';
COMMENT ON COLUMN public.assistant_expert_package.installed_by IS '安装人用户 id';
COMMENT ON COLUMN public.assistant_expert_package.installed_at IS '首次安装时间';
COMMENT ON COLUMN public.assistant_expert_package.update_by IS '最近更新人用户 id';
COMMENT ON COLUMN public.assistant_expert_package.update_time IS '最近更新时间';

COMMENT ON TABLE public.assistant_expert_package_version IS '专家包版本快照（只读）：唯一键 (tenant_id, package_id, content_hash)；files_json 只存声明式文本，脚本/hooks 只存路径/大小/sha256 元数据';
COMMENT ON COLUMN public.assistant_expert_package_version.id IS '快照 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_package_version.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_package_version.package_id IS '包标识（assistant_expert_package.package_id）';
COMMENT ON COLUMN public.assistant_expert_package_version.version IS '包版本（plugin.json 的 version）';
COMMENT ON COLUMN public.assistant_expert_package_version.content_hash IS '内容指纹（SHA-256；按相对路径排序计算，Windows/Linux 一致）';
COMMENT ON COLUMN public.assistant_expert_package_version.manifest_json IS '版本清单快照（jsonb）';
COMMENT ON COLUMN public.assistant_expert_package_version.files_json IS '声明式文件快照（jsonb；SKILL.md/agents/*.md/references/JSON/YAML，合计 ≤5 MB；脚本与 hooks 只存路径/大小/sha256 元数据）';
COMMENT ON COLUMN public.assistant_expert_package_version.scan_json IS '扫描结果快照（jsonb；findings 脱敏，不存密钥原文）';
COMMENT ON COLUMN public.assistant_expert_package_version.created_by IS '创建人用户 id';
COMMENT ON COLUMN public.assistant_expert_package_version.created_at IS '快照创建时间（只追加，不更新）';

COMMENT ON TABLE public.assistant_expert_package_import IS '专家包导入/更新流水（只追加，不删改）：记录扫描/拒收/导入结果；拒收且解析不出清单或超限时 package_id 可空';
COMMENT ON COLUMN public.assistant_expert_package_import.id IS '流水 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_package_import.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_package_import.package_id IS '包标识（可空；拒收且解析不出清单或超限时为空）';
COMMENT ON COLUMN public.assistant_expert_package_import.original_filename IS '上传的原始文件名（净化后；不存内部存储路径）';
COMMENT ON COLUMN public.assistant_expert_package_import.zip_sha256 IS '上传 ZIP 的 SHA-256（可空；未完成哈希时为空）';
COMMENT ON COLUMN public.assistant_expert_package_import.status IS '流水状态：SCANNED=已扫描待确认，REJECTED=硬拒收，IMPORTED=已导入';
COMMENT ON COLUMN public.assistant_expert_package_import.findings_json IS '扫描发现项（jsonb；硬拒收/需确认/提示；脱敏，不存密钥原文）';
COMMENT ON COLUMN public.assistant_expert_package_import.license IS '包许可证标识（来自 plugin.json / LICENSE）';
COMMENT ON COLUMN public.assistant_expert_package_import.created_by IS '操作人用户 id';
COMMENT ON COLUMN public.assistant_expert_package_import.created_at IS '流水创建时间（只追加，不更新）';

COMMENT ON COLUMN public.assistant_subagent_def.package_id IS '来源专家包 id（可空；NULL=手动/内置等非包导入；配合 package_version 记录来源）';
COMMENT ON COLUMN public.assistant_subagent_def.package_version IS '来源专家包版本（可空；与 package_id 成对，导入时记录，更新时只改草稿行）';
COMMENT ON COLUMN public.assistant_skill.package_id IS '来源专家包 id（可空；NULL=非包导入的技能）';
COMMENT ON COLUMN public.assistant_skill.package_version IS '来源专家包版本（可空；与 package_id 成对）';
COMMENT ON COLUMN public.assistant_skill.origin_sha256 IS '导入时的正文内容哈希（可空；与当前 sha256 不同即本地已修改；更新包不覆盖）';

COMMIT;
-- ===================== 20261223_weknora_kb.sql =====================
-- 2026-12-23 二期之二 外接知识库（WeKnora 先接入 · 多库预留）DDL：
--   kb_connection / kb_document / kb_call_log 三张新表 + assistant_subagent_def.kb_binding 列
--
-- 覆盖清单（与 baseline/01_schema.sql、deploy/sql/initdb/01_schema.sql、08_migrations.sql 同步）：
--   kb_connection 新表：
--     id / tenant_id / provider（CHECK 五家：WEKNORA|RAGFLOW|MAXKB|LANGCHAIN_CHATCHAT|QANYTHING）
--     display_name / base_url / workspace_ref / auth_type
--     credential_ciphertext（密文，NOT NULL）/ credential_mask / config_json jsonb
--     timeout_ms（默认 3000）/ enabled（默认 '1'）/ allow_private_network（默认 '0'）
--     last_test_status / last_test_at / last_test_message + create_by/create_time/update_by/update_time
--     + 主键 kb_connection_pk (id)
--     + 唯一索引 uk_kb_connection_tenant_provider (tenant_id, provider)（MVP 一租户一条 WeKnora）
--     + 租户索引 idx_kb_connection_tenant (tenant_id)
--   kb_document 新表：
--     id / tenant_id / connection_id / kb_id / external_doc_id / file_name / mime_type
--     size_bytes / content_hash / upload_status（CHECK：UPLOADING|PARSING|READY|FAILED）
--     error_message + create_by/create_time/update_by/update_time
--     + 主键 kb_document_pk (id)
--     + 索引 idx_kb_document_scope (tenant_id, connection_id, kb_id)
--     + 索引 idx_kb_document_external (tenant_id, external_doc_id)
--     + 普通索引 idx_kb_document_content_hash (tenant_id, connection_id, kb_id, content_hash)
--       （不做唯一约束：重复上传由服务层提示；不阻断 FAILED 重试 / 删除后重建台账）
--   kb_call_log 新表（append-only）：
--     id / tenant_id / connection_id / expert_id（可空）/ user_id / query_hash（只存哈希）
--     hit_count / duration_ms / status（CHECK：OK|EMPTY|DEGRADED|BLOCKED|ERROR）/ error_type / create_time
--     + 主键 kb_call_log_pk (id)
--     + 索引 idx_kb_call_log_tenant_time (tenant_id, create_time)
--     + 索引 idx_kb_call_log_conn_time (connection_id, create_time)
--   assistant_subagent_def 新增可空列：
--     kb_binding jsonb（NULL=无知识来源；形状 {connectionId,kbIds,topK,scoreThreshold,failurePolicy,enabled}）
--
-- 可重复执行：CREATE TABLE / ADD COLUMN / CREATE [UNIQUE] INDEX 均带 IF NOT EXISTS；
--   COMMENT ON 幂等；不插入业务数据，不需要 ON CONFLICT。
--   不删除/不改名/不改既有列类型或默认值，不回填存量行（存量行 kb_binding 保持 NULL）；
--   不碰 mcp_server，不建外键（连接/专家归属由应用层按 tenant_id 校验），不建自增/序列。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   -- 1) 新对象应尚不存在（旧库：表 NULL、列 0 行；已升级库重复执行：表已存在、列 1 行，属正常幂等）
--   SELECT to_regclass('public.kb_connection') AS kb_connection_tbl,
--          to_regclass('public.kb_document') AS kb_document_tbl,
--          to_regclass('public.kb_call_log') AS kb_call_log_tbl;
--   SELECT column_name, data_type, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_subagent_def'
--      AND column_name = 'kb_binding';
--   -- 2) 既有子智能体定义行数（本迁移不改任何业务列；新增列生效后这些行 kb_binding 均为 NULL）
--   SELECT count(*) AS subagent_def_rows FROM public.assistant_subagent_def;
--   -- 3) 唯一索引冲突预检（新表为空预期 0 行；若已存在旧表则检查同租户重复 provider）
--   -- SELECT tenant_id, provider, count(*) AS cnt
--   --   FROM public.kb_connection GROUP BY tenant_id, provider HAVING count(*) > 1;
--   -- 4) 平台 MCP 表不受影响（执行前后行数应一致）
--   SELECT count(*) AS mcp_server_rows FROM public.mcp_server;
--
-- 执行后复核（只读；输出应为预期值）：
--   -- 1) 三张表与新增列存在
--   SELECT to_regclass('public.kb_connection') IS NOT NULL AS has_kb_connection,
--          to_regclass('public.kb_document') IS NOT NULL AS has_kb_document,
--          to_regclass('public.kb_call_log') IS NOT NULL AS has_kb_call_log;
--   SELECT count(*) AS kb_binding_cols
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_subagent_def'
--      AND column_name = 'kb_binding';
--   -- 2) 存量专家行 kb_binding 均未写入（预期 0）
--   SELECT count(*) FILTER (WHERE kb_binding IS NOT NULL) AS kb_binding_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_subagent_def;
--   -- 3) 索引/主键存在性
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public'
--      AND indexname IN ('uk_kb_connection_tenant_provider', 'idx_kb_connection_tenant',
--                        'idx_kb_document_scope', 'idx_kb_document_external', 'idx_kb_document_content_hash',
--                        'idx_kb_call_log_tenant_time', 'idx_kb_call_log_conn_time')
--    ORDER BY indexname;
--   SELECT conname FROM pg_constraint
--    WHERE conname IN ('kb_connection_pk', 'kb_document_pk', 'kb_call_log_pk')
--      AND conrelid IN ('public.kb_connection'::regclass, 'public.kb_document'::regclass, 'public.kb_call_log'::regclass)
--    ORDER BY conname;
--   -- 4) 重复执行验证：连跑两次，第二次无报错，三表行数与 kb_binding 非空行数不变。
--
-- 锁影响：三张新表及其索引创建在空表上为毫秒级；ALTER TABLE ... ADD COLUMN 可空无默认值
--   （PostgreSQL 11+ 元数据操作，不重写表）本身毫秒级，但取 ACCESS EXCLUSIVE 锁并持有到 COMMIT，
--   期间 assistant_subagent_def 的读写会排队。该表行数很少，无低峰窗口要求。
--   事务开头 SET LOCAL lock_timeout = '3s'（与 20261221_expert_autoread.sql / 20261222_expert_icon.sql 同口径）：
--   等锁超过 3 秒直接失败，不会让后续读写一直排队；失败了先确认没有长事务占着表，再重跑（可重复执行）。
--
-- 回滚（仅删本迁移新增对象；本批不执行；删表/删列会丢失已配置连接、台账与专家绑定，确认不需要且已备份后再删）：
--   ALTER TABLE public.assistant_subagent_def DROP COLUMN IF EXISTS kb_binding;
--   DROP TABLE IF EXISTS public.kb_call_log;
--   DROP TABLE IF EXISTS public.kb_document;
--   DROP TABLE IF EXISTS public.kb_connection;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. 知识库连接表（租户级；一租户一条 provider 记录；凭据只存密文与掩码）
CREATE TABLE IF NOT EXISTS public.kb_connection (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    provider character varying(32) NOT NULL,
    display_name character varying(100),
    base_url character varying(500) NOT NULL,
    workspace_ref character varying(128),
    auth_type character varying(32),
    credential_ciphertext text NOT NULL,
    credential_mask character varying(64),
    config_json jsonb,
    timeout_ms integer DEFAULT 3000 NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    allow_private_network character(1) DEFAULT '0'::bpchar NOT NULL,
    last_test_status character varying(32),
    last_test_at timestamp without time zone,
    last_test_message character varying(500),
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT kb_connection_pk PRIMARY KEY (id),
    CONSTRAINT ck_kb_connection_provider CHECK (provider IN ('WEKNORA', 'RAGFLOW', 'MAXKB', 'LANGCHAIN_CHATCHAT', 'QANYTHING')),
    CONSTRAINT ck_kb_connection_enabled CHECK (enabled IN ('0', '1')),
    CONSTRAINT ck_kb_connection_private_network CHECK (allow_private_network IN ('0', '1'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_kb_connection_tenant_provider
    ON public.kb_connection USING btree (tenant_id, provider);
CREATE INDEX IF NOT EXISTS idx_kb_connection_tenant
    ON public.kb_connection USING btree (tenant_id);

-- 2. 知识库文档台账（租户级；外库删除失败时保留台账，不假装删除）
CREATE TABLE IF NOT EXISTS public.kb_document (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    connection_id bigint NOT NULL,
    kb_id character varying(128) NOT NULL,
    external_doc_id character varying(128),
    file_name character varying(255) NOT NULL,
    mime_type character varying(128),
    size_bytes bigint,
    content_hash character varying(64),
    upload_status character varying(32) NOT NULL,
    error_message character varying(1000),
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT kb_document_pk PRIMARY KEY (id),
    CONSTRAINT ck_kb_document_upload_status CHECK (upload_status IN ('UPLOADING', 'PARSING', 'READY', 'FAILED'))
);

CREATE INDEX IF NOT EXISTS idx_kb_document_scope
    ON public.kb_document USING btree (tenant_id, connection_id, kb_id);
CREATE INDEX IF NOT EXISTS idx_kb_document_external
    ON public.kb_document USING btree (tenant_id, external_doc_id);
-- 同库内容哈希普通索引（非唯一）：重复上传由服务层提示；允许 FAILED 重试 / 删除后重建台账
CREATE INDEX IF NOT EXISTS idx_kb_document_content_hash
    ON public.kb_document USING btree (tenant_id, connection_id, kb_id, content_hash);

-- 3. 检索调用账本（append-only；只存 query 哈希，不存问题全文/片段/凭据）
CREATE TABLE IF NOT EXISTS public.kb_call_log (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    connection_id bigint NOT NULL,
    expert_id bigint,
    user_id bigint,
    query_hash character varying(64) NOT NULL,
    hit_count integer DEFAULT 0 NOT NULL,
    duration_ms integer DEFAULT 0 NOT NULL,
    status character varying(32) NOT NULL,
    error_type character varying(64),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT kb_call_log_pk PRIMARY KEY (id),
    CONSTRAINT ck_kb_call_log_status CHECK (status IN ('OK', 'EMPTY', 'DEGRADED', 'BLOCKED', 'ERROR'))
);

CREATE INDEX IF NOT EXISTS idx_kb_call_log_tenant_time
    ON public.kb_call_log USING btree (tenant_id, create_time);
CREATE INDEX IF NOT EXISTS idx_kb_call_log_conn_time
    ON public.kb_call_log USING btree (connection_id, create_time);

-- 4. 专家知识来源绑定列（可空；NULL=无知识来源；不改存量行）
ALTER TABLE public.assistant_subagent_def
    ADD COLUMN IF NOT EXISTS kb_binding jsonb;

-- 5. 中文注释（重复执行幂等）
COMMENT ON TABLE public.kb_connection IS '外接知识库连接（租户级）：MVP 一租户一条 WeKnora（uk_kb_connection_tenant_provider）；凭据密文单独密钥加密，接口只回掩码';
COMMENT ON COLUMN public.kb_connection.id IS '连接 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.kb_connection.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.kb_connection.provider IS '知识库类型：WEKNORA|RAGFLOW|MAXKB|LANGCHAIN_CHATCHAT|QANYTHING（MVP 仅 WEKNORA 可用）';
COMMENT ON COLUMN public.kb_connection.display_name IS '展示名称（设置页显示）';
COMMENT ON COLUMN public.kb_connection.base_url IS '服务地址（http/https；内网地址须 allow_private_network=1 且写审计）';
COMMENT ON COLUMN public.kb_connection.workspace_ref IS '外部工作空间引用（WeKnora 传 X-Tenant-ID；可空）';
COMMENT ON COLUMN public.kb_connection.auth_type IS '认证方式（如 API_KEY；MVP 固定 API Key）';
COMMENT ON COLUMN public.kb_connection.credential_ciphertext IS '凭据密文（独立密钥 SMARTDOCK_KB_CREDENTIAL_KEY 加密；禁止存明文）';
COMMENT ON COLUMN public.kb_connection.credential_mask IS '凭据掩码（接口返回用；不含明文）';
COMMENT ON COLUMN public.kb_connection.config_json IS '扩展配置（jsonb；allowedKbIds / kbNames 等允许专家使用的知识库范围）';
COMMENT ON COLUMN public.kb_connection.timeout_ms IS '调用超时毫秒（默认 3000）';
COMMENT ON COLUMN public.kb_connection.enabled IS '启用标记：1=启用，0=停用';
COMMENT ON COLUMN public.kb_connection.allow_private_network IS '是否允许访问私网/回环地址：1=已确认允许（写审计），0=拒绝';
COMMENT ON COLUMN public.kb_connection.last_test_status IS '最近一次测试连接状态：CONNECTED|UNAUTHORIZED|FAILED|UNCONFIGURED';
COMMENT ON COLUMN public.kb_connection.last_test_at IS '最近一次测试连接时间';
COMMENT ON COLUMN public.kb_connection.last_test_message IS '最近一次测试连接说明（不含密钥明文）';
COMMENT ON COLUMN public.kb_connection.create_by IS '创建人用户 id';
COMMENT ON COLUMN public.kb_connection.create_time IS '创建时间';
COMMENT ON COLUMN public.kb_connection.update_by IS '更新人用户 id';
COMMENT ON COLUMN public.kb_connection.update_time IS '更新时间';

COMMENT ON TABLE public.kb_document IS '外接知识库文档台账（租户级）：记录上传到外部知识库的文件、状态与哈希；外库删除失败时保留台账';
COMMENT ON COLUMN public.kb_document.id IS '台账 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.kb_document.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.kb_document.connection_id IS '所属连接 id（kb_connection.id；应用层校验归属）';
COMMENT ON COLUMN public.kb_document.kb_id IS '外部知识库 id（WeKnora knowledge_base_id）';
COMMENT ON COLUMN public.kb_document.external_doc_id IS '外部文档 id（WeKnora knowledge id；上传返回后回写）';
COMMENT ON COLUMN public.kb_document.file_name IS '文件名（净化后；允许中文）';
COMMENT ON COLUMN public.kb_document.mime_type IS 'MIME 类型';
COMMENT ON COLUMN public.kb_document.size_bytes IS '文件字节数（配额统计用）';
COMMENT ON COLUMN public.kb_document.content_hash IS '内容 SHA-256（重复提示用；非唯一索引，不阻断 FAILED 重试/删除后重建）';
COMMENT ON COLUMN public.kb_document.upload_status IS '上传/解析状态：UPLOADING|PARSING|READY|FAILED';
COMMENT ON COLUMN public.kb_document.error_message IS '失败原因（≤1000 字）';
COMMENT ON COLUMN public.kb_document.create_by IS '上传人用户 id';
COMMENT ON COLUMN public.kb_document.create_time IS '创建时间';
COMMENT ON COLUMN public.kb_document.update_by IS '更新人用户 id';
COMMENT ON COLUMN public.kb_document.update_time IS '更新时间';

COMMENT ON TABLE public.kb_call_log IS '外接知识库检索调用账本（append-only）：只存 query 哈希，不存问题全文/片段/凭据';
COMMENT ON COLUMN public.kb_call_log.id IS '日志 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.kb_call_log.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.kb_call_log.connection_id IS '连接 id（kb_connection.id）';
COMMENT ON COLUMN public.kb_call_log.expert_id IS '专家 id（assistant_subagent_def.id；可空）';
COMMENT ON COLUMN public.kb_call_log.user_id IS '调用用户 id';
COMMENT ON COLUMN public.kb_call_log.query_hash IS '检索 query 的哈希（只存哈希，不存原文）';
COMMENT ON COLUMN public.kb_call_log.hit_count IS '命中片段数';
COMMENT ON COLUMN public.kb_call_log.duration_ms IS '调用耗时毫秒';
COMMENT ON COLUMN public.kb_call_log.status IS '调用结果：OK|EMPTY|DEGRADED|BLOCKED|ERROR';
COMMENT ON COLUMN public.kb_call_log.error_type IS '错误类型（如 UNAUTHORIZED|TIMEOUT|RATE_LIMITED|SERVER_ERROR|SSRF_REJECTED|CIRCUIT_OPEN；成功为空）';
COMMENT ON COLUMN public.kb_call_log.create_time IS '调用时间（只追加，不更新）';

COMMENT ON COLUMN public.assistant_subagent_def.kb_binding IS '专家知识来源绑定（jsonb；NULL=无知识来源；形状 {connectionId,kbIds,topK,scoreThreshold,failurePolicy,enabled}；不含地址/密钥）';

COMMIT;
-- ===================== 20261224_expert_team.sql =====================
-- 2026-12-24 专家团（第三期）DDL：
--   assistant_conversation 新增 team_id 列 + 索引；assistant_subagent_run 新增 team_run_id 列 + 索引；
--   新建 assistant_expert_team / assistant_expert_team_member / assistant_expert_team_run 三张表
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_conversation 新增可空列：
--     team_id bigint（NULL=未绑定专家团；根会话选团时写入，开团后不可更换）
--     + 索引 idx_asst_conversation_team (tenant_id, team_id) WHERE (team_id IS NOT NULL)
--   assistant_subagent_run 新增可空列：
--     team_run_id bigint（NULL=普通派活/专家子运行）
--     + 索引 idx_asst_subagent_run_team (tenant_id, team_run_id)
--   assistant_expert_team 新表：
--     id / tenant_id / name / description / lead_expert_id / sort
--     / create_dept / create_by / create_time / update_by / update_time / del_flag
--     + 主键 assistant_expert_team_pk (id)
--     + 部分唯一索引 uk_asst_expert_team_name (tenant_id, name) WHERE (del_flag = '0'::bpchar)
--     + 索引 idx_asst_expert_team_tenant (tenant_id, del_flag, sort, create_time)
--   assistant_expert_team_member 新表：
--     id / tenant_id / team_id / expert_id / sort / create_time
--     + 主键 assistant_expert_team_member_pk (id)
--     + 唯一索引 uk_asst_expert_team_member (tenant_id, team_id, expert_id)
--     + 索引 idx_asst_expert_team_member_team (tenant_id, team_id, sort)
--   assistant_expert_team_run 新表：
--     id / tenant_id / user_id / team_id / team_name / parent_thread_id / parent_run_id
--     / question / plan_json / member_snapshot_json / status / cancel_reason
--     / summary_message_id / summary_error / confirmed_at / started_at / ended_at
--     / lock_version / create_by / create_time / update_by / update_time
--     + 主键 assistant_expert_team_run_pk (id)
--     + 索引 idx_asst_expert_team_run_thread (tenant_id, parent_thread_id, create_time)
--     + 索引 idx_asst_expert_team_run_user (tenant_id, user_id, create_time)
--     + 索引 idx_asst_expert_team_run_status (tenant_id, status, started_at)
--
-- 可重复执行：ADD COLUMN / CREATE TABLE / CREATE [UNIQUE] INDEX 均带 IF NOT EXISTS；
--   COMMENT ON 幂等；不插入业务数据，不需要 ON CONFLICT。
--   不删除/不改名/不改既有列类型或默认值，不回填存量行（存量行 team_id/team_run_id 保持 NULL）；
--   不建外键（归属由应用层按 tenant_id 校验），不建自增/序列。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   -- 1) 新对象应尚不存在（旧库：表 NULL、列 0 行；已升级库重复执行：表已存在、列 1 行，属正常幂等）
--   SELECT to_regclass('public.assistant_expert_team') AS team_tbl,
--          to_regclass('public.assistant_expert_team_member') AS team_member_tbl,
--          to_regclass('public.assistant_expert_team_run') AS team_run_tbl;
--   SELECT table_name, column_name, data_type, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema = 'public'
--      AND ((table_name = 'assistant_conversation' AND column_name = 'team_id')
--        OR (table_name = 'assistant_subagent_run' AND column_name = 'team_run_id'));
--   -- 2) 既有会话/子运行行数（本迁移不改任何业务列；新增列生效后这些行保持 NULL）
--   SELECT count(*) AS conversation_rows FROM public.assistant_conversation;
--   SELECT count(*) AS subagent_run_rows FROM public.assistant_subagent_run;
--   -- 3) 执行后复核：预期所有存量行 team_id / team_run_id IS NULL
--   SELECT count(*) FILTER (WHERE team_id IS NOT NULL) AS team_id_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_conversation;
--   SELECT count(*) FILTER (WHERE team_run_id IS NOT NULL) AS team_run_id_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_subagent_run;
--
-- 执行后复核（只读；输出应为预期值）：
--   -- 1) 三张表与两个新增列存在
--   SELECT to_regclass('public.assistant_expert_team') IS NOT NULL AS has_expert_team,
--          to_regclass('public.assistant_expert_team_member') IS NOT NULL AS has_expert_team_member,
--          to_regclass('public.assistant_expert_team_run') IS NOT NULL AS has_expert_team_run;
--   SELECT count(*) AS new_cols
--     FROM information_schema.columns
--    WHERE table_schema = 'public'
--      AND ((table_name = 'assistant_conversation' AND column_name = 'team_id')
--        OR (table_name = 'assistant_subagent_run' AND column_name = 'team_run_id'));
--   -- 2) 索引/主键存在性
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public'
--      AND indexname IN ('idx_asst_conversation_team', 'idx_asst_subagent_run_team',
--                        'uk_asst_expert_team_name', 'idx_asst_expert_team_tenant',
--                        'uk_asst_expert_team_member', 'idx_asst_expert_team_member_team',
--                        'idx_asst_expert_team_run_thread', 'idx_asst_expert_team_run_user',
--                        'idx_asst_expert_team_run_status')
--    ORDER BY indexname;
--   SELECT conname FROM pg_constraint
--    WHERE conname IN ('assistant_expert_team_pk', 'assistant_expert_team_member_pk', 'assistant_expert_team_run_pk')
--      AND conrelid IN ('public.assistant_expert_team'::regclass,
--                       'public.assistant_expert_team_member'::regclass,
--                       'public.assistant_expert_team_run'::regclass)
--    ORDER BY conname;
--   -- 3) 重复执行验证：连跑两次，第二次无报错，三表行数与新增列非空行数不变。
--
-- 锁影响：三张新表及其索引创建在空表上为毫秒级；ALTER TABLE ... ADD COLUMN 可空无默认值
--   （PostgreSQL 11+ 元数据操作，不重写表）本身毫秒级，但取 ACCESS EXCLUSIVE 锁并持有到 COMMIT，
--   期间 assistant_conversation / assistant_subagent_run 的读写会排队。两表行数可控，无低峰窗口要求。
--   CREATE INDEX（非 CONCURRENTLY）在既有表上取 SHARE 锁（阻塞写入），本迁移只在可空列上建普通/部分索引
--   且两表行数可控，仍建议在低峰执行。
--   事务开头 SET LOCAL lock_timeout = '3s'（与 20261221_expert_autoread.sql / 20261222_expert_icon.sql / 20261223_weknora_kb.sql 同口径）：
--   等锁超过 3 秒直接失败，不会让后续读写一直排队；失败了先确认没有长事务占着表，再重跑（可重复执行）。
--
-- 回滚（仅删本迁移新增对象；本批不执行；删表/删列会丢失专家团配置、开团记录与绑定，确认不需要且已备份后再删）：
--   DROP INDEX IF EXISTS public.idx_asst_conversation_team;
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS team_id;
--   DROP INDEX IF EXISTS public.idx_asst_subagent_run_team;
--   ALTER TABLE public.assistant_subagent_run DROP COLUMN IF EXISTS team_run_id;
--   DROP TABLE IF EXISTS public.assistant_expert_team_run;
--   DROP TABLE IF EXISTS public.assistant_expert_team_member;
--   DROP TABLE IF EXISTS public.assistant_expert_team;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. assistant_conversation 增 team_id 列（可空；NULL=未绑定专家团）
ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS team_id bigint;

CREATE INDEX IF NOT EXISTS idx_asst_conversation_team
    ON public.assistant_conversation USING btree (tenant_id, team_id)
    WHERE (team_id IS NOT NULL);

-- 2. assistant_subagent_run 增 team_run_id 列（可空；NULL=普通派活/专家子运行）
ALTER TABLE public.assistant_subagent_run
    ADD COLUMN IF NOT EXISTS team_run_id bigint;

CREATE INDEX IF NOT EXISTS idx_asst_subagent_run_team
    ON public.assistant_subagent_run USING btree (tenant_id, team_run_id);

-- 3. 专家团（租户级配置）
CREATE TABLE IF NOT EXISTS public.assistant_expert_team (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    name character varying(40) NOT NULL,
    description character varying(160),
    lead_expert_id bigint NOT NULL,
    sort integer DEFAULT 0 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL,
    CONSTRAINT assistant_expert_team_pk PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_expert_team_name
    ON public.assistant_expert_team USING btree (tenant_id, name)
    WHERE (del_flag = '0'::bpchar);
CREATE INDEX IF NOT EXISTS idx_asst_expert_team_tenant
    ON public.assistant_expert_team USING btree (tenant_id, del_flag, sort, create_time);

-- 4. 团成员（不含主理人；1–4 位）
CREATE TABLE IF NOT EXISTS public.assistant_expert_team_member (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    team_id bigint NOT NULL,
    expert_id bigint NOT NULL,
    sort integer DEFAULT 0 NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_expert_team_member_pk PRIMARY KEY (id)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_expert_team_member
    ON public.assistant_expert_team_member USING btree (tenant_id, team_id, expert_id);
CREATE INDEX IF NOT EXISTS idx_asst_expert_team_member_team
    ON public.assistant_expert_team_member USING btree (tenant_id, team_id, sort);

-- 5. 一次开团记录
CREATE TABLE IF NOT EXISTS public.assistant_expert_team_run (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    team_id bigint,
    team_name character varying(40),
    parent_thread_id character varying(128) NOT NULL,
    parent_run_id character varying(128),
    question text,
    plan_json jsonb,
    member_snapshot_json jsonb,
    status character varying(20) DEFAULT 'pending_confirm'::character varying NOT NULL,
    cancel_reason character varying(120),
    summary_message_id bigint,
    summary_error character varying(512),
    confirmed_at timestamp without time zone,
    started_at timestamp without time zone,
    ended_at timestamp without time zone,
    lock_version integer DEFAULT 0 NOT NULL,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_expert_team_run_pk PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_asst_expert_team_run_thread
    ON public.assistant_expert_team_run USING btree (tenant_id, parent_thread_id, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_expert_team_run_user
    ON public.assistant_expert_team_run USING btree (tenant_id, user_id, create_time);
CREATE INDEX IF NOT EXISTS idx_asst_expert_team_run_status
    ON public.assistant_expert_team_run USING btree (tenant_id, status, started_at);

-- 6. 中文注释（重复执行幂等）
COMMENT ON COLUMN public.assistant_conversation.team_id IS '这场会话绑定的专家团 id（assistant_expert_team.id）；根会话选团时写入，开团后不可更换；NULL=未绑定专家团';
COMMENT ON COLUMN public.assistant_subagent_run.team_run_id IS '所属专家团开团记录 id（assistant_expert_team_run.id）；NULL=普通派活/专家子运行';

COMMENT ON TABLE public.assistant_expert_team IS '专家团（租户级配置）：1 位主理人 + 1–4 位成员（成员存 assistant_expert_team_member，不含主理人）；逻辑删 del_flag=1，历史会话/开团记录保留';
COMMENT ON COLUMN public.assistant_expert_team.id IS '专家团 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_team.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_team.name IS '专家团名称（1–40 字；同租户未删团队唯一，部分唯一索引 uk_asst_expert_team_name）';
COMMENT ON COLUMN public.assistant_expert_team.description IS '简介（≤160 字；可空）';
COMMENT ON COLUMN public.assistant_expert_team.lead_expert_id IS '主理人专家 id（assistant_subagent_def.id；开团时作为会话专家）';
COMMENT ON COLUMN public.assistant_expert_team.sort IS '排序（升序；常用分组取前 2）';
COMMENT ON COLUMN public.assistant_expert_team.create_dept IS '创建部门 id';
COMMENT ON COLUMN public.assistant_expert_team.create_by IS '创建人用户 id';
COMMENT ON COLUMN public.assistant_expert_team.create_time IS '创建时间';
COMMENT ON COLUMN public.assistant_expert_team.update_by IS '更新人用户 id';
COMMENT ON COLUMN public.assistant_expert_team.update_time IS '更新时间';
COMMENT ON COLUMN public.assistant_expert_team.del_flag IS '逻辑删除标记：0=未删，1=已删';

COMMENT ON TABLE public.assistant_expert_team_member IS '专家团成员（不含主理人；1–4 位）：同团内专家不重复（uk_asst_expert_team_member）；更新团时按团整体重建';
COMMENT ON COLUMN public.assistant_expert_team_member.id IS '成员行 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_team_member.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_team_member.team_id IS '所属专家团 id（assistant_expert_team.id；应用层校验归属）';
COMMENT ON COLUMN public.assistant_expert_team_member.expert_id IS '成员专家 id（assistant_subagent_def.id）';
COMMENT ON COLUMN public.assistant_expert_team_member.sort IS '成员排序（升序）';
COMMENT ON COLUMN public.assistant_expert_team_member.create_time IS '创建时间';

COMMENT ON TABLE public.assistant_expert_team_run IS '专家团开团记录：一次「出计划 → 用户确认 → 并发派工 → 主理人汇总」全程一行；状态 pending_confirm/running/completed/partial/failed/cancelled；lock_version 乐观锁';
COMMENT ON COLUMN public.assistant_expert_team_run.id IS '开团记录 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_team_run.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_team_run.user_id IS '发起人用户 id（仅发起人可确认/取消/停止/查看）';
COMMENT ON COLUMN public.assistant_expert_team_run.team_id IS '专家团 id（assistant_expert_team.id；可空，团删除后历史记录保留）';
COMMENT ON COLUMN public.assistant_expert_team_run.team_name IS '开团时团名快照（防团改名后历史记录对不上）';
COMMENT ON COLUMN public.assistant_expert_team_run.parent_thread_id IS '所属父会话 thread_id';
COMMENT ON COLUMN public.assistant_expert_team_run.parent_run_id IS '所属父运行 run_id（可空）';
COMMENT ON COLUMN public.assistant_expert_team_run.question IS '用户问题（≤2000 字；可空）';
COMMENT ON COLUMN public.assistant_expert_team_run.plan_json IS '派工计划快照（jsonb；{"members":[{expertId,name,color,icon,task,version}]}）';
COMMENT ON COLUMN public.assistant_expert_team_run.member_snapshot_json IS '确认时冻结的专家版本快照（jsonb；{lead:{expertId,name,version,snapshotHash},members:[...]}）';
COMMENT ON COLUMN public.assistant_expert_team_run.status IS '开团状态：pending_confirm=待确认，running=执行中，completed=全部完成，partial=部分完成，failed=失败，cancelled=已取消';
COMMENT ON COLUMN public.assistant_expert_team_run.cancel_reason IS '取消/停止原因（如 用户取消 / 用户停止 / 已改计划；≤120 字）';
COMMENT ON COLUMN public.assistant_expert_team_run.summary_message_id IS '主理人汇总消息 id（assistant_message.id；可空）';
COMMENT ON COLUMN public.assistant_expert_team_run.summary_error IS '汇总失败原因（≤512 字；可空）';
COMMENT ON COLUMN public.assistant_expert_team_run.confirmed_at IS '用户确认时间';
COMMENT ON COLUMN public.assistant_expert_team_run.started_at IS '开始派工时间';
COMMENT ON COLUMN public.assistant_expert_team_run.ended_at IS '终态时间';
COMMENT ON COLUMN public.assistant_expert_team_run.lock_version IS '乐观锁版本号（状态 CAS 递增）';
COMMENT ON COLUMN public.assistant_expert_team_run.create_by IS '创建人用户 id';
COMMENT ON COLUMN public.assistant_expert_team_run.create_time IS '创建时间';
COMMENT ON COLUMN public.assistant_expert_team_run.update_by IS '更新人用户 id';
COMMENT ON COLUMN public.assistant_expert_team_run.update_time IS '更新时间';

COMMIT;
-- ===================== 20261224_expert_team_running_uk.sql =====================
-- 2026-12-24 专家团（第三期）OCR medium 回修：
--   assistant_expert_team_run 增加部分唯一索引，保证同一租户同一父会话同一时刻最多只有一条
--   running 的开团记录（应用层 countRunningByThread 预检存在 check-then-act 竞态，两个并发确认
--   可能同时通过预检并各自 markRunning；DB 索引兜底后由 confirm 捕获 DuplicateKeyException 返回 409）。
--
-- 覆盖清单（与 baseline/01_schema.sql、deploy/sql/initdb/01_schema.sql、08_migrations.sql 同步）：
--   assistant_expert_team_run 新增部分唯一索引：
--     uk_asst_expert_team_run_running (tenant_id, parent_thread_id) WHERE status = 'running'
--   既有索引 idx_asst_expert_team_run_thread / _user / _status 不变，不删/不改既有列。
--
-- 可重复执行：CREATE UNIQUE INDEX IF NOT EXISTS；不插入/不更新业务数据，不需要 ON CONFLICT。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   -- 1) 索引应尚不存在（已升级库重复执行：索引已存在，属正常幂等）
--   SELECT to_regclass('public.uk_asst_expert_team_run_running') AS running_uk;
--   -- 2) 存量是否有同租户同会话多条 running（有则建唯一索引会失败，需先人工确认/停止旧团）
--   SELECT tenant_id, parent_thread_id, COUNT(*)
--     FROM public.assistant_expert_team_run
--    WHERE status = 'running'
--    GROUP BY tenant_id, parent_thread_id
--   HAVING COUNT(*) > 1;
--   -- 3) 存量行数（建索引前后应一致；索引不改变行数）
--   SELECT COUNT(*) FROM public.assistant_expert_team_run;
--
-- 锁影响：CREATE UNIQUE INDEX（非 CONCURRENTLY）会短暂持有 SHARE 锁阻塞写入；表当前为专家团新表、
--   行数很小，事务开头 SET LOCAL lock_timeout = '3s'（与 20261221_expert_autoread.sql /
--   20261222_expert_icon.sql / 20261223_weknora_kb.sql / 20261224_expert_team.sql 同口径），
--   超时即回滚，不长时间阻塞线上写入。
-- 回滚（如需撤销，手工执行）：
--   DROP INDEX IF EXISTS public.uk_asst_expert_team_run_running;

BEGIN;
SET LOCAL lock_timeout = '3s';

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_expert_team_run_running
    ON public.assistant_expert_team_run USING btree (tenant_id, parent_thread_id)
    WHERE status = 'running';

COMMIT;
-- ===================== 20261225_demo_mode.sql =====================
-- 演示模式（简化板 v2.0，2026-12-25 回执）增量迁移：参数行 + 演示成员角色与收窄授权 + 演示账号与专属额度
-- 0 条表结构变更（不改任何表/字段/索引）；全部语句幂等、可重复执行。
-- 说明：
--   1) demo.enabled 总开关行默认 false：系统设置页网页改 true/false 立即生效（走 ISysConfigService 缓存刷新），不重启后端；
--   2) 演示成员角色 demo_member（role_id=9100000101）按下方显式 menu_id 白名单授权，不授系统管理/平台运营/自动化/能力中心；
--   3) 演示账号 demo（user_id=9100000004）直接由本迁移幂等创建——库里存的是一串随机口令的 BCrypt 哈希（明文已丢弃、无人知道，
--      访客只走 /auth/demo/login 不验密码；管理员要手工登可在「用户管理」重置密码）。口令本身绝不写进 SQL / git。

BEGIN;

-- 1) 总开关参数（默认关）
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (2125500000000000001, '000000', '演示模式开关', 'demo.enabled', 'false', 'N', NULL, 1, now(), NULL, NULL,
        '演示模式总开关：true 开（登录页显示「进入演示」横条），false 关（隐藏入口、拒绝演示登录）；在系统设置页拨动开关即改此项，不用重启')
ON CONFLICT (tenant_id, config_key) DO NOTHING;

-- 2) 演示成员角色（del_flag 固定 '0'；pwd_change_required 只对 sys_user 有意义，且 '0' 同时兼容 boolean 与 char 列）
INSERT INTO public.sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, remark)
VALUES (9100000101, '000000', '演示成员', 'demo_member', 9, '5', 'f', 'f', '0', '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), '演示模式专用角色：画像与分析只读、任务中心基础、AI 助手会话；不能改登录方式')
ON CONFLICT (role_id) DO NOTHING;

-- 3) 收窄该角色的菜单与权限（先删该角色旧授权再按显式 menu_id 白名单插，不用 perms 反查以免误带 9001/12075）
DELETE FROM public.sys_role_menu WHERE role_id = 9100000101;

-- 2026-12-28 Q5：11928（后台记忆）改为租户配置页，不再授予演示成员（与 20261228_memory_menu_split.sql 一致）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 9100000101, m.menu_id FROM public.sys_menu m
WHERE m.menu_id = ANY(ARRAY[12000,11986,9070,11979,11980,11981,9000,9005,9020,9040,11930,11920,11921,12060,12081,9150,11960]::bigint[]) AND m.status = '0'
ON CONFLICT DO NOTHING;

-- 若 user_id=9100000004 曾被软删占坑（且当前没有同名活跃 demo），先复活该行为正常 demo，避免主键冲突被静默跳过
UPDATE public.sys_user SET del_flag = '0', status = '0', user_name = 'demo', pwd_change_required = '0', update_time = now()
WHERE user_id = 9100000004 AND del_flag <> '0' AND tenant_id = '000000'
  AND NOT EXISTS (SELECT 1 FROM public.sys_user x WHERE x.tenant_id = '000000' AND x.user_name = 'demo' AND x.del_flag = '0');

-- 4) 演示账号本体（user_id=9100000004；已存在同名账号时不重复建，不覆盖已有密码）
INSERT INTO public.sys_user (user_id, tenant_id, dept_id, user_name, nick_name, user_type, email, phonenumber, sex, avatar, password, status, del_flag, create_dept, create_by, create_time, pwd_change_required, remark)
SELECT 9100000004, '000000', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1),
       'demo', '演示账号', 'sys_user', 'demo@smartdock.example', NULL, '0', NULL, '$2b$10$/l0DQbQi7E9wwQPJxBgkZeW5H002d3UIK5CvFt3/4nr5nV5fMZHZy',
       '0', '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), '0',
       '演示模式共用账号：访客一键进入，不能改密码/手机号/邮箱/第三方绑定；数据每天 04:00 自动复原'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_user u WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0')
  AND EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 9100000101 AND r.del_flag = '0')
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO public.sys_user_role (user_id, role_id)
SELECT u.user_id, 9100000101 FROM public.sys_user u
WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0'
  AND EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 9100000101 AND r.del_flag = '0')
ON CONFLICT DO NOTHING;

-- 5) 专属额度覆盖：30 回合/天 + 10 次联网搜索/天（仅 demo 用户）
INSERT INTO public.assistant_user_quota (id, tenant_id, user_id, round_limit_override, websearch_limit_override, unlimited, disabled, create_dept, create_by, create_time, update_by, update_time)
SELECT 2125500000000000101, u.tenant_id, u.user_id, 30, 10, 0, '0', (SELECT d.dept_id FROM public.sys_dept d WHERE d.tenant_id = '000000' AND d.status = '0' ORDER BY d.dept_id LIMIT 1), 1, now(), 1, now()
FROM public.sys_user u
WHERE u.tenant_id = '000000' AND u.user_name = 'demo' AND u.del_flag = '0'
ON CONFLICT (tenant_id, user_id) DO UPDATE SET round_limit_override = 30, websearch_limit_override = 10, disabled = '0', unlimited = 0, update_time = now();

COMMIT;
-- ===================== 20261226_admin_menu_refactor.sql =====================
-- ============================================================
-- 2026-12-26 企业后台菜单重排（平台运营 / 系统 / 风控 / AI 助手）
-- 对应拍板：2026-12-26 admin-menu-refactor（全部按推荐）
-- 终态要点：
--   1) 平台运营(6)：删 12071/12072 中间目录，10 个页面平铺直挂 6；
--      12073 按钮改挂 12074；隐藏页 9068=90 / 9096=100。
--   2) 风控中心(9080)：删文字分隔 11910，11900 自动处置转可见，8 页 order 10..80。
--   3) AI 助手(11930)：11920 / 12081 转隐藏并写入口remark；11928/12063/11927 可见 10/20/30。
--   4) 系统(1)：12075 改名部署形态并隐藏；107 保留入口 remark；三个分组恢复为
--      M / path='#' / component='ParentView' 可折叠容器，子页挂回组下（9+8+3 可见页）。
--   5) 顶层顺序：平台运营 10 / 风控 20 / 画像 30 / AI 40 / 任务 50 / 系统 60。
--   6) 角色授权：移动页/容器持有者补父节点；成员角色(5) 旧路由授权保持不动
--      （侧栏 6 页由前端 memberNav 过滤，旧会话/记忆/能力中心地址仍可直达）。
-- 可重复执行：全部为幂等 UPDATE / DELETE / INSERT ... SELECT ... NOT EXISTS。
-- 基线同步：baseline/02_reference.sql 的 20261226_ADMIN_MENU_START 块、
--           baseline/04_role_menu.sql 末尾 2026-12-26 段；SysMenuStructureTest 校验同步。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 顶层模块顺序
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 6;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9080;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12000;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11930;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9000;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1;

-- 2) 平台运营(6)：10 个页面平铺直挂 6，删除 12071/12072 中间目录
UPDATE public.sys_menu SET parent_id = 6, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 121;
UPDATE public.sys_menu SET parent_id = 6, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET parent_id = 6, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12074;
UPDATE public.sys_menu SET parent_id = 6, order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9060;
UPDATE public.sys_menu SET parent_id = 6, order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
UPDATE public.sys_menu SET parent_id = 6, order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9069;
UPDATE public.sys_menu SET parent_id = 6, order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET parent_id = 6, order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9067;
UPDATE public.sys_menu SET parent_id = 6, order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET parent_id = 6, order_num = 100, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
-- 业务模块开关按钮 12073 改挂 12074，order 避开 12074 下其他子项，module_key 保持 core
UPDATE public.sys_menu SET parent_id = 12074, order_num = 99, module_key = 'core', update_time = CURRENT_TIMESTAMP WHERE menu_id = 12073;

-- 3) 风控中心(9080)：删除 11910 风控配置，页面直接挂 9080，11900 自动处置转可见
UPDATE public.sys_menu SET parent_id = 9080, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (9082, 9086, 11911);
UPDATE public.sys_menu SET visible = '0', order_num = 50,
  remark = 'L3/L4 可逆安全处置', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9081;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9085;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9082;
UPDATE public.sys_menu SET order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
UPDATE public.sys_menu SET order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;

-- 4) AI 助手(11930)：11920 会话 / 12081 数据保留说明转隐藏并补入口 remark
UPDATE public.sys_menu SET visible = '1', order_num = 40,
  remark = '入口菜单=11930（AI 助手→记忆/能力中心/管理；旧会话地址仍可直达）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11920;
UPDATE public.sys_menu SET visible = '1', order_num = 70,
  remark = '入口菜单=11930（AI 助手；账号菜单与工作台帮助另有入口）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 12081;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11928;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12063;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET order_num = 50,
  remark = '转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）；入口菜单=11927（管理→文档转换）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11997;
UPDATE public.sys_menu SET order_num = 60,
  remark = '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11936;

-- 5) 系统(1)：12075 更名部署形态并隐藏；107 补入口 remark；三组恢复 M 可折叠容器
UPDATE public.sys_menu SET menu_name = '部署形态', visible = '1', order_num = 1,
  remark = '入口菜单=1（头像菜单→部署形态；原系统设置入口仍保留）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 12075;
UPDATE public.sys_menu SET visible = '1', order_num = 2,
  remark = '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 保留）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;

UPDATE public.sys_menu SET menu_name = '后台管理', menu_type = 'M', parent_id = 1, order_num = 10,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（后台管理），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 12070;
UPDATE public.sys_menu SET menu_name = '运行监控', menu_type = 'M', parent_id = 1, order_num = 20,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（运行监控），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 2;
UPDATE public.sys_menu SET menu_name = '支持与反馈', menu_type = 'M', parent_id = 1, order_num = 30,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（支持与反馈），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 9180;

UPDATE public.sys_menu SET parent_id = 12070, order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 100;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 101;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 102;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 103;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 104;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 105;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 106;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 118;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 123;

UPDATE public.sys_menu SET parent_id = 2, order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE public.sys_menu SET parent_id = 2, order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE public.sys_menu SET parent_id = 2, order_num = 23, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE public.sys_menu SET parent_id = 2, order_num = 24, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE public.sys_menu SET parent_id = 2, order_num = 25, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE public.sys_menu SET parent_id = 2, order_num = 26, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE public.sys_menu SET parent_id = 2, order_num = 27, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE public.sys_menu SET parent_id = 2, order_num = 28, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;

UPDATE public.sys_menu SET parent_id = 9180, order_num = 31, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9150;
UPDATE public.sys_menu SET parent_id = 9180, order_num = 32, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET parent_id = 9180, order_num = 33, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;

-- 6) 删除被替换的中间目录 / 文字分隔菜单行（角色绑定在下面角色段先补后删）
DELETE FROM public.sys_menu WHERE menu_id IN (12071, 12072);
DELETE FROM public.sys_menu WHERE menu_id = 11910;

-- ============================================================
-- 角色授权（与 baseline/04_role_menu.sql 末尾 2026-12-26 段同步）
-- ============================================================

-- 7) 平台运营：任何持有被移动页/旧容器/按钮的角色补授父节点 6（先补后删旧绑定）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 6
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12071, 12072, 121, 122, 12074, 9060, 9066, 9069, 11940, 9067, 9068, 9096, 12073)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 6)
ON CONFLICT DO NOTHING;

-- 8) 系统三组恢复可折叠容器：持有组内任一直属子页的角色补对应组 M id 与祖先 1
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12070
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12070)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12070)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 2
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (500, 501, 109, 12010, 113, 117, 12001, 120)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 2)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 2)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9180
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9150, 9160, 9170)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9180)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9180)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 1
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (12075, 107, 133, 131, 130, 12070, 2, 9180, 100, 101, 102, 103, 104, 105, 106, 118, 123, 500, 501, 109, 12010, 113, 117, 12001, 120, 9150, 9160, 9170)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 1)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 1)
ON CONFLICT DO NOTHING;

-- 9) 风控：持有 11910 或 9082/9086/11911 的角色补授 9080
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 9080
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11910, 9082, 9086, 11911)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 9080)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 9080)
ON CONFLICT DO NOTHING;

-- 10) AI 助手：持有 11920/12081 的角色补授 11930
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11930
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (11920, 12081)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11930)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11930)
ON CONFLICT DO NOTHING;

-- 11) 公告权限：107 通知公告 + 9150 公告 确保超管/租户管理员/平台管理员拥有（成员不授 107）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM (VALUES (107), (9150)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (107), (9150)) AS m(menu_id)
WHERE r.role_key IN ('admin', 'tenant_admin', 'platform_admin')
  AND r.del_flag = '0'
  AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;

-- 12) 成员角色(5)：旧路由授权保持不动（拍板 Q7-1 / Q5-1）
--     Q7-1：工作台已经能做的会话、记忆、能力中心不在侧栏重复，但旧地址仍可直达；
--     因此不删除成员已有的 11920（会话）/ 11928（记忆）/ 12063（能力中心）及其父 11930。
--     成员侧栏只显示 6 页由前端 memberNav.ts 过滤实现；本迁移也不新增 107 / 12081 等管理页授权。
--     2026-12-28 Q5 更新：11928 已改为租户记忆管理页并由 20261228_memory_menu_split.sql 从成员角色收回；本段为当时口径。

-- 13) 删除被删菜单 12071/12072/11910 的遗留角色绑定
DELETE FROM public.sys_role_menu WHERE menu_id IN (12071, 12072, 11910);

-- 14) 平台管理员角色(8) 照抄超管(1) 此刻全部授权（含新增的 107/6/8 链路）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, x.menu_id
FROM public.sys_role r
CROSS JOIN (SELECT DISTINCT menu_id FROM public.sys_role_menu WHERE role_id = 1) x
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu y WHERE y.role_id = r.role_id AND y.menu_id = x.menu_id)
ON CONFLICT DO NOTHING;

-- 15) 租户套餐 menu_ids 同步（终审 P1）：剔除被删菜单 12071/12072/11910，
--     按套餐里持有的子页补齐新父节点/祖先，避免新建租户或同步套餐后丢页面或产生孤儿绑定。
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE((
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '6'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['121','122','12074','9060','9066','9069','11940','9067','9068','9096','12073']
    UNION ALL SELECT '12070' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['100','101','102','103','104','105','106','118','123']
    UNION ALL SELECT '2'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['500','501','109','12010','113','117','12001','120']
    UNION ALL SELECT '9180'  WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['9150','9160','9170']
    UNION ALL SELECT '9080'  WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['9081','9085','9007','9091','11900','9082','9086','11911']
    UNION ALL SELECT '11930' WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['11920','12081','11928','12063','11927','11997','11936']
    UNION ALL SELECT '1'     WHERE regexp_split_to_array(COALESCE(p.menu_ids, ''), '\s*,\s*') && ARRAY['12075','107','133','131','130','12070','2','9180','100','101','102','103','104','105','106','118','123','500','501','109','12010','113','117','12001','120','9150','9160','9170']
  ) u
  WHERE x <> '' AND x NOT IN ('12071', '12072', '11910')
), '')
WHERE COALESCE(p.menu_ids, '') <> '';

COMMIT;
-- ===================== 20261226_assistant_answer_preference.sql =====================
-- 2026-12-26 设置页「回答偏好」（2026-12-25 智能体工作台体验板 顺手必修 6）DDL：
--   assistant_user_pref 新增 1 列 answer_preference（用户自填的回答风格/格式偏好，最多 200 字）
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_user_pref 新增：
--     answer_preference varchar(200) NOT NULL DEFAULT ''  空串=默认风格；写进主助手系统提示词
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；COMMENT ON 幂等。不删除/不改名/不改既有列类型，
--   不回填存量行（存量行默认空串，行为与升级前一致）。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, character_maximum_length, is_nullable, column_default
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_user_pref'
--      AND column_name = 'answer_preference';
--   SELECT count(*) AS user_pref_rows FROM public.assistant_user_pref;
--   -- 执行后复核：预期所有存量行 answer_preference = ''
--   SELECT count(*) FILTER (WHERE answer_preference <> '') AS pref_set_rows,
--          count(*) AS total_rows
--     FROM public.assistant_user_pref;
--
-- 锁影响：PostgreSQL 11+ ADD COLUMN 带常量 DEFAULT 为元数据级操作、不重写表；仍取
--   ACCESS EXCLUSIVE 锁至 COMMIT，该表行数很少，无低峰窗口要求。SET LOCAL lock_timeout = '3s'
--   等锁超过 3 秒直接失败（可重复执行，重跑即可）。
--
-- 回滚（仅删本迁移新增对象；本批不执行）：
--   ALTER TABLE public.assistant_user_pref DROP COLUMN IF EXISTS answer_preference;

BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.assistant_user_pref
    ADD COLUMN IF NOT EXISTS answer_preference character varying(200) DEFAULT '' NOT NULL;

COMMENT ON COLUMN public.assistant_user_pref.answer_preference IS '回答偏好：用户自填的风格/格式说明（最多 200 字，空串=默认风格），写进主助手系统提示词';

COMMIT;
-- ===================== 20261227_assistant_conversation_read.sql =====================
-- 2026-12-27 智能体工作台对齐 ZCode · Q6 归档时间 + Q10 已读时间 DDL：
--   assistant_conversation 新增 archived_at（Q6 归档排序 / 恢复清空）与 last_read_at（Q10 未读判定）
--   工单只指定三份 20261227_*.sql，故 Q6 与 Q10 两列合并在本迁移（baseline/01_schema.sql 已同步）。
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_conversation 新增：
--     archived_at timestamp without time zone  归档时间；归档时写当前时间，恢复时清空
--     last_read_at timestamp without time zone 最近已读时间；Q10 未读判定用
--   回填：
--     既有 status='ARCHIVED' 且 archived_at IS NULL 的行回填 COALESCE(update_time, create_time)
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；COMMENT ON 幂等；回填只命中 archived_at IS NULL，
--   重跑不会覆盖已有归档时间。不删除/不改名/不改既有列类型。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_conversation'
--      AND column_name IN ('archived_at', 'last_read_at');
--   SELECT count(*) FILTER (WHERE status = 'ARCHIVED' AND archived_at IS NULL) AS to_backfill,
--          count(*) AS total_rows
--     FROM public.assistant_conversation;
--   -- 执行后复核：预期 to_backfill = 0，且 ARCHIVED 行 archived_at 非空
--   SELECT count(*) FILTER (WHERE status = 'ARCHIVED' AND archived_at IS NULL) AS still_missing,
--          count(*) FILTER (WHERE status = 'ARCHIVED' AND archived_at IS NOT NULL) AS archived_filled
--     FROM public.assistant_conversation;
--
-- 锁影响：PostgreSQL 11+ ADD COLUMN 无 DEFAULT 为元数据级操作；回填 UPDATE 会写存量 ARCHIVED 行，
--   SET LOCAL lock_timeout = '3s' 等锁超过 3 秒直接失败（可重复执行，重跑即可）。
--
-- 回滚（仅删本迁移新增列；本批不执行）：
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS archived_at;
--   ALTER TABLE public.assistant_conversation DROP COLUMN IF EXISTS last_read_at;

BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS archived_at timestamp without time zone;

ALTER TABLE public.assistant_conversation
    ADD COLUMN IF NOT EXISTS last_read_at timestamp without time zone;

-- 存量已归档会话回填归档时间：优先 update_time（最后一次写入时间），缺失回落 create_time
UPDATE public.assistant_conversation
SET archived_at = COALESCE(update_time, create_time)
WHERE status = 'ARCHIVED' AND archived_at IS NULL;

COMMENT ON COLUMN public.assistant_conversation.archived_at IS '归档时间（Q6 归档管理：归档时写入，恢复时清空；按归档时间排序）';
COMMENT ON COLUMN public.assistant_conversation.last_read_at IS '最近已读时间（Q10 未读：最后消息晚于已读时间且最后一轮为后台自动轮次才算未读）';

COMMIT;
-- ===================== 20261227_assistant_conversation_share.sql =====================
-- 2026-12-27 智能体工作台对齐 ZCode · Q8-S 会话分享（assistant_conversation_share）DDL：
--   新增分享记录表：一条记录=一个公开只读/可导入链接
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_conversation_share 新表：
--     id / tenant_id / owner_user_id / conversation_id / title / token / permission /
--     turn_indexes / expires_at / revoked_at / last_access_time / access_count / create_time
--     主键 PRIMARY KEY (id)；CHECK (permission IN ('view', 'import'))
--   新索引：
--     uk_asst_conv_share_token（token 全局唯一）
--     idx_asst_conv_share_owner（tenant_id, owner_user_id, create_time DESC, id DESC）
--
-- 可重复执行：CREATE TABLE IF NOT EXISTS / CREATE INDEX IF NOT EXISTS / COMMENT ON 幂等。
--   不删除/不改名/不改既有表。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT to_regclass('public.assistant_conversation_share') AS share_table;
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public' AND tablename = 'assistant_conversation_share';
--   -- 执行后复核：预期表存在且两个索引存在
--   SELECT count(*) AS share_rows FROM public.assistant_conversation_share;
--
-- 锁影响：新表创建/建索引只锁新表，不影响既有会话表；SET LOCAL lock_timeout = '3s' 防阻塞。
--
-- 回滚（仅删本迁移新增对象；本批不执行）：
--   DROP TABLE IF EXISTS public.assistant_conversation_share;

BEGIN;
SET LOCAL lock_timeout = '3s';

CREATE TABLE IF NOT EXISTS public.assistant_conversation_share (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    owner_user_id bigint NOT NULL,
    conversation_id bigint NOT NULL,
    title character varying(200) NOT NULL,
    token character varying(64) NOT NULL,
    permission character varying(16) NOT NULL,
    turn_indexes text,
    expires_at timestamp without time zone,
    revoked_at timestamp without time zone,
    last_access_time timestamp without time zone,
    access_count integer DEFAULT 0,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_conversation_share_pkey PRIMARY KEY (id),
    CONSTRAINT assistant_conversation_share_permission_check CHECK (permission IN ('view', 'import'))
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_conv_share_token ON public.assistant_conversation_share USING btree (token);
CREATE INDEX IF NOT EXISTS idx_asst_conv_share_owner ON public.assistant_conversation_share USING btree (tenant_id, owner_user_id, create_time DESC, id DESC);

COMMENT ON TABLE public.assistant_conversation_share IS '会话分享记录（Q8-S）：一条记录=一个公开只读/可导入链接；撤销写 revoked_at，删除为物理删；token 全局唯一';
COMMENT ON COLUMN public.assistant_conversation_share.id IS '分享记录 id（雪花主键）';
COMMENT ON COLUMN public.assistant_conversation_share.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_conversation_share.owner_user_id IS '分享创建者（会话归属用户）';
COMMENT ON COLUMN public.assistant_conversation_share.conversation_id IS '被分享的会话 id';
COMMENT ON COLUMN public.assistant_conversation_share.title IS '分享标题（快照；导入后新会话标题=原标题+（来自分享））';
COMMENT ON COLUMN public.assistant_conversation_share.token IS '32 位随机分享 token（唯一索引，公开访问只按 token 查）';
COMMENT ON COLUMN public.assistant_conversation_share.permission IS '访问权限：view=仅查看，import=可导入继续';
COMMENT ON COLUMN public.assistant_conversation_share.turn_indexes IS '选中的回合编号 JSON 数组文本；NULL/空=全部已完成回合';
COMMENT ON COLUMN public.assistant_conversation_share.expires_at IS '过期时间；NULL=永久有效';
COMMENT ON COLUMN public.assistant_conversation_share.revoked_at IS '撤销时间；非空=已撤销失效';
COMMENT ON COLUMN public.assistant_conversation_share.last_access_time IS '最近一次访问时间';
COMMENT ON COLUMN public.assistant_conversation_share.access_count IS '累计访问/导入次数';
COMMENT ON COLUMN public.assistant_conversation_share.create_time IS '创建时间';

COMMIT;
-- ===================== 20261227_assistant_message_superseded.sql =====================
-- 2026-12-27 智能体工作台对齐 ZCode · Q8-E 消息回退（append-only superseded_at）DDL：
--   assistant_message 新增 1 列 superseded_at（退出当前对话时间；非空=已被编辑退出，行不物理删）
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   assistant_message 新增：
--     superseded_at timestamp without time zone  空=有效消息；非空=历史回放/最新读取/分享均不再返回
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；COMMENT ON 幂等。不删除/不改名/不改既有列类型，
--   存量行保持 NULL（既有消息行为不变）；回退走 UPDATE 标记，不物理删除任何消息。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, is_nullable
--     FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'assistant_message'
--      AND column_name = 'superseded_at';
--   SELECT count(*) AS assistant_message_rows FROM public.assistant_message;
--   -- 执行后复核：预期所有存量行 superseded_at IS NULL
--   SELECT count(*) FILTER (WHERE superseded_at IS NOT NULL) AS superseded_rows,
--          count(*) AS total_rows
--     FROM public.assistant_message;
--
-- 锁影响：PostgreSQL 11+ ADD COLUMN 无 DEFAULT 为元数据级操作、不重写表；仍取
--   ACCESS EXCLUSIVE 锁至 COMMIT。assistant_message 可能较大，SET LOCAL lock_timeout = '3s'
--   等锁超过 3 秒直接失败（可重复执行，重跑即可）。
--
-- 回滚（仅删本迁移新增列；本批不执行）：
--   ALTER TABLE public.assistant_message DROP COLUMN IF EXISTS superseded_at;

BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.assistant_message
    ADD COLUMN IF NOT EXISTS superseded_at timestamp without time zone;

COMMENT ON COLUMN public.assistant_message.superseded_at IS '退出当前对话时间（Q8-E append-only 回退：非空=已被编辑退出，历史回放/最新读取/分享不再返回，行不物理删除）';

COMMIT;
-- ===================== 20261227_automation_interval.sql =====================
-- 2026-12-27 Q5（智能体工作台对齐 ZCode）自动化调度补间隔 DDL：
--   automation 新增 2 列 + 放宽日程类型约束：
--     schedule_interval     integer  「每 N」的 N（1–200）；仅间隔类型有值，每天 / 每周 / 内置为 NULL
--     schedule_anchor_date  date     天 / 周 / 月 / 年的节奏锚点日（新建 = 当天；改了调度 = 改的那天）；
--                                     分钟 / 小时是固定格子、每天 / 每周 / 内置不用，均为 NULL
--   ck_automation_schedule 放宽为 DAILY / WEEKLY / BUILTIN + MINUTE / HOUR / DAY / WEEK / MONTH / YEAR，
--     并要求间隔类型必须带 1–200 的间隔（应用层已校验，这里兜底：写不进「算不出下次」的行）。
--
-- 覆盖清单（与 baseline/01_schema.sql 同步；deploy/sql/initdb 由 DeploySqlSyncTest 钉着）：
--   automation 新增：schedule_interval integer、schedule_anchor_date date
--   automation 约束：ck_automation_schedule 删旧建新（同名）
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；约束 DROP IF EXISTS 后 ADD。不删除/不改名/不改既有列类型，
--   不回填存量行（存量行都是 DAILY / WEEKLY / BUILTIN，升级后行为与升级前一致）。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type FROM information_schema.columns
--    WHERE table_schema = 'public' AND table_name = 'automation' AND column_name LIKE 'schedule%'
--    ORDER BY ordinal_position;
--   SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_automation_schedule';
--   -- 存量行的类型分布：预期只有 DAILY / WEEKLY / BUILTIN，否则新约束建不起来
--   SELECT schedule_type, count(*) FROM public.automation GROUP BY 1;
--   SELECT count(*) AS automation_rows FROM public.automation;
--   -- 执行后复核：预期两列已存在、约束定义含 'MINUTE'、行数不变
--
-- 锁影响：ADD COLUMN（无 DEFAULT）与 ADD CONSTRAINT 校验存量行都取 ACCESS EXCLUSIVE 锁至 COMMIT；
--   automation 表行数很小（每人最多 5 条 + 每租户 1 条内置），无低峰窗口要求。
--   SET LOCAL lock_timeout = '3s'：等锁超过 3 秒直接失败（可重复执行，重跑即可）。
--
-- 回滚（仅删本迁移新增对象；回滚前先把间隔类型的行改回每天或停用，否则旧约束建不回去）：
--   ALTER TABLE public.automation DROP CONSTRAINT IF EXISTS ck_automation_schedule;
--   ALTER TABLE public.automation ADD CONSTRAINT ck_automation_schedule
--     CHECK (((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying])::text[])));
--   ALTER TABLE public.automation DROP COLUMN IF EXISTS schedule_anchor_date;
--   ALTER TABLE public.automation DROP COLUMN IF EXISTS schedule_interval;

BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS schedule_interval integer;
ALTER TABLE public.automation
    ADD COLUMN IF NOT EXISTS schedule_anchor_date date;

ALTER TABLE public.automation
    DROP CONSTRAINT IF EXISTS ck_automation_schedule;
ALTER TABLE public.automation
    ADD CONSTRAINT ck_automation_schedule CHECK (
        ((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying, 'MINUTE'::character varying, 'HOUR'::character varying, 'DAY'::character varying, 'WEEK'::character varying, 'MONTH'::character varying, 'YEAR'::character varying])::text[]))
        AND (
            ((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying])::text[]))
            OR (schedule_interval IS NOT NULL AND schedule_interval >= 1 AND schedule_interval <= 200)
        )
    );

COMMENT ON COLUMN public.automation.schedule_interval IS '「每 N」的 N（1–200）：仅间隔类型 MINUTE/HOUR/DAY/WEEK/MONTH/YEAR 有值，每天/每周/内置为 NULL';
COMMENT ON COLUMN public.automation.schedule_anchor_date IS '天/周/月/年间隔的节奏锚点日（新建=当天；改了调度=改的那天）；分钟/小时是固定格子，每天/每周/内置不用，均为 NULL';

COMMIT;
-- ===================== 20261227_menu_names_icons.sql =====================
-- ============================================================
-- 2026-12-27 菜单改名与图标补齐（板 Q8 N-01 / N-02）
-- 只改 menu_name 与 icon：不改 perms、path、menu_id、parent_id，旧地址与角色授权照旧。
-- 改名（3 处）：
--   11927「管理」        → 「AI 助手管理」
--    9091「内容安全词库」→ 「敏感词库」
--   11911「内容机检」    → 「机检开关」
-- 图标补齐（12 处；共用图标组只保留 1 个页面用原图标，其余换成当前无人使用的语义图标）：
--   9070 用户画像       user     → people
--   11981 画像分群      peoples  → user-group
--   11979 画像工作室    edit     → magic
--   9007 文件审核       upload   → shield
--   122  租户套餐管理   form     → shopping
--   9170 反馈中心       email    → chat
--   9040 数据看板       chart    → data-line
--   11980 画像 RFM      chart    → rate
--   11940 积分套餐      money    → coin
--   11927 AI 助手管理   tool     → ai-brain
--   9160 更新日志       log      → documentation
--   9086 白名单         lock     → checkbox
-- 终态：49 个可见 C 页面各用不同图标（49 个图标，0 处共用）。
-- 可重复执行：全部为幂等 UPDATE，按 menu_id 定位稳定库已有行，不插不删。
-- 基线同步：baseline/02_reference.sql 的 20261227_MENU_NAMES_ICONS_START 块；
--           SysMenuStructureTest 校验同步与可重复执行。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 菜单改名（只改 menu_name）
UPDATE public.sys_menu SET menu_name = 'AI 助手管理', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET menu_name = '敏感词库', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET menu_name = '机检开关', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;

-- 2) 图标补齐（拆开共用图标，每页一个）
UPDATE public.sys_menu SET icon = 'people', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9070;
UPDATE public.sys_menu SET icon = 'user-group', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11981;
UPDATE public.sys_menu SET icon = 'magic', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11979;
UPDATE public.sys_menu SET icon = 'shield', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET icon = 'shopping', update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET icon = 'chat', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;
UPDATE public.sys_menu SET icon = 'data-line', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9040;
UPDATE public.sys_menu SET icon = 'rate', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11980;
UPDATE public.sys_menu SET icon = 'coin', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET icon = 'ai-brain', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET icon = 'documentation', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET icon = 'checkbox', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;

COMMIT;

-- ============================================================
-- 逆操作（回滚用，默认注释不执行；需要回滚时取消注释后执行）
-- 把名字与图标改回旧值；只改 menu_name / icon，不碰权限与授权。
-- ============================================================
-- BEGIN;
-- SET LOCAL lock_timeout = '3s';
-- -- 1) 名字改回旧值
-- UPDATE public.sys_menu SET menu_name = '管理', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
-- UPDATE public.sys_menu SET menu_name = '内容安全词库', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
-- UPDATE public.sys_menu SET menu_name = '内容机检', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;
-- -- 2) 图标改回旧值
-- UPDATE public.sys_menu SET icon = 'user', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9070;
-- UPDATE public.sys_menu SET icon = 'peoples', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11981;
-- UPDATE public.sys_menu SET icon = 'edit', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11979;
-- UPDATE public.sys_menu SET icon = 'upload', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
-- UPDATE public.sys_menu SET icon = 'form', update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
-- UPDATE public.sys_menu SET icon = 'email', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;
-- UPDATE public.sys_menu SET icon = 'chart', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9040;
-- UPDATE public.sys_menu SET icon = 'chart', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11980;
-- UPDATE public.sys_menu SET icon = 'money', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
-- UPDATE public.sys_menu SET icon = 'tool', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
-- UPDATE public.sys_menu SET icon = 'log', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
-- UPDATE public.sys_menu SET icon = 'lock', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
-- COMMIT;
-- ===================== 20261227_ui_fix_changelog.sql =====================
-- ============================================================
-- 2026-12-27 更新日志：企业后台 + 工作台界面缺陷清零（板 20261227-ui-defect-audit v1.1）
-- 可重复执行：按 version 唯一索引防重（ON CONFLICT (version) WHERE del_flag='0' DO NOTHING）
-- 基线说明：更新日志条目自 v1.11.3 起由增量迁移 / 页面发布维护，baseline 不收录。
-- 回滚：DELETE FROM dcs_changelog WHERE log_id=2026122712000000001 AND version='v1.16.2';
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

INSERT INTO public.dcs_changelog
    (log_id, version, title, items, target_tenants, status, publish_time,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
VALUES
    (2026122712000000001,
     'v1.16.2',
     '企业后台与工作台体验清理：46 处界面缺陷修复、文案人话化、菜单图标区分',
     '[{"type":"fix","text":"后台和工作台的 46 处界面小毛病修掉了：设置页空列表按钮能点、知识库连接能取消、删除确认默认停在「取消」、手机窄屏下角色/租户套餐/风控规则/页签不再被截；我的消息能看全文，悬浮助手球不再压住最后一行。"},{"type":"optimize","text":"首页和文案更贴近使用者：成员首页换成「从这里开始」三件事，后台页头统一为标题加一行说明；数据源显示名改为「业务事件」，扩展市场版本号与更新日志一致，菜单和侧栏图标区分开，页面标签页标题跟着页面变。"},{"type":"optimize","text":"密钥与计费页更好认：钥匙圆点改中性色并用文字说明状态，最后一把钥匙有不可删提示，危险按钮统一红色；用量与成本、账户与账单的指标卡与空态文案整理一致。"}]'::text,
     '["000000"]'::text,
     '1',
     CURRENT_TIMESTAMP,
     NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '0')
ON CONFLICT (version) WHERE del_flag = '0' DO NOTHING;

COMMIT;
-- ===================== 20261228_expert_kb_changelog.sql =====================
-- ============================================================
-- 2026-12-28 更新日志：专家、知识库与专门领域正式化（板 20261228-expert-kb-formal v1.17.0）
-- 可重复执行：按 version 唯一索引防重（ON CONFLICT (version) WHERE del_flag='0' DO NOTHING）
-- 基线说明：更新日志条目自 v1.11.3 起由增量迁移 / 页面发布维护，baseline 不收录。
-- 回滚：DELETE FROM dcs_changelog WHERE log_id=2026122812000000001 AND version='v1.17.0';
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

INSERT INTO public.dcs_changelog
    (log_id, version, title, items, target_tenants, status, publish_time,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
VALUES
    (2026122812000000001,
     'v1.17.0',
     '专家包扩充与来源分级、知识库检索引用可查、审慎专家拒绝硬答',
     '[{"type":"new","text":"专家包新增 4 个专家包（金融与财务、企业管理、文档与办公、计划与项目管理），另有 3 个包升级到新版本（产品与需求、研究与调研、健康与医疗）；每个包都附了验收记录（10 道验收题 + 7 项基础自检）。"},{"type":"optimize","text":"专家包加了来源分级（官方精选 / 社区验证 / 自导入），详情里能看到来源仓库和分级；健康与医疗、社工与个案、金融与财务三个审慎领域会写明免责声明与禁止事项，安装前需要确认。"},{"type":"new","text":"知识库页新增「检索与引用」区：可查看最近检索记录、问题文本、命中条数、延迟和结果（日志保留 90 天）；新装或升级后的审慎专家必须绑定知识库，知识库不可用时直接拒绝回答，不再硬答（存量审慎专家暂不改变行为）。"}]'::text,
     '["000000"]'::text,
     '1',
     CURRENT_TIMESTAMP,
     NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '0')
ON CONFLICT (version) WHERE del_flag = '0' DO NOTHING;

COMMIT;
-- ===================== 20261228_expert_kb_formal.sql =====================
-- 2026-12-28 专家、知识库与专门领域正式化 DDL（板 20261228-expert-kb-formal W5）：
--   三张既有表增量列 + 来源分级回填 + 知识库调用日志保留期索引；
--   不新增表、不改既有列类型、不碰白名单历史表、不建外键/序列。
--
-- 覆盖清单（与 baseline/01_schema.sql 同步；deploy/sql/initdb 副本由主代理同步）：
--   assistant_expert_package 新增列：
--     certification varchar(16) NOT NULL DEFAULT 'self'
--       CHECK ck_asst_expert_package_certification：official|verified|self
--     存量回填：source_kind='builtin' 且 certification='self' 的行置 'official'（zip 保持 self）
--   assistant_subagent_def 新增列：
--     kb_enforced char(1) NOT NULL DEFAULT '0'
--       CHECK ck_asst_subagent_def_kb_enforced：'0'|'1'
--     1=审慎专家强制绑定知识库且知识库不可用时拒绝回答（failurePolicy=BLOCK）；存量默认 0
--   kb_call_log 新增列：
--     query_text varchar(200)（可空；截断后的问题文本，去换行/控制字符；旧行 NULL；保留 90 天）
--   kb_call_log 新增索引：
--     idx_kb_call_log_time (create_time)（90 天保留期清理用）
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；CHECK 约束在 DO block 内按 pg_constraint 判存在后添加；
--   回填 UPDATE 带 certification='self' 谓词（第二次执行 0 行）；CREATE INDEX IF NOT EXISTS；COMMENT ON 幂等。
--   不插入业务数据，不删除/不改名/不改既有列类型，不碰白名单历史表。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, character_maximum_length, is_nullable, column_default
--     FROM information_schema.columns
--    WHERE table_schema='public'
--      AND ((table_name='assistant_expert_package' AND column_name='certification')
--        OR (table_name='assistant_subagent_def' AND column_name='kb_enforced')
--        OR (table_name='kb_call_log' AND column_name='query_text'))
--    ORDER BY table_name, column_name;
--   SELECT source_kind, count(*) AS rows FROM public.assistant_expert_package GROUP BY source_kind ORDER BY source_kind;
--   SELECT count(*) AS builtin_will_backfill FROM public.assistant_expert_package WHERE source_kind = 'builtin';
--   SELECT count(*) AS subagent_def_rows FROM public.assistant_subagent_def;
--   SELECT indexname FROM pg_indexes WHERE schemaname='public' AND indexname='idx_kb_call_log_time';
--
-- 锁影响：ADD COLUMN 带常量默认值在 PostgreSQL 11+ 为元数据操作、不重写表，毫秒级，但取 ACCESS EXCLUSIVE
--   锁并持有到 COMMIT；期间 assistant_expert_package / assistant_subagent_def / kb_call_log 读写排队。
--   三表行数很少（专家包每租户每包 1 行；kb_call_log 为检索账本），建议低峰窗口执行。
--   事务开头 SET LOCAL lock_timeout = '3s'（与既有迁移同口径）：等锁超过 3 秒直接失败，核实无长事务后重跑。
--   索引为普通 CREATE INDEX（非 CONCURRENTLY，可在事务内执行）；若 kb_call_log 存量大，可把建索引段
--   单独拆出改 CONCURRENTLY 执行，本文件不在线上高峰跑。
--
-- 交付后回滚（仅在需要撤销本迁移且已备份后执行；会丢失新增列数据与回填分级）：
--   DROP INDEX IF EXISTS public.idx_kb_call_log_time;
--   ALTER TABLE public.assistant_subagent_def DROP CONSTRAINT IF EXISTS ck_asst_subagent_def_kb_enforced;
--   ALTER TABLE public.assistant_subagent_def DROP COLUMN IF EXISTS kb_enforced;
--   ALTER TABLE public.assistant_expert_package DROP CONSTRAINT IF EXISTS ck_asst_expert_package_certification;
--   ALTER TABLE public.assistant_expert_package DROP COLUMN IF EXISTS certification;
--   ALTER TABLE public.kb_call_log DROP COLUMN IF EXISTS query_text;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. assistant_expert_package 增来源分级列（默认 self；旧内置包在第 4 步回填 official）
ALTER TABLE public.assistant_expert_package
    ADD COLUMN IF NOT EXISTS certification character varying(16) DEFAULT 'self'::character varying NOT NULL;

-- 2. assistant_subagent_def 增审慎专家知识库强制列（默认 0=存量/非审慎不强制）
ALTER TABLE public.assistant_subagent_def
    ADD COLUMN IF NOT EXISTS kb_enforced character(1) DEFAULT '0'::bpchar NOT NULL;

-- 3. kb_call_log 增截断问题文本列（可空；旧行 NULL）
ALTER TABLE public.kb_call_log
    ADD COLUMN IF NOT EXISTS query_text character varying(200);

-- 4. 存量回填：builtin 来源包分级=official；zip 保持默认 self（幂等：第二次执行影响 0 行）
UPDATE public.assistant_expert_package
SET certification = 'official'
WHERE source_kind = 'builtin'
  AND certification = 'self';

-- 5. CHECK 约束（按约束名判存在；重复执行跳过）
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'ck_asst_expert_package_certification'
           AND conrelid = 'public.assistant_expert_package'::regclass
    ) THEN
        ALTER TABLE public.assistant_expert_package
            ADD CONSTRAINT ck_asst_expert_package_certification
            CHECK (certification IN ('official', 'verified', 'self'));
    END IF;
END $$;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'ck_asst_subagent_def_kb_enforced'
           AND conrelid = 'public.assistant_subagent_def'::regclass
    ) THEN
        ALTER TABLE public.assistant_subagent_def
            ADD CONSTRAINT ck_asst_subagent_def_kb_enforced
            CHECK (kb_enforced IN ('0', '1'));
    END IF;
END $$;

-- 6. kb_call_log 保留期清理查询索引（create_time 单列，清理任务按时间删）
CREATE INDEX IF NOT EXISTS idx_kb_call_log_time
    ON public.kb_call_log USING btree (create_time);

-- 7. 中文注释（与 baseline/01_schema.sql 终态一致；重复执行幂等）
COMMENT ON TABLE public.assistant_expert_package IS '专家包（租户级已装包）：唯一键 (tenant_id, package_id)；重复安装/更新修改本行并切换 current_version，不新增行；certification 记来源分级';
COMMENT ON COLUMN public.assistant_expert_package.certification IS '来源分级：official=官方精选，verified=社区验证，self=自导入；旧内置包回填 official，ZIP 自导入保持 self';
COMMENT ON COLUMN public.assistant_subagent_def.kb_enforced IS '审慎专家知识库强制标记：1=审慎专家必须绑定知识库且知识库不可用时拒绝回答（failurePolicy=BLOCK），0=不强制（存量默认 0）';
COMMENT ON TABLE public.kb_call_log IS '外接知识库检索调用账本（append-only）：存截断后的 query_text 与 query_hash，不存回答/片段/凭据；保留 90 天';
COMMENT ON COLUMN public.kb_call_log.query_hash IS '检索 query 的 SHA-256 哈希（与 query_text 并存；旧行 query_text 为 NULL 时仅哈希可查）';
COMMENT ON COLUMN public.kb_call_log.query_text IS '检索问题文本（截断 200 字、去换行/控制字符后写入；可空，旧行 NULL；不存回答/片段/凭据；保留 90 天）';

COMMIT;
-- ===================== 20261228_memory_menu_split.sql =====================
-- ============================================================
-- 2026-12-28 企业后台「记忆」菜单拆分（拍板 Q5 方案 1）
-- 1) 菜单 11928「记忆」从个人记忆页改为租户长期记忆管理页：
--    component: smartdock/assistant/memory/index -> smartdock/assistant/memory/TenantMemoryAdmin
--    perms:     smartdock:assistant:use -> smartdock:assistant:config
--    path 保持 memory（URL /ai/memory）；remark 更新为租户长期记忆设置。
-- 2) 角色授权：持 11927（AI 助手管理）的角色幂等补授 11928（含租户管理员角色 6）；
--    角色 6 显式保留 11928；收回不持 11927 且非角色 6 的普通成员角色（角色 5、演示成员 9100000101 等）对 11928 的绑定。
-- 3) 租户套餐 menu_ids：含 11927 的套餐保留/补齐 11928，不含 11927 的套餐移除 11928。
-- 可重复执行：UPDATE 按 menu_id 定位；INSERT 带 NOT EXISTS/ON CONFLICT；DELETE 条件幂等；套餐重建用 string_agg(DISTINCT)。
-- 基线同步：baseline/02_reference.sql 的 20261228_MEMORY_MENU_START 块；
--           baseline/04_role_menu.sql 末尾的 20261228_MEMORY_ROLE_MENU_START 块。
-- SysMenuStructureTest 校验基线/迁移同步、幂等与逆操作。
-- 锁影响：只改 sys_menu / sys_role_menu / sys_tenant_package 三张元数据小表，短事务；建议低峰执行。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 菜单 11928 终态
UPDATE public.sys_menu
SET component = 'smartdock/assistant/memory/TenantMemoryAdmin',
    perms = 'smartdock:assistant:config',
    remark = '租户长期记忆设置（长期记忆总开关/自动记/自动整理）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 11928;

-- 2) 角色授权：持 11927（AI 助手管理）的角色幂等补授 11928
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 11928
FROM public.sys_role_menu rm
WHERE rm.menu_id = 11927
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11928)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11928)
ON CONFLICT DO NOTHING;

-- 3) 角色 6（租户管理员）显式保留 11928
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 11928
WHERE EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 6)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11928)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 6 AND x.menu_id = 11928)
ON CONFLICT DO NOTHING;

-- 4) 收回不持 11927 且非角色 6 的普通成员角色（角色 5 成员、演示成员 9100000101 等）对 11928 的绑定
DELETE FROM public.sys_role_menu rm
USING public.sys_role r
WHERE r.role_id = rm.role_id
  AND rm.menu_id = 11928
  AND rm.role_id <> 6
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11927);

-- 5) 租户套餐 menu_ids：含 11927 的套餐保留/补齐 11928，不含 11927 的套餐移除 11928
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE((
  SELECT string_agg(DISTINCT x, ',')
  FROM (
    SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
    UNION ALL SELECT '11928' WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11927,%'
  ) u
  WHERE x <> ''
    AND (x <> '11928' OR (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11927,%')
), '')
WHERE COALESCE(p.menu_ids, '') <> '';

COMMIT;

-- ============================================================
-- 逆操作（回滚用，默认注释不执行；需要回滚时取消注释后执行）
-- 说明：
--   1) 菜单 11928 恢复为原个人记忆页（component / perms / remark 改回旧值）；
--   2) 恢复角色 5（成员）对 11928 的绑定；演示成员角色 9100000101 当前白名单（20261225 起）不含 11928，不再无条件补回，
--      若执行前备份显示演示角色原有 11928，请按备份恢复；
--   3) 收回本次按 11927 派生给其它角色的 11928（角色 6 原有绑定保留；若该角色执行前原本就有 11928，请按执行前备份核对）；
--   4) 套餐 menu_ids：含 11927 的套餐补回 11928；不含 11927 的套餐历史值无法从当前数据反推，
--      如需精确回滚请用执行前备份的 sys_tenant_package 快照恢复。
-- ============================================================
-- BEGIN;
-- SET LOCAL lock_timeout = '3s';
-- -- 1) 菜单恢复旧值
-- UPDATE public.sys_menu SET component = 'smartdock/assistant/memory/index', perms = 'smartdock:assistant:use', remark = '本人记忆(试点期空态)', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11928;
-- -- 2) 恢复角色 5 与演示成员对 11928 的绑定
-- INSERT INTO public.sys_role_menu (role_id, menu_id)
-- SELECT 5, 11928
-- WHERE EXISTS (SELECT 1 FROM public.sys_role r WHERE r.role_id = 5)
--   AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 11928)
--   AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 5 AND x.menu_id = 11928)
-- ON CONFLICT DO NOTHING;
-- -- 3) 收回本次派生给持 11927 角色的 11928（角色 6 保留）
-- DELETE FROM public.sys_role_menu rm
-- USING public.sys_role r
-- WHERE r.role_id = rm.role_id
--   AND rm.menu_id = 11928
--   AND rm.role_id <> 6
--   AND EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 11927);
-- -- 4) 套餐 menu_ids：含 11927 的补回 11928（其余套餐请按执行前备份恢复）
-- UPDATE public.sys_tenant_package p
-- SET menu_ids = (
--   SELECT string_agg(DISTINCT x, ',')
--   FROM (
--     SELECT trim(unnest(string_to_array(COALESCE(p.menu_ids, ''), ','))) AS x
--     UNION ALL SELECT '11928' WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11927,%'
--   ) u
--   WHERE x <> ''
-- )
-- WHERE COALESCE(p.menu_ids, '') <> '';
-- COMMIT;
-- ===================== 20261229_credit_first_pricing.sql =====================
-- ============================================================
-- 2026-12-29 积分优先定价（拍板 20261229-credit-pricing-board v2.0 方案 A）
-- 独立积分价目：不填人民币单价也能在积分模式下按积分价选模型/扣分；
-- 老模型未填积分价时继续按旧人民币价换算兜底（1 元 = 100 积分）。
-- 可重复执行：ADD COLUMN IF NOT EXISTS + COMMENT；不回填旧数据。
-- 回滚：DROP COLUMN IF EXISTS 五个新列（旧逻辑不读取这些列，可直接回退）
-- ============================================================

BEGIN;

ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_pricing_mode character varying(16);
ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_input_per_million numeric(14,6);
ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_cached_input_per_million numeric(14,6);
ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_output_per_million numeric(14,6);
ALTER TABLE public.ai_config ADD COLUMN IF NOT EXISTS credit_per_call numeric(12,4);

COMMENT ON COLUMN public.ai_config.credit_pricing_mode IS '积分定价方式：TOKEN=按量（每百万 token 积分）/ PER_CALL=按次积分 / FREE=免费；空=未填，按旧人民币价换算';
COMMENT ON COLUMN public.ai_config.credit_input_per_million IS '按量积分价：输入 每百万 token 扣多少积分（credit_pricing_mode=TOKEN 时必填）';
COMMENT ON COLUMN public.ai_config.credit_cached_input_per_million IS '按量积分价：缓存输入 每百万 token 扣多少积分（可空，空则同输入价）';
COMMENT ON COLUMN public.ai_config.credit_output_per_million IS '按量积分价：输出 每百万 token 扣多少积分（credit_pricing_mode=TOKEN 时必填）';
COMMENT ON COLUMN public.ai_config.credit_per_call IS '按次积分价：每次调用扣多少积分（credit_pricing_mode=PER_CALL 时必填）';

COMMIT;
-- ===================== 20261229_pages_defect_audit_01_menu_remark.sql =====================
-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 批 A · Q2.3
-- 写操作审计隐藏页（sys_menu 11936）的 activeMenu 入口改为有效可见叶子
--   /ai/assistant-admin（11927「管理」，visible='0' 且非改道目标）。
-- remark 约定：以 "/" 开头时，SysMenuServiceImpl.extractActiveMenu 直接取路径，
-- 取到「；」/「入口菜单=」/ 空白为止；后续说明保留给 G5 门禁（入口菜单=12063 仍须存在）。
--
-- 幂等：WHERE remark IS DISTINCT FROM 新值；重复执行 0 行、不改 update_time。
-- 回滚：
--   UPDATE public.sys_menu SET remark = '助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）',
--     update_time = CURRENT_TIMESTAMP WHERE menu_id = 11936;
-- ============================================================

BEGIN;

UPDATE public.sys_menu
SET remark = '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 11936
  AND remark IS DISTINCT FROM '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）';

COMMIT;
-- ===================== 20261229_pages_defect_audit_02_reference_data.sql =====================
-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 批 B/D · Q4.2 / Q4.9 / Q4.10 / Q8.6 / Q8.9 / Q8.5
-- 参考数据与种子口径修正（仅改展示文案/占位，不改业务逻辑与登录依赖）：
--   Q4.2  risk_rule GLOBAL 行英文描述 → 中文「全部事件总分兜底定级」
--   Q4.9  sys_config 英文 remark → 中文；sys.user.initPassword 的 remark 去掉明文 123456
--         （config_value 保持 123456 不动：账号初始化/重置密码校验依赖，改坏登录）
--   Q4.10 sys_client 明文演示密钥 pc123/app123 → 占位 ******（client_id 不变；登录只按 client_id 查客户端）
--   Q8.6  sensitive_word 4 条备注去「演示:」/「演示词条」
--   Q8.9  ai_doc_domain 两条备注 + ai_model_price 一条备注去「快刀批 Q9」（不改历史 migration 2026-10-20_assistant_9req_quickfix.sql）
--   Q8.5  sys_tenant 000000 的 license_number='0' → NULL（页面按未填写展示）
--
-- 幂等：全部条件带旧值匹配 / IS DISTINCT FROM；重复执行 0 行。
-- 回滚（逐项还原旧值）：
--   UPDATE public.risk_rule SET description='Global aggregate risk policy' WHERE rule_id=9500000000006 AND description='全部事件总分兜底定级';
--   UPDATE public.ai_doc_domain SET remark='MiniMax 国内站 API（快刀批 Q9）' WHERE domain_id=2110200000000000001 AND remark='MiniMax 国内站 API';
--   UPDATE public.ai_doc_domain SET remark='MiniMax 国内站开放平台（快刀批 Q9）' WHERE domain_id=2110200000000000002 AND remark='MiniMax 国内站开放平台';
--   UPDATE public.ai_model_price SET remark='MiniMax 国内站定价种子（快刀批 Q9）；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行' WHERE price_id=900000000000003105 AND remark='MiniMax 国内站定价种子；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行';
--   UPDATE public.sensitive_word SET remark='演示词条' WHERE word_id=2074080062421913601 AND remark='通用词条';
--   UPDATE public.sensitive_word SET remark='演示: 营销诈骗类拦截' WHERE word_id=1910000000701 AND remark='营销诈骗类拦截';
--   UPDATE public.sensitive_word SET remark='演示: 命中转人工复核' WHERE word_id=1910000000702 AND remark='命中转人工复核';
--   UPDATE public.sensitive_word SET remark='演示: 命中打码' WHERE word_id=1910000000703 AND remark='命中打码';
--   UPDATE public.sys_client SET client_secret='pc123' WHERE id=1 AND client_secret='******';
--   UPDATE public.sys_client SET client_secret='app123' WHERE id=2 AND client_secret='******';
--   UPDATE public.sys_config SET remark='初始化密码 123456' WHERE config_key='sys.user.initPassword' AND remark='初始化密码（默认值，页面不显示明文）';
--   （stuck.warn.hours / stuck.remind.max.count / attachment.compare.max-mb / assistant.* 三条原文见 02_reference.sql 旧种子）
--   UPDATE public.sys_tenant SET license_number='0' WHERE tenant_id='000000' AND license_number IS NULL;
-- ============================================================

BEGIN;

-- Q4.2 风控 GLOBAL 规则描述中文化
UPDATE public.risk_rule
SET description = '全部事件总分兜底定级'
WHERE rule_id = 9500000000006
  AND description = 'Global aggregate risk policy';

-- Q8.9 识别域名备注去掉内部批次尾注（历史 migration 保持原样，只修库内现值 + baseline）
UPDATE public.ai_doc_domain
SET remark = 'MiniMax 国内站 API'
WHERE domain_id = 2110200000000000001
  AND remark = 'MiniMax 国内站 API（快刀批 Q9）';

UPDATE public.ai_doc_domain
SET remark = 'MiniMax 国内站开放平台'
WHERE domain_id = 2110200000000000002
  AND remark = 'MiniMax 国内站开放平台（快刀批 Q9）';

UPDATE public.ai_model_price
SET remark = 'MiniMax 国内站定价种子；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行'
WHERE price_id = 900000000000003105
  AND remark = 'MiniMax 国内站定价种子（快刀批 Q9）；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行';

-- Q8.6 敏感词演示备注去演示字样（保留业务含义）
UPDATE public.sensitive_word
SET remark = '通用词条'
WHERE word_id = 2074080062421913601
  AND remark = '演示词条';

UPDATE public.sensitive_word
SET remark = '营销诈骗类拦截'
WHERE word_id = 1910000000701
  AND remark = '演示: 营销诈骗类拦截';

UPDATE public.sensitive_word
SET remark = '命中转人工复核'
WHERE word_id = 1910000000702
  AND remark = '演示: 命中转人工复核';

UPDATE public.sensitive_word
SET remark = '命中打码'
WHERE word_id = 1910000000703
  AND remark = '演示: 命中打码';

-- Q4.10 客户端演示密钥改占位（不改 client_id；前端与验收脚本用 client_id 登录，不校验 client_secret）
UPDATE public.sys_client
SET client_secret = '******'
WHERE id IN (1, 2)
  AND client_secret IN ('pc123', 'app123');

-- Q4.9 sys_config 英文 remark 改中文（config_value 一律不动）
UPDATE public.sys_config
SET remark = '初始化密码（默认值，页面不显示明文）'
WHERE config_key = 'sys.user.initPassword'
  AND remark = '初始化密码 123456';

UPDATE public.sys_config
SET remark = '停滞预警阈值默认值（小时）；任务级配置可覆盖'
WHERE config_key = 'stuck.warn.hours'
  AND remark = 'Stuck warn threshold default; mission stuck_threshold_hours overrides';

UPDATE public.sys_config
SET remark = '停滞预警每人累计上限默认值；0=不限制，任务级配置可覆盖'
WHERE config_key = 'stuck.remind.max.count'
  AND remark = 'Stuck warn per-user cumulative cap; 0=unlimited, mission stuck_remind_max_count overrides';

UPDATE public.sys_config
SET remark = '附件文本对比大小上限（MB，5~50，默认 5）；超过 10MB 的文件走异步队列提取'
WHERE config_key = 'attachment.compare.max-mb'
  AND remark = 'Attachment text compare size cap in MB (5~50, default 5); files over 10MB go through async MQ extraction';

UPDATE public.sys_config
SET remark = '助手租户级并发上限：单个租户在滑动窗口内最多同时活跃的用户数'
WHERE config_key = 'assistant.max-sessions-per-tenant'
  AND remark = 'AI assistant admission: max active users per tenant (sliding window)';

UPDATE public.sys_config
SET remark = '助手全站并发上限：全站在滑动窗口内最多同时活跃的用户数'
WHERE config_key = 'assistant.max-sessions-global'
  AND remark = 'AI assistant admission: max active users site-wide (sliding window)';

UPDATE public.sys_config
SET remark = '助手活跃窗口（分钟）：窗口内无操作的用户自动移出统计'
WHERE config_key = 'assistant.session-window-minutes'
  AND remark = 'AI assistant admission: sliding window minutes; idle users leave window automatically';

-- Q8.5 默认租户社会信用代码 '0' → NULL（页面由 WS-C licenseNumberText 显示「未填写」）
UPDATE public.sys_tenant
SET license_number = NULL
WHERE tenant_id = '000000'
  AND license_number = '0';

COMMIT;
-- ===================== 20261229_pages_defect_audit_03_notice_archive.sql =====================
-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 批 C · Q6.1 / Q6.2 / Q6.3
-- 历史通知归档（不物理删、保留未读原值、归档不计入消息页未读）：
--   1) notice 新增 archived 列（'0'=正常展示，'1'=已归档），建 (tenant_id,user_id,archived,read_flag) 索引；
--   2) 模型健康告警正文里的原始错误 JSON / 错误码改写成现行人话模板：
--        401 → 接口返回 401（密钥无效或未配置）
--        404 → 接口返回 404（模型不存在或不可用）
--        其他错误码 → 接口调用失败（请检查模型配置、密钥与网络）
--   3) 2026-12-29 12:00 前的历史通知按 (tenant_id, user_id, 类型, 模型) 分区保留最新一条
--      （模型告警按模型分别保留最新），其余置 archived='1'：钱包对账 49→留 1、低分复核 25→留 1、
--      模型 9→留 5（每模型 1 条）、额度 4→留 1、摘要 1→留 1；88 条 → 展示 9 条，归档 79 条
--      （read_flag 全部保持原值 '0'）。
--      （scratch 演练库有 79 条不同构成：45/19/10/4+1 自动化 → 展示 10 条，归档 69 条）
--
-- 幂等：ADD COLUMN IF NOT EXISTS / CREATE INDEX IF NOT EXISTS；内容改写只命中仍含
--       'AI调用失败:' 的行（三种改写后该字样消失）；归档只处理 archived='0' 且按
--       (tenant_id, user_id, notice_type, 模型) 排名 >1 的行；重复执行 0 行。
-- 跨流依赖：WS-F 的 NoticeService.myNotices / unreadCount 查询需加 archived='0' 过滤，
--       否则归档行仍会出现在消息页（本 SQL 只负责数据标记，不改 Java）。
-- 回滚：
--   -- 数据回滚：先恢复 content（需从执行前备份 notice 表恢复原始 JSON 文本），再取消归档：
--   UPDATE public.notice SET archived='0' WHERE archived='1' AND create_time < TIMESTAMP '2026-12-29 12:00:00';
--   -- 结构回滚（确认无代码读取 archived 后再执行）：
--   DROP INDEX IF EXISTS public.idx_notice_user_archived;
--   ALTER TABLE public.notice DROP COLUMN IF EXISTS archived;
-- ============================================================

BEGIN;

ALTER TABLE public.notice ADD COLUMN IF NOT EXISTS archived character(1) NOT NULL DEFAULT '0';

COMMENT ON COLUMN public.notice.archived IS '归档标记：0=正常展示；1=已归档（保留 read_flag 原值，不计入消息页未读）';

CREATE INDEX IF NOT EXISTS idx_notice_user_archived
  ON public.notice USING btree (tenant_id, user_id, archived, read_flag);

-- 模型健康告警：原始错误 JSON / 状态码 → 人话原因（401 密钥无效、404 模型不存在；其余兜底人话）
UPDATE public.notice
SET content = regexp_replace(
                regexp_replace(
                  regexp_replace(
                    content,
                    'AI调用失败: 401 - .*?），期间调用该模型',
                    '接口返回 401（密钥无效或未配置）），期间调用该模型',
                    'g'
                  ),
                  'AI调用失败: 404 - .*?），期间调用该模型',
                  '接口返回 404（模型不存在或不可用）），期间调用该模型',
                  'g'
                ),
                'AI调用失败: .*?），期间调用该模型',
                '接口调用失败（请检查模型配置、密钥与网络）），期间调用该模型',
                'g'
              )
WHERE notice_type = 'MODEL_HEALTH_DOWN'
  AND content LIKE '%AI调用失败:%'
  AND create_time < TIMESTAMP '2026-12-29 12:00:00';

-- 历史重复归档：按 (租户, 用户, 类型) 保留各自最新一条；模型告警再按 dedup_key 第 3 段（模型 ID）分别保留最新一条
WITH ranked AS (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY tenant_id, user_id, notice_type,
                        CASE
                          WHEN notice_type = 'MODEL_HEALTH_DOWN'
                            THEN split_part(COALESCE(dedup_key, ''), ':', 3)
                          ELSE ''
                        END
           ORDER BY create_time DESC NULLS LAST, id DESC
         ) AS rn
  FROM public.notice
  WHERE archived = '0'
    AND create_time < TIMESTAMP '2026-12-29 12:00:00'
)
UPDATE public.notice n
SET archived = '1'
FROM ranked r
WHERE n.id = r.id
  AND r.rn > 1;

COMMIT;
-- ===================== 20261229_pages_defect_audit_04_demo_cleanup.sql =====================
-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 批 D · Q8.4 / Q8.12 / Q8.13 / Q8.14
-- 演示/测试数据清理（先只读确认，全部逻辑打标/发布，不物理删除）：
--   Q8.4  孤儿钱包 987311（wallet_id=2126145524781346818，sys_tenant 无此租户）：
--         流水表有 107 条（1 笔充值 10.00 + 106 笔扣费 0.2954，余额 9.7046）、充值订单 0 条。
--         有流水引用 → 按「打标不删」：tenant_wallet.del_flag='1'，同租户流水 del_flag='1'；
--         页面与汇总（按 del_flag='0' 过滤）由 3 钱包 → 2 钱包，总余额 2,887.47 → 2,877.77。
--   Q8.12 更新日志 13 个草稿（v1.11.3–v1.16.0）：逐条只读核对为对外可公开的产品更新文案
--         （无 dcs/快刀/内网/内部代号），统一发布：status='1'、publish_time=当前时间；
--         target_tenants 为空数组的补 ["000000"]（v1.11.3 原已含 000000 不动）。
--         注：直接 SQL 发布不触发 ChangelogService 的站内通知；如需要通知由主代理另行处理。
--   Q8.13 成员可见的 3 条测试会话：软删 del_flag='2'（ConversationMetaService 同口径）；
--         消息行保留（audit/历史可追溯）。
--   Q8.14 文档转换测试任务 source.ppt → source-转PDF.pdf：软删 del_flag='2'。
--
-- 幂等：全部带 del_flag='0' / status='0' 条件；重复执行 0 行。
-- 回滚：
--   UPDATE public.tenant_wallet SET del_flag='0' WHERE wallet_id=2126145524781346818 AND tenant_id='987311';
--   UPDATE public.tenant_wallet_ledger SET del_flag='0' WHERE wallet_id=2126145524781346818 AND tenant_id='987311';
--   UPDATE public.dcs_changelog SET status='0', publish_time=NULL,
--     target_tenants = CASE WHEN version='v1.11.3' THEN '["000000"]' ELSE '[]' END
--     WHERE version IN ('v1.11.3','v1.11.4','v1.11.5','v1.11.6','v1.11.7','v1.11.8','v1.11.9','v1.11.10','v1.12.0','v1.13.0','v1.14.0','v1.15.0','v1.16.0')
--       AND del_flag='0' AND status='1' AND publish_time >= TIMESTAMP '2026-12-29 00:00:00';
--   UPDATE public.assistant_conversation SET del_flag='0' WHERE id IN (2128661073876791298,2128673458876362753,2128673651927592962) AND del_flag='2';
--   UPDATE public.assistant_conversion_task SET del_flag='0' WHERE id=2130904569614790657 AND del_flag='2';
-- ============================================================

BEGIN;

-- Q8.4 孤儿钱包 987311 打标（双重确认：租户不存在且无充值订单；有则不动）
UPDATE public.tenant_wallet w
SET del_flag = '1'
WHERE w.wallet_id = 2126145524781346818
  AND w.tenant_id = '987311'
  AND w.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_tenant t WHERE t.tenant_id = w.tenant_id)
  AND NOT EXISTS (SELECT 1 FROM public.wallet_payment_order o WHERE o.wallet_id = w.wallet_id);

UPDATE public.tenant_wallet_ledger l
SET del_flag = '1'
WHERE l.tenant_id = '987311'
  AND l.wallet_id = 2126145524781346818
  AND l.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_tenant t WHERE t.tenant_id = l.tenant_id);

-- Q8.12 更新日志草稿发布（13 个版本；逐条核对为公开产品文案）
UPDATE public.dcs_changelog
SET status = '1',
    publish_time = COALESCE(publish_time, CURRENT_TIMESTAMP),
    target_tenants = CASE
      WHEN target_tenants IS NULL OR btrim(target_tenants) = '' OR btrim(target_tenants) = '[]'
        THEN '["000000"]'
      ELSE target_tenants
    END
WHERE del_flag = '0'
  AND status = '0'
  AND version IN (
    'v1.11.3', 'v1.11.4', 'v1.11.5', 'v1.11.6', 'v1.11.7', 'v1.11.8',
    'v1.11.9', 'v1.11.10', 'v1.12.0', 'v1.13.0', 'v1.14.0', 'v1.15.0', 'v1.16.0'
  );

-- Q8.13 测试会话软删（成员 9100000001 名下 3 条；保留 assistant_message 行）
UPDATE public.assistant_conversation
SET del_flag = '2',
    update_time = CURRENT_TIMESTAMP
WHERE del_flag = '0'
  AND id IN (2128661073876791298, 2128673458876362753, 2128673651927592962)
  AND title IN (
    '请调用 write_file 工具，把下面内容写入 comp',
    '不要调用任何工具，只回复四个字：收到就好'
  );

-- Q8.14 文档转换测试任务软删
UPDATE public.assistant_conversion_task
SET del_flag = '2',
    update_time = CURRENT_TIMESTAMP
WHERE del_flag = '0'
  AND id = 2130904569614790657
  AND source_name = 'source.ppt'
  AND result_path = 'source-转PDF.pdf';

COMMIT;
-- ===================== 20261229_pages_defect_audit_05_menu_public_naming.sql =====================
-- ============================================================
-- 2026-12-29 页面缺陷巡查 · Q4.12 / Q8.3 · 菜单名称与公告管理路由同步
--   Q4.12 菜单 117「Admin监控」→「应用监控」（与页面 H1 同名）
--   Q8.3  菜单 107「通知公告」→「公告管理」，path notice → announcement-manage
--         （旧地址 /system/notice 由前端静态路由重定向到 /system/announcement-manage）
-- 幂等：WHERE 带旧值 / IS DISTINCT FROM；重复执行 0 行。
-- 回滚：
--   UPDATE public.sys_menu SET menu_name='Admin监控', remark='Admin监控菜单' WHERE menu_id=117;
--   UPDATE public.sys_menu SET menu_name='通知公告', path='notice', remark='通知公告菜单' WHERE menu_id=107;
-- ============================================================

BEGIN;

UPDATE public.sys_menu
SET menu_name = '应用监控',
    remark = '应用监控菜单',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 117
  AND (menu_name IS DISTINCT FROM '应用监控' OR remark IS DISTINCT FROM '应用监控菜单');

UPDATE public.sys_menu
SET menu_name = '公告管理',
    path = 'announcement-manage',
    remark = '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 重定向）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 107
  AND (menu_name IS DISTINCT FROM '公告管理'
       OR path IS DISTINCT FROM 'announcement-manage'
       OR remark IS DISTINCT FROM '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 重定向）');

COMMIT;
-- ===================== 20261229_pages_defect_audit_06_digest_label.sql =====================
-- ============================================================
-- 2026-12-29 页面缺陷巡查 · Q5.9 · 历史每日摘要通知口径补齐
--   发端已把「自动化：昨天运行」改为「自建任务：昨天运行」；
--   存量可见的 DAILY_DIGEST 通知仍是旧文案，按同一口径改写正文，不改统计口径。
-- 幂等：只命中含旧文案的行；重复执行 0 行。
-- 回滚：
--   UPDATE public.notice SET content = replace(content, '自建任务：昨天运行', '自动化：昨天运行')
--   WHERE notice_type = 'DAILY_DIGEST' AND content LIKE '%自建任务：昨天运行%';
-- ============================================================

BEGIN;

UPDATE public.notice
SET content = replace(content, '自动化：昨天运行', '自建任务：昨天运行')
WHERE notice_type = 'DAILY_DIGEST'
  AND content LIKE '%自动化：昨天运行%';

COMMIT;
-- ===================== 20261229_pages_defect_audit_07_review_corrections.sql =====================
-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 终审回修 · 数据面口径修正
--   1) 菜单 107 remark 改为 activeMenu 可解析写法（入口菜单=9150；旧版写成
--      「公告管理菜单（入口=9150 ...」导致后端 extractActiveMenu 取不到 activeMenu）
--   2) sys_config 的 ai.rate.standard-round-cost remark 去掉开发备注「本批只展示，不改扣费」
-- 幂等：WHERE 带旧值 / IS DISTINCT FROM；重复执行 0 行。
-- 回滚：
--   UPDATE public.sys_menu SET remark='公告管理菜单（入口=9150 公告→发布 / 管理；旧地址 /system/notice 重定向）'
--   WHERE menu_id=107;
--   UPDATE public.sys_config SET remark='模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。本批只展示，不改扣费'
--   WHERE config_key='ai.rate.standard-round-cost';
-- ============================================================

BEGIN;

UPDATE public.sys_menu
SET remark = '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 重定向）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 107
  AND remark IS DISTINCT FROM '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 重定向）';

UPDATE public.sys_config
SET remark = '模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。',
    update_time = CURRENT_TIMESTAMP
WHERE config_key = 'ai.rate.standard-round-cost'
  AND remark IS DISTINCT FROM '模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。';

COMMIT;
-- ===================== 20261230_pricing_center.sql =====================
-- ============================================================
-- 2026-12-30 定价中心 v1.6（拍板 20261230-credit-pricing-center；0 新表 0 新列）
-- 口径：
--   1) 套餐：旧 LITE/PRO/MAX 与 BOOST99 置 enabled='0'（保留行，不删）；
--      新增 BOOST24/BOOST60/BOOST144 三条 1.2 倍价一次性加油包（2000/5000/12000 积分）。
--   2) 配置种子：sys_config 插入 ai.credit.standard-multiplier = 1.666667
--      （tenant_id='000000'，只取一层不相乘；仅当键不存在时插入，不覆盖已调过的值）。
--   3) 菜单：新增 12084「高级设置」M 可折叠容器（收纳旧页 9060/9069）、
--      12085「定价中心」C、12086「定价管理」F；11940 改名「套餐与加油包」；平台运营(6) 重排。
--   4) 角色/套餐：超管(1)+platform_admin 授 6/12084/12085/12086/11940/11941；
--      持有 9060/9069 的角色补 12084/6；启用 tenant_admin 授 6/11940/11941；
--      sys_tenant_package.menu_ids 含 9060/9069 的补 6/12084，含 11940 的追加 11941。
-- 可重复执行：UPDATE 按主键定位；INSERT 带 WHERE NOT EXISTS / ON CONFLICT DO NOTHING；
--   套餐按 plan_code 唯一键冲突忽略；不 UPDATE ai_config 价格（价格重算由应用触发）。
-- 基线同步：baseline/02_reference.sql 的 20261230_PRICING_CENTER_MENU_START 块（含套餐/配置种子行）、
--           baseline/04_role_menu.sql 末尾的 20261230_PRICING_CENTER_ROLE_MENU_START 块。
-- 锁影响：仅改 ai_credit_plan / sys_config / sys_menu / sys_role_menu / sys_tenant_package
--   五张元数据小表，短事务；建议低峰执行。
-- 逆操作/回滚：见文件末尾注释块（默认注释不执行；上线后若已改过值/套餐请先按备份核对）。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 旧套餐停售（保留行，仅 enabled 翻转；仅首次执行生效，重放不覆盖事后人工上架，P2-9 回修）
UPDATE public.ai_credit_plan SET enabled = '0'
WHERE plan_code IN ('LITE', 'PRO', 'MAX', 'BOOST99')
  AND NOT EXISTS (SELECT 1 FROM public.ai_credit_plan WHERE plan_code = 'BOOST24');

-- 2) 新增 1.2 倍价一次性加油包（2000/5000/12000 积分）
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user)
VALUES (210005, 'BOOST24', 'BOOST', '加油包 2000 积分', 24.00, 2000, 0, 5, 0, '1.2 倍价：一次性 2,000 积分，不受 5 小时窗口限制', '1', CURRENT_TIMESTAMP, 0, NULL, NULL)
ON CONFLICT (plan_code) DO NOTHING;
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user)
VALUES (210006, 'BOOST60', 'BOOST', '加油包 5000 积分', 60.00, 5000, 0, 5, 0, '1.2 倍价：一次性 5,000 积分，不受 5 小时窗口限制', '1', CURRENT_TIMESTAMP, 0, NULL, NULL)
ON CONFLICT (plan_code) DO NOTHING;
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user)
VALUES (210007, 'BOOST144', 'BOOST', '加油包 12000 积分', 144.00, 12000, 0, 5, 0, '1.2 倍价：一次性 12,000 积分，不受 5 小时窗口限制', '1', CURRENT_TIMESTAMP, 0, NULL, NULL)
ON CONFLICT (plan_code) DO NOTHING;

-- 3) 配置种子：定价中心默认倍率（固定 tenant_id='000000'；只取一层不相乘）
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 2126300000000000001, '000000', '定价中心-默认倍率', 'ai.credit.standard-multiplier', '1.666667', 'N', NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '定价中心默认倍率 K（值必须 ≥1）；生效倍率只取一层（模型覆盖 > 厂商覆盖 > 默认），不相乘'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_config WHERE tenant_id = '000000' AND config_key = 'ai.credit.standard-multiplier');

-- 4) 菜单（与 baseline/02_reference.sql 的 20261230_PRICING_CENTER_MENU_START 块严格同步）
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12084, '高级设置', 6, 100, '#', 'ParentView', NULL, '1', '0', 'M', '0', '0', '', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：侧栏可折叠分组（高级设置），收纳旧页 9060 AI 模型与钥匙 / 9069 余额兜底策略'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12084);
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12085, '定价中心', 6, 40, 'pricing-center', 'pricing/center', NULL, '1', '0', 'C', '0', '0', 'smartdock:pricing:view', 'price-tag', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：平台管理员定价中心（默认/厂商/模型倍率、成本与套餐运营；租户管理员不可见）'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12085);
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12086, '定价管理', 12085, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:pricing:manage', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：定价中心写权限（保存倍率/成本、套餐上下架与发布）'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12086);
UPDATE public.sys_menu SET parent_id = 12084, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9060;
UPDATE public.sys_menu SET parent_id = 12084, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9069;
UPDATE public.sys_menu SET menu_name = '套餐与加油包', parent_id = 6, order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET parent_id = 6, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 121;
UPDATE public.sys_menu SET parent_id = 6, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET parent_id = 6, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12074;
UPDATE public.sys_menu SET parent_id = 6, order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
UPDATE public.sys_menu SET parent_id = 6, order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9067;
UPDATE public.sys_menu SET parent_id = 6, order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET parent_id = 6, order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;

-- 5) 角色授权（与 baseline/04_role_menu.sql 末尾的 20261230_PRICING_CENTER_ROLE_MENU_START 块严格同步）
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, m.menu_id
FROM (VALUES (6), (12084), (12085), (12086), (11940), (11941)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role a WHERE a.role_id = 1)
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = 1 AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (6), (12084), (12085), (12086), (11940), (11941)) AS m(menu_id)
WHERE r.role_key = 'platform_admin' AND r.del_flag = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 12084
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9060, 9069)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 12084)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 12084)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT DISTINCT rm.role_id, 6
FROM public.sys_role_menu rm
WHERE rm.menu_id IN (9060, 9069)
  AND EXISTS (SELECT 1 FROM public.sys_menu m WHERE m.menu_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = rm.role_id AND x.menu_id = 6)
ON CONFLICT DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id
FROM public.sys_role r
CROSS JOIN (VALUES (6), (11940), (11941)) AS m(menu_id)
WHERE r.role_key = 'tenant_admin' AND r.del_flag = '0' AND r.status = '0'
  AND EXISTS (SELECT 1 FROM public.sys_menu sm WHERE sm.menu_id = m.menu_id)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu x WHERE x.role_id = r.role_id AND x.menu_id = m.menu_id)
ON CONFLICT DO NOTHING;
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',6'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') ~ ',(9060|9069),'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,6,%';
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',12084'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') ~ ',(9060|9069),'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,12084,%';
UPDATE public.sys_tenant_package p
SET menu_ids = COALESCE(p.menu_ids, '') || ',11941'
WHERE (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') LIKE '%,11940,%'
  AND (',' || regexp_replace(COALESCE(p.menu_ids, ''), '\s+', '', 'g') || ',') NOT LIKE '%,11941,%';

COMMIT;

-- ============================================================
-- 逆操作（回滚用，默认注释不执行；需要回滚时取消注释后按执行前备份核对）
-- 警告：以下均为示例，不要直接整段复制执行——先按执行前备份快照逐项核对影响行数。
-- 1) 套餐：删除新增 BOOST24/BOOST60/BOOST144 三行；旧 LITE/PRO/MAX/BOOST99 的 enabled
--    不要无条件改回 '1'（会重新上架本已停售的档位），请按执行前备份的 ai_credit_plan 快照恢复，
--    并明确确认 BOOST24/BOOST60/BOOST144 下架后再切换。
-- 2) 配置：删除 ai.credit.standard-multiplier（若上线后已在定价中心改过值，删除前先备份该行）。
-- 3) 菜单：9060/9069 挂回 6（order 40/60）；11940 改回「积分套餐」order 70；
--    121=10 / 122=20 / 12074=30 / 9066=50 / 9067=80 / 9068=90 / 9096=100（2026-12-26 状态）；
--    删除 12084/12085/12086 及其 sys_role_menu 绑定。
-- 4) 角色：收回 tenant_admin 的 11941（按 2026-12-16 Q4-1 口径仅 role 1 与 platform_admin 保留 11941）；
--    12084/12085/12086 授权随菜单删除一并清理。
-- 5) 租户套餐 menu_ids 中本次追加的 11941 无法与原值区分，按执行前备份的 sys_tenant_package 快照恢复。
-- ============================================================
-- BEGIN;
-- SET LOCAL lock_timeout = '3s';
-- -- 1) 套餐回滚（先备份再按快照恢复旧档 enabled；不要盲目无条件 UPDATE enabled='1'）
-- DELETE FROM public.ai_credit_plan WHERE plan_code IN ('BOOST24', 'BOOST60', 'BOOST144');
-- -- UPDATE public.ai_credit_plan p SET enabled = b.enabled
-- -- FROM backup_ai_credit_plan b WHERE p.plan_code = b.plan_code AND p.plan_code IN ('LITE', 'PRO', 'MAX', 'BOOST99');
-- -- 2) 配置回滚
-- DELETE FROM public.sys_config WHERE tenant_id = '000000' AND config_key = 'ai.credit.standard-multiplier';
-- -- 3) 菜单回滚（先搬回旧页，再删新菜单）
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9060;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9069;
-- UPDATE public.sys_menu SET menu_name = '积分套餐', parent_id = 6, order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 121;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12074;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9067;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
-- UPDATE public.sys_menu SET parent_id = 6, order_num = 100, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
-- DELETE FROM public.sys_role_menu WHERE menu_id IN (12084, 12085, 12086);
-- DELETE FROM public.sys_menu WHERE menu_id IN (12084, 12085, 12086);
-- -- 4) 角色回滚：收回 tenant_admin 的 11941（仅 role 1 / platform_admin 保留）
-- DELETE FROM public.sys_role_menu rm
-- USING public.sys_role r
-- WHERE r.role_id = rm.role_id
--   AND rm.menu_id = 11941
--   AND r.role_id <> 1
--   AND r.role_key <> 'platform_admin';
-- COMMIT;
-- ===================== 20261231_assistant_run_issue_code_quota_daily.sql =====================
-- 2026-12-31 Q4：assistant_run_issue.code 新增原因码 quota_daily（当天/免费额度用完）
-- 可重复执行；只改 CHECK 约束，不触碰存量数据。
-- 执行前预检：SELECT DISTINCT code FROM assistant_run_issue;
-- 回滚：删除新码前先确认没有 quota_daily 行；再恢复旧 CHECK（旧六码）。
BEGIN;
SET LOCAL lock_timeout = '3s';
ALTER TABLE IF EXISTS public.assistant_run_issue DROP CONSTRAINT IF EXISTS ck_asst_issue_code;
ALTER TABLE IF EXISTS public.assistant_run_issue
    ADD CONSTRAINT ck_asst_issue_code
    CHECK (code::text = ANY (ARRAY['empty','rate','quota','quota_daily','timeout','auth','other']::text[]));
COMMIT;
-- ===================== 20261231_kb_call_log_trigger_type.sql =====================
-- 2026-12-31 专家包 / 知识库优化 Q1 · kb_call_log 增触发方式列
--   给 public.kb_call_log 增加可空列 trigger_type varchar(16)（无默认值）：
--     SYSTEM=系统先查，TOOL=模型自查；历史行保持 NULL，不回填。
--   CHECK 约束 ck_kb_call_log_trigger_type：只允许 'SYSTEM' / 'TOOL'，NULL 放行。
--   与 baseline/01_schema.sql 同步（deploy/sql/initdb 副本由主代理同步）。
--
-- 覆盖清单（与 baseline/01_schema.sql 同步）：
--   kb_call_log 新增列：
--     trigger_type varchar(16)（可空；无默认值；历史数据 NULL）
--       CHECK ck_kb_call_log_trigger_type：trigger_type IS NULL OR trigger_type IN ('SYSTEM', 'TOOL')
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS；CHECK 约束在 DO block 内按 pg_constraint 判存在后添加；
--   COMMENT ON 幂等。不插入/更新/删除业务数据，不回填历史行，不删除/不改名/不改既有列类型，
--   不碰白名单历史表。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读；执行前跑，记录结果）：
--   SELECT column_name, data_type, character_maximum_length, is_nullable, column_default
--     FROM information_schema.columns
--    WHERE table_schema='public' AND table_name='kb_call_log' AND column_name='trigger_type';
--   SELECT conname, pg_get_constraintdef(oid) AS def
--     FROM pg_constraint
--    WHERE conrelid='public.kb_call_log'::regclass
--      AND conname='ck_kb_call_log_trigger_type';
--   SELECT count(*) AS kb_call_log_rows FROM public.kb_call_log;
--   -- 执行后核对（应为 0 行既有非空错误值；旧行 trigger_type 全为 NULL）：
--   SELECT trigger_type, count(*) AS rows FROM public.kb_call_log GROUP BY trigger_type ORDER BY trigger_type NULLS FIRST;
--
-- 锁影响：ADD COLUMN 可空、无默认值在 PostgreSQL 11+ 为元数据操作、不重写表，毫秒级，但取
--   ACCESS EXCLUSIVE 锁并持有到 COMMIT；ADD CONSTRAINT CHECK 会扫描全表校验既有行（历史行均为 NULL，
--   校验必过）。kb_call_log 是检索账本（保留 90 天，行数通常很小），仍建议低峰窗口执行。
--   事务开头 SET LOCAL lock_timeout = '3s'（与既有迁移同口径）：等锁超过 3 秒直接失败，核实无长事务后重跑。
--
-- 交付后回滚（仅在需要撤销本迁移且已确认可弃用新增列数据后执行）：
--   ALTER TABLE public.kb_call_log DROP CONSTRAINT IF EXISTS ck_kb_call_log_trigger_type;
--   ALTER TABLE public.kb_call_log DROP COLUMN IF EXISTS trigger_type;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1. kb_call_log 增触发方式列（可空，无默认值；历史行保持 NULL，不回填）
ALTER TABLE public.kb_call_log
    ADD COLUMN IF NOT EXISTS trigger_type character varying(16);

-- 2. CHECK 约束（按约束名+表判存在；重复执行跳过）：只允许 SYSTEM/TOOL，NULL 放行
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
         WHERE conname = 'ck_kb_call_log_trigger_type'
           AND conrelid = 'public.kb_call_log'::regclass
    ) THEN
        ALTER TABLE public.kb_call_log
            ADD CONSTRAINT ck_kb_call_log_trigger_type
            CHECK (trigger_type IS NULL OR trigger_type IN ('SYSTEM', 'TOOL'));
    END IF;
END $$;

-- 3. 中文注释（与 baseline/01_schema.sql 终态一致；重复执行幂等）
COMMENT ON COLUMN public.kb_call_log.trigger_type IS '触发方式：SYSTEM=系统先查，TOOL=模型自查；历史数据 NULL';

COMMIT;
-- ===================== 20261231_pricing_optimization.sql =====================
-- ============================================================
-- 2026-12-31 定价优化（拍板 20261231-pricing-optimization v4.0；Q2-3 / Q4-1）
-- 用途与执行顺序（两段事务：第一段 DDL 立即提交释放表锁，第二段只做回填）：
--   1) 旧三档保持停售（LITE / PRO / MAX 置 enabled='0'，只改状态不删行；带 NOT EXISTS 守卫，重跑不覆盖事后人工上架）；
--   2) 上架三档 4 周订阅套餐 LITE4 / PRO4 / MAX4（enabled='1'）；
--   3) ai_credit_ledger 新增 expires_at（timestamptz，仅 BOOST 行有值）；
--   4) ai_config 三个积分价列由 numeric(14,6) 加宽到 numeric(25,6)（对齐 D10 校验允许的 long 范围）；
--   5) 更新日志 v1.21.0 草稿条目（status='0'，publish_time 留空，发布由部署时执行）。
--   6) 历史 BOOST 行回填 expires_at = 发放时间 + 12 个月（只补 NULL；按 Asia/Shanghai 墙上时间解释）；
--   依赖：20261230_pricing_center.sql（定价中心菜单与加油包三档）已执行；
--   本文件按文件名日期排在 20261230 之后，与 baseline/01_schema.sql、02_reference.sql 终态一致。
-- 可重复执行（幂等依据）：
--   旧档停售 UPDATE：带 enabled <> '0' 且 NOT EXISTS(LITE4)，首次执行后重跑 0 行、不覆盖事后人工上架；
--   套餐 INSERT：plan_code 唯一约束 ai_credit_plan_code_uk + ON CONFLICT (plan_code) DO NOTHING；
--   加列：ADD COLUMN IF NOT EXISTS；
--   列宽：ALTER COLUMN TYPE numeric(25,6) 重复执行无副作用；
--   回填 UPDATE：条件 biz_type='BOOST' AND expires_at IS NULL AND create_time IS NOT NULL，只补空值，第二遍 0 行；
--   更新日志 INSERT：version 部分唯一索引 + ON CONFLICT (version) WHERE del_flag='0' DO NOTHING。
-- 锁影响：ai_credit_plan 为小表；ai_credit_ledger 加列为元数据操作（可空无默认），
--   但 ACCESS EXCLUSIVE 表锁持有到本段事务 COMMIT，故第一段只做 DDL 并立即提交、回填单独一段事务，
--   不在同一事务里拖长表锁。回填按 biz_type 过滤用不上 (tenant_id, biz_type, create_time) 索引前缀
--   （该索引首列是 tenant_id），大表会全表扫描，请低峰执行；执行前先跑文件末尾只读影响面查询核对行数
--   （2026-12-31 正式库 ai_credit_ledger 无 BOOST 行，回填 0 行）。
--   回填时间口径：create_time 是 Asia/Shanghai 墙上时间（timestamp without time zone），
--   用 (create_time + interval '12 months') AT TIME ZONE 'Asia/Shanghai' 显式解释，不依赖数据库会话 TimeZone；
--   create_time 为空的历史行无法推算发放日，保持 expires_at NULL（按旧数据不过期处理，不追溯作废）。
-- 基线同步：baseline/01_schema.sql（ai_credit_ledger.expires_at、ai_config 积分价列 numeric(25,6)）、
--           baseline/02_reference.sql（210101/210102/210103 三条套餐 INSERT）。
-- 回滚：见文件末尾注释块（默认注释不执行）。
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 1) 旧三档保持停售（保留行，不删；带守卫：LITE4 已存在说明本迁移已执行过，重跑不覆盖事后人工上架）
UPDATE public.ai_credit_plan
   SET enabled = '0'
 WHERE plan_code IN ('LITE', 'PRO', 'MAX')
   AND enabled <> '0'
   AND NOT EXISTS (SELECT 1 FROM public.ai_credit_plan WHERE plan_code = 'LITE4');

-- 2) 新三档 4 周订阅套餐（id 固定可读，避开旧订阅 210001-210003 与加油包 210004-210007）
INSERT INTO public.ai_credit_plan
    (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours,
     duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily,
     total_credits, suggested_daily_credit_per_user)
VALUES
    (210101, 'LITE4', 'SUBSCRIBE', '轻量版 · 4 周', 40.00, 1000, 200, 5, 4,
     '4 周套餐：每周 1,000 积分（共 4,000），5 小时内最多用 200', '1', '2026-12-31 00:00:00', 50, 4000, 50),
    (210102, 'PRO4', 'SUBSCRIBE', '标准版 · 4 周', 200.00, 5000, 1000, 5, 4,
     '4 周套餐：每周 5,000 积分（共 20,000），5 小时内最多用 1,000，每人每天联网搜索 150 次', '1', '2026-12-31 00:00:00', 150, 20000, 225),
    (210103, 'MAX4', 'SUBSCRIBE', '旗舰版 · 4 周', 680.00, 17000, 3400, 5, 4,
     '4 周套餐：每周 17,000 积分（共 68,000），5 小时内最多用 3,400，每人每天联网搜索 400 次', '1', '2026-12-31 00:00:00', 400, 68000, 900)
ON CONFLICT (plan_code) DO NOTHING;

-- 3) 加油包到期字段（timestamptz NULL；DEDUCT 行恒 NULL）
ALTER TABLE public.ai_credit_ledger ADD COLUMN IF NOT EXISTS expires_at timestamptz;
COMMENT ON COLUMN public.ai_credit_ledger.expires_at IS '积分到期时间（仅 BOOST 加油包发放行有值=发放时间+12个月；DEDUCT 行恒 NULL）';

-- 4) 积分价列加宽（D10：校验允许成本 ≤ 1e6、倍率 ≤ 1000，积分价可超 numeric(14,6) 上限约 1e8；
--    numeric(25,6) 有 19 位整数，容得下 long 范围，写库不再溢出；ai_config 为小表）
ALTER TABLE public.ai_config ALTER COLUMN credit_input_per_million TYPE numeric(25,6);
ALTER TABLE public.ai_config ALTER COLUMN credit_cached_input_per_million TYPE numeric(25,6);
ALTER TABLE public.ai_config ALTER COLUMN credit_output_per_million TYPE numeric(25,6);

-- 5) 更新日志草稿（v1.21.0；正式库已发布最新为 v1.20.1，草稿版本号不得倒挂；status='0'，不写 publish_time）
INSERT INTO public.dcs_changelog
    (log_id, version, title, items, target_tenants, status, publish_time,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
VALUES
    (2026123112000000001,
     'v1.21.0',
     '定价优化：到期说明、套餐上架、缺成本阻断、加油包有效期',
     '[{"type":"new","text":"上架三档 4 周套餐：轻量版 40 元（4,000 积分）、标准版 200 元（20,000 积分）、旗舰版 680 元（68,000 积分）；旧三档套餐保持停售。"},{"type":"optimize","text":"到期规则说清楚：套餐到期后停止发放套餐积分，如需继续请续费或自行开启「自动扣余额」；到期前 14 / 7 / 1 天各提醒一次，不再和额度用尽混在一起。"},{"type":"new","text":"调整倍率或成本前会先检查在售模型成本，缺成本价且未标免费时阻止保存并列出缺失清单；手动发布时同样校验，缺成本的模型不会被覆盖。"}]'::text,
     '["000000"]'::text,
     '0',
     NULL,
     NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '0')
ON CONFLICT (version) WHERE del_flag = '0' DO NOTHING;

COMMIT;

BEGIN;
SET LOCAL lock_timeout = '3s';

-- 6) 历史 BOOST 行回填（第二段事务，避免与上面的 DDL 同事务拖长表锁；只补 NULL；
--    create_time 按 Asia/Shanghai 墙上时间解释，不依赖会话 TimeZone；create_time 为空的行保持 NULL）
UPDATE public.ai_credit_ledger
   SET expires_at = (create_time + interval '12 months') AT TIME ZONE 'Asia/Shanghai'
 WHERE biz_type = 'BOOST'
   AND expires_at IS NULL
   AND create_time IS NOT NULL;

COMMIT;

-- ============================================================
-- 执行前影响面只读查询（不强求执行，人工核对用）：
--   SELECT plan_code, kind, enabled FROM public.ai_credit_plan
--    WHERE plan_code IN ('LITE4','PRO4','MAX4','LITE','PRO','MAX') ORDER BY plan_code;
--   SELECT count(*) AS boost_rows_to_backfill FROM public.ai_credit_ledger
--    WHERE biz_type = 'BOOST' AND expires_at IS NULL;
--    注：加列前第二条会报列不存在，先跑第一条与 ledger 表结构检查。
--   SELECT version, status FROM public.dcs_changelog WHERE version = 'v1.21.0';
-- ============================================================
-- 回滚（默认注释不执行；先按执行前备份核对影响行数）：
-- BEGIN;
-- SET LOCAL lock_timeout = '3s';
-- -- 仅当没有订阅引用新三档时删除：SELECT count(*) FROM ai_credit_subscription WHERE plan_code IN ('LITE4','PRO4','MAX4');
-- DELETE FROM public.ai_credit_plan WHERE plan_code IN ('LITE4', 'PRO4', 'MAX4');
-- -- 旧三档 enabled 不要盲目改回 '1'：按执行前备份的 ai_credit_plan 行恢复。
-- -- 加油包有效期回滚（会丢已发/已回填的到期时间，先确认业务可接受）；
-- -- 应用回退后再执行：
-- -- ALTER TABLE public.ai_credit_ledger DROP COLUMN IF EXISTS expires_at;
-- DELETE FROM public.dcs_changelog WHERE log_id = 2026123112000000001 AND version = 'v1.21.0';
-- COMMIT;
-- ============================================================
-- ===================== 20261231_subagent_default_desc_fix.sql =====================
-- ============================================================
-- 2026-12-31 子智能体 UI 细节优化 · Q4 · 内置「通用执行」默认说明错字订正
--   旧：「通用点子智能体：按父会话工具与权限完成交给你的任务」
--   新：「通用执行子智能体：按父会话工具与权限完成交给你的任务」
--   新租户默认值已由 AssistantSubagentDefService 与 baseline/03_identity.sql 改为新文案；
--   本脚本只订正存量库里描述仍是旧错字的 general-purpose 行：活跃行每个租户至多一行
--   （唯一索引只管未逻辑删除的行），已逻辑删除、描述仍是旧错字的行一并订正；
--   管理员改过描述的行不动；只改 description，不动 update_by / update_time
--   （基线 DDL 与迁移里没有针对该表的触发器）。
--   文件名排在 20261219_subagent_search*.sql 之后，故「新基线 + 全量迁移重放」终点是新文案。
-- 幂等：只命中 description 仍等于旧错字的行；重复执行第二遍 0 行。
-- 回滚（反向 UPDATE，执行第二遍同样 0 行）：
--   UPDATE public.assistant_subagent_def
--      SET description = '通用点子智能体：按父会话工具与权限完成交给你的任务'
--    WHERE slug = 'general-purpose'
--      AND description = '通用执行子智能体：按父会话工具与权限完成交给你的任务';
-- ============================================================

BEGIN;

UPDATE public.assistant_subagent_def
   SET description = '通用执行子智能体：按父会话工具与权限完成交给你的任务'
 WHERE slug = 'general-purpose'
   AND description = '通用点子智能体：按父会话工具与权限完成交给你的任务';

COMMIT;
-- ===================== 20270101_credit_price_version.sql =====================
-- 与 01_schema.sql 同步。历史免费没有可核验的来源，保持版本 0、自动免费版本为空。
-- 加列需要排他锁，等待超过 3 秒则退出，待长事务结束后可重跑。回退旧应用时保留两列。
BEGIN;
SET LOCAL lock_timeout = '3s';

ALTER TABLE public.ai_config
    ADD COLUMN IF NOT EXISTS credit_price_version bigint DEFAULT 0 NOT NULL,
    ADD COLUMN IF NOT EXISTS credit_auto_free_version bigint;

COMMENT ON COLUMN public.ai_config.credit_price_version IS '积分价写入版本，含同值手工保存，0 表示存量未标记';
COMMENT ON COLUMN public.ai_config.credit_auto_free_version IS '零成本自动免费时的价格版本，仅与当前正版本一致才允许恢复收费';

COMMIT;
-- ===================== 20270103_expert_kb_optimize_changelog.sql =====================
-- ============================================================
-- 2027-01-03 更新日志：专家包与知识库优化批（板 20261231-expert-kb-optimize-board v1.7，Q1/Q3/Q4/Q5/Q6）
-- 可重复执行：按 version 唯一索引防重（ON CONFLICT (version) WHERE del_flag='0' DO NOTHING）
-- 基线说明：更新日志条目自 v1.11.3 起由增量迁移 / 页面发布维护，baseline 不收录。
-- 状态：以草稿（status='0'）落库，由维护者在「更新日志」页过目后发布；条目按人话写，最多 3 条。
-- 部署前核对（只读）：SELECT version FROM dcs_changelog WHERE version='v1.22.0' AND del_flag='0';
--   正式库 2027-01-03 只读核对时最新为 v1.21.1。若执行前该版本号已被页面发布的条目占用，
--   DO NOTHING 会整条跳过而不报错——届时改版本号与 log_id 后再发。
-- 回滚：DELETE FROM dcs_changelog WHERE log_id=2027010312000000001 AND version='v1.22.0';
-- ============================================================

BEGIN;
SET LOCAL lock_timeout = '3s';

INSERT INTO public.dcs_changelog
    (log_id, version, title, items, target_tenants, status, publish_time,
     create_dept, create_by, create_time, update_by, update_time, del_flag)
VALUES
    (2027010312000000001,
     'v1.22.0',
     '审慎专家先查知识库、文档列表标来源、额度用完可直接换模型',
     '[{"type":"new","text":"审慎专家（健康医疗、社工个案、金融财务）每轮回答前，系统先查一遍绑定的知识库，回答下方列出参考了哪些资料；知识库打不开时给出阻断提示，不再硬答。首次选用审慎专家时，用不挡操作的提醒卡代替顶部横幅。"},{"type":"new","text":"知识库文档列表同时显示本系统上传和外部上传的文档：外部上传的标「外部上传」，只读，需到知识库服务里管理；知识库服务暂不可用时，仍显示本系统上传的文档并给出提示。"},{"type":"optimize","text":"当天或免费额度用完时，提示卡可直接「换一个模型」或「再问一次」，默认模型可用时还有「用默认模型再问一次」；不会悄悄替你换模型或自动重发，普通限流仍按秒等待。新任务沿用上次使用的模型，选择器里标出「默认」与「上次使用」。"}]'::text,
     '["000000"]'::text,
     '0',
     CURRENT_TIMESTAMP,
     NULL, 1, CURRENT_TIMESTAMP, NULL, NULL, '0')
ON CONFLICT (version) WHERE del_flag = '0' DO NOTHING;

COMMIT;
