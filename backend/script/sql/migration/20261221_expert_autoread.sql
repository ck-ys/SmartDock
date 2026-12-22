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
