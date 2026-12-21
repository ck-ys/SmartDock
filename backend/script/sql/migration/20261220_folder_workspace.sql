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
