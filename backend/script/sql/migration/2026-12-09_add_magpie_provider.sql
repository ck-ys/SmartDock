-- 2026-12-09 Q1-1：ai_provider 字典新增「Magpie（本地网关）」正式厂商选型
--
-- 背景：板 20261209-model-picker-zcode-board.html Q1 拍案 1——把本机/客户自建的
--       Magpie OpenAI 兼容网关做成正式厂商（枚举 MAGPIE），而不是只靠「自定义」。
--       地址随部署变化，枚举里不预置 baseUrl（保存时必须手填，不写死任何内网地址）。
--
-- 改动：sys_dict_data 插入一行 ai_provider/MAGPIE（dict_code 9062，排在 OpenAI 之后）。
--       枚举/模板/探测豁免的代码侧改动见 AiProvider.java、AiProviderTemplates.java、
--       AiProviderProbeClient.isBaseUrlAllowed。
--
-- 可重复执行：按 (tenant_id, dict_type, dict_value) 判存在，重复跑不会插第二条。
-- 注意：dict_code 是主键；若目标库已占用 9062 且不是这一行，仍会主键冲突——升级前先查
--       SELECT ... FROM sys_dict_data WHERE dict_code = 9062。

INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 9062, '000000', 11, 'Magpie（本地网关）', 'MAGPIE', 'ai_provider', '', 'info', 'N', 103, 1, '2026-12-09 00:00:00', NULL, NULL, '本地 OpenAI 兼容网关（地址必须手填）'
WHERE NOT EXISTS (
    SELECT 1 FROM public.sys_dict_data
    WHERE tenant_id = '000000' AND dict_type = 'ai_provider' AND dict_value = 'MAGPIE'
);
