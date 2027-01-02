-- SmartDock 基线 Schema: 71 张存活表 DDL
-- 前置要求: PostgreSQL 14+; 扩展 pg_trgm(祖先路径模糊检索)
CREATE EXTENSION IF NOT EXISTS pg_trgm;

--
-- PostgreSQL database dump
--


-- Dumped from database version 17.10 (Debian 17.10-1.pgdg13+1)
-- Dumped by pg_dump version 17.10

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET transaction_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: ai_config; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_config (
    config_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    provider character varying(32) NOT NULL,
    base_url character varying(255),
    api_format character varying(24) DEFAULT 'CHAT_COMPLETIONS'::character varying NOT NULL,
    api_key text,
    model_name character varying(128) NOT NULL,
    temperature numeric(4,2) DEFAULT 0.20,
    timeout_seconds integer DEFAULT 60,
    enabled character(1) DEFAULT '1'::bpchar,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    context_window integer DEFAULT 128000,
    max_tokens integer,
    reasoning_effort character varying(16) DEFAULT ''::character varying,
    unit_price_per_call numeric(10,4) DEFAULT 0.0100,
    balance_query_enabled character(1) DEFAULT '1'::bpchar,
    billing_mode character varying(32) DEFAULT 'OFFICIAL_TOKEN'::character varying,
    service_fee_rate numeric(8,2) DEFAULT 0,
    use_type character varying(16) DEFAULT 'CHAT'::character varying NOT NULL,
    is_default character(1),
    credit_multiplier numeric(6,2) DEFAULT 1 NOT NULL,
    credit_pricing_mode character varying(16),
    credit_price_version bigint DEFAULT 0 NOT NULL,
    credit_auto_free_version bigint,
    credit_input_per_million numeric(25,6),
    credit_cached_input_per_million numeric(25,6),
    credit_output_per_million numeric(25,6),
    credit_per_call numeric(12,4),
    CONSTRAINT ck_ai_config_api_format CHECK (((api_format)::text = ANY (ARRAY[('CHAT_COMPLETIONS'::character varying)::text, ('ANTHROPIC_MESSAGES'::character varying)::text, ('RESPONSES'::character varying)::text]))),
    CONSTRAINT ck_ai_config_use_type CHECK (((use_type)::text = ANY (ARRAY[('CHAT'::character varying)::text, ('EMBEDDING'::character varying)::text])))
);

COMMENT ON COLUMN public.ai_config.credit_price_version IS '积分价写入版本，含同值手工保存，0 表示存量未标记';
COMMENT ON COLUMN public.ai_config.credit_auto_free_version IS '零成本自动免费时的价格版本，仅与当前正版本一致才允许恢复收费';

--
-- Name: ai_credit_ledger; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_credit_ledger (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    biz_type character varying(20) NOT NULL,
    credits integer NOT NULL,
    weekly_credits integer DEFAULT 0 NOT NULL,
    tank_credits integer DEFAULT 0 NOT NULL,
    scene character varying(120),
    idempotency_key character varying(120),
    request_id character varying(128),
    automation_run_id bigint,
    remark character varying(300),
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    model_name character varying(128),
    credit_multiplier numeric(8,2),
    unit_price numeric(14,6),
    expires_at timestamp with time zone
);


--
-- Name: ai_credit_plan; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_credit_plan (
    id bigint NOT NULL,
    plan_code character varying(40) NOT NULL,
    kind character varying(20) DEFAULT 'SUBSCRIBE'::character varying NOT NULL,
    plan_name character varying(60) NOT NULL,
    price_yuan numeric(12,2) NOT NULL,
    weekly_credits integer DEFAULT 0 NOT NULL,
    window_credits integer DEFAULT 0 NOT NULL,
    window_hours integer DEFAULT 5 NOT NULL,
    duration_weeks integer DEFAULT 12 NOT NULL,
    description character varying(300),
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    websearch_limit_per_user_daily integer DEFAULT 0 NOT NULL,
    total_credits bigint,
    suggested_daily_credit_per_user integer
);


