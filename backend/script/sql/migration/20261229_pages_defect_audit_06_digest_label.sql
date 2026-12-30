-- ============================================================
-- 2026-12-29 页面缺陷巡查 · Q5.9 · 历史每日摘要通知口径补齐
--   发端已把「自动化：昨天运行」改为「自建任务：昨天运行」；
--   存量可见的 DAILY_DIGEST 通知仍是旧文案，按同一口径改写正文，不改统计口径。
-- 幂等：只命中含旧文案的行；重复执行 0 行。
-- 回滚：
--   UPDATE public.notice SET content = replace(content, '自建任务：昨天运行', '自动化：昨天运行')
--   WHERE notice_type = 'DAILY_DIGEST' AND content LIKE '%自建任务：昨天运行%';
-- ============================================================

BEGIN;

UPDATE public.notice
SET content = replace(content, '自动化：昨天运行', '自建任务：昨天运行')
WHERE notice_type = 'DAILY_DIGEST'
  AND content LIKE '%自动化：昨天运行%';

COMMIT;
