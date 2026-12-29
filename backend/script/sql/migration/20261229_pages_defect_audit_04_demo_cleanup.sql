-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 批 D · Q8.4 / Q8.12 / Q8.13 / Q8.14
-- 演示/测试数据清理（先只读确认，全部逻辑打标/发布，不物理删除）：
--   Q8.4  孤儿钱包 987311（wallet_id=2126145524781346818，sys_tenant 无此租户）：
--         流水表有 107 条（1 笔充值 10.00 + 106 笔扣费 0.2954，余额 9.7046）、充值订单 0 条。
--         有流水引用 → 按「打标不删」：tenant_wallet.del_flag='1'，同租户流水 del_flag='1'；
--         页面与汇总（按 del_flag='0' 过滤）由 3 钱包 → 2 钱包，总余额 2,887.47 → 2,877.77。
--   Q8.12 更新日志 13 个草稿（v1.11.3–v1.16.0）：逐条只读核对为对外可公开的产品更新文案
--         （无 dcs/快刀/内网/内部代号），统一发布：status='1'、publish_time=当前时间；
--         target_tenants 为空数组的补 ["000000"]（v1.11.3 原已含 000000 不动）。
--         注：直接 SQL 发布不触发 ChangelogService 的站内通知；如需要通知由主代理另行处理。
--   Q8.13 成员可见的 3 条测试会话：软删 del_flag='2'（ConversationMetaService 同口径）；
--         消息行保留（audit/历史可追溯）。
--   Q8.14 文档转换测试任务 source.ppt → source-转PDF.pdf：软删 del_flag='2'。
--
-- 幂等：全部带 del_flag='0' / status='0' 条件；重复执行 0 行。
-- 回滚：
--   UPDATE public.tenant_wallet SET del_flag='0' WHERE wallet_id=2126145524781346818 AND tenant_id='987311';
--   UPDATE public.tenant_wallet_ledger SET del_flag='0' WHERE wallet_id=2126145524781346818 AND tenant_id='987311';
--   UPDATE public.dcs_changelog SET status='0', publish_time=NULL,
--     target_tenants = CASE WHEN version='v1.11.3' THEN '["000000"]' ELSE '[]' END
--     WHERE version IN ('v1.11.3','v1.11.4','v1.11.5','v1.11.6','v1.11.7','v1.11.8','v1.11.9','v1.11.10','v1.12.0','v1.13.0','v1.14.0','v1.15.0','v1.16.0')
--       AND del_flag='0' AND status='1' AND publish_time >= TIMESTAMP '2026-12-29 00:00:00';
--   UPDATE public.assistant_conversation SET del_flag='0' WHERE id IN (2128661073876791298,2128673458876362753,2128673651927592962) AND del_flag='2';
--   UPDATE public.assistant_conversion_task SET del_flag='0' WHERE id=2130904569614790657 AND del_flag='2';
-- ============================================================

BEGIN;

-- Q8.4 孤儿钱包 987311 打标（双重确认：租户不存在且无充值订单；有则不动）
UPDATE public.tenant_wallet w
SET del_flag = '1'
WHERE w.wallet_id = 2126145524781346818
  AND w.tenant_id = '987311'
  AND w.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_tenant t WHERE t.tenant_id = w.tenant_id)
  AND NOT EXISTS (SELECT 1 FROM public.wallet_payment_order o WHERE o.wallet_id = w.wallet_id);

UPDATE public.tenant_wallet_ledger l
SET del_flag = '1'
WHERE l.tenant_id = '987311'
  AND l.wallet_id = 2126145524781346818
  AND l.del_flag = '0'
  AND NOT EXISTS (SELECT 1 FROM public.sys_tenant t WHERE t.tenant_id = l.tenant_id);

-- Q8.12 更新日志草稿发布（13 个版本；逐条核对为公开产品文案）
UPDATE public.dcs_changelog
SET status = '1',
    publish_time = COALESCE(publish_time, CURRENT_TIMESTAMP),
    target_tenants = CASE
      WHEN target_tenants IS NULL OR btrim(target_tenants) = '' OR btrim(target_tenants) = '[]'
        THEN '["000000"]'
      ELSE target_tenants
    END
WHERE del_flag = '0'
  AND status = '0'
  AND version IN (
    'v1.11.3', 'v1.11.4', 'v1.11.5', 'v1.11.6', 'v1.11.7', 'v1.11.8',
    'v1.11.9', 'v1.11.10', 'v1.12.0', 'v1.13.0', 'v1.14.0', 'v1.15.0', 'v1.16.0'
  );

-- Q8.13 测试会话软删（成员 9100000001 名下 3 条；保留 assistant_message 行）
UPDATE public.assistant_conversation
SET del_flag = '2',
    update_time = CURRENT_TIMESTAMP
WHERE del_flag = '0'
  AND id IN (2128661073876791298, 2128673458876362753, 2128673651927592962)
  AND title IN (
    '请调用 write_file 工具，把下面内容写入 comp',
    '不要调用任何工具，只回复四个字：收到就好'
  );

-- Q8.14 文档转换测试任务软删
UPDATE public.assistant_conversion_task
SET del_flag = '2',
    update_time = CURRENT_TIMESTAMP
WHERE del_flag = '0'
  AND id = 2130904569614790657
  AND source_name = 'source.ppt'
  AND result_path = 'source-转PDF.pdf';

COMMIT;
