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
