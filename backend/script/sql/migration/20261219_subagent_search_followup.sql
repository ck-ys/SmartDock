-- 2026-12-19 子智能体 + 联网搜索（WP-A 数据地基）followup：保留期清理索引 + 默认租户内置种子兜底
--
-- 背景（2026-12-19 数据边界审查 P2）：
--   1) 三张表保留 90 天，清理 SQL 都不带租户谓词（或只有 create_time 谓词），现有索引前导列是
--      tenant_id / query_hash，清理路径命中不了、只能顺序扫描。本迁移补 3 个清理专用索引
--      （与 baseline/01_schema.sql 同步）：
--        assistant_subagent_run   清理条件 WHERE COALESCE(ended_at, update_time, create_time) < cutoff
--          -> 表达式索引 idx_asst_subagent_run_cleanup ((COALESCE(ended_at, update_time, create_time)))
--        assistant_subagent_event 清理条件 WHERE create_time < cutoff
--          -> idx_asst_subagent_event_create_time (create_time)
--        assistant_web_search_log 清理条件 WHERE create_time < cutoff
--          -> idx_asst_web_search_log_create_time (create_time)
--   2) 旧迁移 20261219_subagent_search.sql 只给当时存量的 sys_tenant 插内置定义；只装新 baseline
--      未跑旧迁移 seed 的库（或默认租户内置定义缺失）需要兜底：本迁移幂等补默认租户 000000 的
--      general-purpose / explore 两个内置定义（与 baseline/03_identity.sql 同步）。
--
-- 可重复执行：索引 CREATE INDEX IF NOT EXISTS；种子 NOT EXISTS + ON CONFLICT DO NOTHING。
-- 不改旧迁移 20261219_subagent_search.sql 历史内容，也不修改/删除任何存量行（已有内置定义不覆盖）。
-- 方言：PostgreSQL 17。
--
-- 影响面预检查（只读）：
--   SELECT indexname FROM pg_indexes
--    WHERE schemaname = 'public'
--      AND indexname IN ('idx_asst_subagent_run_cleanup', 'idx_asst_subagent_event_create_time',
--                        'idx_asst_web_search_log_create_time');
--   SELECT tenant_id, slug, builtin FROM public.assistant_subagent_def
--    WHERE tenant_id = '000000' AND slug IN ('general-purpose', 'explore');
-- 预期：新索引已存在则跳过；默认租户种子已存在 2 行则跳过，缺哪条补哪条。
--
-- 锁影响：CREATE INDEX 以 SHARE 锁阻塞三张表写入直到建完（非 CONCURRENTLY，保持与仓库其他迁移一致且
--   可在事务内执行）；三张表为本批新表，存量数据量通常很小（毫秒~秒级）。若存量库数据量较大，
--   建议低峰窗口执行。种子为按默认租户的两条小 INSERT ... SELECT，无锁风险。
--
-- 回滚（仅删本迁移新增对象；本批不执行）：
--   DROP INDEX IF EXISTS public.idx_asst_subagent_run_cleanup;
--   DROP INDEX IF EXISTS public.idx_asst_subagent_event_create_time;
--   DROP INDEX IF EXISTS public.idx_asst_web_search_log_create_time;
--   -- 种子为内置定义，默认保留；确认要回到无内置定义状态时再删：
--   DELETE FROM public.assistant_subagent_def
--    WHERE tenant_id = '000000' AND builtin = '1' AND slug IN ('general-purpose', 'explore');

BEGIN;

-- 1. 保留期清理专用索引（与 baseline/01_schema.sql 同步）
CREATE INDEX IF NOT EXISTS idx_asst_subagent_run_cleanup
    ON public.assistant_subagent_run USING btree ((COALESCE(ended_at, update_time, create_time)));
CREATE INDEX IF NOT EXISTS idx_asst_subagent_event_create_time
    ON public.assistant_subagent_event USING btree (create_time);
CREATE INDEX IF NOT EXISTS idx_asst_web_search_log_create_time
    ON public.assistant_web_search_log USING btree (create_time);

-- 2. 默认租户 000000 内置子智能体定义兜底（与 baseline/03_identity.sql 同步；已存在则跳过）
--    id 同旧迁移确定性计算：md5('smartdock:subagent-def:' || tenant_id || ':' || slug) 前 15 位 hex 转 60 位正整数
INSERT INTO public.assistant_subagent_def
    (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,
     allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,
     create_time, update_time)
SELECT (('x' || substr(md5('smartdock:subagent-def:' || t.tenant_id || ':general-purpose'), 1, 15))::bit(60)::bigint),
       t.tenant_id, 'general-purpose', '通用执行', '#2f5fd0', NULL, NULL,
       '通用点子智能体：按父会话工具与权限完成交给你的任务',
       'all', '[]'::jsonb,
       '你是子智能体，只完成交给你的任务',
       '0', '1', '1', 0, '0', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM public.sys_tenant t
WHERE t.tenant_id = '000000'
  AND COALESCE(t.del_flag, '0') = '0'
  AND NOT EXISTS (SELECT 1 FROM public.assistant_subagent_def d
                  WHERE d.tenant_id = t.tenant_id AND d.slug = 'general-purpose' AND d.del_flag = '0')
ON CONFLICT DO NOTHING;

INSERT INTO public.assistant_subagent_def
    (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,
     allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,
     create_time, update_time)
SELECT (('x' || substr(md5('smartdock:subagent-def:' || t.tenant_id || ':explore'), 1, 15))::bit(60)::bigint),
       t.tenant_id, 'explore', '只读探索', '#2f5fd0', NULL, NULL,
       '只读探索子智能体：检索与阅读会话文件，不写不改',
       'custom', '["read_file","grep_files","glob_files","list_files","read_attachment"]'::jsonb,
       '只读检索，不写文件',
       '0', '1', '1', 1, '0', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM public.sys_tenant t
WHERE t.tenant_id = '000000'
  AND COALESCE(t.del_flag, '0') = '0'
  AND NOT EXISTS (SELECT 1 FROM public.assistant_subagent_def d
                  WHERE d.tenant_id = t.tenant_id AND d.slug = 'explore' AND d.del_flag = '0')
ON CONFLICT DO NOTHING;

COMMIT;
