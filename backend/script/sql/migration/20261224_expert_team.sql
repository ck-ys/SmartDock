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
