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