--
-- Name: ai_credit_subscription; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_credit_subscription (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    plan_id bigint NOT NULL,
    plan_code character varying(40) NOT NULL,
    plan_name character varying(60) NOT NULL,
    start_time timestamp without time zone NOT NULL,
    end_time timestamp without time zone NOT NULL,
    status character(1) DEFAULT '1'::bpchar NOT NULL,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: ai_doc_domain; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_doc_domain (
    domain_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    domain character varying(255) NOT NULL,
    provider character varying(64),
    remark character varying(500),
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL
);


--
-- Name: ai_model_capability; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_model_capability (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    provider character varying(64) NOT NULL,
    model_pattern character varying(200) NOT NULL,
    tier_kind character varying(10) NOT NULL,
    tier_values text,
    semantic_map text,
    option_map text,
    context_window bigint,
    source character varying(10) DEFAULT 'SEED'::character varying NOT NULL,
    rule_order integer DEFAULT 100 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    max_output_tokens bigint,
    supports_image boolean DEFAULT false NOT NULL,
    supports_video boolean DEFAULT false NOT NULL,
    supports_audio boolean DEFAULT false NOT NULL
);


--
-- Name: ai_model_health; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_model_health (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    config_id bigint NOT NULL,
    provider character varying(64),
    model_name character varying(128),
    status character varying(8) NOT NULL,
    latency_ms integer,
    detail character varying(500),
    fail_streak integer DEFAULT 0 NOT NULL,
    check_time timestamp without time zone NOT NULL,
    create_time timestamp without time zone
);


--
-- Name: ai_search_service; Type: TABLE; Schema: public; Owner: -
--
-- 额度三级管控批（Q16=1，2026-11-26）：联网搜索服务单独一张小表。
-- 为什么不能并进 ai_provider_access（板上逐条核过）：① api_format 有 CHECK 只认三种对话格式；
-- ② 厂商是枚举 AiProvider（14 家，没有博查）；③ 探测前过 isBaseUrlAllowed 域名白名单；
-- ④ 钥匙管理的厂商下拉是从 ai_config 生成的，搜索没有模型，进不了下拉。
-- 口径：balance_amount 是账户余额（元，官方接口查）；pack_total/pack_used 是资源包次数
-- （厂商没有查询接口，靠「管理员填总量 + 系统每搜一次减一」估算，必须标「估算」）。

CREATE TABLE public.ai_search_service (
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
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL
);


--
-- Name: ai_model_price; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_model_price (
    price_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    provider character varying(32) NOT NULL,
    model_name character varying(128) NOT NULL,
    currency character varying(16) DEFAULT 'USD'::character varying NOT NULL,
    input_price_per_million numeric(14,6) DEFAULT 0 NOT NULL,
    cached_input_price_per_million numeric(14,6) DEFAULT 0,
    output_price_per_million numeric(14,6) DEFAULT 0 NOT NULL,
    source_url character varying(500),
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar,
    pricing_region character varying(16),
    pricing_tier_code character varying(64),
    input_token_min integer,
    input_token_max integer,
    billing_formula character varying(64) DEFAULT 'INPUT_OUTPUT_PER_MILLION'::character varying,
    pricing_schema_json text,
    source_updated_at timestamp without time zone,
    price_source character varying(16) DEFAULT 'MANUAL'::character varying NOT NULL,
    manual_override character(1) DEFAULT '0'::bpchar NOT NULL,
    last_synced_at timestamp without time zone,
    CONSTRAINT ck_ai_model_price_manual_override CHECK ((manual_override = ANY (ARRAY['0'::bpchar, '1'::bpchar]))),
    CONSTRAINT ck_ai_model_price_source CHECK (((price_source)::text = ANY (ARRAY[('MANUAL'::character varying)::text, ('MODELS_DEV'::character varying)::text, ('IMPORT'::character varying)::text])))
);


--
-- Name: ai_provider_access; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_provider_access (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    provider character varying(32) NOT NULL,
    base_url character varying(255) NOT NULL,
    api_format character varying(24) DEFAULT 'CHAT_COMPLETIONS'::character varying NOT NULL,
    api_key text NOT NULL,
    console_url character varying(255),
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    label character varying(64),
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    balance_amount numeric(14,4),
    balance_currency character varying(8),
    balance_checked_at timestamp without time zone,
    balance_status character varying(16),
    CONSTRAINT ck_ai_provider_access_api_format CHECK (((api_format)::text = ANY (ARRAY[('CHAT_COMPLETIONS'::character varying)::text, ('ANTHROPIC_MESSAGES'::character varying)::text, ('RESPONSES'::character varying)::text])))
);


--
-- Name: ai_provider_rate; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_provider_rate (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    provider character varying(32) NOT NULL,
    provider_multiplier numeric(8,4) DEFAULT 1.0000 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT ck_ai_provider_rate_multiplier CHECK (((provider_multiplier >= 0.01) AND (provider_multiplier <= 100)))
);


--
-- Name: ai_usage; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.ai_usage (
    usage_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    config_id bigint NOT NULL,
    provider character varying(32),
    model_name character varying(128),
    caller character varying(64),
    scene character varying(64),
    operator_id bigint,
    latency_ms integer,
    cost_amount numeric(14,8) DEFAULT 0 NOT NULL,
    unit_price numeric(10,4),
    prompt_tokens integer,
    completion_tokens integer,
    total_tokens integer,
    success character(1) DEFAULT '1'::bpchar,
    error_msg character varying(500),
    create_time timestamp without time zone DEFAULT now(),
    create_dept bigint,
    create_by bigint,
    update_by bigint,
    update_time timestamp without time zone,
    base_cost_amount numeric(14,8) DEFAULT 0,
    service_fee_rate numeric(8,2) DEFAULT 0,
    service_fee_amount numeric(14,8) DEFAULT 0,
    currency character varying(16) DEFAULT 'CNY'::character varying,
    billing_mode character varying(32) DEFAULT 'FIXED_PER_CALL'::character varying,
    pricing_snapshot text,
    cached_prompt_tokens integer,
    wallet_id bigint,
    wallet_ledger_id bigint,
    billing_state character varying(16) DEFAULT 'BILLED'::character varying NOT NULL
);


--
-- Name: ai_usage_usage_id_seq; Type: SEQUENCE; Schema: public; Owner: -
--

ALTER TABLE public.ai_usage ALTER COLUMN usage_id ADD GENERATED BY DEFAULT AS IDENTITY (
    SEQUENCE NAME public.ai_usage_usage_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: assistant_action; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_action (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    run_id character varying(128) NOT NULL,
    thread_id character varying(128),
    tool_name character varying(64) NOT NULL,
    args_json text,
    status character varying(16) NOT NULL,
    result_summary character varying(500),
    idempotency_key character varying(128) NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    release_mode character varying(16),
    revoked_by bigint,
    revoked_at timestamp without time zone,
    operator_name character varying(64),
    login_tenant_id character varying(20),
    target_tenant_id character varying(20),
    platform_admin character(1) DEFAULT '0'::bpchar
);


--
-- Name: assistant_announcement; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_announcement (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    title character varying(120) NOT NULL,
    content character varying(1000),
    style character varying(16) DEFAULT 'NORMAL'::character varying NOT NULL,
    status character(1) DEFAULT '1'::bpchar NOT NULL,
    publish_by bigint,
    publish_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone
);


--
-- Name: assistant_attachment; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_attachment (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    thread_id character varying(128) NOT NULL,
    user_id bigint NOT NULL,
    oss_id bigint NOT NULL,
    file_name character varying(255) NOT NULL,
    file_size bigint NOT NULL,
    suffix character varying(16) NOT NULL,
    parse_status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    parse_owner character varying(64),
    parse_error character varying(500),
    parsed_text text,
    line_count integer,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: assistant_config; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_config (
    tenant_id character varying(20) NOT NULL,
    enabled character(1) DEFAULT '0'::bpchar NOT NULL,
    daily_round_limit_per_user integer DEFAULT 50 NOT NULL,
    daily_budget_amount numeric(12,4) DEFAULT 50.0000 NOT NULL,
    memory_enabled character(1) DEFAULT '0'::bpchar NOT NULL,
    compaction_trigger_tokens integer DEFAULT 60000 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    websearch_limit_per_user integer DEFAULT 20 NOT NULL,
    digest_enabled character(1) DEFAULT '0'::bpchar NOT NULL,
    assistant_name character varying(50),
    tool_gate text,
    daily_credit_limit_per_user integer,
    memory_options text,
    subagent_always_background character(1) DEFAULT '1'::bpchar NOT NULL
);


--
-- Name: assistant_conversation; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_conversation (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128) NOT NULL,
    title character varying(200),
    last_message_time timestamp without time zone,
    status character varying(20) DEFAULT 'ACTIVE'::character varying NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar,
    todo_items text,
    is_draft character varying(1) DEFAULT '0'::character varying NOT NULL,
    is_pinned character varying(1) DEFAULT '0'::character varying NOT NULL,
    folder_task character varying(1) DEFAULT '0'::character varying NOT NULL,
    folder_id bigint,
    expert_id bigint,
    team_id bigint,
    archived_at timestamp without time zone,
    last_read_at timestamp without time zone
);


--
-- Name: assistant_conversation_share; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_conversation_share (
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


--
-- Q8-S（2026-12-27）：公开分享 token 唯一 + 我的分享列表（创建时间倒序）
--
CREATE UNIQUE INDEX IF NOT EXISTS uk_asst_conv_share_token ON public.assistant_conversation_share USING btree (token);
CREATE INDEX IF NOT EXISTS idx_asst_conv_share_owner ON public.assistant_conversation_share USING btree (tenant_id, owner_user_id, create_time DESC, id DESC);


--
-- Name: assistant_favorite; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_favorite (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    content character varying(200) NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: assistant_feedback; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_feedback (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    message_id bigint,
    rating character varying(8) NOT NULL,
    note character varying(500),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: assistant_folder; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_folder (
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


--
-- Name: assistant_memory; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_memory (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    content character varying(200) NOT NULL,
    title character varying(40),
    summary character varying(80),
    why character varying(300),
    applies_when character varying(300),
    related_ids character varying(500),
    source character varying(20) DEFAULT 'AI'::character varying NOT NULL,
    memory_type character varying(20) DEFAULT 'user'::character varying NOT NULL,
    conversation_id bigint,
    topic_key character varying(40),
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    superseded_by bigint,
    last_used_at timestamp without time zone,
    archived_at timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: assistant_memory_auto_task; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_memory_auto_task (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128),
    run_id character varying(128),
    anchor_message_id bigint,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    next_run_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    lease_owner character varying(64),
    lease_until timestamp without time zone,
    skip_reason character varying(40),
    model_id bigint,
    saved_count integer DEFAULT 0 NOT NULL,
    result_json text,
    error_msg character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_assistant_memory_auto_task PRIMARY KEY (id)
);


--
-- 2026-12-20 记忆功能对标 ZCode（P0-1 记忆卡 / P1-1 自动记任务表；与迁移 2026-12-20_memory_card.sql、
-- 2026-12-20_memory_auto_task.sql 同步）
--
COMMENT ON TABLE public.assistant_memory_auto_task IS '回合结束后自动记的任务：每人只有一个等待位、同时只有一个在跑；状态 PENDING 等待 / RUNNING 在跑 / DONE 完成 / SKIPPED 跳过 / ABANDONED 放弃';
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
COMMENT ON COLUMN public.assistant_memory.title IS '标题（≤40 字；旧数据回填 = 正文前 20 个字）';
COMMENT ON COLUMN public.assistant_memory.summary IS '一句摘要（≤80 字；每轮带给模型的清单用它）';
COMMENT ON COLUMN public.assistant_memory.why IS '为什么记（≤300 字）';
COMMENT ON COLUMN public.assistant_memory.applies_when IS '什么时候用（≤300 字）';
COMMENT ON COLUMN public.assistant_memory.related_ids IS '关联的记忆编号，JSON 数组文本，最多 20 个';
COMMENT ON COLUMN public.assistant_config.memory_options IS '记忆小开关，JSON 对象文本：auto（回合结束后自动记，缺省开）/ recall（取用方式 catalog|digest，缺省 catalog）/ consolidate（整理模式 preview|auto，缺省 preview）；空 = 全部按缺省';


--
-- Name: assistant_memory_consolidation_batch; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_memory_consolidation_batch (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    trigger_reason character varying(16) NOT NULL,
    mode character varying(16) NOT NULL,
    status character varying(16) NOT NULL,
    snapshot_count integer DEFAULT 0 NOT NULL,
    plan_json text,
    changes_json text,
    merged_groups integer DEFAULT 0 NOT NULL,
    archived_count integer DEFAULT 0 NOT NULL,
    rule_dedup_count integer DEFAULT 0 NOT NULL,
    model_calls integer DEFAULT 0 NOT NULL,
    applied_at timestamp without time zone,
    restored_at timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_assistant_memory_consolidation_batch PRIMARY KEY (id)
);


--
-- 2026-12-20 记忆功能对标 ZCode（P3-1 自动整理批次表；与迁移 2026-12-20_memory_consolidation_batch.sql 同步）
--
COMMENT ON TABLE public.assistant_memory_consolidation_batch IS '记忆自动整理批次：按人按批记录整理计划、改动与结果；状态 PLANNED 计划中 / PREVIEW 待你看 / APPLIED 已应用 / DISCARDED 已丢弃 / RESTORED 已还原 / FAILED 失败 / PARTIAL 部分成功';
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


--
-- Name: assistant_memory_pref; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_memory_pref (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone,
    CONSTRAINT pk_assistant_memory_pref PRIMARY KEY (id),
    CONSTRAINT uk_asst_memory_pref UNIQUE (tenant_id, user_id)
);


--
-- Name: assistant_message; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_message (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    conversation_id bigint NOT NULL,
    user_id bigint NOT NULL,
    role character varying(16) NOT NULL,
    content text,
    total_tokens bigint,
    model character varying(128),
    end_reason character varying(16),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    tool_steps text,
    followup_suggestions text,
    superseded_at timestamp without time zone
);


--
-- Name: assistant_compaction; Type: TABLE; Schema: public; Owner: -
-- 批A-2（2026-10-22 拍板 Q9-A）：自动压缩记录（链式审计，prev_id 指向上一条同会话记录）
--

CREATE TABLE public.assistant_compaction (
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
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: assistant_compaction_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_compaction
    ADD CONSTRAINT assistant_compaction_pk PRIMARY KEY (id);


--
-- Name: idx_asst_comp_conv; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_comp_conv ON public.assistant_compaction (tenant_id, conversation_id, id);


--
-- Name: idx_asst_comp_time; Type: INDEX; Schema: public; Owner: -
-- 二审 P2：保留期清理按 create_time 过滤分批删——缺索引则每日 job 全表顺序扫描
--

CREATE INDEX idx_asst_comp_time ON public.assistant_compaction (create_time);


--
-- Name: assistant_skill; Type: TABLE; Schema: public; Owner: -
-- 5b 批（2026-10-28 拍板）：技能内容在线层——000000=全局基线行，租户行覆盖同 skill_id；
-- 与 jar 内置/config/skills 的关系见 AssistantSkillSource 三层叠加（题2 甲）。
-- 无触发词列（题7 甲：一句话说明 description 是模型触发唯一依据）。
--

CREATE TABLE public.assistant_skill (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    skill_id character varying(64) NOT NULL,
    display_name character varying(64),
    description character varying(1024) NOT NULL,
    min_role character varying(16) DEFAULT 'member'::character varying NOT NULL,
    body text NOT NULL,
    disabled smallint DEFAULT 0 NOT NULL,
    module_key character varying(32) DEFAULT 'core'::character varying NOT NULL,
    source character varying(64),
    version character varying(32),
    sha256 character varying(64),
    installed_by bigint,
    installed_at timestamp without time zone,
    has_scripts smallint DEFAULT 0 NOT NULL,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    package_id character varying(64),
    package_version character varying(32),
    origin_sha256 character varying(64)
);


--
-- Name: assistant_skill_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_skill
    ADD CONSTRAINT assistant_skill_pk PRIMARY KEY (id);


--
-- Name: uk_assistant_skill_tenant; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_assistant_skill_tenant ON public.assistant_skill (tenant_id, skill_id);

--
-- Name: ck_assistant_skill_module_key; Type: CHECK CONSTRAINT; Schema: public; Owner: -
-- 平台转向 B2（2026-12-14）：技能的所属业务模块，值域 = core + 五个模块 key。
--

ALTER TABLE ONLY public.assistant_skill
    ADD CONSTRAINT ck_assistant_skill_module_key CHECK (((module_key)::text = ANY ((ARRAY['core'::character varying, 'profile'::character varying, 'billing'::character varying, 'risk'::character varying, 'mission'::character varying, 'file_security'::character varying])::text[])));


--
-- Name: assistant_skill_usage; Type: TABLE; Schema: public; Owner: -
-- 题2 案3（2026-10-31 拍板）：技能使用统计——只记「用了几次 / 最近一次用」，
-- 批3.5·题5（2026-11-03）加人维度：键=(tenant_id, user_id, skill_id)，历史单位级行=0。
-- 内置技能没有在线行也能统计（不依赖 assistant_skill）；
-- 不存逐次调用明细（题2 案3 明确不做归档/扫描）。
--

CREATE TABLE public.assistant_skill_usage (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL DEFAULT 0,
    skill_id character varying(64) NOT NULL,
    use_count bigint DEFAULT 0 NOT NULL,
    last_used_at timestamp without time zone,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: assistant_skill_usage_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_skill_usage
    ADD CONSTRAINT assistant_skill_usage_pk PRIMARY KEY (id);


--
-- Name: uk_assistant_skill_usage_tenant_user; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_assistant_skill_usage_tenant_user ON public.assistant_skill_usage (tenant_id, user_id, skill_id);


--
-- Name: assistant_model_setting; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_model_setting (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    assistant_default_config_id bigint NOT NULL,
    allow_user_switch character(1) DEFAULT '0'::bpchar NOT NULL,
    switch_scope text,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    backend_default_config_id bigint,
    backend_thinking_tier character varying(16),
    backend_max_tokens integer
);


--
-- Name: assistant_run; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_run (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128) NOT NULL,
    run_id character varying(128) NOT NULL,
    status character varying(20) DEFAULT 'RUNNING'::character varying NOT NULL,
    end_reason character varying(64),
    owner_instance character varying(128),
    last_event_at timestamp without time zone,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: assistant_user_quota; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.assistant_user_quota (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    round_limit_override integer,
    websearch_limit_override integer,
    disabled character(1) DEFAULT '0'::bpchar NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    credit_limit_override integer,
    unlimited smallint DEFAULT 0 NOT NULL,
    unlimited_by bigint,
    unlimited_at timestamp without time zone
);


--
-- Name: assistant_user_pref; Type: TABLE; Schema: public; Owner: -
--

-- 助手「常规偏好」按人入库（批C Q8 案1，2026-11-15：原七项；2026-12-25 加回答偏好，共八项）：
-- 以前只存浏览器 localStorage，换电脑/换浏览器就回默认。缺行=全部默认值（不预插行）。
CREATE TABLE public.assistant_user_pref (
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
    answer_preference character varying(200) DEFAULT ''::character varying NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone,
    CONSTRAINT pk_assistant_user_pref PRIMARY KEY (id),
    CONSTRAINT uk_asst_user_pref UNIQUE (tenant_id, user_id)
);

COMMENT ON COLUMN public.assistant_user_pref.answer_preference IS '回答偏好：用户自填的风格/格式说明（最多 200 字，空串=默认风格），写进主助手系统提示词';


--
-- Name: audit; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.audit (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    submission_id bigint NOT NULL,
    task_id bigint NOT NULL,
    auditor_user_id bigint NOT NULL,
    decision character varying(10) NOT NULL,
    comment character varying(500),
    create_time timestamp without time zone,
    CONSTRAINT ck_audit_decision CHECK (((decision)::text = ANY ((ARRAY['PASS'::character varying, 'REJECT'::character varying])::text[])))
);


--
-- Name: automation; Type: TABLE; Schema: public; Owner: -
-- 2026-11-05 自动化批（拍板 题0 甲/题1 乙/题4 乙）：用户自建「到点替你跑一件事」。
-- 一条行 = 一句话任务 + 日程 + 开关；执行身份 = 创建人 user_id（审计记本人）。
-- builtin='1' 为系统内置项（每日摘要，租户级 user_id=0）：只能开关，不能改提示词/删除。
--

CREATE TABLE public.automation (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    title character varying(120) NOT NULL,
    prompt text NOT NULL,
    schedule_type character varying(16) NOT NULL,
    schedule_interval integer,
    schedule_anchor_date date,
    schedule_time character varying(5),
    weekdays character varying(20),
    mcp_servers character varying(500),
    used_modules character varying(120),
    paused_by_module character varying(32),
    pause_reason character varying(255),
    time_zone character varying(40) DEFAULT 'Asia/Shanghai'::character varying NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    last_run_at timestamp without time zone,
    last_status character varying(16),
    last_run_id bigint,
    consecutive_failures integer DEFAULT 0 NOT NULL,
    next_run_at timestamp without time zone,
    budget_weekly_credits integer,
    budget_per_run_credits integer,
    approver_user_id bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL,
    CONSTRAINT ck_automation_enabled CHECK (((enabled)::text = ANY ((ARRAY['0'::character varying, '1'::character varying])::text[]))),
    CONSTRAINT ck_automation_schedule CHECK (
        ((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying, 'MINUTE'::character varying, 'HOUR'::character varying, 'DAY'::character varying, 'WEEK'::character varying, 'MONTH'::character varying, 'YEAR'::character varying])::text[]))
        AND (
            ((schedule_type)::text = ANY ((ARRAY['DAILY'::character varying, 'WEEKLY'::character varying, 'BUILTIN'::character varying])::text[]))
            OR (schedule_interval IS NOT NULL AND schedule_interval >= 1 AND schedule_interval <= 200)
        )
    )
);


--
-- Name: automation_run; Type: TABLE; Schema: public; Owner: -
-- 运行记录：一次执行一行；scheduled_for=计划时刻（补跑窗口判 MISSED 的依据）。
-- 同一条自动化的同一计划时刻只能落一行（部分唯一索引），多实例/重扫天然不重复。
--

CREATE TABLE public.automation_run (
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
    approved_by bigint,
    approved_at timestamp without time zone,
    approval_note character varying(300),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: captcha_log; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.captcha_log (
    log_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    token character varying(64) NOT NULL,
    level smallint NOT NULL,
    user_id bigint,
    ip character varying(64),
    scene character varying(40),
    verified character(1) DEFAULT '0'::bpchar,
    fail_reason character varying(100),
    created_time timestamp without time zone DEFAULT now() NOT NULL,
    verified_time timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    update_by bigint,
    update_time timestamp without time zone,
    action character varying(160),
    create_time timestamp without time zone
);


--
-- Name: file_guard_log; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.file_guard_log (
    log_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint,
    user_name character varying(50),
    file_name character varying(255),
    file_size bigint,
    rule_code character varying(64),
    detail character varying(500),
    mode character varying(16),
    disposition character varying(16),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    create_dept bigint,
    create_by bigint,
    update_by bigint,
    update_time timestamp without time zone
);


--
-- Name: file_review; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.file_review (
    review_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    oss_id bigint NOT NULL,
    file_name character varying(255),
    file_category character varying(16) NOT NULL,
    file_size bigint,
    biz_source character varying(32) DEFAULT 'OTHER'::character varying NOT NULL,
    mission_id bigint,
    uploader_id bigint NOT NULL,
    uploader_name character varying(50),
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    reviewer_id bigint,
    reviewer_name character varying(50),
    review_time timestamp without time zone,
    reject_reason character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone,
    guard_reason character varying(500),
    CONSTRAINT ck_file_review_status CHECK (((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('APPROVED'::character varying)::text, ('REJECTED'::character varying)::text, ('EXEMPT'::character varying)::text])))
);


--
-- Name: file_review_config; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.file_review_config (
    config_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    enabled character(1) DEFAULT '0'::bpchar NOT NULL,
    categories character varying(128) DEFAULT ''::character varying NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone,
    guard_mode character varying(16) DEFAULT 'OBSERVE'::character varying NOT NULL,
    guard_whitelist text,
    guard_deep_scan_max_mb integer DEFAULT 50 NOT NULL
);


--
-- Name: notice; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.notice (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    notice_type character varying(30) NOT NULL,
    title character varying(200) NOT NULL,
    content character varying(1000),
    task_id bigint,
    read_flag character(1) DEFAULT '0'::bpchar NOT NULL,
    create_time timestamp without time zone,
    dedup_key character varying(128),
    ref_url character varying(500),
    archived character(1) DEFAULT '0'::bpchar NOT NULL
);


--
-- Name: profile_review; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_review (
    review_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    score_id bigint NOT NULL,
    rule_version character varying(100),
    profile_risk_level character varying(20) NOT NULL,
    status character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    trigger_reason character varying(500) NOT NULL,
    conclusion character varying(20),
    review_reason character varying(500),
    reviewed_by bigint,
    reviewed_time timestamp without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT now(),
    update_by bigint,
    update_time timestamp without time zone,
    CONSTRAINT ck_profile_review_level CHECK (((profile_risk_level)::text = 'HIGH'::text)),
    CONSTRAINT ck_profile_review_status CHECK (((status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('CONFIRMED'::character varying)::text, ('DISMISSED'::character varying)::text, ('SUPERSEDED'::character varying)::text])))
);


--
-- Name: risk_action; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.risk_action (
    action_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    user_id bigint NOT NULL,
    ip_masked character varying(80),
    risk_level integer NOT NULL,
    risk_score integer DEFAULT 0 NOT NULL,
    source_track character varying(40),
    action_type character varying(40) NOT NULL,
    trigger_key character varying(160) NOT NULL,
    trigger_reason character varying(500) NOT NULL,
    status character varying(20) DEFAULT 'ACTIVE'::character varying NOT NULL,
    start_time timestamp without time zone DEFAULT now() NOT NULL,
    expire_time timestamp without time zone NOT NULL,
    released_by bigint,
    released_time timestamp without time zone,
    release_reason character varying(500),
    review_status character varying(20) DEFAULT 'PENDING'::character varying NOT NULL,
    reviewed_by bigint,
    reviewed_time timestamp without time zone,
    review_conclusion character varying(20),
    review_reason character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT now(),
    update_by bigint,
    update_time timestamp without time zone,
    CONSTRAINT ck_risk_action_level CHECK ((risk_level = ANY (ARRAY[3, 4]))),
    CONSTRAINT ck_risk_action_review CHECK (((review_status)::text = ANY (ARRAY[('PENDING'::character varying)::text, ('CONFIRMED'::character varying)::text, ('DISMISSED'::character varying)::text]))),
    CONSTRAINT ck_risk_action_status CHECK (((status)::text = ANY (ARRAY[('ACTIVE'::character varying)::text, ('EXPIRED'::character varying)::text, ('RELEASED'::character varying)::text]))),
    CONSTRAINT ck_risk_action_type CHECK (((action_type)::text = ANY (ARRAY[('ENHANCED_VERIFICATION'::character varying)::text, ('TEMP_FREEZE'::character varying)::text])))
);


--
-- Name: risk_event; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.risk_event (
    event_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    user_id bigint,
    ip character varying(64),
    user_agent character varying(255),
    event_type character varying(40) NOT NULL,
    source character varying(40) DEFAULT 'CHAT'::character varying,
    ref_id bigint,
    detail text,
    risk_score integer DEFAULT 0 NOT NULL,
    created_time timestamp without time zone DEFAULT now() NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT now(),
    update_by bigint,
    update_time timestamp without time zone,
    occurred_time timestamp without time zone,
    idempotency_key character varying(160),
    hit_word character varying(100)
);


--
-- Name: risk_rule; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.risk_rule (
    rule_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    event_type character varying(40) NOT NULL,
    weight integer DEFAULT 2 NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar,
    threshold_l1 integer DEFAULT 20 NOT NULL,
    threshold_l2 integer DEFAULT 40 NOT NULL,
    threshold_l3 integer DEFAULT 60 NOT NULL,
    threshold_l4 integer DEFAULT 80 NOT NULL,
    window_minutes integer DEFAULT 60 NOT NULL,
    description character varying(200),
    create_by bigint,
    create_time timestamp without time zone DEFAULT now(),
    update_by bigint,
    update_time timestamp without time zone,
    create_dept bigint,
    rule_scope character varying(16) DEFAULT 'EVENT'::character varying NOT NULL
);


--
-- Name: risk_whitelist; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.risk_whitelist (
    whitelist_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    list_type character varying(20) NOT NULL,
    value character varying(200) NOT NULL,
    reason character varying(200),
    enabled character(1) DEFAULT '1'::bpchar,
    create_by bigint,
    create_time timestamp without time zone DEFAULT now(),
    update_by bigint,
    update_time timestamp without time zone,
    create_dept bigint
);


--
-- Name: sensitive_word; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sensitive_word (
    word_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    word_text character varying(100) NOT NULL,
    category character varying(50) DEFAULT 'GENERAL'::character varying NOT NULL,
    action character varying(20) DEFAULT 'MASK'::character varying NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    remark character varying(200),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar,
    scene character varying(50) DEFAULT 'CHAT'::character varying NOT NULL
);


--
-- Name: service_charge_rule; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.service_charge_rule (
    rule_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    service_code character varying(64) NOT NULL,
    service_name character varying(128) NOT NULL,
    charge_mode character varying(32) DEFAULT 'AI_USAGE_COST'::character varying NOT NULL,
    fallback_policy character varying(32) DEFAULT 'BLOCK'::character varying NOT NULL,
    wallet_scope character varying(8) DEFAULT 'MAIN'::character varying NOT NULL,
    fixed_amount numeric(14,4),
    low_balance_threshold numeric(14,4) DEFAULT 1.00 NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL
);


--
-- Name: submission; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.submission (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    task_id bigint NOT NULL,
    submitter_user_id bigint NOT NULL,
    version integer DEFAULT 1 NOT NULL,
    status character varying(20) DEFAULT 'PENDING_AUDIT'::character varying NOT NULL,
    data jsonb DEFAULT '{}'::jsonb NOT NULL,
    submitted_at timestamp without time zone,
    audited_at timestamp without time zone,
    create_time timestamp without time zone,
    CONSTRAINT ck_submission_status CHECK (((status)::text = ANY ((ARRAY['PENDING_AUDIT'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))
);


--
-- Name: task; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.task (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    title character varying(128) NOT NULL,
    description character varying(1000),
    publisher_user_id bigint NOT NULL,
    status character varying(20) DEFAULT 'DRAFT'::character varying NOT NULL,
    deadline timestamp without time zone,
    publish_time timestamp without time zone,
    assignee_user_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    audit_mode character varying(20) DEFAULT 'PUBLISHER'::character varying NOT NULL,
    auditor_user_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone,
    CONSTRAINT ck_task_audit_mode CHECK (((audit_mode)::text = ANY ((ARRAY['PUBLISHER'::character varying, 'ASSIGNED'::character varying])::text[]))),
    CONSTRAINT ck_task_status CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'COLLECTING'::character varying, 'CLOSED'::character varying])::text[])))
);


--
-- Name: task_field; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.task_field (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    task_id bigint NOT NULL,
    field_code character varying(64) NOT NULL,
    field_name character varying(64) NOT NULL,
    field_type character varying(20) DEFAULT 'text'::character varying NOT NULL,
    required character(1) DEFAULT '1'::bpchar NOT NULL,
    options jsonb DEFAULT '[]'::jsonb NOT NULL,
    order_num integer DEFAULT 0 NOT NULL,
    create_time timestamp without time zone
);


--
-- Name: tenant_billing_mode; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.tenant_billing_mode (
    tenant_id character varying(20) NOT NULL,
    consume_mode character varying(10) DEFAULT 'WALLET'::character varying NOT NULL,
    wallet_fallback_enabled boolean DEFAULT false NOT NULL,
    daily_call_cap integer,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT tenant_billing_mode_ck CHECK (((consume_mode)::text = ANY (ARRAY[('WALLET'::character varying)::text, ('CREDIT'::character varying)::text])))
);


--
-- Name: tenant_wallet; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.tenant_wallet (
    wallet_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    wallet_type character varying(8) DEFAULT 'MAIN'::character varying NOT NULL,
    parent_wallet_id bigint,
    balance_amount numeric(14,4) DEFAULT 0 NOT NULL,
    frozen_amount numeric(14,4) DEFAULT 0 NOT NULL,
    currency character varying(16) DEFAULT 'CNY'::character varying NOT NULL,
    status character varying(16) DEFAULT 'ACTIVE'::character varying NOT NULL,
    low_balance_threshold numeric(14,4) DEFAULT 1.00 NOT NULL,
    negative_allowed character(1) DEFAULT '0'::bpchar NOT NULL,
    remark character varying(500),
    version integer DEFAULT 0 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL
);


--
-- Name: tenant_wallet_ledger; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.tenant_wallet_ledger (
    ledger_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    wallet_id bigint NOT NULL,
    biz_type character varying(16) NOT NULL,
    biz_id bigint,
    service_code character varying(64),
    direction character varying(8) NOT NULL,
    amount numeric(14,4) NOT NULL,
    currency character varying(16) DEFAULT 'CNY'::character varying NOT NULL,
    balance_before numeric(14,4),
    balance_after numeric(14,4),
    idempotency_key character varying(128) NOT NULL,
    request_id character varying(128),
    automation_run_id bigint,
    operator_id bigint,
    extra_json text,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL
);


--
-- Name: wallet_alert_state; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.wallet_alert_state (
    alert_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    wallet_id bigint NOT NULL,
    alert_type character varying(32) NOT NULL,
    last_alert_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    threshold_amount numeric(14,4),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL
);


--
-- Name: wallet_payment_order; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.wallet_payment_order (
    order_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    wallet_id bigint NOT NULL,
    order_no character varying(64) NOT NULL,
    channel character varying(16) DEFAULT 'MANUAL'::character varying NOT NULL,
    amount numeric(14,4) NOT NULL,
    currency character varying(16) DEFAULT 'CNY'::character varying NOT NULL,
    status character varying(16) DEFAULT 'PENDING'::character varying NOT NULL,
    pay_time timestamp without time zone,
    notify_payload text,
    idempotency_key character varying(128),
    operator_id bigint,
    voucher_no character varying(64),
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar NOT NULL
);


COMMENT ON COLUMN public.wallet_payment_order.voucher_no IS 'Q4-1：充值申请付款凭证号（转账回单号或流水号，最多 64 字）';


--
-- Name: word_fp_feedback; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.word_fp_feedback (
    feedback_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    word_text character varying(100) NOT NULL,
    detail_id bigint NOT NULL,
    mission_id bigint NOT NULL,
    reporter_id bigint,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    update_by bigint,
    update_time timestamp without time zone
);


--
-- Name: profile_event; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_event (
    event_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    event_type character varying(64) NOT NULL,
    event_name character varying(64),
    event_uid character varying(128) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    subject_id character varying(64) NOT NULL,
    anonymous_id character varying(128),
    session_id character varying(128),
    schema_version character varying(32) DEFAULT '1-0-0'::character varying NOT NULL,
    occurred_time timestamp without time zone NOT NULL,
    props jsonb DEFAULT '{}'::jsonb NOT NULL,
    context jsonb DEFAULT '{}'::jsonb NOT NULL,
    traits jsonb DEFAULT '{}'::jsonb NOT NULL,
    identifiers jsonb DEFAULT '{}'::jsonb NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: profile_recalc_batch; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_recalc_batch (
    batch_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source character varying(32) NOT NULL,
    status character varying(16) DEFAULT 'RUNNING'::character varying NOT NULL,
    total_subjects integer,
    done_subjects integer DEFAULT 0 NOT NULL,
    last_subject_id bigint,
    error_msg text,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: profile_score_dimension; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_score_dimension (
    dimension_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    dim_code character varying(64) NOT NULL,
    dim_name character varying(100) NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    calc_mode character varying(16) DEFAULT 'EVENT_AGG'::character varying NOT NULL,
    calc_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    score_max numeric(6,2) DEFAULT 100 NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: profile_score_rule; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_score_rule (
    rule_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    rule_version character varying(32) NOT NULL,
    rule_name character varying(100),
    status character varying(16) DEFAULT 'PUBLISHED'::character varying NOT NULL,
    weights jsonb DEFAULT '{}'::jsonb NOT NULL,
    remark character varying(500),
    published_at timestamp without time zone,
    published_by bigint,
    base_rule_version character varying(32),
    revision integer DEFAULT 0 NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: profile_score_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_score_snapshot (
    snapshot_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) NOT NULL,
    subject_id character varying(64) NOT NULL,
    total_score numeric(6,2) NOT NULL,
    dimension_detail jsonb DEFAULT '{}'::jsonb NOT NULL,
    rule_version character varying(32) NOT NULL,
    prev_snapshot_id bigint,
    calc_time timestamp without time zone NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: profile_subject; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_subject (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    subject_id character varying(64) NOT NULL,
    display_name character varying(128),
    first_event_time timestamp without time zone,
    last_event_time timestamp without time zone,
    event_count bigint DEFAULT 0 NOT NULL,
    properties jsonb DEFAULT '{}'::jsonb NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: profile_protocol; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_protocol (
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


--
-- Name: profile_schema_registry; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_schema_registry (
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


--
-- Name: profile_identity_link; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_identity_link (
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
    CONSTRAINT uk_profile_identity_link UNIQUE (tenant_id, source, subject_type, identifier_type, identifier_value),
    CONSTRAINT ck_profile_identity_confidence CHECK (confidence >= 0 AND confidence <= 1)
);


--
-- Name: profile_identity_merge; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_identity_merge (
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
    -- 批10 Q6: unmerge 审计(非空=已拆分, 不可重复拆)
    reversed_at timestamp without time zone,
    reversed_by character varying(64),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    CONSTRAINT pk_profile_identity_merge PRIMARY KEY (merge_id),
    CONSTRAINT ck_profile_identity_merge_diff CHECK (from_subject_id <> to_subject_id)
);


--
-- Name: profile_score_model; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_score_model (
    model_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    subject_type character varying(32) DEFAULT 'user'::character varying NOT NULL,
    model_code character varying(64) NOT NULL,
    model_name character varying(100) NOT NULL,
    model_type character varying(32) DEFAULT 'GENERIC'::character varying NOT NULL,
    model_version character varying(32) DEFAULT 'v1'::character varying NOT NULL,
    config jsonb DEFAULT '{}'::jsonb NOT NULL,
    score_max numeric(8,2) DEFAULT 100 NOT NULL,
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    remark character varying(500),
    status character varying(16) DEFAULT 'PUBLISHED'::character varying NOT NULL,
    revision integer DEFAULT 0 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_score_model PRIMARY KEY (model_id),
    CONSTRAINT ck_profile_score_model_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED'))
);

CREATE UNIQUE INDEX uk_profile_model_code
    ON public.profile_score_model USING btree (tenant_id, source, subject_type, model_code)
    WHERE (del_flag = '0'::bpchar);


--
-- Name: profile_model_run; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_model_run (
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

CREATE INDEX idx_profile_model_run_model
    ON public.profile_model_run USING btree (tenant_id, source, model_code, create_time DESC);


--
-- Name: profile_model_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_model_snapshot (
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

CREATE INDEX idx_profile_model_snap_latest
    ON public.profile_model_snapshot USING btree
    (tenant_id, source, model_code, subject_type, subject_id, calc_time DESC, model_snapshot_id DESC);
CREATE INDEX idx_profile_model_snap_run
    ON public.profile_model_snapshot USING btree (tenant_id, run_id);
CREATE INDEX idx_profile_model_snap_level
    ON public.profile_model_snapshot USING btree (tenant_id, source, model_code, level);


--
-- Name: profile_segment; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_segment (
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
    refresh_mode character varying(16) DEFAULT 'OFF'::character varying NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    revision integer DEFAULT 0 NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_segment PRIMARY KEY (segment_id),
    CONSTRAINT ck_profile_segment_refresh_mode CHECK (refresh_mode IN ('OFF', 'DAILY', 'HOURLY'))
);

CREATE UNIQUE INDEX uk_profile_segment_code
    ON public.profile_segment USING btree (tenant_id, source, segment_code)
    WHERE (del_flag = '0'::bpchar);


--
-- Name: profile_segment_run; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_segment_run (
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

CREATE INDEX idx_profile_segment_run_segment
    ON public.profile_segment_run USING btree (tenant_id, segment_id, create_time DESC);


--
-- Name: profile_segment_member; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_segment_member (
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

CREATE UNIQUE INDEX uk_profile_segment_member
    ON public.profile_segment_member USING btree (run_id, subject_type, subject_id)
    WHERE (del_flag = '0'::bpchar);
CREATE INDEX idx_profile_segment_member_segment
    ON public.profile_segment_member USING btree (tenant_id, segment_id, subject_id);


--
-- Name: profile_review_queue; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_review_queue (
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

CREATE UNIQUE INDEX uk_profile_review_pending
    ON public.profile_review_queue USING btree (tenant_id, source, subject_type, subject_id)
    WHERE (status = 'PENDING'::character varying AND del_flag = '0'::bpchar);
CREATE INDEX idx_profile_review_queue
    ON public.profile_review_queue USING btree (tenant_id, source, status, create_time DESC);

-- B 片三审回修: 跨源形态(主视图/守卫按租户+类型+主体探测, 不带 source)
CREATE INDEX idx_review_pending_xsrc
    ON public.profile_review_queue USING btree (tenant_id, subject_type, subject_id)
    WHERE (status = 'PENDING'::text AND del_flag = '0'::bpchar);


--
-- Name: profile_engine_config; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_engine_config (
    config_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    auto_recalc character(1) DEFAULT '1'::bpchar NOT NULL,
    review_enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    review_threshold numeric(6,2) DEFAULT 60 NOT NULL,
    debounce_ms integer DEFAULT 2000 NOT NULL,
    review_sla_days integer DEFAULT 7 NOT NULL,
    -- 批10 Q4: 按源事件保留期(null=继承全局) + 过期去向(1=归档后删/0=直接删)
    event_retention_days integer,
    event_archive char(1) DEFAULT '1' NOT NULL,
    -- 单源重构 C 片: 自监控总开关('1'=记录登录/站内核心操作, '0'=停)
    self_monitor char(1) DEFAULT '1' NOT NULL,
    CONSTRAINT ck_profile_engine_self_monitor CHECK (self_monitor IN ('0', '1')),
    remark character varying(500),
    create_dept bigint,
    create_by bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_by bigint,
    update_time timestamp without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_engine_config PRIMARY KEY (config_id),
    CONSTRAINT ck_profile_engine_sla_days CHECK (review_sla_days BETWEEN 1 AND 365),
    CONSTRAINT ck_profile_engine_event_retention CHECK (event_retention_days IS NULL OR event_retention_days BETWEEN 1 AND 36500),
    CONSTRAINT ck_profile_engine_event_archive CHECK (event_archive IN ('0', '1'))
);;
-- 批10 Q4: 事件归档表(过期先迁这里再删; 结构同 profile_event, 归档只进不出)
CREATE TABLE public.profile_event_archive (LIKE public.profile_event INCLUDING DEFAULTS);
ALTER TABLE public.profile_event_archive ADD CONSTRAINT pk_profile_event_archive PRIMARY KEY (event_id);
CREATE INDEX idx_profile_event_archive_source ON public.profile_event_archive USING btree (tenant_id, source, occurred_time DESC);
-- 批4B: 归档表查询索引——主体维度回溯 + 匿名 ID 反查(部分索引, 空 ID 不入)
CREATE INDEX idx_profile_event_archive_subject ON public.profile_event_archive USING btree (tenant_id, source, subject_type, subject_id);
CREATE INDEX idx_profile_event_archive_anon ON public.profile_event_archive (tenant_id, source, anonymous_id) WHERE anonymous_id IS NOT NULL;

-- 画像方向第二批: 数据源显示配置(改名/停用)——覆盖层, 未配置的源默认启用
CREATE TABLE public.profile_source_config (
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
CREATE UNIQUE INDEX uk_profile_source_config_tenant_source
  ON public.profile_source_config (tenant_id, source) WHERE del_flag = '0';

-- 单源重构 M1 F 片: 场景模板(我的模板)——导入的模板落这里, 内置模板是代码常量不落库
CREATE TABLE public.profile_scenario_template (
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
CREATE UNIQUE INDEX uk_profile_scenario_template_code
  ON public.profile_scenario_template (tenant_id, template_code) WHERE del_flag = '0';

CREATE UNIQUE INDEX uk_profile_engine_config
    ON public.profile_engine_config USING btree (tenant_id, source)
    WHERE (del_flag = '0'::bpchar);


--
-- Name: profile_reach_batch; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_reach_batch (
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

CREATE INDEX idx_profile_reach_batch_segment
    ON public.profile_reach_batch USING btree (tenant_id, segment_id, create_time DESC);

CREATE INDEX idx_profile_reach_batch_source
    ON public.profile_reach_batch USING btree (tenant_id, source, create_time DESC);


--
-- Name: profile_reach_item; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_reach_item (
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

CREATE INDEX idx_profile_reach_item_user
    ON public.profile_reach_item USING btree (tenant_id, user_id);

CREATE INDEX idx_profile_reach_item_reach_status
    ON public.profile_reach_item USING btree (reach_id, status);


--
-- Name: profile_model_config_snapshot; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.profile_model_config_snapshot (
    config_snapshot_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    source character varying(32) NOT NULL,
    model_id bigint NOT NULL,
    model_code character varying(64) NOT NULL,
    model_version character varying(32),
    -- 批10 R5: 模型类型随档保存, 回滚恢复
    model_type character varying(20) NOT NULL,
    config jsonb DEFAULT '{}'::jsonb NOT NULL,
    score_max numeric(8,2) DEFAULT 100 NOT NULL,
    published_by bigint,
    published_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_profile_model_config_snapshot PRIMARY KEY (config_snapshot_id),
    CONSTRAINT uk_profile_model_config_snapshot UNIQUE (tenant_id, model_id, model_version)
);

CREATE INDEX idx_profile_model_cfg_snap_model
    ON public.profile_model_config_snapshot USING btree (tenant_id, model_id, published_at DESC);


--
-- Name: sys_client; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_client (
    id bigint NOT NULL,
    client_id character varying(64) DEFAULT ''::character varying,
    client_key character varying(32) DEFAULT ''::character varying,
    client_secret character varying(255) DEFAULT ''::character varying,
    grant_type character varying(255) DEFAULT ''::character varying,
    device_type character varying(32) DEFAULT ''::character varying,
    active_timeout integer DEFAULT 1800,
    timeout integer DEFAULT 604800,
    status character(1) DEFAULT '0'::bpchar,
    del_flag character(1) DEFAULT '0'::bpchar,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone
);


--
-- Name: sys_config; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_config (
    config_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    config_name character varying(100) DEFAULT ''::character varying,
    config_key character varying(100) DEFAULT ''::character varying,
    config_value character varying(500) DEFAULT ''::character varying,
    config_type character(1) DEFAULT 'N'::bpchar,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT NULL::character varying
);


--
-- Name: sys_dept; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_dept (
    dept_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    parent_id bigint DEFAULT 0,
    ancestors character varying(500) DEFAULT ''::character varying,
    dept_name character varying(30) DEFAULT ''::character varying,
    dept_category character varying(100) DEFAULT NULL::character varying,
    order_num integer DEFAULT 0,
    leader bigint,
    phone character varying(11) DEFAULT NULL::character varying,
    email character varying(50) DEFAULT NULL::character varying,
    status character(1) DEFAULT '0'::bpchar,
    del_flag character(1) DEFAULT '0'::bpchar,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone
);


--
-- Name: sys_dict_data; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_dict_data (
    dict_code bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    dict_sort integer DEFAULT 0,
    dict_label character varying(100) DEFAULT ''::character varying,
    dict_value character varying(100) DEFAULT ''::character varying,
    dict_type character varying(100) DEFAULT ''::character varying,
    css_class character varying(100) DEFAULT NULL::character varying,
    list_class character varying(100) DEFAULT NULL::character varying,
    is_default character(1) DEFAULT 'N'::bpchar,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT NULL::character varying
);


--
-- Name: sys_dict_type; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_dict_type (
    dict_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    dict_name character varying(100) DEFAULT ''::character varying,
    dict_type character varying(100) DEFAULT ''::character varying,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT NULL::character varying
);


--
-- Name: sys_logininfor; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_logininfor (
    info_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    user_name character varying(50) DEFAULT ''::character varying,
    client_key character varying(32) DEFAULT ''::character varying,
    device_type character varying(32) DEFAULT ''::character varying,
    ipaddr character varying(128) DEFAULT ''::character varying,
    login_location character varying(255) DEFAULT ''::character varying,
    browser character varying(50) DEFAULT ''::character varying,
    os character varying(50) DEFAULT ''::character varying,
    status character(1) DEFAULT '0'::bpchar,
    msg character varying(255) DEFAULT ''::character varying,
    login_time timestamp(6) without time zone
);


--
-- Name: sys_menu; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_menu (
    menu_id bigint NOT NULL,
    menu_name character varying(50) NOT NULL,
    parent_id bigint DEFAULT 0,
    order_num integer DEFAULT 0,
    path character varying(200) DEFAULT ''::character varying,
    component character varying(255) DEFAULT NULL::character varying,
    query_param character varying(255) DEFAULT NULL::character varying,
    is_frame character(1) DEFAULT '1'::bpchar,
    is_cache character(1) DEFAULT '0'::bpchar,
    menu_type character(1) DEFAULT ''::bpchar,
    visible character(1) DEFAULT '0'::bpchar,
    status character(1) DEFAULT '0'::bpchar,
    perms character varying(100) DEFAULT NULL::character varying,
    icon character varying(100) DEFAULT '#'::character varying,
    module_key character varying(32) DEFAULT 'core'::character varying NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT ''::character varying,
    CONSTRAINT ck_sys_menu_module_key CHECK (module_key IN ('core', 'profile', 'billing', 'risk', 'mission', 'file_security'))
);

COMMENT ON COLUMN public.sys_menu.module_key IS '所属模块：core=核心(不随业务模块开关) / profile 画像 / billing 计费 / risk 风控 / mission 任务 / file_security 文件安全；模块关闭时该菜单不进路由';

-- ===== 平台转向（2026-12-14）：业务模块开关 + 部署形态 =====
-- 一个安装包，五个业务模块全部编在包里、默认全关；开关只改 sys_module.status，不删数据、不装卸 jar。
-- 状态读取按请求直读数据库（不做本地缓存），多实例天然一致：A 节点关，B 节点下一次请求就拒绝。

--
-- Name: sys_module; Type: TABLE; Schema: public
-- 每个租户固定五行（profile / billing / risk / mission / file_security）；缺行按「关」处理（fail-closed）。
-- status 沿用 RuoYi 习惯：0 开 1 关。version 是本行每次变更 +1 的版本号，写进审计便于对账。
--

CREATE TABLE public.sys_module (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    module_key character varying(32) NOT NULL,
    status character(1) DEFAULT '1'::bpchar NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    updated_by bigint,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_sys_module PRIMARY KEY (id)
);

ALTER TABLE ONLY public.sys_module
    ADD CONSTRAINT uk_sys_module_tenant_key UNIQUE (tenant_id, module_key);
ALTER TABLE ONLY public.sys_module
    ADD CONSTRAINT ck_sys_module_key CHECK (module_key IN ('profile', 'billing', 'risk', 'mission', 'file_security'));
ALTER TABLE ONLY public.sys_module
    ADD CONSTRAINT ck_sys_module_status CHECK (status IN ('0', '1'));

COMMENT ON TABLE public.sys_module IS '业务模块开关（每租户五行，缺行按关处理）：status 0=开 1=关';
COMMENT ON COLUMN public.sys_module.module_key IS 'profile 画像 / billing 计费 / risk 风控 / mission 任务 / file_security 文件安全';

--
-- Name: sys_module_audit; Type: TABLE; Schema: public
-- 每次开关一行，与状态写入同一事务（审计写失败则开关不生效）；只增不删。
-- batch_id 把「关闭全部业务」的五行审计串成一批，供「恢复上次组合」读取。
--

CREATE TABLE public.sys_module_audit (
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

CREATE INDEX idx_sys_module_audit_batch ON public.sys_module_audit USING btree (tenant_id, batch_id);
CREATE INDEX idx_sys_module_audit_time ON public.sys_module_audit USING btree (tenant_id, created_at);

COMMENT ON TABLE public.sys_module_audit IS '业务模块开关审计（与状态同事务，只增不删）';
COMMENT ON COLUMN public.sys_module_audit.action IS 'ENABLE 打开 / DISABLE 关闭';
COMMENT ON COLUMN public.sys_module_audit.reason IS '开关原因；系统动作用固定值 close_all / restore_last / apply_recommended:<preset> / migration_dependency_repair';

--
-- Name: sys_deployment; Type: TABLE; Schema: public
-- 部署形态单行表（id 固定 1）：solo 单人 / shared 小团队 / org 组织。全局表，没有 tenant_id，
-- 已加进 tenant.excludes，Mapper 另带 @InterceptorIgnore(tenantLine) 并显式 id = 1。
-- 不放 sys_config：那张表按租户分行、新建租户会整行复制，Org 下每个租户会各有一份形态互相打架。
--

CREATE TABLE public.sys_deployment (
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

COMMENT ON TABLE public.sys_deployment IS '部署形态（全局单行 id=1）：solo 单人 / shared 小团队 / org 组织；version 乐观锁';
COMMENT ON COLUMN public.sys_deployment.owner_user_id IS '平台 owner（solo / shared 必有；第一个账号）；org 可空';
COMMENT ON COLUMN public.sys_deployment.confirmed_at IS 'owner 确认过形态的时间；空 = 还没确认过（新装首启 / 老库升级后），前端弹一次形态向导';


--
-- Name: sys_notice; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_notice (
    notice_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    notice_title character varying(50) NOT NULL,
    notice_type character(1) NOT NULL,
    notice_content text,
    is_top character(1) DEFAULT '0'::bpchar,
    publish_time timestamp(6) without time zone,
    expire_time timestamp(6) without time zone,
    status character(1) DEFAULT '0'::bpchar,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(255) DEFAULT NULL::character varying
);


--
-- Name: sys_oper_log; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_oper_log (
    oper_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    title character varying(50) DEFAULT ''::character varying,
    business_type integer DEFAULT 0,
    method character varying(100) DEFAULT ''::character varying,
    request_method character varying(10) DEFAULT ''::character varying,
    operator_type integer DEFAULT 0,
    oper_name character varying(50) DEFAULT ''::character varying,
    dept_name character varying(50) DEFAULT ''::character varying,
    oper_url character varying(255) DEFAULT ''::character varying,
    oper_ip character varying(128) DEFAULT ''::character varying,
    oper_location character varying(255) DEFAULT ''::character varying,
    oper_param character varying(4000) DEFAULT ''::character varying,
    json_result character varying(4000) DEFAULT ''::character varying,
    status integer DEFAULT 0,
    error_msg character varying(4000) DEFAULT ''::character varying,
    oper_time timestamp(6) without time zone,
    cost_time bigint DEFAULT 0,
    real_oper_name character varying(50),
    login_tenant_id character varying(20),
    target_tenant_id character varying(20)
);


--
-- Name: sys_oss; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_oss (
    oss_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    file_name character varying(255) DEFAULT ''::character varying NOT NULL,
    original_name character varying(255) DEFAULT ''::character varying NOT NULL,
    file_suffix character varying(10) DEFAULT ''::character varying NOT NULL,
    url character varying(500) DEFAULT ''::character varying NOT NULL,
    ext1 character varying(500) DEFAULT ''::character varying,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    service character varying(20) DEFAULT 'minio'::character varying
);


--
-- Name: sys_oss_config; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_oss_config (
    oss_config_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    config_key character varying(20) DEFAULT ''::character varying NOT NULL,
    access_key character varying(255) DEFAULT ''::character varying,
    secret_key character varying(255) DEFAULT ''::character varying,
    bucket_name character varying(255) DEFAULT ''::character varying,
    prefix character varying(255) DEFAULT ''::character varying,
    endpoint character varying(255) DEFAULT ''::character varying,
    domain character varying(255) DEFAULT ''::character varying,
    is_https character(1) DEFAULT 'N'::bpchar,
    region character varying(255) DEFAULT ''::character varying,
    access_policy character(1) DEFAULT '1'::bpchar NOT NULL,
    status character(1) DEFAULT '1'::bpchar,
    ext1 character varying(255) DEFAULT ''::character varying,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT ''::character varying
);


--
-- Name: sys_post; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_post (
    post_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    dept_id bigint,
    post_code character varying(64) NOT NULL,
    post_category character varying(100) DEFAULT NULL::character varying,
    post_name character varying(50) NOT NULL,
    post_sort integer NOT NULL,
    status character(1) NOT NULL,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT NULL::character varying
);


--
-- Name: sys_role; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_role (
    role_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    role_name character varying(30) NOT NULL,
    role_key character varying(100) NOT NULL,
    role_sort integer NOT NULL,
    data_scope character(1) DEFAULT '1'::bpchar,
    menu_check_strictly boolean DEFAULT true,
    dept_check_strictly boolean DEFAULT true,
    status character(1) NOT NULL,
    del_flag character(1) DEFAULT '0'::bpchar,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT NULL::character varying
);


--
-- Name: sys_role_dept; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_role_dept (
    role_id bigint NOT NULL,
    dept_id bigint NOT NULL
);


--
-- Name: sys_role_menu; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_role_menu (
    role_id bigint NOT NULL,
    menu_id bigint NOT NULL
);


--
-- Name: sys_social; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_social (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    auth_id character varying(255) NOT NULL,
    source character varying(255) NOT NULL,
    open_id character varying(255) DEFAULT NULL::character varying,
    user_name character varying(30) NOT NULL,
    nick_name character varying(30) DEFAULT ''::character varying,
    email character varying(255) DEFAULT ''::character varying,
    avatar character varying(500) DEFAULT ''::character varying,
    access_token character varying(2000) NOT NULL,
    expire_in bigint,
    refresh_token character varying(2000) DEFAULT NULL::character varying,
    access_code character varying(255) DEFAULT NULL::character varying,
    union_id character varying(255) DEFAULT NULL::character varying,
    scope character varying(255) DEFAULT NULL::character varying,
    token_type character varying(255) DEFAULT NULL::character varying,
    id_token character varying(2000) DEFAULT NULL::character varying,
    mac_algorithm character varying(255) DEFAULT NULL::character varying,
    mac_key character varying(255) DEFAULT NULL::character varying,
    code character varying(255) DEFAULT NULL::character varying,
    oauth_token character varying(255) DEFAULT NULL::character varying,
    oauth_token_secret character varying(255) DEFAULT NULL::character varying,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    del_flag character(1) DEFAULT '0'::bpchar
);


--
-- Name: sys_tenant; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_tenant (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    contact_user_name character varying(20) DEFAULT NULL::character varying,
    contact_phone character varying(20) DEFAULT NULL::character varying,
    company_name character varying(30) DEFAULT NULL::character varying,
    license_number character varying(30) DEFAULT NULL::character varying,
    address character varying(200) DEFAULT NULL::character varying,
    intro character varying(200) DEFAULT NULL::character varying,
    domain character varying(200) DEFAULT NULL::character varying,
    remark character varying(200) DEFAULT NULL::character varying,
    package_id bigint,
    expire_time timestamp(6) without time zone,
    account_count integer DEFAULT '-1'::integer,
    status character(1) DEFAULT '0'::bpchar,
    del_flag character(1) DEFAULT '0'::bpchar,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    responsibility_enabled character(1) DEFAULT '1'::bpchar
);


--
-- Name: sys_tenant_package; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_tenant_package (
    package_id bigint NOT NULL,
    package_name character varying(20) DEFAULT ''::character varying,
    menu_ids character varying(3000) DEFAULT ''::character varying,
    remark character varying(200) DEFAULT ''::character varying,
    menu_check_strictly boolean DEFAULT true,
    status character(1) DEFAULT '0'::bpchar,
    del_flag character(1) DEFAULT '0'::bpchar,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone
);


--
-- Name: sys_user; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_user (
    user_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    dept_id bigint,
    user_name character varying(30) NOT NULL,
    nick_name character varying(30) NOT NULL,
    user_type character varying(10) DEFAULT 'sys_user'::character varying,
    email character varying(50) DEFAULT ''::character varying,
    phonenumber character varying(11) DEFAULT ''::character varying,
    sex character(1) DEFAULT '0'::bpchar,
    avatar bigint,
    password character varying(100) DEFAULT ''::character varying,
    status character(1) DEFAULT '0'::bpchar,
    del_flag character(1) DEFAULT '0'::bpchar,
    login_ip character varying(128) DEFAULT ''::character varying,
    login_date timestamp(6) without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    remark character varying(500) DEFAULT NULL::character varying,
    user_level character varying(10) DEFAULT NULL::character varying,
    theme_palette character varying(16) DEFAULT NULL::character varying,
    pwd_change_required character(1) DEFAULT '0'::bpchar NOT NULL,
    CONSTRAINT ck_sys_user_pwd_change_required CHECK (pwd_change_required IN ('0'::bpchar, '1'::bpchar))
);


--
-- Name: sys_user_post; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_user_post (
    user_id bigint NOT NULL,
    post_id bigint NOT NULL
);


--
-- Name: sys_user_role; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.sys_user_role (
    user_id bigint NOT NULL,
    role_id bigint NOT NULL
);


--
-- Name: sys_user_invite; Type: TABLE; Schema: public
-- 成员邀请（Q5-1）：只存令牌 SHA-256 hex，不存明文；24 小时过期；单次原子消费（used_at 条件更新）。
--

CREATE TABLE public.sys_user_invite (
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

COMMENT ON TABLE public.sys_user_invite IS '成员邀请（Q5-1）：token 只存 SHA-256 哈希，24 小时过期，原子消费一次';
COMMENT ON COLUMN public.sys_user_invite.token_hash IS '邀请令牌的 SHA-256 hex（64 位），明文只在创建响应返回一次';
COMMENT ON COLUMN public.sys_user_invite.expire_at IS '过期时间（DB 时钟 clock_timestamp() 为准）';
COMMENT ON COLUMN public.sys_user_invite.used_at IS '被消费时间；非空后不可再用';
COMMENT ON COLUMN public.sys_user_invite.revoked_at IS '撤销时间；仅未使用未过期的邀请可撤销';


--
-- Name: ai_config ai_config_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_config
    ADD CONSTRAINT ai_config_pkey PRIMARY KEY (config_id);


--
-- Name: ai_credit_ledger ai_credit_ledger_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_credit_ledger
    ADD CONSTRAINT ai_credit_ledger_pk PRIMARY KEY (id);


--
-- Name: ai_credit_plan ai_credit_plan_code_uk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_credit_plan
    ADD CONSTRAINT ai_credit_plan_code_uk UNIQUE (plan_code);


--
-- Name: ai_credit_plan ai_credit_plan_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_credit_plan
    ADD CONSTRAINT ai_credit_plan_pk PRIMARY KEY (id);


--
-- Name: ai_credit_subscription ai_credit_subscription_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_credit_subscription
    ADD CONSTRAINT ai_credit_subscription_pk PRIMARY KEY (id);


--
-- Name: assistant_action assistant_action_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_action
    ADD CONSTRAINT assistant_action_pk PRIMARY KEY (id);


--
-- Name: assistant_attachment assistant_attachment_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_attachment
    ADD CONSTRAINT assistant_attachment_pk PRIMARY KEY (id);


--
-- Name: assistant_attachment assistant_attachment_uk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_attachment
    ADD CONSTRAINT assistant_attachment_uk UNIQUE (tenant_id, thread_id, oss_id);


--
-- Name: assistant_config assistant_config_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_config
    ADD CONSTRAINT assistant_config_pk PRIMARY KEY (tenant_id);


--
-- Name: assistant_conversation assistant_conversation_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_conversation
    ADD CONSTRAINT assistant_conversation_pk PRIMARY KEY (id);


--
-- Name: assistant_feedback assistant_feedback_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_feedback
    ADD CONSTRAINT assistant_feedback_pk PRIMARY KEY (id);


--
-- Name: assistant_folder assistant_folder_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_folder
    ADD CONSTRAINT assistant_folder_pk PRIMARY KEY (id);


--
-- Name: assistant_memory assistant_memory_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_memory
    ADD CONSTRAINT assistant_memory_pk PRIMARY KEY (id);


--
-- Name: assistant_message assistant_message_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_message
    ADD CONSTRAINT assistant_message_pk PRIMARY KEY (id);


--
-- Name: assistant_run assistant_run_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_run
    ADD CONSTRAINT assistant_run_pk PRIMARY KEY (id);


--
-- Name: assistant_user_quota assistant_user_quota_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_user_quota
    ADD CONSTRAINT assistant_user_quota_pk PRIMARY KEY (id);


--
-- Name: file_guard_log file_guard_log_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.file_guard_log
    ADD CONSTRAINT file_guard_log_pkey PRIMARY KEY (log_id);


--
-- Name: file_review_config file_review_config_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.file_review_config
    ADD CONSTRAINT file_review_config_pkey PRIMARY KEY (config_id);


--
-- Name: file_review file_review_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.file_review
    ADD CONSTRAINT file_review_pkey PRIMARY KEY (review_id);


--
-- Name: tenant_billing_mode tenant_billing_mode_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tenant_billing_mode
    ADD CONSTRAINT tenant_billing_mode_pk PRIMARY KEY (tenant_id);


--
-- Name: word_fp_feedback word_fp_feedback_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.word_fp_feedback
    ADD CONSTRAINT word_fp_feedback_pkey PRIMARY KEY (feedback_id);


--
-- Name: ai_doc_domain pk_ai_doc_domain; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_doc_domain
    ADD CONSTRAINT pk_ai_doc_domain PRIMARY KEY (domain_id);


--
-- Name: ai_model_capability pk_ai_model_capability; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_model_capability
    ADD CONSTRAINT pk_ai_model_capability PRIMARY KEY (id);


--
-- Name: ai_model_health pk_ai_model_health; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_model_health
    ADD CONSTRAINT pk_ai_model_health PRIMARY KEY (id);


--
-- Name: ai_model_price pk_ai_model_price; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_model_price
    ADD CONSTRAINT pk_ai_model_price PRIMARY KEY (price_id);


--
-- Name: ai_search_service pk_ai_search_service; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_search_service
    ADD CONSTRAINT pk_ai_search_service PRIMARY KEY (id);


--
-- Name: ai_search_service idx_ai_search_service_tp; Type: INDEX; Schema: public; Owner: -
--
-- 2026-11-26 拍板 Q2=1：唯一索引 → 普通索引，同厂商可挂多把钥匙。
-- 主钥匙口径 = enabled 行里 id 最小（最先建）的那把，与 ProviderKeyPool 一致。

CREATE INDEX idx_ai_search_service_tp
    ON public.ai_search_service USING btree (tenant_id, provider)
    WHERE (del_flag = '0'::bpchar);


--
-- Name: ai_provider_access pk_ai_provider_access; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_provider_access
    ADD CONSTRAINT pk_ai_provider_access PRIMARY KEY (id);


--
-- Name: ai_provider_rate pk_ai_provider_rate; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_provider_rate
    ADD CONSTRAINT pk_ai_provider_rate PRIMARY KEY (id);


--
-- Name: ai_usage pk_ai_usage; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_usage
    ADD CONSTRAINT pk_ai_usage PRIMARY KEY (usage_id);

--
-- Name: ai_usage ck_ai_usage_billing_state; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_usage
    ADD CONSTRAINT ck_ai_usage_billing_state CHECK (billing_state IN ('BILLED', 'PAUSED', 'FREE'));


--
-- Name: assistant_announcement pk_assistant_announcement; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_announcement
    ADD CONSTRAINT pk_assistant_announcement PRIMARY KEY (id);


--
-- Name: assistant_favorite pk_assistant_favorite; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_favorite
    ADD CONSTRAINT pk_assistant_favorite PRIMARY KEY (id);


--
-- Name: assistant_model_setting pk_assistant_model_setting; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_model_setting
    ADD CONSTRAINT pk_assistant_model_setting PRIMARY KEY (id);


--
-- Name: audit pk_audit; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.audit
    ADD CONSTRAINT pk_audit PRIMARY KEY (id);


--
-- Name: automation pk_automation; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.automation
    ADD CONSTRAINT pk_automation PRIMARY KEY (id);


--
-- Name: automation_run pk_automation_run; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.automation_run
    ADD CONSTRAINT pk_automation_run PRIMARY KEY (id);


--
-- Name: captcha_log pk_captcha_log; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.captcha_log
    ADD CONSTRAINT pk_captcha_log PRIMARY KEY (log_id);


--
-- Name: notice pk_notice; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.notice
    ADD CONSTRAINT pk_notice PRIMARY KEY (id);


--
-- Name: profile_review pk_profile_review; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_review
    ADD CONSTRAINT pk_profile_review PRIMARY KEY (review_id);


--
-- Name: risk_action pk_risk_action; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.risk_action
    ADD CONSTRAINT pk_risk_action PRIMARY KEY (action_id);


--
-- Name: risk_event pk_risk_event; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.risk_event
    ADD CONSTRAINT pk_risk_event PRIMARY KEY (event_id);


--
-- Name: risk_rule pk_risk_rule; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.risk_rule
    ADD CONSTRAINT pk_risk_rule PRIMARY KEY (rule_id);


--
-- Name: risk_whitelist pk_risk_whitelist; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.risk_whitelist
    ADD CONSTRAINT pk_risk_whitelist PRIMARY KEY (whitelist_id);


--
-- Name: sensitive_word pk_sensitive_word; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sensitive_word
    ADD CONSTRAINT pk_sensitive_word PRIMARY KEY (word_id);


--
-- Name: service_charge_rule pk_service_charge_rule; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.service_charge_rule
    ADD CONSTRAINT pk_service_charge_rule PRIMARY KEY (rule_id);


--
-- Name: submission pk_submission; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.submission
    ADD CONSTRAINT pk_submission PRIMARY KEY (id);


--
-- Name: task pk_task; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.task
    ADD CONSTRAINT pk_task PRIMARY KEY (id);


--
-- Name: task_field pk_task_field; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.task_field
    ADD CONSTRAINT pk_task_field PRIMARY KEY (id);


--
-- Name: tenant_wallet pk_tenant_wallet; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tenant_wallet
    ADD CONSTRAINT pk_tenant_wallet PRIMARY KEY (wallet_id);


--
-- Name: tenant_wallet_ledger pk_tenant_wallet_ledger; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.tenant_wallet_ledger
    ADD CONSTRAINT pk_tenant_wallet_ledger PRIMARY KEY (ledger_id);


--
-- Name: wallet_alert_state pk_wallet_alert_state; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.wallet_alert_state
    ADD CONSTRAINT pk_wallet_alert_state PRIMARY KEY (alert_id);


--
-- Name: wallet_payment_order pk_wallet_payment_order; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.wallet_payment_order
    ADD CONSTRAINT pk_wallet_payment_order PRIMARY KEY (order_id);


--
-- Name: profile_event pk_profile_event; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_event
    ADD CONSTRAINT pk_profile_event PRIMARY KEY (event_id);


--
-- Name: profile_recalc_batch pk_profile_recalc_batch; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_recalc_batch
    ADD CONSTRAINT pk_profile_recalc_batch PRIMARY KEY (batch_id);


--
-- Name: profile_score_dimension pk_profile_score_dimension; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_score_dimension
    ADD CONSTRAINT pk_profile_score_dimension PRIMARY KEY (dimension_id);


--
-- Name: profile_score_rule pk_profile_score_rule; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_score_rule
    ADD CONSTRAINT pk_profile_score_rule PRIMARY KEY (rule_id);


--
-- Name: profile_score_snapshot pk_profile_score_snapshot; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_score_snapshot
    ADD CONSTRAINT pk_profile_score_snapshot PRIMARY KEY (snapshot_id);


--
-- Name: profile_subject pk_profile_subject; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_subject
    ADD CONSTRAINT pk_profile_subject PRIMARY KEY (id);


--
-- Name: sys_social pk_sys_social; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_social
    ADD CONSTRAINT pk_sys_social PRIMARY KEY (id);


--
-- Name: sys_tenant pk_sys_tenant; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_tenant
    ADD CONSTRAINT pk_sys_tenant PRIMARY KEY (id);


--
-- Name: sys_tenant_package pk_sys_tenant_package; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_tenant_package
    ADD CONSTRAINT pk_sys_tenant_package PRIMARY KEY (package_id);


--
-- Name: sys_client sys_client_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_client
    ADD CONSTRAINT sys_client_pk PRIMARY KEY (id);


--
-- Name: sys_config sys_config_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_config
    ADD CONSTRAINT sys_config_pk PRIMARY KEY (config_id);


--
-- Name: sys_dept sys_dept_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_dept
    ADD CONSTRAINT sys_dept_pk PRIMARY KEY (dept_id);


--
-- Name: sys_dict_data sys_dict_data_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_dict_data
    ADD CONSTRAINT sys_dict_data_pk PRIMARY KEY (dict_code);


--
-- Name: sys_dict_type sys_dict_type_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_dict_type
    ADD CONSTRAINT sys_dict_type_pk PRIMARY KEY (dict_id);


--
-- Name: sys_logininfor sys_logininfor_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_logininfor
    ADD CONSTRAINT sys_logininfor_pk PRIMARY KEY (info_id);


--
-- Name: sys_menu sys_menu_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_menu
    ADD CONSTRAINT sys_menu_pk PRIMARY KEY (menu_id);


--
-- Name: sys_notice sys_notice_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_notice
    ADD CONSTRAINT sys_notice_pk PRIMARY KEY (notice_id);


--
-- Name: sys_oper_log sys_oper_log_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_oper_log
    ADD CONSTRAINT sys_oper_log_pk PRIMARY KEY (oper_id);


--
-- Name: sys_oss_config sys_oss_config_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_oss_config
    ADD CONSTRAINT sys_oss_config_pk PRIMARY KEY (oss_config_id);


--
-- Name: sys_oss sys_oss_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_oss
    ADD CONSTRAINT sys_oss_pk PRIMARY KEY (oss_id);


--
-- Name: sys_post sys_post_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_post
    ADD CONSTRAINT sys_post_pk PRIMARY KEY (post_id);


--
-- Name: sys_role_dept sys_role_dept_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_role_dept
    ADD CONSTRAINT sys_role_dept_pk PRIMARY KEY (role_id, dept_id);


--
-- Name: sys_role_menu sys_role_menu_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_role_menu
    ADD CONSTRAINT sys_role_menu_pk PRIMARY KEY (role_id, menu_id);


--
-- Name: sys_role sys_role_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_role
    ADD CONSTRAINT sys_role_pk PRIMARY KEY (role_id);


--
-- Name: sys_user sys_user_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_user
    ADD CONSTRAINT sys_user_pk PRIMARY KEY (user_id);


--
-- Name: sys_user_post sys_user_post_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_user_post
    ADD CONSTRAINT sys_user_post_pk PRIMARY KEY (user_id, post_id);


--
-- Name: sys_user_role sys_user_role_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.sys_user_role
    ADD CONSTRAINT sys_user_role_pk PRIMARY KEY (user_id, role_id);


--
-- Name: ai_model_capability uk_ai_cap; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.ai_model_capability
    ADD CONSTRAINT uk_ai_cap UNIQUE (tenant_id, provider, model_pattern);


--
-- Name: assistant_action uk_asst_act_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_action
    ADD CONSTRAINT uk_asst_act_key UNIQUE (idempotency_key);


--
-- Name: assistant_favorite uk_asst_fav; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_favorite
    ADD CONSTRAINT uk_asst_fav UNIQUE (tenant_id, user_id, content);


--
-- Name: assistant_model_setting uk_asst_model_setting; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_model_setting
    ADD CONSTRAINT uk_asst_model_setting UNIQUE (tenant_id);


--
-- Name: assistant_run uk_asst_run_runid; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_run
    ADD CONSTRAINT uk_asst_run_runid UNIQUE (run_id);


--
-- Name: assistant_user_quota uk_asst_user_quota; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.assistant_user_quota
    ADD CONSTRAINT uk_asst_user_quota UNIQUE (tenant_id, user_id);


--
-- Name: profile_event uk_profile_event_uid; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_event
    ADD CONSTRAINT uk_profile_event_uid UNIQUE (tenant_id, source, event_uid);


--
-- Name: profile_subject uk_profile_subject; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.profile_subject
    ADD CONSTRAINT uk_profile_subject UNIQUE (tenant_id, source, subject_type, subject_id);

-- B 片三审回修: 跨源聚合形态(主视图 GROUP BY subject_id, 不带 source)
CREATE INDEX idx_profile_subject_xsrc
    ON public.profile_subject USING btree (tenant_id, subject_type, subject_id)
    WHERE (del_flag = '0'::bpchar);


--
-- Name: file_review_config uq_file_review_config_tenant; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.file_review_config
    ADD CONSTRAINT uq_file_review_config_tenant UNIQUE (tenant_id);


--
-- Name: file_review uq_file_review_oss; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.file_review
    ADD CONSTRAINT uq_file_review_oss UNIQUE (oss_id);


--
-- Name: idx_assist_att_thread; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_assist_att_thread ON public.assistant_attachment USING btree (tenant_id, thread_id);


--
-- Name: idx_assist_att_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_assist_att_user ON public.assistant_attachment USING btree (user_id);


--
-- Name: idx_captcha_token; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_captcha_token ON public.captcha_log USING btree (token);


--
-- Name: idx_captcha_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_captcha_user ON public.captcha_log USING btree (user_id, created_time);


--
-- Name: idx_credit_ledger_tenant; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_credit_ledger_tenant ON public.ai_credit_ledger USING btree (tenant_id, biz_type, create_time);


--
-- Name: idx_credit_ledger_tenant_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_credit_ledger_tenant_user ON public.ai_credit_ledger USING btree (tenant_id, create_by, create_time);


--
-- Name: idx_credit_sub_tenant; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_credit_sub_tenant ON public.ai_credit_subscription USING btree (tenant_id, status, end_time);


--
-- Name: idx_ai_config_tenant_enabled; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_config_tenant_enabled ON public.ai_config USING btree (tenant_id, enabled);


--
-- Name: idx_ai_model_health_check_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_model_health_check_time ON public.ai_model_health USING btree (check_time);


--
-- Name: idx_ai_model_price_lookup; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_model_price_lookup ON public.ai_model_price USING btree (tenant_id, provider, model_name, enabled) WHERE (del_flag = '0'::bpchar);


--
-- Name: idx_ai_model_price_source; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_model_price_source ON public.ai_model_price USING btree (tenant_id, price_source) WHERE (del_flag = '0'::bpchar);


--
-- Name: idx_ai_provider_access_tp; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_provider_access_tp ON public.ai_provider_access USING btree (tenant_id, provider) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_ai_provider_rate_tp; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_ai_provider_rate_tp ON public.ai_provider_rate USING btree (tenant_id, provider) WHERE (del_flag = '0'::bpchar);


--
-- Name: idx_ai_usage_billing_state; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_usage_billing_state ON public.ai_usage USING btree (billing_state, caller, tenant_id);


--
-- Name: idx_ai_usage_caller_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_usage_caller_time ON public.ai_usage USING btree (tenant_id, caller, create_time DESC);


--
-- Name: idx_ai_usage_config_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_usage_config_time ON public.ai_usage USING btree (config_id, create_time DESC);


--
-- Name: idx_ai_usage_tenant_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_ai_usage_tenant_time ON public.ai_usage USING btree (tenant_id, create_time DESC);


--
-- Name: idx_assist_ann_tenant_active; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_assist_ann_tenant_active ON public.assistant_announcement USING btree (tenant_id, status, publish_time DESC);


--
-- Name: idx_asst_act_run; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_act_run ON public.assistant_action USING btree (tenant_id, run_id);
CREATE INDEX idx_asst_act_tenant_time ON public.assistant_action USING btree (tenant_id, create_time DESC);
CREATE INDEX idx_asst_act_tenant_user ON public.assistant_action USING btree (tenant_id, user_id, id DESC);
CREATE INDEX idx_asst_act_create_time ON public.assistant_action USING btree (create_time);


--
-- Name: idx_asst_conv_list; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_conv_list ON public.assistant_conversation USING btree (tenant_id, user_id, last_message_time DESC);
CREATE INDEX idx_asst_conv_active_list ON public.assistant_conversation USING btree (tenant_id, user_id, status, last_message_time DESC, id DESC) WHERE ((del_flag = '0'::bpchar) AND (is_draft = '0'::character varying));
CREATE INDEX idx_asst_conv_draft_cleanup ON public.assistant_conversation USING btree (create_time) WHERE ((is_draft = '1'::character varying) AND (del_flag = '0'::bpchar) AND (is_pinned = '0'::character varying));
CREATE INDEX idx_asst_conv_folder ON public.assistant_conversation USING btree (tenant_id, user_id, folder_id, last_message_time DESC, id DESC);
CREATE INDEX idx_asst_conversation_team ON public.assistant_conversation USING btree (tenant_id, team_id) WHERE (team_id IS NOT NULL);


--
-- Name: idx_asst_fav_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_fav_user ON public.assistant_favorite USING btree (tenant_id, user_id);


--
-- Name: idx_asst_fb_msg; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_fb_msg ON public.assistant_feedback USING btree (tenant_id, message_id);


--
-- Name: idx_asst_mem_auto_sweep; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_mem_auto_sweep ON public.assistant_memory_auto_task USING btree (status, next_run_at);


--
-- Name: idx_asst_mem_auto_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_mem_auto_user ON public.assistant_memory_auto_task USING btree (tenant_id, user_id, update_time);


--
-- Name: idx_asst_mem_consol_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_mem_consol_user ON public.assistant_memory_consolidation_batch USING btree (tenant_id, user_id, create_time DESC);


--
-- Name: idx_asst_folder_list; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_folder_list ON public.assistant_folder USING btree (tenant_id, user_id, is_archived, is_pinned DESC, update_time DESC);


--
-- Name: idx_asst_mem_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_mem_user ON public.assistant_memory USING btree (tenant_id, user_id);

--
-- Name: idx_asst_memory_user_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_memory_user_status ON public.assistant_memory USING btree (tenant_id, user_id, status);


--
-- Name: idx_asst_memory_used; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_memory_used ON public.assistant_memory USING btree (status, last_used_at);


--
-- Name: uk_asst_mem_auto_pending; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_asst_mem_auto_pending ON public.assistant_memory_auto_task USING btree (tenant_id, user_id) WHERE status = 'PENDING' AND del_flag = '0';


--
-- Name: uk_asst_mem_auto_running; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_asst_mem_auto_running ON public.assistant_memory_auto_task USING btree (tenant_id, user_id) WHERE status = 'RUNNING' AND del_flag = '0';


--
-- Name: uk_asst_mem_consol_planned; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_asst_mem_consol_planned ON public.assistant_memory_consolidation_batch USING btree (tenant_id, user_id) WHERE status = 'PLANNED' AND del_flag = '0';


--
-- Name: uk_asst_memory_active_topic; Type: INDEX; Schema: public; Owner: -
--

-- D1（批 7 前置 STEP 1）：同一（租户,人,主题）只能一条生效中；topic_key 为空不受限
CREATE UNIQUE INDEX uk_asst_memory_active_topic ON public.assistant_memory USING btree (tenant_id, user_id, topic_key) WHERE status = 'ACTIVE' AND topic_key IS NOT NULL AND del_flag = '0';


--
-- Name: idx_asst_msg_conv; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_msg_conv ON public.assistant_message USING btree (tenant_id, conversation_id, id);


--
-- Name: idx_asst_run_thread; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_run_thread ON public.assistant_run USING btree (tenant_id, thread_id);


--
-- Name: idx_asst_run_user_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_run_user_status ON public.assistant_run USING btree (tenant_id, user_id, status);


--
-- Name: idx_asst_run_status_event_ref; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_asst_run_status_event_ref ON public.assistant_run USING btree (status, COALESCE(last_event_at, create_time));


--
-- Name: idx_audit_submission; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_audit_submission ON public.audit USING btree (submission_id);


--
-- Name: idx_audit_task; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_audit_task ON public.audit USING btree (task_id);


--
-- Name: idx_automation_due; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_automation_due ON public.automation USING btree (next_run_at) WHERE ((enabled = '1'::bpchar) AND (del_flag = '0'::bpchar) AND (next_run_at IS NOT NULL));


--
-- Name: idx_automation_run_auto; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_automation_run_auto ON public.automation_run USING btree (tenant_id, automation_id, scheduled_for DESC);


--
-- Name: idx_automation_run_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_automation_run_user ON public.automation_run USING btree (tenant_id, user_id, create_time DESC);


--
-- Name: idx_automation_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_automation_user ON public.automation USING btree (tenant_id, user_id, del_flag, create_time DESC);


--
-- Name: idx_file_guard_log_disposition; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_file_guard_log_disposition ON public.file_guard_log USING btree (disposition);


--
-- Name: idx_file_guard_log_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_file_guard_log_time ON public.file_guard_log USING btree (create_time);


--
-- Name: idx_file_review_reviewer; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_file_review_reviewer ON public.file_review USING btree (tenant_id, reviewer_id, review_time DESC);


--
-- Name: idx_file_review_tenant_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_file_review_tenant_status ON public.file_review USING btree (tenant_id, status, create_time DESC);


--
-- Name: idx_notice_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_notice_user ON public.notice USING btree (tenant_id, user_id, read_flag);

CREATE INDEX idx_notice_user_archived ON public.notice USING btree (tenant_id, user_id, archived, read_flag);


--
-- Name: idx_profile_review; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_review ON public.profile_review USING btree (tenant_id, status, create_time DESC);


--
-- Name: idx_risk_action_queue; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_risk_action_queue ON public.risk_action USING btree (tenant_id, status, start_time DESC);


--
-- Name: idx_sensitive_word_enabled; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sensitive_word_enabled ON public.sensitive_word USING btree (tenant_id, enabled, action) WHERE (del_flag = '0'::bpchar);


--
-- Name: idx_submission_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_submission_status ON public.submission USING btree (tenant_id, status);


--
-- Name: idx_submission_task_user; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_submission_task_user ON public.submission USING btree (task_id, submitter_user_id, version);


--
-- Name: idx_task_field_task; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_task_field_task ON public.task_field USING btree (task_id);


--
-- Name: idx_task_publish_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_task_publish_time ON public.task USING btree (publish_time);


--
-- Name: idx_task_publisher; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_task_publisher ON public.task USING btree (tenant_id, publisher_user_id);


--
-- Name: idx_task_tenant_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_task_tenant_status ON public.task USING btree (tenant_id, status);


--
-- Name: idx_word_fp_detail; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_word_fp_detail ON public.word_fp_feedback USING btree (detail_id);


--
-- Name: idx_word_fp_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_word_fp_time ON public.word_fp_feedback USING btree (create_time);


--
-- Name: idx_profile_event_query; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_event_query ON public.profile_event USING btree (tenant_id, source, subject_type, subject_id, event_type, occurred_time DESC);


--
-- Name: idx_profile_event_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_event_time ON public.profile_event USING btree (occurred_time);


--
-- Name: idx_profile_event_name; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_event_name ON public.profile_event USING btree (tenant_id, source, event_name, occurred_time DESC);


--
-- Name: idx_profile_event_session; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_event_session ON public.profile_event USING btree (tenant_id, source, session_id, occurred_time DESC) WHERE (session_id IS NOT NULL);


--
-- Name: idx_profile_event_visitor; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_event_visitor ON public.profile_event (tenant_id, source, (COALESCE(NULLIF(anonymous_id, ''), subject_id)), event_name, occurred_time) WHERE (del_flag = '0');


--
-- Name: idx_profile_identity_link_subject; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_identity_link_subject ON public.profile_identity_link USING btree (tenant_id, source, subject_type, subject_id);


--
-- Name: idx_profile_identity_link_identifier; Type: INDEX; Schema: public; Owner: -
--
-- 单源重构批末: 跨类型身份桥查询 selectLinkShared 按 (tenant,source,identifier_type,identifier_value) 取行,
-- 唯一键含 subject_type 后旧四列前缀不再命中, 单独补齐。
--

CREATE INDEX idx_profile_identity_link_identifier ON public.profile_identity_link USING btree (tenant_id, source, identifier_type, identifier_value);


--
-- Name: idx_profile_identity_link_strong; Type: INDEX; Schema: public; Owner: -
--
-- 单源重构批末: countStrongLinks 按 (tenant,source,subject_id) 计强标识(不分类型),
-- 唯一键/主体索引都以 subject_type 为第三列, 这里补不带类型的前缀并只留 ACTIVE 行。
--

CREATE INDEX idx_profile_identity_link_strong ON public.profile_identity_link USING btree (tenant_id, source, subject_id) WHERE (status = 'ACTIVE');


--
-- Name: idx_profile_identity_merge_from; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_identity_merge_from ON public.profile_identity_merge USING btree (tenant_id, source, subject_type, from_subject_id);


--
-- Name: idx_profile_protocol_current; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_protocol_current ON public.profile_protocol USING btree (tenant_id, source, status);


--
-- Name: uk_profile_protocol_published; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_profile_protocol_published ON public.profile_protocol USING btree (tenant_id, source) WHERE ((status = 'PUBLISHED'::text) AND (del_flag = '0'::bpchar));


--
-- Name: idx_profile_schema_source; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_schema_source ON public.profile_schema_registry USING btree (tenant_id, source, event_name);


--
-- Name: idx_profile_snap_subject; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_snap_subject ON public.profile_score_snapshot USING btree (tenant_id, source, subject_id, calc_time DESC);


--
-- Name: idx_profile_snap_latest; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_snap_latest ON public.profile_score_snapshot USING btree (tenant_id, source, subject_type, subject_id, calc_time DESC, snapshot_id DESC);


--
-- Name: idx_profile_snap_rank; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_snap_rank ON public.profile_score_snapshot USING btree (tenant_id, source, total_score DESC);


--
-- Name: idx_profile_snap_xsrc; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_snap_xsrc ON public.profile_score_snapshot USING btree (tenant_id, subject_type, subject_id, calc_time DESC, snapshot_id DESC) WHERE (del_flag = '0'::bpchar);


--
-- Name: idx_profile_rule_source; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_profile_rule_source ON public.profile_score_rule USING btree (tenant_id, source, status, create_time DESC);


--
-- Name: uk_profile_rule_published; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_profile_rule_published ON public.profile_score_rule USING btree (tenant_id, source, subject_type) WHERE ((status = 'PUBLISHED'::text) AND (del_flag = '0'::bpchar));


--
-- Name: uk_profile_rule_draft; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_profile_rule_draft ON public.profile_score_rule USING btree (tenant_id, source, subject_type) WHERE ((status = 'DRAFT'::text) AND (del_flag = '0'::bpchar));


--
-- Name: idx_risk_event_ip_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_risk_event_ip_time ON public.risk_event USING btree (ip, created_time);


--
-- Name: idx_risk_event_type_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_risk_event_type_time ON public.risk_event USING btree (event_type, created_time);


--
-- Name: idx_risk_event_user_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_risk_event_user_time ON public.risk_event USING btree (user_id, created_time);


--
-- Name: idx_risk_wl_type_value; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_risk_wl_type_value ON public.risk_whitelist USING btree (list_type, value);


--
-- Name: idx_sys_dept_ancestors_trgm; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sys_dept_ancestors_trgm ON public.sys_dept USING gin (ancestors public.gin_trgm_ops);


--
-- Name: idx_sys_logininfor_lt; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sys_logininfor_lt ON public.sys_logininfor USING btree (login_time);


--
-- Name: idx_sys_logininfor_s; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sys_logininfor_s ON public.sys_logininfor USING btree (status);


--
-- Name: idx_sys_oper_log_bt; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sys_oper_log_bt ON public.sys_oper_log USING btree (business_type);


--
-- Name: idx_sys_oper_log_ot; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sys_oper_log_ot ON public.sys_oper_log USING btree (oper_time);


--
-- Name: idx_sys_oper_log_s; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sys_oper_log_s ON public.sys_oper_log USING btree (status);


--
-- Name: idx_sys_user_phonenumber; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sys_user_phonenumber ON public.sys_user USING btree (phonenumber);


--
-- Name: idx_sys_user_username; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_sys_user_username ON public.sys_user USING btree (user_name);


--
-- Name: idx_tenant_wallet_tenant_type; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_tenant_wallet_tenant_type ON public.tenant_wallet USING btree (tenant_id, wallet_type, status) WHERE (del_flag = '0'::bpchar);


--
-- Name: idx_wallet_ledger_tenant_service; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_wallet_ledger_tenant_service ON public.tenant_wallet_ledger USING btree (tenant_id, service_code, create_time);


--
-- Name: idx_wallet_ledger_wallet_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_wallet_ledger_wallet_time ON public.tenant_wallet_ledger USING btree (wallet_id, create_time);


--
-- Name: idx_tw_ledger_tenant_time; Type: INDEX; Schema: public; Owner: -
--

-- 2026-11-25 钱包流水批 Q5：按日期筛选 + 合计走 (tenant_id, create_time)；
-- 列表默认时间倒序，DESC 进索引让反向扫描同样命中；部分索引与查询条件 del_flag='0' 一致。
CREATE INDEX idx_tw_ledger_tenant_time ON public.tenant_wallet_ledger USING btree (tenant_id, create_time DESC) WHERE (del_flag = '0'::bpchar);


--
-- Name: idx_wallet_payment_order_tenant_time; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_wallet_payment_order_tenant_time ON public.wallet_payment_order USING btree (tenant_id, create_time);


--
-- Name: sys_dict_type_index1; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX sys_dict_type_index1 ON public.sys_dict_type USING btree (tenant_id, dict_type);


--
-- Name: uk_credit_ledger_idem; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_credit_ledger_idem ON public.ai_credit_ledger USING btree (idempotency_key) WHERE (idempotency_key IS NOT NULL);


--
-- Name: uk_credit_sub_active; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_credit_sub_active ON public.ai_credit_subscription USING btree (tenant_id) WHERE (status = '1'::bpchar);


--
-- Name: uk_ai_config_tenant_default; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_ai_config_tenant_default ON public.ai_config USING btree (tenant_id, use_type) WHERE ((is_default = '1'::bpchar) AND (del_flag = '0'::bpchar));


--
-- Name: uk_ai_config_tenant_model; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_ai_config_tenant_model ON public.ai_config USING btree (tenant_id, provider, model_name) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_ai_doc_domain; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_ai_doc_domain ON public.ai_doc_domain USING btree (tenant_id, domain) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_ai_model_health_tenant_config; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_ai_model_health_tenant_config ON public.ai_model_health USING btree (tenant_id, config_id);


--
-- Name: uk_ai_model_price_model; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_ai_model_price_model ON public.ai_model_price USING btree (tenant_id, provider, model_name) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_asst_conv_thread; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_asst_conv_thread ON public.assistant_conversation USING btree (tenant_id, thread_id);


--
-- Name: uk_asst_folder_workspace; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_asst_folder_workspace ON public.assistant_folder USING btree (tenant_id, user_id, workspace_key);


--
-- Name: uk_automation_run_running; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_automation_run_running ON public.automation_run USING btree (automation_id) WHERE ((status)::text = 'RUNNING'::text);


--
-- Name: uk_automation_builtin; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_automation_builtin ON public.automation USING btree (tenant_id) WHERE ((builtin)::text = '1'::text);


--
-- Name: uk_automation_run_slot; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_automation_run_slot ON public.automation_run USING btree (automation_id, scheduled_for) WHERE ((trigger_type)::text = 'SCHEDULE'::text);


--
-- Name: uk_notice_dedup; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_notice_dedup ON public.notice USING btree (tenant_id, user_id, dedup_key) WHERE (dedup_key IS NOT NULL);


--
-- Name: uk_profile_review_pending_user; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_profile_review_pending_user ON public.profile_review USING btree (tenant_id, user_id) WHERE ((status)::text = 'PENDING'::text);


--
-- Name: uk_risk_action_active_user; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_risk_action_active_user ON public.risk_action USING btree (tenant_id, user_id, action_type) WHERE ((status)::text = 'ACTIVE'::text);


--
-- Name: uk_risk_event_idempotency; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_risk_event_idempotency ON public.risk_event USING btree (tenant_id, idempotency_key) WHERE (idempotency_key IS NOT NULL);


--
-- Name: uk_risk_global_rule; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_risk_global_rule ON public.risk_rule USING btree (tenant_id) WHERE (((rule_scope)::text = 'GLOBAL'::text) AND (enabled = '1'::bpchar));


--
-- Name: uk_risk_rule_event; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_risk_rule_event ON public.risk_rule USING btree (tenant_id, event_type) WHERE ((rule_scope)::text = 'EVENT'::text);


--
-- Name: uk_risk_whitelist_item; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_risk_whitelist_item ON public.risk_whitelist USING btree (tenant_id, list_type, value);


--
-- Name: uk_sensitive_word_text; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_sensitive_word_text ON public.sensitive_word USING btree (tenant_id, word_text) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_submission_task_ver; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_submission_task_ver ON public.submission USING btree (tenant_id, task_id, submitter_user_id, version);


--
-- Name: uk_task_field_code; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_task_field_code ON public.task_field USING btree (task_id, field_code);


--
-- Name: uk_word_fp_detail_word; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_word_fp_detail_word ON public.word_fp_feedback USING btree (detail_id, word_text);


--
-- Name: uk_profile_recalc_running; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_profile_recalc_running ON public.profile_recalc_batch USING btree (tenant_id, source) WHERE ((status)::text = 'RUNNING'::text);


--
-- Name: uk_profile_score_dimension; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_profile_score_dimension ON public.profile_score_dimension USING btree (tenant_id, source, subject_type, dim_code) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_service_charge_rule_tenant_code; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_service_charge_rule_tenant_code ON public.service_charge_rule USING btree (tenant_id, service_code) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_sys_config_tenant_key; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_sys_config_tenant_key ON public.sys_config USING btree (tenant_id, config_key);


--
-- Name: uk_sys_user_tenant_email_ci; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_sys_user_tenant_email_ci ON public.sys_user USING btree (tenant_id, lower((email)::text)) WHERE ((del_flag = '0'::bpchar) AND (email IS NOT NULL) AND ((email)::text <> ''::text));


--
-- Name: uk_sys_user_tenant_phone; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_sys_user_tenant_phone ON public.sys_user USING btree (tenant_id, phonenumber) WHERE ((del_flag = '0'::bpchar) AND (phonenumber IS NOT NULL) AND ((phonenumber)::text <> ''::text));


--
-- Name: uk_sys_user_tenant_name; Type: INDEX; Schema: public; Owner: -
--
-- 单源重构批末: 自监控登录名→user_id 回查要按 (tenant,user_name) 唯一定位;
-- 服务层查重只挡单请求, 并发注册同名用户的竞态由库层兜底(软删用户不占名)。
--

CREATE UNIQUE INDEX uk_sys_user_tenant_name ON public.sys_user USING btree (tenant_id, user_name) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_sys_user_invite_token_hash; Type: INDEX; Schema: public
--

CREATE UNIQUE INDEX uk_sys_user_invite_token_hash ON public.sys_user_invite USING btree (token_hash);

--
-- Name: idx_sys_user_invite_tenant_created; Type: INDEX; Schema: public
--

CREATE INDEX idx_sys_user_invite_tenant_created ON public.sys_user_invite USING btree (tenant_id, create_time);

--
-- Name: idx_sys_user_invite_expire_at; Type: INDEX; Schema: public
--

CREATE INDEX idx_sys_user_invite_expire_at ON public.sys_user_invite USING btree (expire_at);


--
-- Name: uk_tenant_wallet_main; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_tenant_wallet_main ON public.tenant_wallet USING btree (tenant_id, wallet_type) WHERE (((wallet_type)::text = 'MAIN'::text) AND (del_flag = '0'::bpchar));


--
-- Name: uk_wallet_alert_state_wallet_type; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_wallet_alert_state_wallet_type ON public.wallet_alert_state USING btree (wallet_id, alert_type) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_wallet_ledger_idempotency; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_wallet_ledger_idempotency ON public.tenant_wallet_ledger USING btree (idempotency_key) WHERE (del_flag = '0'::bpchar);


--
-- Name: uk_wallet_payment_order_no; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_wallet_payment_order_no ON public.wallet_payment_order USING btree (order_no) WHERE (del_flag = '0'::bpchar);

--
-- Name: uk_wallet_payment_order_tenant_voucher; Type: INDEX; Schema: public; Owner: -
-- Q4-1 / 03C P0 #7：同一租户同一付款凭证号未删除订单唯一（并发双提由该索引兜底）
--

CREATE UNIQUE INDEX uk_wallet_payment_order_tenant_voucher ON public.wallet_payment_order USING btree (tenant_id, voucher_no) WHERE ((voucher_no IS NOT NULL) AND (del_flag = '0'::bpchar));


--
-- PostgreSQL database dump complete
--

--
-- PostgreSQL database dump
--


-- Dumped from database version 17.10 (Debian 17.10-1.pgdg13+1)
-- Dumped by pg_dump version 17.10

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET transaction_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: agentscope; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA agentscope;


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: agentscope_sessions; Type: TABLE; Schema: agentscope; Owner: -
--

CREATE TABLE agentscope.agentscope_sessions (
    session_id character varying(255) NOT NULL,
    state_key character varying(255) NOT NULL,
    item_index integer DEFAULT 0 NOT NULL,
    state_data text NOT NULL,
    version bigint DEFAULT 0 NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: agentscope_snapshots; Type: TABLE; Schema: agentscope; Owner: -
--

CREATE TABLE agentscope.agentscope_snapshots (
    snapshot_id character varying(512) NOT NULL,
    data bytea NOT NULL,
    created_at timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);


--
-- Name: agentscope_store; Type: TABLE; Schema: agentscope; Owner: -
--

CREATE TABLE agentscope.agentscope_store (
    namespace_path character varying(2048) NOT NULL,
    item_key character varying(2048) NOT NULL,
    value_json text NOT NULL,
    version bigint NOT NULL,
    updated_at bigint NOT NULL
);


--
-- Name: p0_probe_audit; Type: TABLE; Schema: agentscope; Owner: -
--

CREATE TABLE agentscope.p0_probe_audit (
    id bigint NOT NULL,
    event character varying(32) NOT NULL,
    idempotency_key character varying(128),
    detail text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    user_key character varying(64)
);


--
-- Name: p0_probe_audit_id_seq; Type: SEQUENCE; Schema: agentscope; Owner: -
--

CREATE SEQUENCE agentscope.p0_probe_audit_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: p0_probe_audit_id_seq; Type: SEQUENCE OWNED BY; Schema: agentscope; Owner: -
--

ALTER SEQUENCE agentscope.p0_probe_audit_id_seq OWNED BY agentscope.p0_probe_audit.id;


--
-- Name: p0_probe_ledger; Type: TABLE; Schema: agentscope; Owner: -
--

CREATE TABLE agentscope.p0_probe_ledger (
    id bigint NOT NULL,
    idempotency_key character varying(128) NOT NULL,
    user_key character varying(64) NOT NULL,
    run_id character varying(64) NOT NULL,
    seq integer NOT NULL,
    amount numeric(14,6) NOT NULL,
    direction character varying(3) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: p0_probe_ledger_id_seq; Type: SEQUENCE; Schema: agentscope; Owner: -
--

CREATE SEQUENCE agentscope.p0_probe_ledger_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: p0_probe_ledger_id_seq; Type: SEQUENCE OWNED BY; Schema: agentscope; Owner: -
--

ALTER SEQUENCE agentscope.p0_probe_ledger_id_seq OWNED BY agentscope.p0_probe_ledger.id;


--
-- Name: p0_probe_run_registry; Type: TABLE; Schema: agentscope; Owner: -
--

CREATE TABLE agentscope.p0_probe_run_registry (
    run_id character varying(64) NOT NULL,
    user_key character varying(64) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: p0_probe_usage; Type: TABLE; Schema: agentscope; Owner: -
--

CREATE TABLE agentscope.p0_probe_usage (
    id bigint NOT NULL,
    idempotency_key character varying(128) NOT NULL,
    user_key character varying(64) NOT NULL,
    run_id character varying(64) NOT NULL,
    seq integer NOT NULL,
    tokens_in integer NOT NULL,
    tokens_out integer NOT NULL,
    unit_price numeric(14,8) NOT NULL,
    amount numeric(14,6) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: p0_probe_usage_id_seq; Type: SEQUENCE; Schema: agentscope; Owner: -
--

CREATE SEQUENCE agentscope.p0_probe_usage_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: p0_probe_usage_id_seq; Type: SEQUENCE OWNED BY; Schema: agentscope; Owner: -
--

ALTER SEQUENCE agentscope.p0_probe_usage_id_seq OWNED BY agentscope.p0_probe_usage.id;


--
-- Name: p0_probe_wallet; Type: TABLE; Schema: agentscope; Owner: -
--

CREATE TABLE agentscope.p0_probe_wallet (
    user_key character varying(64) NOT NULL,
    balance numeric(14,6) NOT NULL
);


--
-- Name: p0_probe_audit id; Type: DEFAULT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_audit ALTER COLUMN id SET DEFAULT nextval('agentscope.p0_probe_audit_id_seq'::regclass);


--
-- Name: p0_probe_ledger id; Type: DEFAULT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_ledger ALTER COLUMN id SET DEFAULT nextval('agentscope.p0_probe_ledger_id_seq'::regclass);


--
-- Name: p0_probe_usage id; Type: DEFAULT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_usage ALTER COLUMN id SET DEFAULT nextval('agentscope.p0_probe_usage_id_seq'::regclass);


--
-- Name: agentscope_sessions agentscope_sessions_pkey; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.agentscope_sessions
    ADD CONSTRAINT agentscope_sessions_pkey PRIMARY KEY (session_id, state_key, item_index);


--
-- Name: agentscope_snapshots agentscope_snapshots_pkey; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.agentscope_snapshots
    ADD CONSTRAINT agentscope_snapshots_pkey PRIMARY KEY (snapshot_id);


--
-- Name: agentscope_store agentscope_store_pkey; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.agentscope_store
    ADD CONSTRAINT agentscope_store_pkey PRIMARY KEY (namespace_path, item_key);


--
-- Name: p0_probe_audit p0_probe_audit_pkey; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_audit
    ADD CONSTRAINT p0_probe_audit_pkey PRIMARY KEY (id);


--
-- Name: p0_probe_ledger p0_probe_ledger_idempotency_key_key; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_ledger
    ADD CONSTRAINT p0_probe_ledger_idempotency_key_key UNIQUE (idempotency_key);


--
-- Name: p0_probe_ledger p0_probe_ledger_pkey; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_ledger
    ADD CONSTRAINT p0_probe_ledger_pkey PRIMARY KEY (id);


--
-- Name: p0_probe_run_registry p0_probe_run_registry_pkey; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_run_registry
    ADD CONSTRAINT p0_probe_run_registry_pkey PRIMARY KEY (run_id);


--
-- Name: p0_probe_usage p0_probe_usage_idempotency_key_key; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_usage
    ADD CONSTRAINT p0_probe_usage_idempotency_key_key UNIQUE (idempotency_key);


--
-- Name: p0_probe_usage p0_probe_usage_pkey; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_usage
    ADD CONSTRAINT p0_probe_usage_pkey PRIMARY KEY (id);


--
-- Name: p0_probe_wallet p0_probe_wallet_pkey; Type: CONSTRAINT; Schema: agentscope; Owner: -
--

ALTER TABLE ONLY agentscope.p0_probe_wallet
    ADD CONSTRAINT p0_probe_wallet_pkey PRIMARY KEY (user_key);


--
-- Name: agentscope_sessions_session_idx; Type: INDEX; Schema: agentscope; Owner: -
--

CREATE INDEX agentscope_sessions_session_idx ON agentscope.agentscope_sessions USING btree (session_id);


--
-- Name: agentscope_store_namespace_idx; Type: INDEX; Schema: agentscope; Owner: -
--

CREATE INDEX agentscope_store_namespace_idx ON agentscope.agentscope_store USING btree (namespace_path);


--
-- PostgreSQL database dump complete
--


-- ============================================================ 批11 安全合规（2026-10-20）

-- PII 字段清单：键名→打码规则，出参 map 命中即打码（全局表，键名为主键）
CREATE TABLE IF NOT EXISTS public.profile_pii_field (
    field_key character varying(64) NOT NULL,
    mask_rule character varying(16) NOT NULL,
    remark character varying(200),
    enabled character(1) DEFAULT '1'::bpchar NOT NULL,
    CONSTRAINT pk_profile_pii_field PRIMARY KEY (field_key),
    CONSTRAINT ck_profile_pii_field_rule CHECK (mask_rule IN ('MOBILE', 'EMAIL', 'IP', 'TERM', 'EDGE', 'FULL')),
    CONSTRAINT ck_profile_pii_field_enabled CHECK (enabled IN ('0', '1'))
);

INSERT INTO public.profile_pii_field (field_key, mask_rule, remark, enabled) VALUES
  ('phone', 'MOBILE', '手机号：保留前3后4', '1'),
  ('mobile', 'MOBILE', '手机号别名键', '1'),
  ('email', 'EMAIL', '邮箱：保留首字符与域名', '1'),
  ('ip', 'IP', 'IP 地址：末两段打码', '1'),
  ('search_term', 'TERM', '搜索词：整段打码', '1'),
  ('keyword', 'TERM', '搜索词别名键', '1'),
  ('address', 'EDGE', '地址：保留首尾各一字符', '1'),
  ('name', 'EDGE', '姓名：保留首尾各一字符', '1'),
  ('id_card', 'FULL', '证件号：整串打码', '1'),
  ('idcard', 'FULL', '证件号别名键', '1')
ON CONFLICT (field_key) DO NOTHING;

-- 主体级删除向导审计：预览快照+实际清理行数+重算天数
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

CREATE INDEX IF NOT EXISTS idx_profile_deletion_time
    ON public.profile_deletion_log (tenant_id, create_time DESC);

-- 分群成员 CSV 导出审计：行数/是否明文/文件哈希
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

CREATE INDEX IF NOT EXISTS idx_profile_export_time
    ON public.profile_export_log (tenant_id, export_at DESC);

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
    -- G3 三审回修（双席共识 P0）：原五值约束拒收全部 ELICIT_* 审计（elicitation 反问五态）
    CONSTRAINT ck_mcp_call_action CHECK (action IN ('MOUNT_OK', 'MOUNT_ERROR', 'CALL_OK', 'CALL_ERROR', 'RATE_LIMITED', 'ELICIT_ASK', 'ELICIT_ACCEPT', 'ELICIT_DECLINE', 'ELICIT_CANCEL', 'ELICIT_TIMEOUT')),
    CONSTRAINT ck_mcp_call_status CHECK (status IN ('0', '1'))
);
CREATE INDEX IF NOT EXISTS idx_mcp_call_tenant_time ON public.mcp_call_log (tenant_id, create_time DESC);
-- G4-#5：服务维度过滤（管理页审计按 server_name 查询）+ 超管全量路径（无 tenant 条件）
CREATE INDEX IF NOT EXISTS idx_mcp_call_server_time ON public.mcp_call_log (server_name, create_time DESC);
-- G4 三审回修：保留期清理路径（WHERE create_time < cutoff）专用
CREATE INDEX IF NOT EXISTS idx_mcp_call_create_time ON public.mcp_call_log (create_time);

-- ===== 2026-10-23 N3：公告已读 / 反馈中心 / 更新日志 =====

CREATE TABLE public.sys_notice_read (
    notice_id bigint NOT NULL,
    user_id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying,
    read_time timestamp(6) without time zone DEFAULT now(),
    CONSTRAINT pk_sys_notice_read PRIMARY KEY (notice_id, user_id)
);

CREATE INDEX idx_sys_notice_portal ON public.sys_notice USING btree (tenant_id, status, is_top DESC, publish_time DESC);
CREATE INDEX idx_sys_notice_read_user ON public.sys_notice_read USING btree (tenant_id, user_id);

CREATE TABLE public.feedback (
    feedback_id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL DEFAULT '000000'::character varying,
    title character varying(200) NOT NULL,
    content character varying(2000) NOT NULL,
    feedback_type character varying(20) NOT NULL,
    oss_ids character varying(500),
    contact character varying(100),
    context_json text,
    status character varying(16) NOT NULL DEFAULT 'PENDING'::character varying,
    handler_id bigint,
    handler_name character varying(64),
    handle_note character varying(1000),
    handle_time timestamp(6) without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_feedback PRIMARY KEY (feedback_id),
    CONSTRAINT ck_feedback_type CHECK (feedback_type::text = ANY (ARRAY['BUG','EXPERIENCE','SUGGEST','OTHER']::text[])),
    CONSTRAINT ck_feedback_status CHECK (status::text = ANY (ARRAY['PENDING','PROCESSING','RESOLVED','CLOSED']::text[]))
);

CREATE INDEX idx_feedback_status ON public.feedback USING btree (status);
CREATE INDEX idx_feedback_create_by ON public.feedback USING btree (create_by);
CREATE INDEX idx_feedback_tenant_status ON public.feedback USING btree (tenant_id, status, create_time DESC);

CREATE TABLE public.dcs_changelog (
    log_id bigint NOT NULL,
    version character varying(32) NOT NULL,
    title character varying(200) NOT NULL,
    items text NOT NULL DEFAULT '[]'::text,
    target_tenants text NOT NULL DEFAULT '[]'::text,
    status character(1) NOT NULL DEFAULT '0'::bpchar,
    publish_time timestamp(6) without time zone,
    create_dept bigint,
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone,
    del_flag character(1) DEFAULT '0'::bpchar,
    CONSTRAINT pk_changelog PRIMARY KEY (log_id),
    CONSTRAINT ck_changelog_status CHECK (status::text = ANY (ARRAY['0','1']::text[]))
);

CREATE UNIQUE INDEX uk_changelog_version ON public.dcs_changelog USING btree (version) WHERE (del_flag = '0'::bpchar);
CREATE INDEX idx_changelog_status_publish ON public.dcs_changelog USING btree (status, publish_time DESC);


-- Name: assistant_run_issue; Type: TABLE; Schema: public; Owner: -
-- 2026-11-11 拍板 Q1-3（「这轮为什么没回答」问题表）：一轮至多一条，终态写成功才落；
-- message_id 指向该轮用户提问行（历史回放挂靠锚点）；detail=脱敏后服务商原文（Q2-2）；
-- 保留 90 天（消息表为 180 天，issue 表更短），(tenant_id, code, create_time) 给后续按原因统计（Q1 拍板留的口子）。
CREATE TABLE public.assistant_run_issue (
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
    CONSTRAINT ck_asst_issue_code CHECK (code::text = ANY (ARRAY['empty','rate','quota','quota_daily','timeout','auth','other']::text[]))
);

CREATE INDEX idx_asst_issue_conv ON public.assistant_run_issue USING btree (tenant_id, user_id, conversation_id);
CREATE INDEX idx_asst_issue_stats ON public.assistant_run_issue USING btree (tenant_id, code, create_time);
-- run_id 唯一（终审 P1）：「同 run 只落一条」的 DB 兜底，插入侧配 ON CONFLICT DO NOTHING
CREATE UNIQUE INDEX uk_asst_issue_run ON public.assistant_run_issue USING btree (run_id);

--
-- Name: assistant_runtime_setting; Type: TABLE; Schema: public
-- 运行环境（第二道门）开关与最近一次体检结果（写文件总板 v1.2 Q4-1 / Q5-1，2026-12-06）。
-- 全局一行（tenant_id=000000）：一份装给所有租户；只有超级管理员能改（权限 smartdock:assistant:runtime）。
--

CREATE TABLE public.assistant_runtime_setting (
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

ALTER TABLE ONLY public.assistant_runtime_setting
    ADD CONSTRAINT pk_assistant_runtime_setting PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_asst_runtime_tenant ON public.assistant_runtime_setting USING btree (tenant_id);

--
-- Name: assistant_script_job; Type: TABLE; Schema: public
-- 后台脚本任务登记（沙箱欠账清点板 Q6-1，2026-12-10）。
-- 内存登记簿仍是运行中的真相；这张表只保存「任务号 → 状态 / 结果」，让后端重启后还能按号查。
-- 启动时把所有 running 行收成「中断」，结束的任务保留 7 天。
--

CREATE TABLE public.assistant_script_job (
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

ALTER TABLE ONLY public.assistant_script_job
    ADD CONSTRAINT pk_assistant_script_job PRIMARY KEY (id);

-- 任务号全局唯一（12 位随机十六进制）；查询一律按任务号 + 会话（别人的任务号不命中）
CREATE UNIQUE INDEX uk_asst_script_job ON public.assistant_script_job USING btree (job_id);
CREATE INDEX idx_asst_script_job_thread ON public.assistant_script_job USING btree (thread_id, job_id);
CREATE INDEX idx_asst_script_job_retain ON public.assistant_script_job USING btree (status, finished_at);

--
-- Name: assistant_conversion_task; Type: TABLE; Schema: public
-- 文档转换任务单（Docker 转换运行时设计页第一期，2026-12-06）。
-- 数据库是唯一真相：队列只负责「敲门」，任务状态、租约、结果都在这张表里。
-- 状态：QUEUED 排队中 / RUNNING 转换中 / DONE 已完成 / FAILED 彻底失败 / CANCELED 已取消。
--

CREATE TABLE public.assistant_conversion_task (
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

ALTER TABLE ONLY public.assistant_conversion_task
    ADD CONSTRAINT pk_assistant_conversion_task PRIMARY KEY (id);

-- 同一件事只算一次：租户 + 会话 + 原文件 + 目标格式（重复下单返回已有任务）
CREATE UNIQUE INDEX uk_asst_conv_idem ON public.assistant_conversion_task USING btree (tenant_id, idempotency_key);
CREATE INDEX idx_asst_conv_queue ON public.assistant_conversion_task USING btree (status, create_time);
CREATE INDEX idx_asst_conv_thread ON public.assistant_conversion_task USING btree (tenant_id, user_id, thread_id, create_time);

--
-- Name: assistant_conversion_worker; Type: TABLE; Schema: public
-- 转换工人心跳（每 10 秒一条 upsert）。管理页靠它判断「在不在 / 忙不忙 / 当前哪一件」，
-- 健康检查靠它判断「有排队任务却没有可用工人」。工人只自报，后端不改工人进程。
--

CREATE TABLE public.assistant_conversion_worker (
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

ALTER TABLE ONLY public.assistant_conversion_worker
    ADD CONSTRAINT pk_assistant_conversion_worker PRIMARY KEY (worker_id);

CREATE INDEX idx_asst_conv_worker_hb ON public.assistant_conversion_worker USING btree (last_heartbeat);

--
-- Name: assistant_conversion_setting; Type: TABLE; Schema: public
-- 转换运行时的运营开关（全局一行，tenant_id=000000）：管理员点「暂停接单」后不再接新任务，
-- 已排队的任务保留。总开关仍在配置 assistant.conversion.enabled（默认关，开了才起工人）。
--

CREATE TABLE public.assistant_conversion_setting (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    paused character varying(1) DEFAULT '0'::character varying NOT NULL,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE ONLY public.assistant_conversion_setting
    ADD CONSTRAINT pk_assistant_conversion_setting PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_asst_conv_setting_tenant ON public.assistant_conversion_setting USING btree (tenant_id);

--
-- Name: sys_extension_source; Type: TABLE; Schema: public
-- 扩展市场来源（平台转向 B6，2026-12-14）：官方源 source_key=official（builtin=1，启动幂等灌入、接口拒删）；
-- 自定义源 = 超管粘贴清单 JSON 新增（不做服务端 URL 抓取，零 SSRF 面）。平台级表，已加进 tenant.excludes。
--

CREATE TABLE public.sys_extension_source (
    id bigint NOT NULL,
    source_key character varying(32) NOT NULL,
    name character varying(64) NOT NULL,
    kind character varying(16) DEFAULT 'CUSTOM'::character varying NOT NULL,
    builtin character(1) DEFAULT '0'::bpchar NOT NULL,
    manifest_hash character varying(64),
    create_by bigint,
    create_time timestamp(6) without time zone,
    update_by bigint,
    update_time timestamp(6) without time zone
);

ALTER TABLE ONLY public.sys_extension_source
    ADD CONSTRAINT pk_sys_extension_source PRIMARY KEY (id);
ALTER TABLE ONLY public.sys_extension_source
    ADD CONSTRAINT ck_sys_extension_source_kind CHECK (kind IN ('OFFICIAL', 'CUSTOM'));
ALTER TABLE ONLY public.sys_extension_source
    ADD CONSTRAINT ck_sys_extension_source_builtin CHECK (builtin IN ('0', '1'));

CREATE UNIQUE INDEX uk_sys_extension_source_key ON public.sys_extension_source USING btree (source_key);

COMMENT ON TABLE public.sys_extension_source IS '扩展市场来源：官方源 source_key=official（builtin=1 不可删）；自定义源由超管粘贴清单 JSON 新增';
COMMENT ON COLUMN public.sys_extension_source.source_key IS '来源标识（官方固定 official；自定义源随机生成 custom-xxxx），目录条目经它归属';
COMMENT ON COLUMN public.sys_extension_source.manifest_hash IS '清单内容 sha-256 十六进制（64 位）；官方源启动重灌时相同则跳过';
COMMENT ON COLUMN public.sys_extension_source.builtin IS '1=内置官方源，接口拒绝删除';


--
-- Name: sys_extension; Type: TABLE; Schema: public
-- 扩展市场目录条目（平台转向 B6，2026-12-14）：只卖技能包 / 连接器 / 主题三类；
-- 业务模块（画像/计费/风控/任务/文件安全）走「业务模块」页开关，永不在市场。平台级表，已加进 tenant.excludes。
--

CREATE TABLE public.sys_extension (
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
    update_time timestamp(6) without time zone
);

ALTER TABLE ONLY public.sys_extension
    ADD CONSTRAINT pk_sys_extension PRIMARY KEY (id);
ALTER TABLE ONLY public.sys_extension
    ADD CONSTRAINT ck_sys_extension_kind CHECK (kind IN ('SKILL_PACK', 'CONNECTOR', 'THEME'));
ALTER TABLE ONLY public.sys_extension
    ADD CONSTRAINT ck_sys_extension_enabled CHECK (enabled IN ('0', '1'));

CREATE INDEX idx_sys_extension_source ON public.sys_extension USING btree (source_id);
CREATE UNIQUE INDEX uk_sys_extension_key ON public.sys_extension USING btree (ext_key);

COMMENT ON TABLE public.sys_extension IS '扩展市场目录条目（按来源聚合）；payload 按类别装技能清单 / 连接器参数 / 色板名';
COMMENT ON COLUMN public.sys_extension.enabled IS '0=可用（市场里可见可装）；1=下架（目录不列，已装不受影响）';
COMMENT ON COLUMN public.sys_extension.tags IS '逗号分隔标签，目录搜索命中面';


--
-- Name: sys_extension_install; Type: TABLE; Schema: public
-- 扩展安装态（平台转向 B6，2026-12-14）：按租户一行一条，UNIQUE (tenant_id, ext_key) 让重复点安装天然幂等；
-- 连接器 ref_id = mcp_server 行 id（装完是停用行，超管配好地址/钥匙再启用）。租户级表，走租户插件。
--

CREATE TABLE public.sys_extension_install (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    ext_key character varying(64) NOT NULL,
    kind character varying(16) NOT NULL,
    version character varying(32),
    enabled character(1) DEFAULT '0'::bpchar NOT NULL,
    ref_id bigint,
    installed_by bigint,
    installed_at timestamp(6) without time zone,
    update_time timestamp(6) without time zone
);

ALTER TABLE ONLY public.sys_extension_install
    ADD CONSTRAINT pk_sys_extension_install PRIMARY KEY (id);
ALTER TABLE ONLY public.sys_extension_install
    ADD CONSTRAINT ck_sys_extension_install_kind CHECK (kind IN ('SKILL_PACK', 'CONNECTOR', 'THEME'));
ALTER TABLE ONLY public.sys_extension_install
    ADD CONSTRAINT ck_sys_extension_install_enabled CHECK (enabled IN ('0', '1'));

CREATE UNIQUE INDEX uk_sys_extension_install_tenant ON public.sys_extension_install USING btree (tenant_id, ext_key);

COMMENT ON TABLE public.sys_extension_install IS '扩展安装态（按租户）：连接器 ref_id=mcp_server 行 id；主题/技能包 ref_id 为空';
COMMENT ON COLUMN public.sys_extension_install.enabled IS '0=启用；1=停用（停用是处理器级动作：技能行 disabled=1 / MCP 行 enabled=0 / 色板行删除；连接器装完默认停用）';
COMMENT ON COLUMN public.sys_extension_install.ref_id IS '连接器指向的 mcp_server 行 id；其余类别为空';

--
-- Q16/Q17 新表（2026-12-16 拍板；与 2026-12-17 迁移同步）
--

-- Name: assistant_skill_library_source; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_skill_library_source (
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

ALTER TABLE ONLY public.assistant_skill_library_source
    ADD CONSTRAINT assistant_skill_library_source_pk PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_assistant_skill_library_source_tenant
    ON public.assistant_skill_library_source (tenant_id, source_id);

-- Name: assistant_skill_library_item; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_skill_library_item (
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

ALTER TABLE ONLY public.assistant_skill_library_item
    ADD CONSTRAINT assistant_skill_library_item_pk PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_assistant_skill_library_item_key
    ON public.assistant_skill_library_item (tenant_id, source_id, skill_id);

-- Name: assistant_skill_self_install_policy; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_skill_self_install_policy (
    tenant_id character varying(20) NOT NULL,
    enabled smallint DEFAULT 1 NOT NULL,
    allow_import smallint DEFAULT 1 NOT NULL,
    allowed_source_ids character varying(1024),
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE ONLY public.assistant_skill_self_install_policy
    ADD CONSTRAINT assistant_skill_self_install_policy_pk PRIMARY KEY (tenant_id);

-- Name: assistant_skill_install_request; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_skill_install_request (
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

ALTER TABLE ONLY public.assistant_skill_install_request
    ADD CONSTRAINT assistant_skill_install_request_pk PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_assistant_skill_install_request_tenant
    ON public.assistant_skill_install_request (tenant_id, request_id);

CREATE INDEX IF NOT EXISTS idx_asst_skill_install_req_tenant_status
    ON public.assistant_skill_install_request (tenant_id, status, requested_at DESC);

-- Name: assistant_skill_audit; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_skill_audit (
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

ALTER TABLE ONLY public.assistant_skill_audit
    ADD CONSTRAINT assistant_skill_audit_pk PRIMARY KEY (id);

CREATE INDEX idx_assistant_skill_audit_tenant_time
    ON public.assistant_skill_audit (tenant_id, create_time);

-- Name: assistant_sandbox_config; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_sandbox_config (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    cpu integer DEFAULT 1 NOT NULL,
    memory_mib integer DEFAULT 512 NOT NULL,
    disk_watchdog_mib integer DEFAULT 1024 NOT NULL,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE ONLY public.assistant_sandbox_config
    ADD CONSTRAINT assistant_sandbox_config_pk PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_assistant_sandbox_config_tenant
    ON public.assistant_sandbox_config (tenant_id);


COMMENT ON TABLE public.assistant_skill_library_source IS 'Q16 技能库来源（租户级，显式 tenant_id 隔离）';
COMMENT ON TABLE public.assistant_skill_library_item IS 'Q16 技能库条目（租户+来源+skill_id 唯一）';
COMMENT ON TABLE public.assistant_skill_self_install_policy IS 'Q16 租户自助安装策略（每租户一行，tenant_id 主键）';
COMMENT ON TABLE public.assistant_skill_install_request IS 'Q16 技能安装审批请求（租户内 request_id 唯一，PENDING→终态一次）';
COMMENT ON TABLE public.assistant_skill_audit IS 'Q16 技能库操作审计（租户级）';
COMMENT ON TABLE public.assistant_sandbox_config IS 'Q17 沙箱资源参数（平台级全局一行 tenant_id=000000）';
COMMENT ON COLUMN public.assistant_sandbox_config.memory_mib IS '内存 MiB（128-65536；仅新建沙箱生效）';
COMMENT ON COLUMN public.assistant_sandbox_config.disk_watchdog_mib IS '工作区磁盘 watchdog 软上限 MiB（128-1048576，非硬配额）';


--
-- Q20 数据保留 / 个人数据清理报告（2026-12-17 与 2026-12-17_settings_scope_lifecycle_scope_wallet.sql 同步）
--

-- Name: assistant_cleanup_report; Type: TABLE; Schema: public; Owner: -
CREATE TABLE public.assistant_cleanup_report (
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

ALTER TABLE ONLY public.assistant_cleanup_report
    ADD CONSTRAINT assistant_cleanup_report_pk PRIMARY KEY (id);

CREATE INDEX idx_asst_cleanup_report_tenant_time ON public.assistant_cleanup_report USING btree (tenant_id, create_time DESC, id DESC);
CREATE INDEX idx_asst_cleanup_report_tenant_user_time ON public.assistant_cleanup_report USING btree (tenant_id, user_id, create_time DESC, id DESC);

COMMENT ON TABLE public.assistant_cleanup_report IS 'Q20-1 个人数据清理报告：每次个人内容清除留一份可查/可导出的审计记录';
COMMENT ON COLUMN public.assistant_cleanup_report.table_counts IS '各表清除计数 JSON（表名→行数）';
COMMENT ON COLUMN public.assistant_cleanup_report.retention_until IS '财务/审计匿名化记录保留截止日';
COMMENT ON COLUMN public.assistant_conversation.is_draft IS 'Q13 草稿会话标记：1=首建未发送草稿（列表/统计/配额不出现），0=正式会话';
COMMENT ON COLUMN public.assistant_conversation.is_pinned IS 'Q13 置顶标记：1=置顶（保留期清理豁免），0=否';
COMMENT ON COLUMN public.assistant_conversation.folder_task IS '项目任务标记：1=项目里的任务（挂了项目的都算），0=普通会话';
COMMENT ON COLUMN public.assistant_conversation.folder_id IS '所属项目 id（assistant_folder.id）；NULL=普通任务；本项目任务 folder_task=1 且由回填迁移挂接';
COMMENT ON COLUMN public.assistant_conversation.team_id IS '这场会话绑定的专家团 id（assistant_expert_team.id）；根会话选团时写入，开团后不可更换；NULL=未绑定专家团';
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
COMMENT ON COLUMN public.assistant_action.operator_name IS 'Q22 真实操作人显示名（跨租户写操作留痕；旧行空，查询侧回退 sys_user 昵称）';
COMMENT ON COLUMN public.assistant_action.login_tenant_id IS 'Q22 操作人登录租户（跨租户写操作留痕；旧行空，查询侧回退 sys_user 租户）';
COMMENT ON COLUMN public.assistant_action.target_tenant_id IS 'Q22 被操作的目标租户（跨租户写操作行与 tenant_id 同值）';
COMMENT ON COLUMN public.assistant_action.platform_admin IS 'Q22 平台管理员标记：1=是/0=否';
COMMENT ON COLUMN public.automation.pause_reason IS '生命周期暂停原因（停用/删号/租户停用等；NULL=未因生命周期暂停）';
COMMENT ON COLUMN public.tenant_billing_mode.daily_call_cap IS 'Q21 计费模块关闭时的每日 AI 调用次数兜底上限；NULL=不设上限';
COMMENT ON COLUMN public.sys_oper_log.real_oper_name IS 'Q22 跨租户写操作真实操作人显示名';
COMMENT ON COLUMN public.sys_oper_log.login_tenant_id IS 'Q22 跨租户写操作登录租户';
COMMENT ON COLUMN public.sys_oper_log.target_tenant_id IS 'Q22 跨租户写操作目标租户';


--
-- 三张板并行·大批次 1（2026-12-17）：被挡能力登记 + 会话文件回收站（与 2026-12-17_three_boards_batch1.sql 同步）
--

-- Name: assistant_blocked_capability; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_blocked_capability (
    id bigint NOT NULL,
    tenant_id character varying(20) DEFAULT '000000'::character varying NOT NULL,
    user_id bigint NOT NULL,
    thread_id character varying(128),
    need_text character varying(500) NOT NULL,
    state character varying(8) NOT NULL,
    source character varying(16) NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);

ALTER TABLE ONLY public.assistant_blocked_capability
    ADD CONSTRAINT assistant_blocked_capability_pk PRIMARY KEY (id);

CREATE INDEX idx_asst_blocked_capability_tenant_time
    ON public.assistant_blocked_capability USING btree (tenant_id, create_time);
CREATE INDEX idx_asst_blocked_capability_user_time
    ON public.assistant_blocked_capability USING btree (user_id, create_time);
CREATE INDEX idx_asst_blocked_capability_thread_time
    ON public.assistant_blocked_capability USING btree (thread_id, create_time);

-- Name: assistant_workspace_trash; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_workspace_trash (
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

ALTER TABLE ONLY public.assistant_workspace_trash
    ADD CONSTRAINT assistant_workspace_trash_pk PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_asst_workspace_trash_key
    ON public.assistant_workspace_trash USING btree (trash_key);
CREATE INDEX idx_asst_workspace_trash_owner
    ON public.assistant_workspace_trash USING btree (tenant_id, user_id, thread_id);
CREATE INDEX idx_asst_workspace_trash_expires
    ON public.assistant_workspace_trash USING btree (expires_at);

COMMENT ON TABLE public.assistant_blocked_capability IS '被挡能力登记：模型/用户登记「这项用不了」，供管理员按租户/日期统计';
COMMENT ON COLUMN public.assistant_blocked_capability.need_text IS '用户想做的事一句话摘要（模型填写，工具侧限 200 字；列宽 500 留余量）';
COMMENT ON COLUMN public.assistant_blocked_capability.state IS '挡在哪一档：A=运行环境未开启，B=已开启但检测未通过';
COMMENT ON COLUMN public.assistant_blocked_capability.source IS '登记来源：tool=模型工具 report_blocked_capability，button=用户点「我需要这个能力」';
COMMENT ON TABLE public.assistant_workspace_trash IS '会话文件回收站元数据：软删除台账，文件本体在会话可见目录之外的回收站目录；不计入会话配额';
COMMENT ON COLUMN public.assistant_workspace_trash.trash_key IS '回收站条目键（UUID，接口 trashId），全局唯一';
COMMENT ON COLUMN public.assistant_workspace_trash.original_path IS '删除前相对会话根目录的原始路径';
COMMENT ON COLUMN public.assistant_workspace_trash.is_dir IS '是否目录：true=整棵目录进回收站';
COMMENT ON COLUMN public.assistant_workspace_trash.size_bytes IS '文件/目录树字节数（展示用，不计入会话配额）';
COMMENT ON COLUMN public.assistant_workspace_trash.expires_at IS '过期时间 = deleted_at + 30 天；过期后由 WorkspaceJanitor 清理且不可恢复';


--
-- 子智能体 + 联网搜索（2026-12-19，与 migration/20261219_subagent_search.sql 同步）
--

-- Name: assistant_subagent_def; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_subagent_def (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    slug character varying(64) NOT NULL,
    name character varying(64) NOT NULL,
    color character varying(16) DEFAULT '#2f5fd0'::character varying NOT NULL,
    icon character varying(64),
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
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    category character varying(32),
    tags jsonb DEFAULT '[]'::jsonb NOT NULL,
    quick_prompts jsonb DEFAULT '[]'::jsonb NOT NULL,
    publish_status character varying(16),
    owner_id bigint,
    source_kind character varying(16) DEFAULT 'manual'::character varying NOT NULL,
    version integer DEFAULT 1 NOT NULL,
    published_snapshot jsonb,
    snapshot_sha256 character varying(64),
    lock_version integer DEFAULT 0 NOT NULL,
    published_at timestamp without time zone,
    kb_binding jsonb,
    package_id character varying(64),
    package_version character varying(32),
    kb_enforced character(1) DEFAULT '0'::bpchar NOT NULL,
    CONSTRAINT ck_asst_subagent_def_kb_enforced CHECK (kb_enforced IN ('0', '1'))
);

ALTER TABLE ONLY public.assistant_subagent_def
    ADD CONSTRAINT assistant_subagent_def_pk PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_asst_subagent_def_tenant_slug
    ON public.assistant_subagent_def USING btree (tenant_id, slug)
    WHERE (del_flag = '0'::bpchar);
CREATE INDEX idx_asst_subagent_def_tenant_sort
    ON public.assistant_subagent_def USING btree (tenant_id, del_flag, sort);

COMMENT ON TABLE public.assistant_subagent_def IS '子智能体定义（租户级）：纯派活子智能体行（publish_status IS NULL：内置 2 个 + 管理员自建）与专家行（publish_status 非 NULL：3 个预置 + 管理员自建，2026-12-21 专家模式一期）；逻辑删 del_flag=1';
COMMENT ON COLUMN public.assistant_subagent_def.slug IS '目录/图标标识：^[a-z0-9][a-z0-9_-]{0,47}$；租户内未删行唯一（部分唯一索引）';
COMMENT ON COLUMN public.assistant_subagent_def.think_tier IS '推理档：fast|balanced|deep；NULL=继承父会话';
COMMENT ON COLUMN public.assistant_subagent_def.allowed_tools IS 'tools_mode=custom 时生效的子体安全带内工具名数组（jsonb）';
COMMENT ON COLUMN public.assistant_subagent_def.builtin IS '1=内置。纯派活子智能体行：不可删、不可改 slug，只允许改模型配置、推理档、启用状态；专家行（预置专家）：不可删、不可改 slug，其余字段仅管理员可改';

-- Name: assistant_subagent_run; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_subagent_run (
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
    team_run_id bigint,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE ONLY public.assistant_subagent_run
    ADD CONSTRAINT assistant_subagent_run_pk PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_asst_subagent_run_id
    ON public.assistant_subagent_run USING btree (subagent_run_id);
CREATE INDEX idx_asst_subagent_run_parent
    ON public.assistant_subagent_run USING btree (tenant_id, parent_thread_id, status, create_time);
CREATE INDEX idx_asst_subagent_run_user
    ON public.assistant_subagent_run USING btree (tenant_id, user_id, create_time);
CREATE INDEX idx_asst_subagent_run_status_hb
    ON public.assistant_subagent_run USING btree (tenant_id, status, last_heartbeat_at);
-- 保留期清理（90 天；无租户谓词）：表达式索引命中 COALESCE(ended_at, update_time, create_time) < cutoff
CREATE INDEX idx_asst_subagent_run_cleanup
    ON public.assistant_subagent_run USING btree ((COALESCE(ended_at, update_time, create_time)));
CREATE INDEX idx_asst_subagent_run_team
    ON public.assistant_subagent_run USING btree (tenant_id, team_run_id);

COMMENT ON TABLE public.assistant_subagent_run IS '子智能体会话运行/目录：7 态（running/waiting/blocked/completed/failed/cancelled/lost）；保留 90 天';
COMMENT ON COLUMN public.assistant_subagent_run.subagent_run_id IS '对外 runId（UUID 32 位），全局唯一';
COMMENT ON COLUMN public.assistant_subagent_run.cancel_requested IS '1=父会话已请求停止，运行器尽快落 cancelled 终态';
COMMENT ON COLUMN public.assistant_subagent_run.owner_instance IS '运行实例标识；跨实例停止接口据此返回 409';
COMMENT ON COLUMN public.assistant_subagent_run.seq IS '事件序号高水位（与 assistant_subagent_event.seq 对应）';
COMMENT ON COLUMN public.assistant_subagent_run.team_run_id IS '所属专家团开团记录 id（assistant_expert_team_run.id）；NULL=普通派活/专家子运行';

--
-- 专家团（第三期；2026-12-24，与 migration/20261224_expert_team.sql 同步）
--

-- 1. 专家团（租户级配置）
-- Name: assistant_expert_team; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_expert_team (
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

CREATE UNIQUE INDEX uk_asst_expert_team_name
    ON public.assistant_expert_team USING btree (tenant_id, name)
    WHERE (del_flag = '0'::bpchar);
CREATE INDEX idx_asst_expert_team_tenant
    ON public.assistant_expert_team USING btree (tenant_id, del_flag, sort, create_time);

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

-- 2. 团成员（不含主理人；1–4 位）
-- Name: assistant_expert_team_member; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_expert_team_member (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    team_id bigint NOT NULL,
    expert_id bigint NOT NULL,
    sort integer DEFAULT 0 NOT NULL,
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_expert_team_member_pk PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uk_asst_expert_team_member
    ON public.assistant_expert_team_member USING btree (tenant_id, team_id, expert_id);
CREATE INDEX idx_asst_expert_team_member_team
    ON public.assistant_expert_team_member USING btree (tenant_id, team_id, sort);

COMMENT ON TABLE public.assistant_expert_team_member IS '专家团成员（不含主理人；1–4 位）：同团内专家不重复（uk_asst_expert_team_member）；更新团时按团整体重建';
COMMENT ON COLUMN public.assistant_expert_team_member.id IS '成员行 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_team_member.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_team_member.team_id IS '所属专家团 id（assistant_expert_team.id；应用层校验归属）';
COMMENT ON COLUMN public.assistant_expert_team_member.expert_id IS '成员专家 id（assistant_subagent_def.id）';
COMMENT ON COLUMN public.assistant_expert_team_member.sort IS '成员排序（升序）';
COMMENT ON COLUMN public.assistant_expert_team_member.create_time IS '创建时间';

-- 3. 一次开团记录
-- Name: assistant_expert_team_run; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_expert_team_run (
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

CREATE INDEX idx_asst_expert_team_run_thread
    ON public.assistant_expert_team_run USING btree (tenant_id, parent_thread_id, create_time);
CREATE INDEX idx_asst_expert_team_run_user
    ON public.assistant_expert_team_run USING btree (tenant_id, user_id, create_time);
CREATE INDEX idx_asst_expert_team_run_status
    ON public.assistant_expert_team_run USING btree (tenant_id, status, started_at);
CREATE UNIQUE INDEX uk_asst_expert_team_run_running
    ON public.assistant_expert_team_run USING btree (tenant_id, parent_thread_id)
    WHERE status = 'running';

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

-- Name: assistant_subagent_event; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_subagent_event (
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

ALTER TABLE ONLY public.assistant_subagent_event
    ADD CONSTRAINT assistant_subagent_event_pk PRIMARY KEY (id);

CREATE UNIQUE INDEX uk_asst_subagent_event_run_seq
    ON public.assistant_subagent_event USING btree (subagent_run_id, seq);
CREATE INDEX idx_asst_subagent_event_run_seq
    ON public.assistant_subagent_event USING btree (tenant_id, parent_thread_id, subagent_run_id, seq);
-- 保留期清理（90 天；无租户谓词）：create_time < cutoff
CREATE INDEX idx_asst_subagent_event_create_time
    ON public.assistant_subagent_event USING btree (create_time);

COMMENT ON TABLE public.assistant_subagent_event IS '子会话完整事件流（按 seq 增量拉取，刷新/重连天然补齐）；保留 90 天';
COMMENT ON COLUMN public.assistant_subagent_event.type IS 'started|task|text|tool_call|tool_result|todo|file_edit|status|result|error|done';
COMMENT ON COLUMN public.assistant_subagent_event.payload_json IS '事件载荷（字段口径见执行计划 §3.3）';

-- Name: assistant_web_search_log; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_web_search_log (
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

ALTER TABLE ONLY public.assistant_web_search_log
    ADD CONSTRAINT assistant_web_search_log_pk PRIMARY KEY (id);

CREATE INDEX idx_asst_web_search_log_tenant_time
    ON public.assistant_web_search_log USING btree (tenant_id, create_time);
CREATE INDEX idx_asst_web_search_log_user_thread
    ON public.assistant_web_search_log USING btree (tenant_id, user_id, thread_id, create_time);
CREATE INDEX idx_asst_web_search_log_hash_time
    ON public.assistant_web_search_log USING btree (query_hash, create_time);
-- 保留期清理（90 天；无租户谓词）：create_time < cutoff
CREATE INDEX idx_asst_web_search_log_create_time
    ON public.assistant_web_search_log USING btree (create_time);

COMMENT ON TABLE public.assistant_web_search_log IS '联网搜索账本：不论成功/失败/拒绝/缓存都记一行；保留 90 天';
COMMENT ON COLUMN public.assistant_web_search_log.query_masked IS 'PII 脱敏后的查询文本（不存原文密钥/敏感原文）';
COMMENT ON COLUMN public.assistant_web_search_log.status IS 'OK|CACHED|UPSTREAM_ERROR|LIMIT|BAD_REQUEST|DISABLED|ERROR';
COMMENT ON COLUMN public.assistant_web_search_log.error_code IS 'HTTP 状态码|timeout|redis_down|pii_mask_unavailable|NULL';
COMMENT ON COLUMN public.assistant_web_search_log.key_source IS 'POOL|SYS_CONFIG';

--
-- 专家模式一期（2026-12-21，与 migration/20261221_expert_autoread.sql 同步）
--

-- Name: assistant_expert_review; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_expert_review (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    expert_id bigint NOT NULL,
    action character varying(16) NOT NULL,
    reason character varying(500),
    operator_id bigint,
    snapshot_sha256 character varying(64),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE ONLY public.assistant_expert_review
    ADD CONSTRAINT assistant_expert_review_pk PRIMARY KEY (id);

CREATE INDEX idx_asst_subagent_def_publish
    ON public.assistant_subagent_def USING btree (tenant_id, publish_status, del_flag);
CREATE INDEX idx_asst_subagent_def_owner
    ON public.assistant_subagent_def USING btree (tenant_id, owner_id);
CREATE INDEX idx_asst_conv_expert
    ON public.assistant_conversation USING btree (tenant_id, expert_id);
CREATE INDEX idx_asst_expert_review_expert
    ON public.assistant_expert_review USING btree (tenant_id, expert_id);
CREATE INDEX idx_asst_expert_review_tenant_time
    ON public.assistant_expert_review USING btree (tenant_id, create_time);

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
COMMENT ON COLUMN public.assistant_subagent_def.icon IS '专家自定义图标：表情或 lucide:<name>；NULL=回落色块+名字首字';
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

--
-- 外接知识库（WeKnora 先接入 · 多库预留；2026-12-23，与 migration/20261223_weknora_kb.sql 同步）
--

-- 1. 知识库连接表（租户级；一租户一条 provider 记录；凭据只存密文与掩码）
-- Name: kb_connection; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.kb_connection (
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

CREATE UNIQUE INDEX uk_kb_connection_tenant_provider
    ON public.kb_connection USING btree (tenant_id, provider);
CREATE INDEX idx_kb_connection_tenant
    ON public.kb_connection USING btree (tenant_id);

-- 2. 知识库文档台账（租户级；外库删除失败时保留台账，不假装删除）
-- Name: kb_document; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.kb_document (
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

CREATE INDEX idx_kb_document_scope
    ON public.kb_document USING btree (tenant_id, connection_id, kb_id);
CREATE INDEX idx_kb_document_external
    ON public.kb_document USING btree (tenant_id, external_doc_id);
-- 同库内容哈希普通索引（非唯一）：重复上传由服务层提示；允许 FAILED 重试 / 删除后重建台账
CREATE INDEX idx_kb_document_content_hash
    ON public.kb_document USING btree (tenant_id, connection_id, kb_id, content_hash);

-- 3. 检索调用账本（append-only；存截断后的问题文本与 query 哈希，不存回答/片段/凭据；保留 90 天）
-- Name: kb_call_log; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.kb_call_log (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    connection_id bigint NOT NULL,
    expert_id bigint,
    user_id bigint,
    query_hash character varying(64) NOT NULL,
    query_text character varying(200),
    hit_count integer DEFAULT 0 NOT NULL,
    duration_ms integer DEFAULT 0 NOT NULL,
    status character varying(32) NOT NULL,
    error_type character varying(64),
    trigger_type character varying(16),
    create_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT kb_call_log_pk PRIMARY KEY (id),
    CONSTRAINT ck_kb_call_log_status CHECK (status IN ('OK', 'EMPTY', 'DEGRADED', 'BLOCKED', 'ERROR')),
    CONSTRAINT ck_kb_call_log_trigger_type CHECK (trigger_type IS NULL OR trigger_type IN ('SYSTEM', 'TOOL'))
);

CREATE INDEX idx_kb_call_log_tenant_time
    ON public.kb_call_log USING btree (tenant_id, create_time);
CREATE INDEX idx_kb_call_log_conn_time
    ON public.kb_call_log USING btree (connection_id, create_time);
-- 保留期清理（90 天；无租户谓词）：清理任务按 create_time 删旧行
CREATE INDEX idx_kb_call_log_time
    ON public.kb_call_log USING btree (create_time);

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

COMMENT ON TABLE public.kb_call_log IS '外接知识库检索调用账本（append-only）：存截断后的 query_text 与 query_hash，不存回答/片段/凭据；保留 90 天';
COMMENT ON COLUMN public.kb_call_log.id IS '日志 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.kb_call_log.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.kb_call_log.connection_id IS '连接 id（kb_connection.id）';
COMMENT ON COLUMN public.kb_call_log.expert_id IS '专家 id（assistant_subagent_def.id；可空）';
COMMENT ON COLUMN public.kb_call_log.user_id IS '调用用户 id';
COMMENT ON COLUMN public.kb_call_log.query_hash IS '检索 query 的 SHA-256 哈希（与 query_text 并存；旧行 query_text 为 NULL 时仅哈希可查）';
COMMENT ON COLUMN public.kb_call_log.query_text IS '检索问题文本（截断 200 字、去换行/控制字符后写入；可空，旧行 NULL；不存回答/片段/凭据；保留 90 天）';
COMMENT ON COLUMN public.kb_call_log.hit_count IS '命中片段数';
COMMENT ON COLUMN public.kb_call_log.duration_ms IS '调用耗时毫秒';
COMMENT ON COLUMN public.kb_call_log.status IS '调用结果：OK|EMPTY|DEGRADED|BLOCKED|ERROR';
COMMENT ON COLUMN public.kb_call_log.error_type IS '错误类型（如 UNAUTHORIZED|TIMEOUT|RATE_LIMITED|SERVER_ERROR|SSRF_REJECTED|CIRCUIT_OPEN；成功为空）';
COMMENT ON COLUMN public.kb_call_log.trigger_type IS '触发方式：SYSTEM=系统先查，TOOL=模型自查；历史数据 NULL';
COMMENT ON COLUMN public.kb_call_log.create_time IS '调用时间（只追加，不更新）';

COMMENT ON COLUMN public.assistant_subagent_def.kb_binding IS '专家知识来源绑定（jsonb；NULL=无知识来源；形状 {connectionId,kbIds,topK,scoreThreshold,failurePolicy,enabled}；不含地址/密钥）';
COMMENT ON COLUMN public.assistant_subagent_def.kb_enforced IS '审慎专家知识库强制标记：1=审慎专家必须绑定知识库且知识库不可用时拒绝回答（failurePolicy=BLOCK），0=不强制（存量默认 0）';

--
-- 专家包导入（2026-12-23，与 migration/20261223_expert_package.sql 同步）
--

-- 1. 已装专家包（租户级；唯一键 (tenant_id, package_id)，重复安装/更新走原行）
-- Name: assistant_expert_package; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_expert_package (
    id bigint NOT NULL,
    tenant_id character varying(20) NOT NULL,
    package_id character varying(64) NOT NULL,
    display_name character varying(128),
    description character varying(1024),
    source_kind character varying(16) NOT NULL,
    source_url character varying(500),
    source_ref character varying(500),
    certification character varying(16) DEFAULT 'self'::character varying NOT NULL,
    current_version character varying(32) NOT NULL,
    content_hash character varying(64) NOT NULL,
    manifest_json jsonb DEFAULT '{}'::jsonb NOT NULL,
    installed_by bigint,
    installed_at timestamp without time zone,
    update_by bigint,
    update_time timestamp without time zone DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT assistant_expert_package_pk PRIMARY KEY (id),
    CONSTRAINT ck_asst_expert_package_source_kind CHECK (source_kind IN ('builtin', 'zip')),
    CONSTRAINT ck_asst_expert_package_certification CHECK (certification IN ('official', 'verified', 'self'))
);

CREATE UNIQUE INDEX uk_asst_expert_package_tenant
    ON public.assistant_expert_package USING btree (tenant_id, package_id);

-- 2. 专家包版本快照（只读；按内容指纹去重，不删历史）
-- Name: assistant_expert_package_version; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_expert_package_version (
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

CREATE UNIQUE INDEX uk_asst_expert_package_version_hash
    ON public.assistant_expert_package_version USING btree (tenant_id, package_id, content_hash);

-- 3. 专家包导入/更新流水（只追加；被拒收时 package_id 为空）
-- Name: assistant_expert_package_import; Type: TABLE; Schema: public; Owner: -
--
CREATE TABLE public.assistant_expert_package_import (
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

CREATE INDEX idx_asst_expert_package_import_tenant_time
    ON public.assistant_expert_package_import USING btree (tenant_id, created_at);

-- 4. 中文注释（重复执行幂等）
COMMENT ON TABLE public.assistant_expert_package IS '专家包（租户级已装包）：唯一键 (tenant_id, package_id)；重复安装/更新修改本行并切换 current_version，不新增行；certification 记来源分级';
COMMENT ON COLUMN public.assistant_expert_package.id IS '包记录 id（雪花主键，应用生成）';
COMMENT ON COLUMN public.assistant_expert_package.tenant_id IS '租户 id（多租户隔离）';
COMMENT ON COLUMN public.assistant_expert_package.package_id IS '包标识（plugin.json 的 name；租户内唯一）';
COMMENT ON COLUMN public.assistant_expert_package.display_name IS '展示名称（可空；界面回落 package_id）';
COMMENT ON COLUMN public.assistant_expert_package.description IS '包说明（可空，≤1024 字）';
COMMENT ON COLUMN public.assistant_expert_package.source_kind IS '来源：builtin=内置推荐包，zip=管理员上传 ZIP';
COMMENT ON COLUMN public.assistant_expert_package.source_url IS '来源地址（可空；内置包填上游仓库地址，不强制联网）';
COMMENT ON COLUMN public.assistant_expert_package.source_ref IS '来源引用（可空；如 repo@commit 或上传文件名，可追溯用）';
COMMENT ON COLUMN public.assistant_expert_package.certification IS '来源分级：official=官方精选，verified=社区验证，self=自导入；旧内置包回填 official，ZIP 自导入保持 self';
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

--
-- 2026-12-27 智能体工作台对齐 ZCode（Q6 / Q8-E / Q8-S / Q10；与迁移 20261227_*.sql 同步）
--
COMMENT ON COLUMN public.assistant_conversation.archived_at IS '归档时间（Q6 归档管理：归档时写入，恢复时清空；按归档时间排序）';
COMMENT ON COLUMN public.assistant_conversation.last_read_at IS '最近已读时间（Q10 未读：最后消息晚于已读时间且最后一轮为后台自动轮次才算未读）';
COMMENT ON COLUMN public.assistant_message.superseded_at IS '退出当前对话时间（Q8-E append-only 回退：非空=已被编辑退出，历史/分享不再返回，行不物理删除）';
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
