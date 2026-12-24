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
