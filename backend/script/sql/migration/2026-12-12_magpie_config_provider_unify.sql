-- 2026-12-12 Q4-1：把「Magpie 本地网关」的配置从 CUSTOM 统一迁到正式厂商 MAGPIE
--
-- 背景：拍板 20261212-q12-closeout-board.html Q4-1。2026-12-09 已把 Magpie 做成正式枚举
--       （AiProvider.MAGPIE + 字典 ai_provider/MAGPIE），但历史配置仍以 provider='CUSTOM'
--       保存，于是「AI 模型配置」左栏把它聚合到「自定义」，「AI 助手管理」按模型带出同一条，
--       看起来像 Magpie 一页有一页没有。本迁移只改 provider 代码，不动地址/钥匙/模型名。
--
-- 匹配规则：只动 CUSTOM 且标签或备注里带 magpie 的行；不写死任何内网地址、租户或主键，
--           可重复执行（第二次跑影响 0 行）。
--
-- 回滚（如需）：
--   UPDATE public.ai_provider_access SET provider='CUSTOM'
--    WHERE provider='MAGPIE' AND (lower(label) LIKE '%magpie%' OR lower(remark) LIKE '%magpie%');
--   UPDATE public.ai_config SET provider='CUSTOM'
--    WHERE provider='MAGPIE' AND (lower(remark) LIKE '%magpie%' OR lower(model_name) LIKE '%magpie%');

UPDATE public.ai_provider_access
   SET provider = 'MAGPIE', update_time = CURRENT_TIMESTAMP
 WHERE provider = 'CUSTOM'
   AND (lower(label) LIKE '%magpie%' OR lower(remark) LIKE '%magpie%');

UPDATE public.ai_config
   SET provider = 'MAGPIE', update_time = CURRENT_TIMESTAMP
 WHERE provider = 'CUSTOM'
   AND (lower(remark) LIKE '%magpie%' OR lower(model_name) LIKE '%magpie%');
