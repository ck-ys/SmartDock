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
