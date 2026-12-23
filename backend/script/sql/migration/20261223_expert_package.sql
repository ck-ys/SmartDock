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
