-- ============================================================
-- 2026-12-29 页面缺陷巡查 · 批 B/D · Q4.2 / Q4.9 / Q4.10 / Q8.6 / Q8.9 / Q8.5
-- 参考数据与种子口径修正（仅改展示文案/占位，不改业务逻辑与登录依赖）：
--   Q4.2  risk_rule GLOBAL 行英文描述 → 中文「全部事件总分兜底定级」
--   Q4.9  sys_config 英文 remark → 中文；sys.user.initPassword 的 remark 去掉明文 123456
--         （config_value 保持 123456 不动：账号初始化/重置密码校验依赖，改坏登录）
--   Q4.10 sys_client 明文演示密钥 pc123/app123 → 占位 ******（client_id 不变；登录只按 client_id 查客户端）
--   Q8.6  sensitive_word 4 条备注去「演示:」/「演示词条」
--   Q8.9  ai_doc_domain 两条备注 + ai_model_price 一条备注去「快刀批 Q9」（不改历史 migration 2026-10-20_assistant_9req_quickfix.sql）
--   Q8.5  sys_tenant 000000 的 license_number='0' → NULL（页面按未填写展示）
--
-- 幂等：全部条件带旧值匹配 / IS DISTINCT FROM；重复执行 0 行。
-- 回滚（逐项还原旧值）：
--   UPDATE public.risk_rule SET description='Global aggregate risk policy' WHERE rule_id=9500000000006 AND description='全部事件总分兜底定级';
--   UPDATE public.ai_doc_domain SET remark='MiniMax 国内站 API（快刀批 Q9）' WHERE domain_id=2110200000000000001 AND remark='MiniMax 国内站 API';
--   UPDATE public.ai_doc_domain SET remark='MiniMax 国内站开放平台（快刀批 Q9）' WHERE domain_id=2110200000000000002 AND remark='MiniMax 国内站开放平台';
--   UPDATE public.ai_model_price SET remark='MiniMax 国内站定价种子（快刀批 Q9）；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行' WHERE price_id=900000000000003105 AND remark='MiniMax 国内站定价种子；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行';
--   UPDATE public.sensitive_word SET remark='演示词条' WHERE word_id=2074080062421913601 AND remark='通用词条';
--   UPDATE public.sensitive_word SET remark='演示: 营销诈骗类拦截' WHERE word_id=1910000000701 AND remark='营销诈骗类拦截';
--   UPDATE public.sensitive_word SET remark='演示: 命中转人工复核' WHERE word_id=1910000000702 AND remark='命中转人工复核';
--   UPDATE public.sensitive_word SET remark='演示: 命中打码' WHERE word_id=1910000000703 AND remark='命中打码';
--   UPDATE public.sys_client SET client_secret='pc123' WHERE id=1 AND client_secret='******';
--   UPDATE public.sys_client SET client_secret='app123' WHERE id=2 AND client_secret='******';
--   UPDATE public.sys_config SET remark='初始化密码 123456' WHERE config_key='sys.user.initPassword' AND remark='初始化密码（默认值，页面不显示明文）';
--   （stuck.warn.hours / stuck.remind.max.count / attachment.compare.max-mb / assistant.* 三条原文见 02_reference.sql 旧种子）
--   UPDATE public.sys_tenant SET license_number='0' WHERE tenant_id='000000' AND license_number IS NULL;
-- ============================================================

BEGIN;

-- Q4.2 风控 GLOBAL 规则描述中文化
UPDATE public.risk_rule
SET description = '全部事件总分兜底定级'
WHERE rule_id = 9500000000006
  AND description = 'Global aggregate risk policy';

-- Q8.9 识别域名备注去掉内部批次尾注（历史 migration 保持原样，只修库内现值 + baseline）
UPDATE public.ai_doc_domain
SET remark = 'MiniMax 国内站 API'
WHERE domain_id = 2110200000000000001
  AND remark = 'MiniMax 国内站 API（快刀批 Q9）';

UPDATE public.ai_doc_domain
SET remark = 'MiniMax 国内站开放平台'
WHERE domain_id = 2110200000000000002
  AND remark = 'MiniMax 国内站开放平台（快刀批 Q9）';

UPDATE public.ai_model_price
SET remark = 'MiniMax 国内站定价种子；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行'
WHERE price_id = 900000000000003105
  AND remark = 'MiniMax 国内站定价种子（快刀批 Q9）；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行';

-- Q8.6 敏感词演示备注去演示字样（保留业务含义）
UPDATE public.sensitive_word
SET remark = '通用词条'
WHERE word_id = 2074080062421913601
  AND remark = '演示词条';

UPDATE public.sensitive_word
SET remark = '营销诈骗类拦截'
WHERE word_id = 1910000000701
  AND remark = '演示: 营销诈骗类拦截';

UPDATE public.sensitive_word
SET remark = '命中转人工复核'
WHERE word_id = 1910000000702
  AND remark = '演示: 命中转人工复核';

UPDATE public.sensitive_word
SET remark = '命中打码'
WHERE word_id = 1910000000703
  AND remark = '演示: 命中打码';

-- Q4.10 客户端演示密钥改占位（不改 client_id；前端与验收脚本用 client_id 登录，不校验 client_secret）
UPDATE public.sys_client
SET client_secret = '******'
WHERE id IN (1, 2)
  AND client_secret IN ('pc123', 'app123');

-- Q4.9 sys_config 英文 remark 改中文（config_value 一律不动）
UPDATE public.sys_config
SET remark = '初始化密码（默认值，页面不显示明文）'
WHERE config_key = 'sys.user.initPassword'
  AND remark = '初始化密码 123456';

UPDATE public.sys_config
SET remark = '停滞预警阈值默认值（小时）；任务级配置可覆盖'
WHERE config_key = 'stuck.warn.hours'
  AND remark = 'Stuck warn threshold default; mission stuck_threshold_hours overrides';

UPDATE public.sys_config
SET remark = '停滞预警每人累计上限默认值；0=不限制，任务级配置可覆盖'
WHERE config_key = 'stuck.remind.max.count'
  AND remark = 'Stuck warn per-user cumulative cap; 0=unlimited, mission stuck_remind_max_count overrides';

UPDATE public.sys_config
SET remark = '附件文本对比大小上限（MB，5~50，默认 5）；超过 10MB 的文件走异步队列提取'
WHERE config_key = 'attachment.compare.max-mb'
  AND remark = 'Attachment text compare size cap in MB (5~50, default 5); files over 10MB go through async MQ extraction';

UPDATE public.sys_config
SET remark = '助手租户级并发上限：单个租户在滑动窗口内最多同时活跃的用户数'
WHERE config_key = 'assistant.max-sessions-per-tenant'
  AND remark = 'AI assistant admission: max active users per tenant (sliding window)';

UPDATE public.sys_config
SET remark = '助手全站并发上限：全站在滑动窗口内最多同时活跃的用户数'
WHERE config_key = 'assistant.max-sessions-global'
  AND remark = 'AI assistant admission: max active users site-wide (sliding window)';

UPDATE public.sys_config
SET remark = '助手活跃窗口（分钟）：窗口内无操作的用户自动移出统计'
WHERE config_key = 'assistant.session-window-minutes'
  AND remark = 'AI assistant admission: sliding window minutes; idle users leave window automatically';

-- Q8.5 默认租户社会信用代码 '0' → NULL（页面由 WS-C licenseNumberText 显示「未填写」）
UPDATE public.sys_tenant
SET license_number = NULL
WHERE tenant_id = '000000'
  AND license_number = '0';

COMMIT;
