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
