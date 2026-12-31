-- ============================================================
-- 2026-12-31 子智能体 UI 细节优化 · Q4 · 内置「通用执行」默认说明错字订正
--   旧：「通用点子智能体：按父会话工具与权限完成交给你的任务」
--   新：「通用执行子智能体：按父会话工具与权限完成交给你的任务」
--   新租户默认值已由 AssistantSubagentDefService 与 baseline/03_identity.sql 改为新文案；
--   本脚本只订正存量库里描述仍是旧错字的 general-purpose 行：活跃行每个租户至多一行
--   （唯一索引只管未逻辑删除的行），已逻辑删除、描述仍是旧错字的行一并订正；
--   管理员改过描述的行不动；只改 description，不动 update_by / update_time
--   （基线 DDL 与迁移里没有针对该表的触发器）。
--   文件名排在 20261219_subagent_search*.sql 之后，故「新基线 + 全量迁移重放」终点是新文案。
-- 幂等：只命中 description 仍等于旧错字的行；重复执行第二遍 0 行。
-- 回滚（反向 UPDATE，执行第二遍同样 0 行）：
--   UPDATE public.assistant_subagent_def
--      SET description = '通用点子智能体：按父会话工具与权限完成交给你的任务'
--    WHERE slug = 'general-purpose'
--      AND description = '通用执行子智能体：按父会话工具与权限完成交给你的任务';
-- ============================================================

BEGIN;

UPDATE public.assistant_subagent_def
   SET description = '通用执行子智能体：按父会话工具与权限完成交给你的任务'
 WHERE slug = 'general-purpose'
   AND description = '通用点子智能体：按父会话工具与权限完成交给你的任务';

COMMIT;
