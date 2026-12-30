-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 批 C · Q6.1 / Q6.2 / Q6.3
-- 历史通知归档（不物理删、保留未读原值、归档不计入消息页未读）：
--   1) notice 新增 archived 列（'0'=正常展示，'1'=已归档），建 (tenant_id,user_id,archived,read_flag) 索引；
--   2) 模型健康告警正文里的原始错误 JSON / 错误码改写成现行人话模板：
--        401 → 接口返回 401（密钥无效或未配置）
--        404 → 接口返回 404（模型不存在或不可用）
--        其他错误码 → 接口调用失败（请检查模型配置、密钥与网络）
--   3) 2026-12-29 12:00 前的历史通知按 (tenant_id, user_id, 类型, 模型) 分区保留最新一条
--      （模型告警按模型分别保留最新），其余置 archived='1'：钱包对账 49→留 1、低分复核 25→留 1、
--      模型 9→留 5（每模型 1 条）、额度 4→留 1、摘要 1→留 1；88 条 → 展示 9 条，归档 79 条
--      （read_flag 全部保持原值 '0'）。
--      （scratch 演练库有 79 条不同构成：45/19/10/4+1 自动化 → 展示 10 条，归档 69 条）
--
-- 幂等：ADD COLUMN IF NOT EXISTS / CREATE INDEX IF NOT EXISTS；内容改写只命中仍含
--       'AI调用失败:' 的行（三种改写后该字样消失）；归档只处理 archived='0' 且按
--       (tenant_id, user_id, notice_type, 模型) 排名 >1 的行；重复执行 0 行。
-- 跨流依赖：WS-F 的 NoticeService.myNotices / unreadCount 查询需加 archived='0' 过滤，
--       否则归档行仍会出现在消息页（本 SQL 只负责数据标记，不改 Java）。
-- 回滚：
--   -- 数据回滚：先恢复 content（需从执行前备份 notice 表恢复原始 JSON 文本），再取消归档：
--   UPDATE public.notice SET archived='0' WHERE archived='1' AND create_time < TIMESTAMP '2026-12-29 12:00:00';
--   -- 结构回滚（确认无代码读取 archived 后再执行）：
--   DROP INDEX IF EXISTS public.idx_notice_user_archived;
--   ALTER TABLE public.notice DROP COLUMN IF EXISTS archived;
-- ============================================================

BEGIN;

ALTER TABLE public.notice ADD COLUMN IF NOT EXISTS archived character(1) NOT NULL DEFAULT '0';

COMMENT ON COLUMN public.notice.archived IS '归档标记：0=正常展示；1=已归档（保留 read_flag 原值，不计入消息页未读）';

CREATE INDEX IF NOT EXISTS idx_notice_user_archived
  ON public.notice USING btree (tenant_id, user_id, archived, read_flag);

-- 模型健康告警：原始错误 JSON / 状态码 → 人话原因（401 密钥无效、404 模型不存在；其余兜底人话）
UPDATE public.notice
SET content = regexp_replace(
                regexp_replace(
                  regexp_replace(
                    content,
                    'AI调用失败: 401 - .*?），期间调用该模型',
                    '接口返回 401（密钥无效或未配置）），期间调用该模型',
                    'g'
                  ),
                  'AI调用失败: 404 - .*?），期间调用该模型',
                  '接口返回 404（模型不存在或不可用）），期间调用该模型',
                  'g'
                ),
                'AI调用失败: .*?），期间调用该模型',
                '接口调用失败（请检查模型配置、密钥与网络）），期间调用该模型',
                'g'
              )
WHERE notice_type = 'MODEL_HEALTH_DOWN'
  AND content LIKE '%AI调用失败:%'
  AND create_time < TIMESTAMP '2026-12-29 12:00:00';

-- 历史重复归档：按 (租户, 用户, 类型) 保留各自最新一条；模型告警再按 dedup_key 第 3 段（模型 ID）分别保留最新一条
WITH ranked AS (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY tenant_id, user_id, notice_type,
                        CASE
                          WHEN notice_type = 'MODEL_HEALTH_DOWN'
                            THEN split_part(COALESCE(dedup_key, ''), ':', 3)
                          ELSE ''
                        END
           ORDER BY create_time DESC NULLS LAST, id DESC
         ) AS rn
  FROM public.notice
  WHERE archived = '0'
    AND create_time < TIMESTAMP '2026-12-29 12:00:00'
)
UPDATE public.notice n
SET archived = '1'
FROM ranked r
WHERE n.id = r.id
  AND r.rn > 1;

COMMIT;
