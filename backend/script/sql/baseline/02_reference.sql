--
-- PostgreSQL database dump
--


-- Dumped from database version 17.10 (Debian 17.10-1.pgdg13+1)
-- Dumped by pg_dump version 17.10

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET transaction_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Data for Name: ai_credit_plan; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210001, 'LITE', 'SUBSCRIBE', '轻量版 · 季度', 199.00, 2000, 400, 5, 12, '适合小团队：每周 2,000 积分（约 1,500 轮对话），5 小时内最多用 400', '0', '2026-10-14 02:16:47.260208', 50, NULL, 50);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210002, 'PRO', 'SUBSCRIBE', '专业版 · 季度', 899.00, 9000, 1800, 5, 12, '部门主力档：每周 9,000 积分（约 6,900 轮对话），每人每天联网搜索 150 次', '0', '2026-10-14 02:16:47.260208', 150, NULL, 225);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210003, 'MAX', 'SUBSCRIBE', '旗舰版 · 季度', 3599.00, 36000, 7200, 5, 12, '全组织规模：每周 36,000 积分（约 27,700 轮对话），每人每天联网搜索 400 次', '0', '2026-10-14 02:16:47.260208', 400, NULL, 900);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210004, 'BOOST99', 'BOOST', '加油包 5000 积分', 50.00, 5000, 0, 5, 0, '一次性 5,000 积分，周池用尽时顶上，不受 5 小时窗口限制', '0', '2026-10-14 02:16:47.260208', 0, NULL, NULL);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210005, 'BOOST24', 'BOOST', '加油包 2000 积分', 24.00, 2000, 0, 5, 0, '1.2 倍价：一次性 2,000 积分，不受 5 小时窗口限制', '1', '2026-12-30 00:00:00', 0, NULL, NULL);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210006, 'BOOST60', 'BOOST', '加油包 5000 积分', 60.00, 5000, 0, 5, 0, '1.2 倍价：一次性 5,000 积分，不受 5 小时窗口限制', '1', '2026-12-30 00:00:00', 0, NULL, NULL);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210007, 'BOOST144', 'BOOST', '加油包 12000 积分', 144.00, 12000, 0, 5, 0, '1.2 倍价：一次性 12,000 积分，不受 5 小时窗口限制', '1', '2026-12-30 00:00:00', 0, NULL, NULL);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210101, 'LITE4', 'SUBSCRIBE', '轻量版 · 4 周', 40.00, 1000, 200, 5, 4, '4 周套餐：每周 1,000 积分（共 4,000），5 小时内最多用 200', '1', '2026-12-31 00:00:00', 50, 4000, 50);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210102, 'PRO4', 'SUBSCRIBE', '标准版 · 4 周', 200.00, 5000, 1000, 5, 4, '4 周套餐：每周 5,000 积分（共 20,000），5 小时内最多用 1,000，每人每天联网搜索 150 次', '1', '2026-12-31 00:00:00', 150, 20000, 225);
INSERT INTO public.ai_credit_plan (id, plan_code, kind, plan_name, price_yuan, weekly_credits, window_credits, window_hours, duration_weeks, description, enabled, create_time, websearch_limit_per_user_daily, total_credits, suggested_daily_credit_per_user) VALUES (210103, 'MAX4', 'SUBSCRIBE', '旗舰版 · 4 周', 680.00, 17000, 3400, 5, 4, '4 周套餐：每周 17,000 积分（共 68,000），5 小时内最多用 3,400，每人每天联网搜索 400 次', '1', '2026-12-31 00:00:00', 400, 68000, 900);


--
-- Data for Name: ai_doc_domain; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (1, '000000', 'api-docs.deepseek.com', 'DEEPSEEK', 'DeepSeek API文档', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (2, '000000', 'platform.deepseek.com', 'DEEPSEEK', 'DeepSeek 平台', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (3, '000000', 'www.deepseek.com', 'DEEPSEEK', 'DeepSeek 官网', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (4, '000000', 'help.aliyun.com', 'QWEN', '阿里云帮助中心', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (5, '000000', 'dashscope.aliyuncs.com', 'QWEN', 'DashScope', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (6, '000000', 'open.bigmodel.cn', 'ZHIPU', '智谱开放平台', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (7, '000000', 'docs.z.ai', 'ZHIPU', 'Z.AI文档', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (8, '000000', 'platform.moonshot.cn', 'KIMI', 'Kimi平台', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9, '000000', 'cloud.baidu.com', 'BAIDU_QIANFAN', '百度云', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (10, '000000', 'qianfan.baidubce.com', 'BAIDU_QIANFAN', '千帆平台', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (11, '000000', 'cloud.tencent.com', 'TENCENT_HUNYUAN', '腾讯云', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (12, '000000', 'www.xfyun.cn', 'XFYUN_SPARK', '讯飞开放平台', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (13, '000000', 'platform.minimax.io', 'MINIMAX', 'MiniMax平台', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (2110200000000000001, '000000', 'api.minimax.cn', 'MINIMAX', 'MiniMax 国内站 API', '1', 103, 1, '2026-10-20 12:00:00', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (2110200000000000002, '000000', 'platform.minimax.cn', 'MINIMAX', 'MiniMax 国内站开放平台', '1', 103, 1, '2026-10-20 12:00:00', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (14, '000000', 'docs.siliconflow.cn', 'SILICONFLOW', '硅基流动文档', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (15, '000000', 'siliconflow.cn', 'SILICONFLOW', '硅基流动', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (16, '000000', 'platform.openai.com', 'OPENAI', 'OpenAI平台', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (17, '000000', 'help.openai.com', 'OPENAI', 'OpenAI帮助', '1', 103, 1, '2026-07-09 14:50:05.003831', NULL, NULL, '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (2087081988600168450, '000000', 'llmapiprices.xyz', 'CUSTOM', NULL, '1', 100, 1, '2026-08-11 03:41:36.86', 1, '2026-08-11 03:41:36.86', '0');
INSERT INTO public.ai_doc_domain (domain_id, tenant_id, domain, provider, remark, enabled, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (2109545690796408833, '000000', 'openrouter.ai', 'CUSTOM', '', '1', 100, 1, '2026-10-12 15:24:20.82', 1, '2026-10-12 15:24:20.82', '0');


--
-- Data for Name: ai_model_capability; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000123, '000000', 'MINIMAX', '^MiniMax-M2.*$', 'NONE', '[]', '{}', 204800, 'SEED', 20, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, NULL, '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000101, '000000', 'DEEPSEEK', '^deepseek-v4.*$', 'TIERS', '["disabled","low","high","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}', 1000000, 'SEED', 10, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000111, '000000', 'ZHIPU', '^glm-5\.3.*$', 'TIERS', '["low","high","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', 1000000, 'SEED', 10, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000112, '000000', 'BIGMODEL', '^glm-5\.3.*$', 'TIERS', '["low","high","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', 1000000, 'SEED', 10, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000113, '000000', 'ZHIPU', '^glm-5\.2.*$', 'TIERS', '["disabled","high","max"]', '{"FAST":"disabled","BALANCED":"high","DEEP":"max"}', 1000000, 'SEED', 11, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000121, '000000', 'MINIMAX', '^MiniMax-M3\.1-Flash.*$', 'TIERS', '["low","medium","high","xhigh","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', '{"thinking": {"type": "adaptive"}, "output_config": {"effort": reasoningLevel}}', 1000000, 'SEED', 5, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000122, '000000', 'MINIMAX', '^MiniMax-M3.*$', 'SWITCH', '["adaptive","disabled"]', '{"FAST":"disabled","BALANCED":"adaptive","DEEP":"adaptive"}', 1000000, 'SEED', 10, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026101200000000161, '000000', 'OPENROUTER', '^deepseek/.*$', 'TIERS', '["disabled","low","high","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', 'reasoningLevel == "disabled" ? {"reasoning":{"enabled":false}} : {"reasoning":{"effort":reasoningLevel}}', 1000000, 'SEED', 10, NULL, NULL, '2026-10-13 00:22:12.971221', NULL, NULL, '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000132, '000000', 'LONGCAT', '^LongCat-.*$', 'SWITCH', '["enabled","disabled"]', '{"FAST":"disabled","BALANCED":"enabled","DEEP":"enabled"}', NULL, 'SEED', 10, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000141, '000000', 'QWEN', '^qwen3\.7.*$', 'SWITCH', '["enabled","disabled"]', '{"FAST":"disabled","BALANCED":"enabled","DEEP":"enabled"}', '{"enable_thinking": reasoningLevel == "enabled"}', 1000000, 'SEED', 10, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2109823771721400321, '000000', 'OPENROUTER', '^\Qopenrouter/free\E$', 'TIERS', '["low","high","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', 200000, 'MANUAL', 1, NULL, NULL, '2026-10-13 09:48:41.021016', NULL, NULL, '0', 8192, true, true, true);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2109890917138755586, '000000', 'OPENROUTER', '^\Qnvidia/nemotron-3-ultra-550b-a55b:free\E$', 'TIERS', '["low","high","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', 200000, 'MANUAL', 1, NULL, NULL, '2026-10-13 14:15:29.788585', NULL, NULL, '0', 8192, true, true, true);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000114, '000000', 'ZHIPU', '^glm-.*$', 'SWITCH', '["enabled","disabled"]', '{"DEEP": "enabled", "BALANCED": "enabled"}', 200000, 'SEED', 30, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-09 10:39:35.607897', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000102, '000000', 'DEEPSEEK', '^deepseek.*$', 'TIERS', '["disabled","low","high","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}', 128000, 'SEED', 20, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-12 01:37:39.359265', '0', 8192, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000142, '000000', 'QWEN', '^qwen.*$', 'SWITCH', '["enabled","disabled"]', '{"FAST":"disabled","BALANCED":"enabled","DEEP":"enabled"}', '{"enable_thinking": reasoningLevel == "enabled"}', 131072, 'SEED', 30, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-12 01:37:42.426062', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000131, '000000', 'OPENCODE', '^longcat-.*$', 'SWITCH', '["enabled","disabled"]', '{"FAST":"disabled","BALANCED":"enabled","DEEP":"enabled"}', 200000, 'SEED', 10, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-12 01:37:47.009165', '0', NULL, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026100900000000199, '000000', '*', '.*', 'SWITCH', '["enabled","disabled"]', '{"FAST":"disabled","BALANCED":"enabled","DEEP":"enabled"}', 200000, 'SEED', 999, NULL, NULL, '2026-10-09 10:25:19.107113', NULL, '2026-10-12 01:37:50.868165', '0', 8192, false, false, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026101200000000151, '000000', 'STEPFUN', '^step-5.*$', 'TIERS', '["low","medium","high"]', '{"FAST":"low","BALANCED":"medium","DEEP":"high"}', '{"output_config": {"effort": reasoningLevel}}', 1000000, 'SEED', 10, NULL, NULL, '2026-10-12 01:37:57.345554', NULL, NULL, '0', 65536, true, true, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026101200000000152, '000000', 'OPENCODE', '^step-5.*$', 'TIERS', '["low","medium","high"]', '{"FAST":"low","BALANCED":"medium","DEEP":"high"}', '{"output_config": {"effort": reasoningLevel}}', 1000000, 'SEED', 20, NULL, NULL, '2026-10-12 01:37:57.345554', NULL, NULL, '0', 65536, true, true, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2109486268397166593, '000000', 'OPENCODE', '^\Qstep-5-preview-free\E$', 'TIERS', '["low","medium","high"]', '{"FAST":"low","BALANCED":"medium","DEEP":"high"}', 200000, 'MANUAL', 1, NULL, NULL, '2026-10-12 11:27:33.669238', NULL, NULL, '0', NULL, true, true, false);
INSERT INTO public.ai_model_capability (id, tenant_id, provider, model_pattern, tier_kind, tier_values, semantic_map, option_map, context_window, source, rule_order, create_dept, create_by, create_time, update_by, update_time, del_flag, max_output_tokens, supports_image, supports_video, supports_audio) VALUES (2026101200000000153, '000000', 'OPENCODE', '^deepseek-v4.*$', 'TIERS', '["disabled","low","high","max"]', '{"FAST":"low","BALANCED":"high","DEEP":"max"}', 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}', 1000000, 'SEED', 10, NULL, NULL, '2026-10-12 13:46:23.908698', NULL, NULL, '0', NULL, false, false, false);


--
-- Data for Name: ai_model_health; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823221503770625, '000000', 2108148310410838017, 'OPENCODE', 'longcat-2.5-preview-free', 'FAIL', 7976, 'AI调用失败: I/O error on POST request for "https://opencode.ai/zen/go/v1/chat/completions": null', 1, '2026-10-18 04:24:36.893', '2026-10-16 04:00:47.87');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823165090381825, '000000', 2109823305348349954, 'OPENROUTER', 'openrouter/free', 'FAIL', 2704, 'AI调用失败: URI with undefined scheme', 1, '2026-10-18 04:24:36.961', '2026-10-16 04:00:34.414');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2111559881094967297, '000000', 2109823208640282625, 'OPENROUTER', 'poolside/laguna-s-2.1:free', 'FAIL', NULL, 'AI调用失败: I/O error on POST request for "https://openrouter.ai/api/v1/chat/completions": null', 1, '2026-10-18 04:48:01.205', '2026-10-18 04:48:01.205');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823180261179394, '000000', 2109823146493280258, 'OPENROUTER', 'nvidia/nemotron-3-ultra-550b-a55b:free', 'FAIL', 2180, 'AI调用失败: I/O error on POST request for "https://openrouter.ai/api/v1/chat/completions": null', 2, '2026-10-18 05:11:06.493', '2026-10-16 04:00:38.03');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823185550196738, '000000', 2109802961401085954, 'OPENROUTER', 'stepfun/step-5-preview', 'FAIL', 1219, 'AI调用失败: URI with undefined scheme', 2, '2026-10-18 05:11:06.543', '2026-10-16 04:00:39.291');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823038812471298, '000000', 2109223756661567489, 'OPENCODE', 'step-5-preview-free', 'FAIL', 4242, 'AI调用失败: I/O error on POST request for "https://opencode.ai/zen/go/v1/chat/completions": null', 2, '2026-10-18 05:35:00.587', '2026-10-16 04:00:04.317');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823231767232514, '000000', 2109278137528389633, 'OPENCODE', 'deepseek-v4.1-flash', 'FAIL', 2122, 'AI调用失败: I/O error on POST request for "https://opencode.ai/zen/go/v1/chat/completions": null', 1, '2026-10-18 06:00:54.634', '2026-10-16 04:00:50.32');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823248066297858, '000000', 2110626398763782146, 'DEEPSEEK', 'deepseek-v4-pro', 'FAIL', 1150, 'AI调用失败: I/O error on POST request for "https://api.deepseek.com/v1/chat/completions": null', 1, '2026-10-18 06:24:56.859', '2026-10-16 04:00:54.195');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823236238360577, '000000', 9100000000002, 'DEEPSEEK', 'deepseek-v4-flash', 'FAIL', 828, 'AI调用失败: I/O error on POST request for "https://api.deepseek.com/v1/chat/completions": null', 1, '2026-10-18 06:48:40.079', '2026-10-16 04:00:51.377');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823257578979329, '000000', 2075111329619795970, 'QWEN', 'qwen3.7-max-2026-06-08', 'FAIL', 1679, 'AI调用失败: I/O error on POST request for "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions": null', 1, '2026-10-18 07:12:23.325', '2026-10-16 04:00:56.474');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2110823249077125121, '000000', 2083427318270844929, 'SILICONFLOW', 'Qwen/Qwen3-Embedding-8B', 'FAIL', NULL, 'AI调用失败: I/O error on POST request for "https://api.siliconflow.cn/v1/chat/completions": null', 3, '2026-10-18 07:36:06.562', '2026-10-16 04:00:54.441');
INSERT INTO public.ai_model_health (id, tenant_id, config_id, provider, model_name, status, latency_ms, detail, fail_streak, check_time, create_time) VALUES (2111608344184729601, '000000', 2111479981323431938, 'OPENCODE', 'beam-free', 'FAIL', NULL, 'AI调用失败: I/O error on POST request for "https://opencode.ai/zen/go/v1/chat/completions": null', 1, '2026-10-18 08:00:35.71', '2026-10-18 08:00:35.71');


--
-- Data for Name: ai_model_price; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (900000000000003004, '000000', 'KIMI', 'kimi-k2-0711-preview', 'USD', 0.150000, 0.000000, 2.500000, 'https://platform.kimi.com/docs/pricing/chat', '1', 'Kimi API pricing seed; editable', NULL, NULL, '2026-07-09 09:10:56.299935', NULL, '2026-07-09 09:10:56.299935', '0', NULL, 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (900000000000003001, '000000', 'OPENAI', 'gpt-4.1-mini', 'USD', 0.400000, 0.100000, 1.600000, 'https://openai.com/api/pricing/', '1', 'OpenAI API pricing seed; editable', NULL, NULL, '2026-07-09 09:10:56.299935', NULL, '2026-07-09 09:10:56.299935', '0', NULL, 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (900000000000003003, '000000', 'QWEN', 'qwen-plus', 'USD', 0.400000, 0.000000, 1.200000, 'https://www.alibabacloud.com/help/en/model-studio/model-pricing', '1', 'Alibaba Cloud Model Studio pricing seed; editable', NULL, NULL, '2026-07-09 09:10:56.299935', NULL, '2026-07-09 09:10:56.299935', '0', NULL, 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (900000000000003105, '000000', 'MINIMAX', 'MiniMax-M3.1-Flash', 'CNY', 1.000000, 0.100000, 4.000000, 'https://platform.minimax.cn/docs/guides/pricing', '1', 'MiniMax 国内站定价种子；人民币计价是硬约束——计费链 CNY 闸会过滤非 CNY 行', NULL, NULL, '2026-10-20 12:00:00', NULL, NULL, '0', NULL, 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (900000000000003005, '000000', 'ZHIPU', 'glm-4.5-flash', 'USD', 0.000000, 0.000000, 0.000000, 'https://docs.z.ai/guides/overview/pricing', '1', 'Z.AI pricing seed; editable', NULL, NULL, '2026-07-09 09:10:56.299935', NULL, '2026-07-09 09:10:56.299935', '0', NULL, 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2105000000000000101, '000000', 'DEEPSEEK', 'deepseek-v4-flash', 'CNY', 2.000000, 0.040000, 8.000000, 'https://api-docs.deepseek.com/zh-cn/quick_start/pricing', '1', '官方人民币峰段价(闲时减半未细分)', NULL, 1, '2026-10-04 21:16:43.673871', NULL, '2026-10-05 07:13:43.652835', '0', 'CN', 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, '2026-10-05 07:13:43.652835');
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2075051790375641090, '000000', 'DEEPSEEK', 'deepseek-v4-pro', 'CNY', 9.000000, 0.300000, 27.000000, 'https://api-docs.deepseek.com/zh-cn/quick_start/pricing', '1', '官方人民币峰段价(闲时减半未细分); 当前无租户配置此模型', 100, 1, '2026-07-08 22:57:54.089', 1, '2026-10-05 07:13:51.099076', '0', NULL, 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, '2026-10-05 07:13:51.099076');
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (9199200000000001, '000000', 'SILICONFLOW', 'Qwen/Qwen3-Embedding-8B', 'CNY', 0.500000, 0.500000, 0.000000, NULL, '1', '嵌入模型人民币价格行（硅基流动官方价）', NULL, NULL, '2026-10-09 02:12:58.549806', NULL, '2026-10-09 02:12:58.549806', '0', NULL, NULL, NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2105000000000000111, '000000', 'OPENROUTER', 'deepseek/deepseek-flash-latest', 'CNY', 0.240000, 0.060000, 0.960000, NULL, '1', 'OpenRouter 官方 USD 0.033/0.133 每百万token×7.2 折算（cache 读 0.008），账单实扣以美元为准', NULL, NULL, '2026-10-13 00:22:18.164282', NULL, '2026-10-13 00:22:18.164282', '0', NULL, NULL, NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2105000000000000112, '000000', 'OPENCODE', 'longcat-2.5-preview-free', 'CNY', 0.000000, 0.000000, 0.000000, NULL, '1', 'OpenCode Go 月订阅网关限免模型，按 0 元入账（计费 0 元实证）', NULL, NULL, '2026-10-13 00:22:18.164282', NULL, '2026-10-13 00:22:18.164282', '0', NULL, NULL, NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2105000000000000113, '000000', 'OPENCODE', 'step-5-preview-free', 'CNY', 0.000000, 0.000000, 0.000000, NULL, '1', 'OpenCode Go 月订阅网关限免模型，按 0 元入账（计费 0 元实证）', NULL, NULL, '2026-10-13 00:22:18.164282', NULL, '2026-10-13 00:22:18.164282', '0', NULL, NULL, NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2105000000000000114, '000000', 'OPENCODE', 'deepseek-v4.1-flash', 'CNY', 0.000000, 0.000000, 0.000000, NULL, '1', 'OpenCode Go 月订阅网关转发模型，按 0 元入账（计费 0 元实证）', NULL, NULL, '2026-10-13 00:22:18.164282', NULL, '2026-10-13 00:22:18.164282', '0', NULL, NULL, NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2105000000000000116, '000000', 'OPENROUTER', 'nvidia/nemotron-3-ultra-550b-a55b:free', 'CNY', 0.000000, 0.000000, 0.000000, NULL, '1', 'OpenRouter :free 系列官方 0 价，0 元入账', NULL, NULL, '2026-10-13 13:04:00.284253', NULL, '2026-10-13 13:04:00.284253', '0', NULL, NULL, NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2105000000000000117, '000000', 'OPENROUTER', 'poolside/laguna-s-2.1:free', 'CNY', 0.000000, 0.000000, 0.000000, NULL, '1', 'OpenRouter :free 系列官方 0 价，0 元入账', NULL, NULL, '2026-10-13 13:04:00.284253', NULL, '2026-10-13 13:04:00.284253', '0', NULL, NULL, NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (2105000000000000115, '000000', 'OPENROUTER', 'openrouter/free', 'CNY', 0.000000, 0.000000, 0.000000, NULL, '1', 'OpenRouter 官方免费自动路由模型，官方 token 0 价；该 config 行现为 OFFICIAL_PLUS_FEE+0.01/次服务费，实际扣费以 config 行为准', NULL, NULL, '2026-10-13 13:04:00.284253', NULL, '2026-10-13 13:04:00.284253', '0', NULL, NULL, NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);
INSERT INTO public.ai_model_price (price_id, tenant_id, provider, model_name, currency, input_price_per_million, cached_input_price_per_million, output_price_per_million, source_url, enabled, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, pricing_region, pricing_tier_code, input_token_min, input_token_max, billing_formula, pricing_schema_json, source_updated_at) VALUES (900000000000003002, '000000', 'DEEPSEEK', 'deepseek-chat', 'CNY', 0.270000, 0.070000, 1.100000, 'https://api-docs.deepseek.com/quick_start/pricing', '1', 'DeepSeek API pricing seed; editable', NULL, NULL, '2026-07-09 09:10:56', 1, '2026-10-15 22:11:06.76', '0', NULL, 'DEFAULT', NULL, NULL, 'INPUT_OUTPUT_PER_MILLION', NULL, NULL);


--
-- Data for Name: assistant_config; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.assistant_config (tenant_id, enabled, daily_round_limit_per_user, daily_budget_amount, memory_enabled, compaction_trigger_tokens, create_dept, create_by, create_time, update_by, update_time, websearch_limit_per_user, digest_enabled) VALUES ('000000', '1', 50, 50.0000, '0', 60000, NULL, NULL, '2026-10-05 07:35:41.721462', NULL, '2026-10-17 01:36:35.39244', 20, '1');


--
-- Data for Name: file_review_config; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.file_review_config (config_id, tenant_id, enabled, categories, create_dept, create_by, create_time, update_by, update_time, guard_mode, guard_whitelist, guard_deep_scan_max_mb) VALUES (2100789107031592961, '000000', '1', 'DOCUMENT,IMAGE', NULL, 1, '2026-09-18 11:28:23.2163', 1, '2026-09-18 13:22:51.51228', 'OBSERVE', '', 50);


--
-- Data for Name: risk_rule; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.risk_rule (rule_id, tenant_id, event_type, weight, enabled, threshold_l1, threshold_l2, threshold_l3, threshold_l4, window_minutes, description, create_by, create_time, update_by, update_time, create_dept, rule_scope) VALUES (9500000000008, '000000', 'FILE_REJECTED', 3, '1', 20, 40, 60, 80, 1440, '文件审核中心驳回上传文件', NULL, '2026-09-22 20:47:58.900669', NULL, NULL, NULL, 'EVENT');
INSERT INTO public.risk_rule (rule_id, tenant_id, event_type, weight, enabled, threshold_l1, threshold_l2, threshold_l3, threshold_l4, window_minutes, description, create_by, create_time, update_by, update_time, create_dept, rule_scope) VALUES (9500000000002, '000000', 'REPORTED', 5, '1', 20, 40, 60, 80, 1440, '被用户举报成立', NULL, '2026-07-06 20:20:42.758416', NULL, NULL, NULL, 'EVENT');
INSERT INTO public.risk_rule (rule_id, tenant_id, event_type, weight, enabled, threshold_l1, threshold_l2, threshold_l3, threshold_l4, window_minutes, description, create_by, create_time, update_by, update_time, create_dept, rule_scope) VALUES (9500000000003, '000000', 'LOGIN_FAIL', 3, '1', 20, 40, 60, 80, 60, '登录失败(含爆破尝试)', NULL, '2026-07-06 20:20:42.766435', NULL, NULL, NULL, 'EVENT');
INSERT INTO public.risk_rule (rule_id, tenant_id, event_type, weight, enabled, threshold_l1, threshold_l2, threshold_l3, threshold_l4, window_minutes, description, create_by, create_time, update_by, update_time, create_dept, rule_scope) VALUES (9500000000004, '000000', 'HIGH_FREQ_API', 4, '1', 20, 40, 60, 80, 5, '单 IP 高频接口访问(>100次/分钟)', NULL, '2026-07-06 20:20:42.776536', NULL, NULL, NULL, 'EVENT');
INSERT INTO public.risk_rule (rule_id, tenant_id, event_type, weight, enabled, threshold_l1, threshold_l2, threshold_l3, threshold_l4, window_minutes, description, create_by, create_time, update_by, update_time, create_dept, rule_scope) VALUES (9500000000005, '000000', 'UPLOAD_ABUSE', 6, '1', 20, 40, 60, 80, 60, '异常文件上传(超大/异常 MIME)', NULL, '2026-07-06 20:20:42.783445', NULL, NULL, NULL, 'EVENT');
INSERT INTO public.risk_rule (rule_id, tenant_id, event_type, weight, enabled, threshold_l1, threshold_l2, threshold_l3, threshold_l4, window_minutes, description, create_by, create_time, update_by, update_time, create_dept, rule_scope) VALUES (9500000000006, '000000', 'GLOBAL', 0, '1', 20, 40, 60, 80, 60, '全部事件总分兜底定级', NULL, '2026-07-26 17:46:17.464451', NULL, NULL, NULL, 'GLOBAL');
INSERT INTO public.risk_rule (rule_id, tenant_id, event_type, weight, enabled, threshold_l1, threshold_l2, threshold_l3, threshold_l4, window_minutes, description, create_by, create_time, update_by, update_time, create_dept, rule_scope) VALUES (9500000000001, '000000', 'SENSITIVE_WORD', 2, '1', 20, 40, 60, 80, 60, '聊天敏感词命中', NULL, '2026-07-06 20:20:42.750425', NULL, NULL, NULL, 'EVENT');
INSERT INTO public.risk_rule (rule_id, tenant_id, event_type, weight, enabled, threshold_l1, threshold_l2, threshold_l3, threshold_l4, window_minutes, description, create_by, create_time, update_by, update_time, create_dept, rule_scope) VALUES (9500000000007, '000000', 'TASK_CONTENT_RISK', 5, '1', 20, 40, 60, 80, 1440, '任务填写内容命中词库', NULL, '2026-09-22 20:47:49.992269', NULL, NULL, NULL, 'EVENT');


--
-- Data for Name: sensitive_word; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sensitive_word (word_id, tenant_id, word_text, category, action, enabled, builtin, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, scene) VALUES (2074080062421913601, '000000', '内卷', 'GENERAL', 'MASK', '1', '0', '通用词条', 100, 1, '2026-07-06 06:36:36.082', 1, '2026-07-06 06:36:36.082', '0', 'CHAT');
INSERT INTO public.sensitive_word (word_id, tenant_id, word_text, category, action, enabled, builtin, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, scene) VALUES (1910000000601, '000000', '傻逼', 'ABUSE', 'MASK', '1', '1', '聊天默认替换词', 103, 1, '2026-07-06 18:29:56.575817', 1, '2026-09-23 11:37:02.202', '0', 'CHAT,FORM,FILE');
INSERT INTO public.sensitive_word (word_id, tenant_id, word_text, category, action, enabled, builtin, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, scene) VALUES (1910000000701, '000000', '刷单返利', 'GENERAL', 'BLOCK', '1', '0', '营销诈骗类拦截', 103, 1, now(), NULL, NULL, '0', 'CHAT,FORM,FILE');
INSERT INTO public.sensitive_word (word_id, tenant_id, word_text, category, action, enabled, builtin, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, scene) VALUES (1910000000702, '000000', '私下转账', 'GENERAL', 'REVIEW', '1', '0', '命中转人工复核', 103, 1, now(), NULL, NULL, '0', 'CHAT,FORM');
INSERT INTO public.sensitive_word (word_id, tenant_id, word_text, category, action, enabled, builtin, remark, create_dept, create_by, create_time, update_by, update_time, del_flag, scene) VALUES (1910000000703, '000000', '竞对挖人', 'GENERAL', 'MASK', '1', '0', '命中打码', 103, 1, now(), NULL, NULL, '0', 'CHAT');


--
-- Data for Name: service_charge_rule; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.service_charge_rule (rule_id, tenant_id, service_code, service_name, charge_mode, fallback_policy, wallet_scope, fixed_amount, low_balance_threshold, enabled, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (900000000000003001, '000000', 'AI_PROFILE_SCORE', 'AI画像评分', 'AI_USAGE_COST', 'ALGORITHM_FALLBACK', 'MAIN', NULL, 1.0000, '1', 10, '余额不足时回退算法评分', 103, 1, '2026-07-09 11:53:24.709937', NULL, NULL, '0');
INSERT INTO public.service_charge_rule (rule_id, tenant_id, service_code, service_name, charge_mode, fallback_policy, wallet_scope, fixed_amount, low_balance_threshold, enabled, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (900000000000003002, '000000', 'AI_SCORE_ENHANCE', 'AI评分增强', 'AI_USAGE_COST', 'ALGORITHM_FALLBACK', 'MAIN', NULL, 1.0000, '1', 20, '余额不足时保留当前算法分', 103, 1, '2026-07-09 11:53:24.709937', NULL, NULL, '0');
INSERT INTO public.service_charge_rule (rule_id, tenant_id, service_code, service_name, charge_mode, fallback_policy, wallet_scope, fixed_amount, low_balance_threshold, enabled, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (900000000000003003, '000000', 'AI_PROFILE_DIAGNOSE', 'AI画像诊断', 'AI_USAGE_COST', 'BLOCK', 'MAIN', NULL, 1.0000, '1', 30, '余额不足时阻塞并提示充值', 103, 1, '2026-07-09 11:53:24.709937', NULL, NULL, '0');
INSERT INTO public.service_charge_rule (rule_id, tenant_id, service_code, service_name, charge_mode, fallback_policy, wallet_scope, fixed_amount, low_balance_threshold, enabled, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (900000000000003004, '000000', 'AI_FIELD_GENERATE', 'AI字段生成', 'AI_USAGE_COST', 'BLOCK', 'MAIN', NULL, 1.0000, '1', 40, '余额不足时阻塞生成', 103, 1, '2026-07-09 11:53:24.709937', NULL, NULL, '0');
INSERT INTO public.service_charge_rule (rule_id, tenant_id, service_code, service_name, charge_mode, fallback_policy, wallet_scope, fixed_amount, low_balance_threshold, enabled, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (8889000000000001, '000000', 'AI_PROFILE_EMBEDDING', '用户画像向量化(Phase4相似检索)', 'AI_USAGE_COST', 'ALGORITHM_FALLBACK', 'MAIN', NULL, 1.0000, '1', 60, '硅基流动 Qwen3-Embedding-8B, ¥0.00028/K Tokens', NULL, NULL, '2026-08-01 13:33:38.678417', NULL, NULL, '0');
INSERT INTO public.service_charge_rule (rule_id, tenant_id, service_code, service_name, charge_mode, fallback_policy, wallet_scope, fixed_amount, low_balance_threshold, enabled, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (8889000000000002, '000000', 'AI_SCORE_RULE_RECOMMEND', '评分规则AI推荐', 'AI_USAGE_COST', 'ALGORITHM_FALLBACK', 'MAIN', NULL, 1.0000, '1', 50, '补既有缺口: SCORE_RULE_RECOMMEND caller 映射', NULL, NULL, '2026-08-01 13:33:38.678417', NULL, NULL, '0');


--
-- Data for Name: tenant_billing_mode; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.tenant_billing_mode (tenant_id, consume_mode, update_by, update_time) VALUES ('000000', 'CREDIT', 1, '2026-10-15 08:25:08.139');


--
-- Data for Name: profile_score_dimension; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.profile_score_dimension (dimension_id, tenant_id, dim_code, dim_name, source, calc_mode, calc_config, score_max, enabled, builtin, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9601, '000000', 'completion', '完成率', 'dcs', 'EVENT_AGG', '{"score": {"hi": 1, "lo": 0, "type": "linear", "direction": "higher"}, "metric": {"operator": "RATE", "numerator": {"eventType": "data.audit_passed"}, "denominator": {"eventType": "task.published"}}, "window": {"type": "all"}, "missing": "neutral"}', 100.00, '1', '1', 1, '通过率≈完成率（对应旧指标口径）', NULL, NULL, '2026-10-18 17:47:16.857619', NULL, NULL, '0');
INSERT INTO public.profile_score_dimension (dimension_id, tenant_id, dim_code, dim_name, source, calc_mode, calc_config, score_max, enabled, builtin, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9602, '000000', 'response', '响应时效', 'dcs', 'EVENT_AGG', '{"score": {"hi": 72, "lo": 0, "type": "linear", "direction": "lower"}, "metric": {"prop": "responseHours", "target": {"eventType": "data.submitted"}, "operator": "AVG"}, "window": {"type": "all"}, "missing": "neutral"}', 100.00, '1', '1', 2, '平均响应小时数反向（对应旧指标口径）', NULL, NULL, '2026-10-18 17:47:16.857619', NULL, NULL, '0');
INSERT INTO public.profile_score_dimension (dimension_id, tenant_id, dim_code, dim_name, source, calc_mode, calc_config, score_max, enabled, builtin, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9603, '000000', 'quality', '填报质量', 'dcs', 'EVENT_AGG', '{"score": {"hi": 0.5, "lo": 0, "type": "linear", "direction": "lower"}, "metric": {"operator": "RATE", "numerator": {"eventType": "data.audit_rejected"}, "denominator": {"eventType": "data.submitted"}}, "window": {"type": "all"}, "missing": "neutral"}', 100.00, '1', '1', 3, '退回率反向（对应旧指标口径）', NULL, NULL, '2026-10-18 17:47:16.857619', NULL, NULL, '0');
INSERT INTO public.profile_score_dimension (dimension_id, tenant_id, dim_code, dim_name, source, calc_mode, calc_config, score_max, enabled, builtin, sort_order, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9604, '000000', 'negative', '负面指标', 'dcs', 'EVENT_AGG', '{"score": {"type": "bucket", "buckets": [{"lte": 0, "score": 100}, {"lte": 2, "score": 70}, {"lte": 5, "score": 40}, {"score": 0}]}, "metric": {"target": {"eventType": "data.audit_rejected"}, "operator": "COUNT"}, "window": {"days": 30, "type": "rolling"}, "missing": "neutral"}', 100.00, '1', '1', 4, '近30天退回次数分档（对应旧指标口径）', NULL, NULL, '2026-10-18 17:47:16.857619', NULL, NULL, '0');


--
-- Data for Name: profile_score_rule; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.profile_score_rule (rule_id, tenant_id, source, rule_version, rule_name, status, weights, remark, enabled, revision, create_dept, create_by, create_time, published_at, update_by, update_time, del_flag) VALUES (9600, '000000', 'dcs', 'v1-builtin', '内置权重', 'PUBLISHED', '{"quality": 0.25, "negative": 0.15, "response": 0.25, "completion": 0.35}', '内置四维权重，发布后不可原地修改', '1', 0, NULL, NULL, '2026-10-18 17:47:16.867569', '2026-10-18 17:47:16.867569', NULL, NULL, '0');

--
-- Data for Name: profile_score_model; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.profile_score_model (model_id, tenant_id, source, model_code, model_name, model_type, model_version, config, score_max, enabled, builtin, remark, revision, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9700, '000000', 'dcs', 'rfm-default', 'RFM 分层', 'RFM', 'v1', '{"preset":"RFM","dimensions":[{"code":"R","name":"最近活跃","weight":1,"calc":{"type":"RECENCY_DAYS","eventTypes":[]},"bins":{"method":"percentile","direction":"lower","quantiles":[0.2,0.4,0.6,0.8],"scores":[1,2,3,4,5],"missingScore":1}},{"code":"F","name":"互动频次","weight":1,"calc":{"type":"COUNT","eventTypes":[]},"bins":{"method":"percentile","direction":"higher","quantiles":[0.2,0.4,0.6,0.8],"scores":[1,2,3,4,5],"missingScore":1}},{"code":"M","name":"交付贡献","weight":1,"calc":{"type":"COUNT","eventTypes":["data.audit_passed"]},"bins":{"method":"percentile","direction":"higher","quantiles":[0.2,0.4,0.6,0.8],"scores":[1,2,3,4,5],"missingScore":1}}]}', 100, '1', '1', '内置 RFM 演示模型, 可在工作室复制修改', 0, NULL, 1, '2026-10-19 00:00:00', NULL, NULL, '0');

--
-- Data for Name: profile_engine_config; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.profile_engine_config (config_id, tenant_id, source, auto_recalc, review_enabled, review_threshold, debounce_ms, remark, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9701, '000000', 'dcs', '1', '1', 60, 2000, '默认: 自动重算 + 低分复核', NULL, 1, '2026-10-19 00:00:00', NULL, NULL, '0');

--
-- Data for Name: profile_segment; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.profile_segment (segment_id, tenant_id, source, segment_code, segment_name, segment_type, status, rule_config, description, member_count, builtin, revision, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9710, '000000', 'dcs', 'high_value_active', '高价值活跃', 'DYNAMIC', 'ENABLED', '{"match":"ALL","conditions":[{"field":"totalScore","op":"GTE","value":75}]}', '总分不低于 75 的主体', 0, '1', 0, NULL, 1, '2026-10-19 00:00:00', NULL, NULL, '0');
INSERT INTO public.profile_segment (segment_id, tenant_id, source, segment_code, segment_name, segment_type, status, rule_config, description, member_count, builtin, revision, create_dept, create_by, create_time, update_by, update_time, del_flag) VALUES (9711, '000000', 'dcs', 'low_score_watch', '低分待关注', 'DYNAMIC', 'ENABLED', '{"match":"ALL","conditions":[{"field":"totalScore","op":"LT","value":60}]}', '总分低于 60、需要复核的主体', 0, '1', 0, NULL, 1, '2026-10-19 00:00:00', NULL, NULL, '0');


--
-- Data for Name: sys_client; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sys_client (id, client_id, client_key, client_secret, grant_type, device_type, active_timeout, timeout, status, del_flag, create_dept, create_by, create_time, update_by, update_time) VALUES (1, 'e5cd7e4891bf95d1d19206ce24a7b32e', 'pc', '******', 'password,social', 'pc', 86400, 604800, '0', '0', 103, 1, '2026-05-07 11:04:08.411218', 1, '2026-05-07 11:04:08.411218');
INSERT INTO public.sys_client (id, client_id, client_key, client_secret, grant_type, device_type, active_timeout, timeout, status, del_flag, create_dept, create_by, create_time, update_by, update_time) VALUES (2, '428a8310cd442757ae699df5d894f051', 'app', '******', 'password,sms,social', 'android', 86400, 604800, '0', '0', 103, 1, '2026-05-07 11:04:08.411218', 1, '2026-05-07 11:04:08.411218');


--
-- Data for Name: sys_config; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1, '000000', '主框架页-默认皮肤样式名称', 'sys.index.skinName', 'skin-blue', 'Y', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '蓝色 skin-blue、绿色 skin-green、紫色 skin-purple、红色 skin-red、黄色 skin-yellow');
-- 注：config_value=123456 是账号初始化/重置密码的校验依赖（登录与重置流程读取），保留不改；remark 不再写明文
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2, '000000', '用户管理-账号初始密码', 'sys.user.initPassword', '123456', 'Y', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '初始化密码（默认值，页面不显示明文）');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (3, '000000', '主框架页-侧边栏主题', 'sys.index.sideTheme', 'theme-dark', 'Y', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '深色主题theme-dark，浅色主题theme-light');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (5, '000000', '账号自助-是否开启用户注册功能', 'sys.account.registerUser', 'false', 'Y', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '是否开启注册用户功能（true开启，false关闭）');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11, '000000', 'OSS预览列表资源开关', 'sys.oss.previewListResource', 'true', 'Y', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, 'true:开启, false:关闭');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2077500000000000001, '000000', '催办滚动窗口（小时）', 'urge.window.hours', '2', 'Y', NULL, 1, '2026-07-16 10:55:39.426169', NULL, NULL, '系统默认值；任务级配置可覆盖');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2077500000000000002, '000000', '催办窗口内最大次数', 'urge.max.count', '1', 'Y', NULL, 1, '2026-07-16 10:55:39.433684', NULL, NULL, '系统默认值；任务级配置可覆盖');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2092000000000000001, '000000', '停滞预警阈值（小时）', 'stuck.warn.hours', '72', 'Y', NULL, 1, '2026-09-21 00:08:04.545826', NULL, NULL, '停滞预警阈值默认值（小时）；任务级配置可覆盖');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2092000000000000002, '000000', '停滞预警每人累计上限（0=无限）', 'stuck.remind.max.count', '0', 'Y', NULL, 1, '2026-09-21 00:08:11.658925', NULL, NULL, '停滞预警每人累计上限默认值；0=不限制，任务级配置可覆盖');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2093000000000000030, '000000', '附件对比大小上限（MB）', 'attachment.compare.max-mb', '50', 'Y', NULL, 1, '2026-09-30 19:59:10.674759', 1, '2026-09-30 20:50:34.814', '附件文本对比大小上限（MB，5~50，默认 5）；超过 10MB 的文件走异步队列提取');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2105000000000000111, '000000', '助手租户级并发上限', 'assistant.max-sessions-per-tenant', '20', 'Y', NULL, 1, '2026-10-04 21:16:49.262086', NULL, NULL, '助手租户级并发上限：单个租户在滑动窗口内最多同时活跃的用户数');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2105000000000000112, '000000', '助手全站并发上限', 'assistant.max-sessions-global', '200', 'Y', NULL, 1, '2026-10-04 21:16:53.958221', NULL, NULL, '助手全站并发上限：全站在滑动窗口内最多同时活跃的用户数');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2105000000000000113, '000000', '助手活跃窗口（分钟）', 'assistant.session-window-minutes', '30', 'Y', NULL, 1, '2026-10-04 21:16:58.448336', NULL, NULL, '助手活跃窗口（分钟）：窗口内无操作的用户自动移出统计');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2107488000000000001, '000000', 'AI助手联网搜索Key(博查)', 'assistant.websearch.key', '', 'N', NULL, 1, '2026-10-06 22:52:25', 1, '2026-10-06 23:13:20.693', '博查 Web Search API 的 Bearer Key；留空=联网搜索未启用。改动即时生效');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2111056693614960642, '000000', '画像功能总开关', 'profile.enabled', 'true', 'Y', 100, 1, '2026-10-16 19:28:31.957', 1, '2026-10-16 21:30:47.13', NULL);
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2111056693757566977, '000000', '画像历史保留天数', 'profile.history-retention-days', '730', 'N', 100, 1, '2026-10-16 19:28:31.99', 1, '2026-10-19 00:00:00', '旧展示键；与引擎 profile.event.retention-days 保持一致(730天)');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2111260000000000001, '000000', '积分扣费-平台加价系数', 'ai.credit.platform-factor', '1.0', 'N', NULL, 1, '2026-11-26 09:00:00', NULL, NULL, '扣分 = 一轮成本（元）× 100 × 本系数 × 该模型手工系数。1.0 = 按成本价（老口径）；上调即产生毛利。改这里影响所有租户');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2112170000000000001, '000000', '模型倍率-标准轮成本（元/轮）', 'ai.rate.standard-round-cost', '0.05', 'N', NULL, 1, '2026-12-17 00:00:00', NULL, NULL, '模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计。');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2125500000000000001, '000000', '演示模式开关', 'demo.enabled', 'false', 'N', NULL, 1, '2026-12-25 18:30:00', NULL, NULL, '演示模式总开关：true 开（登录页显示进入演示横条），false 关（隐藏入口、拒绝演示登录）；在系统设置页拨动开关即改此项，不用重启');
INSERT INTO public.sys_config (config_id, tenant_id, config_name, config_key, config_value, config_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2126300000000000001, '000000', '定价中心-默认倍率', 'ai.credit.standard-multiplier', '1.666667', 'N', NULL, 1, '2026-12-30 00:00:00', NULL, NULL, '定价中心默认倍率 K（值必须 ≥1）；生效倍率只取一层（模型覆盖 > 厂商覆盖 > 默认），不相乘');


--
-- Data for Name: sys_dict_data; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1, '000000', 1, '男', '0', 'sys_user_sex', '', '', 'Y', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '性别男');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2, '000000', 2, '女', '1', 'sys_user_sex', '', '', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '性别女');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (3, '000000', 3, '未知', '2', 'sys_user_sex', '', '', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '性别未知');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (4, '000000', 1, '显示', '0', 'sys_show_hide', '', 'primary', 'Y', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '显示菜单');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (5, '000000', 2, '隐藏', '1', 'sys_show_hide', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '隐藏菜单');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (6, '000000', 1, '正常', '0', 'sys_normal_disable', '', 'primary', 'Y', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '正常状态');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (7, '000000', 2, '停用', '1', 'sys_normal_disable', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '停用状态');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12, '000000', 1, '是', 'Y', 'sys_yes_no', '', 'primary', 'Y', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '系统默认是');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (13, '000000', 2, '否', 'N', 'sys_yes_no', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '系统默认否');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (14, '000000', 1, '通知', '1', 'sys_notice_type', '', 'warning', 'Y', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '通知');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (15, '000000', 2, '公告', '2', 'sys_notice_type', '', 'success', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '公告');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (16, '000000', 1, '正常', '0', 'sys_notice_status', '', 'primary', 'Y', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '正常状态');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (17, '000000', 2, '关闭', '1', 'sys_notice_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '关闭状态');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (29, '000000', 99, '其他', '0', 'sys_oper_type', '', 'info', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '其他操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (18, '000000', 1, '新增', '1', 'sys_oper_type', '', 'info', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '新增操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (19, '000000', 2, '修改', '2', 'sys_oper_type', '', 'info', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '修改操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (20, '000000', 3, '删除', '3', 'sys_oper_type', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '删除操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (21, '000000', 4, '授权', '4', 'sys_oper_type', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '授权操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (22, '000000', 5, '导出', '5', 'sys_oper_type', '', 'warning', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '导出操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (23, '000000', 6, '导入', '6', 'sys_oper_type', '', 'warning', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '导入操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (24, '000000', 7, '强退', '7', 'sys_oper_type', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '强退操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (25, '000000', 8, '生成代码', '8', 'sys_oper_type', '', 'warning', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '生成操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (26, '000000', 9, '清空数据', '9', 'sys_oper_type', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '清空操作');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (27, '000000', 1, '成功', '0', 'sys_common_status', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '正常状态');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (28, '000000', 2, '失败', '1', 'sys_common_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '停用状态');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (30, '000000', 0, '密码认证', 'password', 'sys_grant_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '密码认证');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (31, '000000', 0, '短信认证', 'sms', 'sys_grant_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '短信认证');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (32, '000000', 0, '邮件认证', 'email', 'sys_grant_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '邮件认证');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (33, '000000', 0, '小程序认证', 'xcx', 'sys_grant_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '小程序认证');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (34, '000000', 0, '三方登录认证', 'social', 'sys_grant_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '三方登录认证');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (35, '000000', 0, 'PC', 'pc', 'sys_device_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, 'PC');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (36, '000000', 0, '安卓', 'android', 'sys_device_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '安卓');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (37, '000000', 0, 'iOS', 'ios', 'sys_device_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, 'iOS');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (38, '000000', 0, '小程序', 'xcx', 'sys_device_type', '', 'default', 'N', 103, 1, '2026-05-07 11:04:08.411218', NULL, NULL, '小程序');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (39, '000000', 1, '已撤销', 'cancel', 'wf_business_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '已撤销');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (40, '000000', 2, '草稿', 'draft', 'wf_business_status', '', 'info', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '草稿');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (41, '000000', 3, '待审核', 'waiting', 'wf_business_status', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '待审核');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (42, '000000', 4, '已完成', 'finish', 'wf_business_status', '', 'success', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '已完成');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (43, '000000', 5, '已作废', 'invalid', 'wf_business_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '已作废');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (44, '000000', 6, '已退回', 'back', 'wf_business_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '已退回');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (45, '000000', 7, '已终止', 'termination', 'wf_business_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '已终止');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (46, '000000', 1, '自定义表单', 'static', 'wf_form_type', '', 'success', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '自定义表单');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (47, '000000', 2, '动态表单', 'dynamic', 'wf_form_type', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '动态表单');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (48, '000000', 1, '撤销', 'cancel', 'wf_task_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '撤销');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (49, '000000', 2, '通过', 'pass', 'wf_task_status', '', 'success', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '通过');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (50, '000000', 3, '待审核', 'waiting', 'wf_task_status', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '待审核');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (51, '000000', 4, '作废', 'invalid', 'wf_task_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '作废');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (52, '000000', 5, '退回', 'back', 'wf_task_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '退回');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (53, '000000', 6, '终止', 'termination', 'wf_task_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '终止');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (54, '000000', 7, '转办', 'transfer', 'wf_task_status', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '转办');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (55, '000000', 8, '委托', 'depute', 'wf_task_status', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '委托');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (56, '000000', 9, '抄送', 'copy', 'wf_task_status', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '抄送');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (57, '000000', 10, '加签', 'sign', 'wf_task_status', '', 'primary', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '加签');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (58, '000000', 11, '减签', 'sign_off', 'wf_task_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '减签');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (59, '000000', 11, '超时', 'timeout', 'wf_task_status', '', 'danger', 'N', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '超时');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9001, '000000', 1, '草稿', 'DRAFT', 'mission_status', '', 'info', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9011, '000000', 1, '填表类', '1', 'mission_type', '', 'primary', 'N', 103, 1, '2026-06-18 10:10:22.969035', NULL, NULL, '明细预先生成,责任人填自己分到的记录');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9012, '000000', 2, '追加类', '2', 'mission_type', '', 'success', 'N', 103, 1, '2026-06-18 10:10:22.969035', NULL, NULL, '初始无记录,责任人自行追加');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9021, '000000', 1, '任务分派', 'ASSIGN', 'notice_type', '', 'primary', 'N', 103, 1, '2026-06-18 10:10:22.995513', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9022, '000000', 2, '任务转发', 'FORWARD', 'notice_type', '', 'primary', 'N', 103, 1, '2026-06-18 10:10:22.995513', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9023, '000000', 3, '重新分派', 'REASSIGN', 'notice_type', '', 'warning', 'N', 103, 1, '2026-06-18 10:10:22.995513', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9024, '000000', 4, '催办提醒', 'URGE', 'notice_type', '', 'warning', 'N', 103, 1, '2026-06-18 10:10:22.995513', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9025, '000000', 5, '提交待审', 'SUBMIT', 'notice_type', '', 'success', 'N', 103, 1, '2026-06-18 10:10:22.995513', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9026, '000000', 6, '审核通过', 'AUDIT_PASS', 'notice_type', '', 'success', 'N', 103, 1, '2026-06-18 10:10:22.995513', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9027, '000000', 7, '审核退回', 'AUDIT_REJECT', 'notice_type', '', 'danger', 'N', 103, 1, '2026-06-18 10:10:22.995513', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9028, '000000', 8, '截止提醒', 'DEADLINE', 'notice_type', '', 'info', 'N', 103, 1, '2026-06-18 10:10:22.995513', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9029, '000000', 9, '任务撤回', 'REVOKE', 'notice_type', '', 'info', 'N', 103, 1, '2026-06-23 07:44:35.80746', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9040, '000000', 1, '行政', 'ADMIN', 'template_category', NULL, 'success', 'Y', NULL, NULL, '2026-07-07 18:32:45.904144', NULL, NULL, '行政场景模板');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9041, '000000', 2, '项目', 'PROJECT', 'template_category', NULL, 'primary', 'N', NULL, NULL, '2026-07-07 18:32:45.904144', NULL, NULL, '项目场景模板');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9042, '000000', 3, '安全', 'SAFETY', 'template_category', NULL, 'danger', 'N', NULL, NULL, '2026-07-07 18:32:45.904144', NULL, NULL, '安全/应急场景模板');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9043, '000000', 4, '调研', 'SURVEY', 'template_category', NULL, 'warning', 'N', NULL, NULL, '2026-07-07 18:32:45.904144', NULL, NULL, '调研场景模板');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9050, '000000', 1, '制造业', 'MANUFACTURING', 'template_industry', NULL, 'primary', 'N', NULL, NULL, '2026-07-07 18:32:55.465043', NULL, NULL, NULL);
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9051, '000000', 2, '互联网', 'INTERNET', 'template_industry', NULL, 'success', 'N', NULL, NULL, '2026-07-07 18:32:55.465043', NULL, NULL, NULL);
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9052, '000000', 3, '企业', 'CORPORATE', 'template_industry', NULL, 'warning', 'Y', NULL, NULL, '2026-07-07 18:32:55.465043', NULL, NULL, NULL);
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9053, '000000', 4, '政府', 'GOVERNMENT', 'template_industry', NULL, 'danger', 'N', NULL, NULL, '2026-07-07 18:32:55.465043', NULL, NULL, NULL);
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9033, '000000', 4, 'Kimi', 'KIMI', 'ai_provider', '', 'primary', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, 'Moonshot/Kimi');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9034, '000000', 5, '百度千帆', 'BAIDU_QIANFAN', 'ai_provider', '', 'success', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '百度千帆/文心一言');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9035, '000000', 6, '腾讯混元', 'TENCENT_HUNYUAN', 'ai_provider', '', 'success', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '腾讯混元');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9036, '000000', 7, '讯飞星火', 'XFYUN_SPARK', 'ai_provider', '', 'success', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '科大讯飞星火');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9037, '000000', 8, 'MiniMax', 'MINIMAX', 'ai_provider', '', 'warning', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, 'MiniMax');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9038, '000000', 9, '硅基流动', 'SILICONFLOW', 'ai_provider', '', 'warning', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, 'SiliconFlow 模型聚合');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9039, '000000', 10, 'OpenAI', 'OPENAI', 'ai_provider', '', 'info', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, 'OpenAI 全球');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9062, '000000', 11, 'Magpie（本地网关）', 'MAGPIE', 'ai_provider', '', 'info', 'N', 103, 1, '2026-12-09 00:00:00', NULL, NULL, '本地 OpenAI 兼容网关（地址必须手填）');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9044, '000000', 1, '充值', 'RECHARGE', 'wallet_charge_mode', '', 'success', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9045, '000000', 2, '扣减', 'DEDUCT', 'wallet_charge_mode', '', 'danger', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9046, '000000', 3, '退款', 'REFUND', 'wallet_charge_mode', '', 'warning', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9047, '000000', 4, '冻结', 'FREEZE', 'wallet_charge_mode', '', 'info', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9048, '000000', 5, '解冻', 'UNFREEZE', 'wallet_charge_mode', '', 'primary', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9049, '000000', 6, '调整', 'ADJUST', 'wallet_charge_mode', '', 'warning', 'N', 103, 1, '2026-07-09 11:57:32.999167', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9031, '000000', 3, '高级', '3', 'sys_user_level', '', 'success', 'N', 103, 1, '2026-06-24 17:34:13.541016', NULL, NULL, '级别-高级');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9032, '000000', 4, '资深', '4', 'sys_user_level', '', 'danger', 'N', 103, 1, '2026-06-24 17:34:13.541016', NULL, NULL, '级别-资深');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9002, '000000', 2, '待发布', 'PENDING_PUBLISH', 'mission_status', '', 'warning', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9003, '000000', 3, '待完成', 'PENDING_COMPLETE', 'mission_status', '', 'info', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9005, '000000', 5, '已转发', 'FORWARDED', 'mission_status', '', 'primary', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9006, '000000', 6, '已提交', 'SUBMITTED', 'mission_status', '', 'primary', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9007, '000000', 7, '待审核', 'PENDING_AUDIT', 'mission_status', '', 'warning', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9008, '000000', 8, '已退修', 'RETURNED', 'mission_status', '', 'danger', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9009, '000000', 9, '待修改', 'REVISING', 'mission_status', '', 'warning', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9010, '000000', 10, '已完成', 'COMPLETED', 'mission_status', '', 'success', 'N', 103, 1, '2026-06-18 10:10:22.925062', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9013, '000000', 11, '已终止', 'TERMINATED', 'mission_status', '', 'info', 'N', 103, 1, '2026-08-16 21:31:30.960533', NULL, NULL, '提前收口/强制完成/截止自动完成时未纳入完成的分支');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9015, '000000', 12, '已报完', 'DECLARED_DONE', 'mission_status', '', 'success', 'N', 103, 1, '2026-08-17 18:41:55.207996', NULL, NULL, '追加类责任节点显式声明"我已知晓/我报完了"的手动闭合终态(P1-2 逐级闭合)');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9054, '000000', 1, '草稿', 'DRAFT', 'mission_lifecycle', '', 'info', 'N', 103, 1, '2026-08-17 23:36:10.476271', NULL, NULL, '撤回发布也回到草稿');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9055, '000000', 2, '已发布', 'PENDING_COMPLETE', 'mission_lifecycle', '', 'primary', 'N', 103, 1, '2026-08-17 23:36:10.476271', NULL, NULL, '含未开始/进行中/已转发, 主任务不再细分');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9056, '000000', 3, '已完成', 'COMPLETED', 'mission_lifecycle', '', 'success', 'N', 103, 1, '2026-08-17 23:36:10.476271', NULL, NULL, '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9057, '000000', 4, '已终止', 'TERMINATED', 'mission_lifecycle', '', 'danger', 'N', 103, 1, '2026-08-17 23:36:10.476271', NULL, NULL, '提前/人工收口');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9004, '000000', 4, '草稿', 'IN_DRAFT', 'mission_status', '', 'warning', 'N', 103, 1, '2026-06-18 10:10:22.925062', 1, '2026-08-17 23:36:10.53303', '');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9030, '000000', 2, '中级', '2', 'sys_user_level', '', 'primary', 'Y', 103, 1, '2026-06-24 17:34:13.541016', NULL, NULL, '级别-中级');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9060, '000000', 1, '初级', '1', 'sys_user_level', '', 'info', 'N', 103, 1, '2026-10-14 16:02:32.313242', NULL, NULL, '级别-初级');
INSERT INTO public.sys_dict_data (dict_code, tenant_id, dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9061, '000000', 5, '其他', '0', 'sys_user_level', '', 'info', 'N', 103, 1, '2026-10-14 16:06:30.288588', NULL, NULL, '级别-其他');


--
-- Data for Name: sys_dict_type; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1, '000000', '用户性别', 'sys_user_sex', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '用户性别列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2, '000000', '菜单状态', 'sys_show_hide', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '菜单状态列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (3, '000000', '系统开关', 'sys_normal_disable', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '系统开关列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (6, '000000', '系统是否', 'sys_yes_no', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '系统是否列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (7, '000000', '通知类型', 'sys_notice_type', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '通知类型列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (8, '000000', '通知状态', 'sys_notice_status', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '通知状态列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9, '000000', '操作类型', 'sys_oper_type', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '操作类型列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (10, '000000', '系统状态', 'sys_common_status', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '登录状态列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11, '000000', '授权类型', 'sys_grant_type', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '认证授权类型');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12, '000000', '设备类型', 'sys_device_type', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '客户端设备类型');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (13, '000000', '业务状态', 'wf_business_status', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '业务状态列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (14, '000000', '表单类型', 'wf_form_type', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '表单类型列表');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (15, '000000', '任务状态', 'wf_task_status', 103, 1, '2026-05-07 11:04:19.224607', NULL, NULL, '任务状态');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9000, '000000', '采集任务状态', 'mission_status', 103, 1, '2026-05-13 15:23:45.432056', NULL, NULL, '任务 9 种状态');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9001, '000000', '采集字段类型', 'field_type', 103, 1, '2026-05-13 15:23:45.432056', NULL, NULL, '动态字段类型');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9002, '000000', '采集任务类型', 'mission_type', 103, 1, '2026-05-13 15:23:45.432056', NULL, NULL, 'FILL/APPEND');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9003, '000000', '通知类型', 'notice_type', 103, 1, '2026-06-18 10:10:22.975963', NULL, NULL, '系统消息通知类型');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9011, '000000', '模板分类', 'template_category', NULL, NULL, '2026-07-07 18:32:31.13967', NULL, NULL, '模板中心-分类(行政/项目/安全/调研)');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9012, '000000', '模板行业', 'template_industry', NULL, NULL, '2026-07-07 18:32:37.125257', NULL, NULL, '模板中心-行业(制造/互联网/企业/政府)');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9004, '000000', 'AI模型厂商', 'ai_provider', 103, 1, '2026-07-09 11:57:06.962586', NULL, NULL, 'AI 模型厂商列表(OpenAI兼容)');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9005, '000000', 'AI计费模式', 'ai_billing_mode', 103, 1, '2026-07-09 11:57:06.962586', NULL, NULL, 'AI 调用计费模式');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9006, '000000', '钱包账变类型', 'wallet_charge_mode', 103, 1, '2026-07-09 11:57:06.962586', NULL, NULL, '租户钱包账变类型');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9010, '000000', '成员级别', 'sys_user_level', 103, 1, '2026-06-24 17:34:13.541016', NULL, NULL, '成员级别,值随级别递增:0其他 1初级 2中级 3高级 4资深');
INSERT INTO public.sys_dict_type (dict_id, tenant_id, dict_name, dict_type, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9013, '000000', '任务生命周期(主任务显示)', 'mission_lifecycle', 103, 1, '2026-08-17 23:36:03.354531', NULL, NULL, '主任务对外三态显示; 内部状态机仍用 mission_status 12 态, 仅任务列表列与详情页头部主任务徽标使用');


--
-- Data for Name: sys_menu; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1, '系统管理', 0, 1, 'system', NULL, '', '1', '0', 'M', '0', '0', '', 'system', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '系统管理目录');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2, '系统监控', 0, 3, 'monitor', NULL, '', '1', '0', 'M', '0', '0', '', 'monitor', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '系统监控目录');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (100, '用户管理', 1, 1, 'user', 'system/user/index', '', '1', '0', 'C', '0', '0', 'system:user:list', 'user', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '用户管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (101, '角色管理', 1, 2, 'role', 'system/role/index', '', '1', '0', 'C', '0', '0', 'system:role:list', 'peoples', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '角色管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (102, '菜单管理', 1, 3, 'menu', 'system/menu/index', '', '1', '0', 'C', '0', '0', 'system:menu:list', 'tree-table', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '菜单管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (104, '岗位管理', 1, 5, 'post', 'system/post/index', '', '1', '0', 'C', '0', '0', 'system:post:list', 'post', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '岗位管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (105, '字典管理', 1, 6, 'dict', 'system/dict/index', '', '1', '0', 'C', '0', '0', 'system:dict:list', 'dict', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '字典管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (106, '参数设置', 1, 7, 'config', 'system/config/index', '', '1', '0', 'C', '0', '0', 'system:config:list', 'edit', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '参数设置菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (108, '日志管理', 1, 9, 'log', '', '', '1', '0', 'M', '0', '0', '', 'log', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '日志管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (109, '在线用户', 2, 1, 'online', 'monitor/online/index', '', '1', '0', 'C', '0', '0', 'monitor:online:list', 'online', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '在线用户菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (113, '缓存监控', 2, 5, 'cache', 'monitor/cache/index', '', '1', '0', 'C', '0', '0', 'monitor:cache:list', 'redis', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '缓存监控菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (121, '租户管理', 6, 1, 'tenant', 'system/tenant/index', '', '1', '0', 'C', '0', '0', 'system:tenant:list', 'list', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '租户管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (122, '租户套餐管理', 6, 2, 'tenantPackage', 'system/tenantPackage/index', '', '1', '0', 'C', '0', '0', 'system:tenantPackage:list', 'form', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '租户套餐管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (123, '客户端管理', 1, 11, 'client', 'system/client/index', '', '1', '0', 'C', '0', '0', 'system:client:list', 'international', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '客户端管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (130, '分配用户', 1, 2, 'role-auth/user/:roleId', 'system/role/authUser', '', '1', '1', 'C', '1', '0', 'system:role:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '/system/role');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (131, '分配角色', 1, 1, 'user-auth/role/:userId', 'system/user/authRole', '', '1', '1', 'C', '1', '0', 'system:user:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '/system/user');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (133, '文件配置管理', 1, 10, 'oss-config/index', 'system/oss/config', '', '1', '1', 'C', '1', '0', 'system:ossConfig:list', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '/system/oss');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (117, '应用监控', 2, 5, 'Admin', 'monitor/admin/index', '', '1', '0', 'C', '0', '0', 'monitor:admin:list', 'dashboard', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '应用监控菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (118, '文件管理', 1, 10, 'oss', 'system/oss/index', '', '1', '0', 'C', '0', '0', 'system:oss:list', 'upload', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '文件管理菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (120, '任务调度中心', 2, 6, 'snailjob', 'monitor/snailjob/index', '', '1', '0', 'C', '0', '0', 'monitor:snailjob:list', 'job', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, 'SnailJob控制台菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (500, '操作日志', 108, 1, 'operlog', 'monitor/operlog/index', '', '1', '0', 'C', '0', '0', 'monitor:operlog:list', 'form', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '操作日志菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (501, '登录日志', 108, 2, 'logininfor', 'monitor/logininfor/index', '', '1', '0', 'C', '0', '0', 'monitor:logininfor:list', 'logininfor', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '登录日志菜单');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1001, '用户查询', 100, 1, '', '', '', '1', '0', 'F', '0', '0', 'system:user:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1002, '用户新增', 100, 2, '', '', '', '1', '0', 'F', '0', '0', 'system:user:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1003, '用户修改', 100, 3, '', '', '', '1', '0', 'F', '0', '0', 'system:user:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1004, '用户删除', 100, 4, '', '', '', '1', '0', 'F', '0', '0', 'system:user:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1005, '用户导出', 100, 5, '', '', '', '1', '0', 'F', '0', '0', 'system:user:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1006, '用户导入', 100, 6, '', '', '', '1', '0', 'F', '0', '0', 'system:user:import', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1007, '重置密码', 100, 7, '', '', '', '1', '0', 'F', '0', '0', 'system:user:resetPwd', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1008, '角色查询', 101, 1, '', '', '', '1', '0', 'F', '0', '0', 'system:role:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1009, '角色新增', 101, 2, '', '', '', '1', '0', 'F', '0', '0', 'system:role:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1010, '角色修改', 101, 3, '', '', '', '1', '0', 'F', '0', '0', 'system:role:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1011, '角色删除', 101, 4, '', '', '', '1', '0', 'F', '0', '0', 'system:role:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1012, '角色导出', 101, 5, '', '', '', '1', '0', 'F', '0', '0', 'system:role:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1013, '菜单查询', 102, 1, '', '', '', '1', '0', 'F', '0', '0', 'system:menu:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1014, '菜单新增', 102, 2, '', '', '', '1', '0', 'F', '0', '0', 'system:menu:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1015, '菜单修改', 102, 3, '', '', '', '1', '0', 'F', '0', '0', 'system:menu:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1016, '菜单删除', 102, 4, '', '', '', '1', '0', 'F', '0', '0', 'system:menu:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1017, '组织查询', 103, 1, '', '', '', '1', '0', 'F', '0', '0', 'system:dept:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1018, '组织新增', 103, 2, '', '', '', '1', '0', 'F', '0', '0', 'system:dept:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (6, '平台运营', 0, 2, 'tenant', NULL, '', '1', '0', 'M', '0', '0', '', 'chart', 103, 1, '2026-05-07 11:04:07.54063', NULL, '2026-10-16 13:04:19.25108', '租户管理目录');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (107, '公告管理', 1, 8, 'announcement-manage', 'system/notice/index', '', '1', '0', 'C', '1', '0', 'system:notice:list', 'message', 103, 1, '2026-05-07 11:04:07.54063', NULL, '2026-10-16 13:04:20.003034', '公告管理菜单（入口=9150 公告→发布 / 管理；旧地址 /system/notice 重定向）');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1021, '岗位查询', 104, 1, '', '', '', '1', '0', 'F', '0', '0', 'system:post:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1022, '岗位新增', 104, 2, '', '', '', '1', '0', 'F', '0', '0', 'system:post:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1023, '岗位修改', 104, 3, '', '', '', '1', '0', 'F', '0', '0', 'system:post:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1024, '岗位删除', 104, 4, '', '', '', '1', '0', 'F', '0', '0', 'system:post:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1025, '岗位导出', 104, 5, '', '', '', '1', '0', 'F', '0', '0', 'system:post:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1026, '字典查询', 105, 1, '#', '', '', '1', '0', 'F', '0', '0', 'system:dict:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1027, '字典新增', 105, 2, '#', '', '', '1', '0', 'F', '0', '0', 'system:dict:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1028, '字典修改', 105, 3, '#', '', '', '1', '0', 'F', '0', '0', 'system:dict:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1029, '字典删除', 105, 4, '#', '', '', '1', '0', 'F', '0', '0', 'system:dict:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1030, '字典导出', 105, 5, '#', '', '', '1', '0', 'F', '0', '0', 'system:dict:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1031, '参数查询', 106, 1, '#', '', '', '1', '0', 'F', '0', '0', 'system:config:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1032, '参数新增', 106, 2, '#', '', '', '1', '0', 'F', '0', '0', 'system:config:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1033, '参数修改', 106, 3, '#', '', '', '1', '0', 'F', '0', '0', 'system:config:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1034, '参数删除', 106, 4, '#', '', '', '1', '0', 'F', '0', '0', 'system:config:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1035, '参数导出', 106, 5, '#', '', '', '1', '0', 'F', '0', '0', 'system:config:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1036, '公告查询', 107, 1, '#', '', '', '1', '0', 'F', '0', '0', 'system:notice:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1037, '公告新增', 107, 2, '#', '', '', '1', '0', 'F', '0', '0', 'system:notice:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1038, '公告修改', 107, 3, '#', '', '', '1', '0', 'F', '0', '0', 'system:notice:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1039, '公告删除', 107, 4, '#', '', '', '1', '0', 'F', '0', '0', 'system:notice:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1040, '操作查询', 500, 1, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:operlog:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1041, '操作删除', 500, 2, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:operlog:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1042, '日志导出', 500, 4, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:operlog:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1043, '登录查询', 501, 1, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:logininfor:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1044, '登录删除', 501, 2, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:logininfor:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1045, '日志导出', 501, 3, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:logininfor:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1050, '账户解锁', 501, 4, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:logininfor:unlock', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1046, '在线查询', 109, 1, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:online:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1047, '批量强退', 109, 2, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:online:batchLogout', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1048, '单条强退', 109, 3, '#', '', '', '1', '0', 'F', '0', '0', 'monitor:online:forceLogout', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1600, '文件查询', 118, 1, '#', '', '', '1', '0', 'F', '0', '0', 'system:oss:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1601, '文件上传', 118, 2, '#', '', '', '1', '0', 'F', '0', '0', 'system:oss:upload', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1602, '文件下载', 118, 3, '#', '', '', '1', '0', 'F', '0', '0', 'system:oss:download', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1603, '文件删除', 118, 4, '#', '', '', '1', '0', 'F', '0', '0', 'system:oss:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1620, '配置列表', 118, 5, '#', '', '', '1', '0', 'F', '0', '0', 'system:ossConfig:list', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1621, '配置添加', 118, 6, '#', '', '', '1', '0', 'F', '0', '0', 'system:ossConfig:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1622, '配置编辑', 118, 6, '#', '', '', '1', '0', 'F', '0', '0', 'system:ossConfig:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1623, '配置删除', 118, 6, '#', '', '', '1', '0', 'F', '0', '0', 'system:ossConfig:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1606, '租户查询', 121, 1, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenant:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1607, '租户新增', 121, 2, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenant:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1608, '租户修改', 121, 3, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenant:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1609, '租户删除', 121, 4, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenant:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1610, '租户导出', 121, 5, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenant:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1611, '租户套餐查询', 122, 1, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenantPackage:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1612, '租户套餐新增', 122, 2, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenantPackage:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1613, '租户套餐修改', 122, 3, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenantPackage:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1614, '租户套餐删除', 122, 4, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenantPackage:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1615, '租户套餐导出', 122, 5, '#', '', '', '1', '0', 'F', '0', '0', 'system:tenantPackage:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1061, '客户端管理查询', 123, 1, '#', '', '', '1', '0', 'F', '0', '0', 'system:client:query', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1020, '组织删除', 103, 4, '', '', '', '1', '0', 'F', '0', '0', 'system:dept:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1062, '客户端管理新增', 123, 2, '#', '', '', '1', '0', 'F', '0', '0', 'system:client:add', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1063, '客户端管理修改', 123, 3, '#', '', '', '1', '0', 'F', '0', '0', 'system:client:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1064, '客户端管理删除', 123, 4, '#', '', '', '1', '0', 'F', '0', '0', 'system:client:remove', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1065, '客户端管理导出', 123, 5, '#', '', '', '1', '0', 'F', '0', '0', 'system:client:export', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9061, 'AI配置查询', 9060, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:ai:query', '#', 103, 1, '2026-06-17 15:31:42.591798', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9062, 'AI配置新增', 9060, 2, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:ai:add', '#', 103, 1, '2026-06-17 15:31:42.591798', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9063, 'AI配置修改', 9060, 3, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:ai:edit', '#', 103, 1, '2026-06-17 15:31:42.591798', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9064, 'AI配置删除', 9060, 4, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:ai:remove', '#', 103, 1, '2026-06-17 15:31:42.591798', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9065, 'AI字段生成', 9060, 5, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:ai:generate', '#', 103, 1, '2026-06-17 15:31:42.591798', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9030, '定时扫描触发', 9001, 20, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:schedule:trigger', '#', 103, 1, '2026-06-18 00:00:42.748846', NULL, NULL, 'C2 定时扫描手动触发（运维/验收）');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9020, '我的消息', 1, 1, 'my-notice', 'smartdock/notice/index', '', '1', '0', 'C', '0', '0', 'smartdock:notice:list', 'email', 103, 1, '2026-06-17 00:18:47.474122', NULL, '2026-10-16 13:04:19.491949', '系统消息中心');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12000, '画像与分析', 0, 79, 'insight', NULL, NULL, '1', '0', 'M', '0', '0', '', 'peoples', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '双引擎之一：画像/分群/复核/分析中心');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12018, '引擎与运维', 12000, 3, 'engine-ops', NULL, NULL, '1', '0', 'M', '0', '0', '', 'setting', 103, 1, '2026-10-27 00:00:00', NULL, NULL, '画像方向重构: 工作室/RFM/分群/合规/引擎运维收纳为折叠组');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9000, '任务中心', 0, 80, 'smartdock', NULL, NULL, '1', '0', 'M', '0', '0', '', 'documentation', NULL, NULL, '2026-05-13 15:17:12', 1, '2026-08-13 06:14:53.19', '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9092, '敏感词查询', 9091, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:sensitive-word:query', '#', 103, 1, '2026-07-06 18:29:56.647682', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9001, '任务管理', 9000, 1, 'mission', 'smartdock/mission/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:task:list', 'clipboard', NULL, NULL, '2026-05-13 15:17:15.467303', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9005, '我的待办', 9000, 2, 'todo', 'smartdock/todo/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:submission:submit', 'my-task', NULL, NULL, '2026-05-13 15:17:15.467303', NULL, '2026-10-16 13:04:19.475117', '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9093, '敏感词新增', 9091, 2, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:sensitive-word:add', '#', 103, 1, '2026-07-06 18:29:56.647682', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9094, '敏感词修改', 9091, 3, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:sensitive-word:edit', '#', 103, 1, '2026-07-06 18:29:56.647682', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9095, '敏感词删除', 9091, 4, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:sensitive-word:remove', '#', 103, 1, '2026-07-06 18:29:56.647682', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (103, '组织架构', 1, 4, 'dept', 'system/dept/index', '', '1', '0', 'C', '0', '0', 'system:dept:list', 'tree', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '组织架构菜单(原部门管理)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1019, '组织修改', 103, 3, '', '', '', '1', '0', 'F', '0', '0', 'system:dept:edit', '#', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9097, '钱包充值', 9067, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:wallet:recharge', '#', 103, 1, '2026-07-09 12:20:33.798592', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9105, '余额兜底开关', 9067, 4, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:wallet:fallback', '#', 103, 1, '2026-12-11 10:00:00', NULL, NULL, '租户级钱包余额兜底开关（默认关）');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9080, '风控中心', 0, 50, 'risk', NULL, NULL, '1', '0', 'M', '0', '0', '', 'component', 103, 1, '2026-07-06 20:38:08', 1, '2026-07-06 10:43:36.323', '风控中心目录');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9180, '系统支持', 0, 81, 'support', NULL, NULL, '1', '0', 'M', '0', '0', '', 'guide', 103, 1, '2026-09-24 21:10:05.324064', NULL, NULL, '系统支持目录(更新日志; 纯前端静态页)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9160, '更新日志', 9180, 1, 'changelog', 'smartdock/changelog/index', '', '1', '0', 'C', '0', '0', 'smartdock:changelog:list', 'log', 103, 1, '2026-10-22 12:00:00', NULL, '2026-10-23 00:00:00', '系统版本迭代记录(数据库驱动)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9150, '公告', 9180, 0, 'announcement', 'smartdock/announcement/index', '', '1', '0', 'C', '0', '0', 'smartdock:announcement:list', 'message', 103, 1, '2026-10-23 00:00:00', NULL, NULL, '公告卡片流与文章页(全体登录角色)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9161, '日志查询', 9160, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:changelog:query', '#', 103, 1, '2026-10-23 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9162, '版本新增', 9160, 2, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:changelog:add', '#', 103, 1, '2026-10-23 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9163, '版本编辑', 9160, 3, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:changelog:edit', '#', 103, 1, '2026-10-23 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9164, '版本删除', 9160, 4, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:changelog:remove', '#', 103, 1, '2026-10-23 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9170, '反馈中心', 9180, 2, 'feedback', 'smartdock/feedback/index', '', '1', '0', 'C', '0', '0', 'smartdock:feedback:list', 'email', 103, 1, '2026-10-23 00:00:00', NULL, NULL, '产品反馈管理(租户管理员与超管)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9171, '反馈查询', 9170, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:feedback:query', '#', 103, 1, '2026-10-23 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9172, '反馈处理', 9170, 2, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:feedback:handle', '#', 103, 1, '2026-10-23 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9066, 'AI用量明细', 6, 5, 'ai-usage', 'smartdock/ai-usage/index', '', '1', '0', 'C', '0', '0', 'smartdock:ai-config:query', 'money', 103, 1, '2026-07-08 19:35:52.42644', NULL, '2026-10-16 13:04:19.353132', 'AI 调用消耗台账明细');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9098, '钱包扣减', 9067, 2, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:wallet:deduct', '#', 103, 1, '2026-07-09 12:20:33.798592', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9099, '钱包状态', 9067, 3, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:wallet:status', '#', 103, 1, '2026-07-09 12:20:33.798592', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9067, '账户与账单', 6, 3, 'account-billing', 'smartdock/account-billing/index', '', '1', '0', 'C', '0', '0', 'smartdock:wallet:list', 'wallet', 103, 1, '2026-07-09 12:20:22.158338', NULL, '2026-10-16 13:04:19.408061', '租户钱包余额与操作');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9081, '风控大盘', 9080, 1, 'dashboard', 'smartdock/risk/dashboard', NULL, '1', '0', 'C', '0', '0', 'smartdock:risk:list', 'monitor', 103, 1, '2026-07-06 20:38:08.530368', NULL, NULL, '风控大盘');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9068, '钱包流水', 6, 6, 'tenant-wallet-ledger', 'smartdock/tenant-wallet-ledger/index', '', '1', '0', 'C', '1', '0', 'smartdock:wallet-ledger:list', 'ledger', 103, 1, '2026-07-09 12:20:22.158338', NULL, '2026-10-16 13:04:19.420137', '钱包账变流水审计');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9085, '事件流水', 9080, 2, 'events', 'smartdock/risk/events', NULL, '1', '0', 'C', '0', '0', 'smartdock:risk:list', 'log', 103, 1, '2026-07-06 20:38:08.547304', NULL, NULL, '风险事件流水');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9060, 'AI 模型与钥匙', 6, 4, 'ai-config', 'smartdock/ai-config/index', '', '1', '0', 'C', '0', '0', 'smartdock:ai:list', 'example', 103, 1, '2026-06-17 15:31:42', 1, '2026-10-16 13:04:19.388975', 'AI字段生成模型配置');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9143, '订单关闭', 9096, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:payment-order:close', '#', 103, 1, '2026-08-18 11:49:45.050997', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11902, '处置解除', 11900, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:risk:action:release', '#', 103, 1, '2026-07-27 09:45:40.938073', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11903, '处置复核', 11900, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:risk:review', '#', 103, 1, '2026-07-27 09:45:40.938073', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11904, '风控概览查看', 9081, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:risk:overview', '#', 103, 1, '2026-07-27 10:39:31.324971', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11905, '风险事件查看', 9085, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:risk:event:list', '#', 103, 1, '2026-07-27 10:39:31.324971', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11906, '风控规则查看', 9082, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:risk:rule:list', '#', 103, 1, '2026-07-27 10:39:31.324971', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11907, '风控规则维护', 9082, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:risk:rule:edit', '#', 103, 1, '2026-07-27 10:39:31.324971', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11908, '白名单查看', 9086, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:risk:whitelist:list', '#', 103, 1, '2026-07-27 10:39:31.324971', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11909, '白名单维护', 9086, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:risk:whitelist:edit', '#', 103, 1, '2026-07-27 10:39:31.324971', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9145, '钱包查询', 9067, 4, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:wallet:query', '#', 103, 1, '2026-08-18 11:49:45.050997', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9115, '消息查询', 9020, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:notice:query', '#', 103, 1, '2026-08-27 18:26:59.086411', NULL, NULL, '消息详情查看');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11911, '内容机检', 11910, 3, 'content-config', 'smartdock/risk/content-config', '', '1', '0', 'C', '0', '0', 'smartdock:risk:config', 'switch', 103, 1, '2026-09-23 19:06:35.493349', NULL, NULL, '内容机检总开关/拦截开关(运行时内存态, 重启回安全档)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9101, '审核单查询', 9007, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:fileReview:query', '#', 103, 1, '2026-09-17 22:29:34.709806', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9102, '审核通过', 9007, 2, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:fileReview:approve', '#', 103, 1, '2026-09-17 22:29:34.709806', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9103, '审核驳回', 9007, 3, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:fileReview:reject', '#', 103, 1, '2026-09-17 22:29:34.709806', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9104, '审核配置', 9007, 4, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:fileReview:config', '#', 103, 1, '2026-09-17 22:29:34.709806', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9091, '内容安全词库', 9080, 3, 'sensitive-word', 'smartdock/risk/sensitive-word', '', '1', '0', 'C', '0', '0', 'smartdock:sensitive-word:list', 'bug', 103, 1, '2026-07-06 18:29:56.635774', NULL, NULL, '聊天发送前敏感词替换/阻断/复核规则');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9082, '规则配置', 11910, 1, 'rules', 'smartdock/risk/rules', NULL, '1', '0', 'C', '0', '0', 'smartdock:risk:config', 'tool', 103, 1, '2026-07-06 20:38:08.539253', NULL, NULL, '风控规则配置');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9086, '白名单', 11910, 2, 'whitelist', 'smartdock/risk/whitelist', NULL, '1', '0', 'C', '0', '0', 'smartdock:risk:config', 'lock', 103, 1, '2026-07-06 20:38:08.555193', NULL, NULL, '风控白名单管理');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11900, '自动处置', 9080, 3, 'actions', 'smartdock/risk/actions', NULL, '1', '0', 'C', '1', '0', 'smartdock:risk:action:list', 'alert', 103, 1, '2026-07-27 09:45:40.938073', NULL, NULL, 'L3/L4 可逆安全处置');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9007, '文件审核', 9080, 3, 'file-review', 'smartdock/fileReview/index', '', '1', '0', 'C', '0', '0', 'smartdock:fileReview:list', 'upload', 103, 1, '2026-09-17 22:29:34.702753', NULL, '2026-10-16 13:04:19.946375', '文件审核中心');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11910, '风控配置', 9080, 4, 'config', NULL, NULL, '1', '0', 'M', '0', '0', '', 'gear', NULL, NULL, '2026-09-22 22:30:02.548279', NULL, NULL, '收编规则配置/白名单(低频配置离主线)');
-- 9181 邀请注册按钮已摘除(小修包件1, 2026-11-02): 后端接口从未实现, 点开即死入口; 补实现属大活不在本批
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9144, '兜底策略编辑', 9069, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:service-charge-rule:edit', '#', 103, 1, '2026-08-18 11:49:45.050997', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11921, '会话使用', 11920, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:use', '#', 103, 1, '2026-10-05 07:39:41.855678', NULL, NULL, '悬浮球/抽屉/对话入口');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11922, '记忆管理', 11920, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:memory:manage', '#', 103, 1, '2026-10-05 07:39:41.855678', NULL, NULL, '本人记忆查看删除(P2 记忆启用后生效)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11924, '反馈汇总', 11920, 4, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:feedback:query', '#', 103, 1, '2026-10-05 07:39:41.855678', NULL, NULL, '管理端反馈列表');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11925, '助手配置', 11920, 5, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:config', '#', 103, 1, '2026-10-05 07:39:41.855678', NULL, NULL, '租户开关/限额/模型配置');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11926, '会话管理', 11920, 6, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:session:manage', '#', 103, 1, '2026-10-05 07:39:41.855678', NULL, NULL, '会话归档/租户清除通道');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11920, '会话', 11930, 1, 'assistant', 'smartdock/assistant/session/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:use', 'message', 103, 1, '2026-10-05 07:39:41.855678', NULL, NULL, 'AI 助手独立会话页(批E 就绪翻显)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11927, '管理', 11930, 5, 'assistant-admin', 'smartdock/assistant/admin/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:config', 'tool', 103, 1, '2026-10-05 16:38:28.737693', NULL, NULL, '租户开关/限额/钱包/错答反馈');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11928, '记忆', 11930, 2, 'memory', 'smartdock/assistant/memory/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:use', 'guide', 103, 1, '2026-10-05 16:38:28.737693', NULL, NULL, '本人记忆(试点期空态)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11930, 'AI 助手', 0, 100, 'ai', NULL, NULL, '1', '0', 'M', '0', '0', '', 'ai-brain', 103, 1, '2026-10-08 23:22:24.040082', NULL, NULL, '三合一目录');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11923, '用量查询', 11920, 3, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:ai-config:query', '#', 103, 1, '2026-10-05 07:39:41.855678', NULL, '2026-10-09 00:55:20.885295', '本人用量查询(真实端点=/ai-usage, 权限串对齐)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11935, '额度操作', 11927, 5, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:quota:edit', '#', 103, 1, '2026-10-12 20:24:52.991374', NULL, NULL, '用户额度管理页签操作(重置/禁用/限额覆盖)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11936, '写操作审计', 11930, 6, 'assistant-audit', 'smartdock/assistant/audit/index', '', '1', '0', 'C', '1', '0', 'smartdock:assistant:audit:query', 'search', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12040, '助手技能编辑', 11927, 10, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:skill:edit', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '5b 批：管理台在线编辑技能内容(题5 甲·独立权限串)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12060, '智能体工作台入口', 11930, 0, '', NULL, NULL, '1', '0', 'F', '0', '0', 'agentws:workspace:use', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '批3：独立分区 /agent 的工作台入口权限(不生成动态路由)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12061, '工作台审计查看', 11930, 11, '', NULL, NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:audit:query', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '工作台设置页审计分节(只读; 仅授 admin/tenant_admin, 不生成路由)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12062, '自动化任务', 11930, 12, '', NULL, NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:automation', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '自动化一级页/新建/开关/立即运行权限载体(不生成动态路由)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12063, '能力中心', 11930, 4, 'assistant-caps', 'smartdock/assistant/caps/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:caps', 'component', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q1 能力中心：技能/工具/MCP/记忆/审计/自动化六节，?s= 直达');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11941, '积分订阅与加油包', 11940, 1, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:aicredit:subscribe', '#', 103, 1, '2026-10-14 02:16:47.420323', NULL, NULL, '订阅档位切换与加油包购买（记账动作，非真实支付）');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11942, '套餐改价与消费方式', 11940, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:aicredit:plan-edit', '#', 103, 1, '2026-10-15 00:18:11.096726', NULL, NULL, '业务Q4: 套餐任何参数可改(仅超管)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11901, '低分复核', 9070, 2, '', NULL, NULL, '1', '0', 'F', '0', '0', 'smartdock:profile:review', 'eye', 103, 1, '2026-07-27 09:45:40.938073', NULL, '2026-10-16 13:04:19.897085', '业务画像风险独立复核队列');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9069, '余额兜底策略', 6, 6, 'service-charge-rule', 'smartdock/service-charge-rule/index', '', '1', '0', 'C', '0', '0', 'smartdock:service-charge-rule:list', 'charge-rule', 103, 1, '2026-07-09 12:20:22.158338', NULL, '2026-10-16 13:04:19.37009', '服务计费规则与兜底策略');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11940, '积分套餐', 6, 7, 'ai-credit', 'smartdock/ai-credit/index', '', '1', '0', 'C', '0', '0', 'smartdock:aicredit:list', 'money', 103, 1, '2026-10-14 02:16:47.406291', NULL, '2026-10-16 13:04:19.379', 'AI 积分订阅档位/加油包/流水对账（1 积分=1 分钱，订阅后助手对话走积分池）');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9096, '充值订单', 6, 8, 'wallet-payment-order', 'smartdock/wallet-payment-order/index', '', '1', '0', 'C', '1', '0', 'smartdock:payment-order:list', 'credit-card', 103, 1, '2026-07-09 12:20:22.158338', NULL, '2026-10-16 13:04:19.428061', '只允许超管、租户管理员或当前任务发布人执行；服务端二次校验并记录审计');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11960, '微核心-提交权限', 9005, 1, '', NULL, '', '1', '0', 'F', '1', '0', 'smartdock:submission:submit', '#', 103, 1, '2026-10-18 21:02:03.46969', NULL, NULL, '成员提交权限载体');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11961, '微核心-通知权限', 9020, 2, '', NULL, '', '1', '0', 'F', '1', '0', 'smartdock:notice:list', '#', 103, 1, '2026-10-18 21:02:03.46969', NULL, NULL, '通知读取权限载体');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11962, '微核心-任务列表', 9001, 3, '', NULL, '', '1', '0', 'F', '1', '0', 'smartdock:task:list', '#', 103, 1, '2026-10-18 21:29:39.606527', NULL, NULL, '任务读权限载体');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11963, '微核心-任务新增', 9001, 4, '', NULL, '', '1', '0', 'F', '1', '0', 'smartdock:task:add', '#', 103, 1, '2026-10-18 21:29:39.606527', NULL, NULL, '发布人权限载体');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11964, '微核心-任务编辑', 9001, 5, '', NULL, '', '1', '0', 'F', '1', '0', 'smartdock:task:edit', '#', 103, 1, '2026-10-18 21:29:39.606527', NULL, NULL, '发布人权限载体');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11965, '微核心-任务发布', 9001, 6, '', NULL, '', '1', '0', 'F', '1', '0', 'smartdock:task:publish', '#', 103, 1, '2026-10-18 21:29:39.606527', NULL, NULL, '发布人权限载体');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11966, '微核心-审核', 11970, 1, '', NULL, '', '1', '0', 'F', '1', '0', 'smartdock:audit:audit', '#', 103, 1, '2026-10-18 21:29:39.606527', NULL, NULL, '审核人权限载体');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11970, '审核队列', 9000, 4, 'audit', 'smartdock/audit/index', '', '1', '0', 'C', '0', '0', 'smartdock:audit:audit', 'validCode', 103, 1, '2026-10-19 00:08:55.861206', NULL, NULL, '微核心审核队列');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9040, '数据看板', 9000, 5, 'dashboard', 'smartdock/dashboard/index', '', '1', '0', 'C', '0', '0', 'smartdock:submission:submit', 'chart', 103, 1, '2026-06-22 10:49:15.949849', NULL, '2026-10-16 13:04:19.525125', 'data collection dashboard');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (9070, '用户画像', 12000, 2, 'profile', 'smartdock/profile/index', '', '1', '0', 'C', '0', '0', 'profile:score:query', 'user', 103, 1, '2026-07-05 14:35:04.061233', NULL, '2026-10-16 13:04:19.880289', '用户画像查询(综合分/4维/排行)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11971, '画像事件灌数', 9070, 3, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:event:publish', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '运维/演示事件灌数权限(隐藏按钮)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11972, '画像触发重算', 9070, 4, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:recalc:run', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '运维/演示触发画像重算权限(隐藏按钮)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12010, '合规中心', 12018, 4, 'compliance', 'smartdock/profile/compliance', NULL, '1', '0', 'C', '0', '0', 'profile:deletion:query', 'lock', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '批11：PII 字段清单 / 主体删除向导 / 导出审计');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12011, '删除-执行', 12010, 1, '', NULL, NULL, '1', '0', 'F', '0', '0', 'profile:deletion:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12012, '导出-审计查看', 12010, 2, '', NULL, NULL, '1', '0', 'F', '0', '0', 'profile:export:query', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12013, 'PII-清单查看', 12010, 3, '', NULL, NULL, '1', '0', 'F', '0', '0', 'profile:pii:query', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12014, 'PII-清单编辑', 12010, 4, '', NULL, NULL, '1', '0', 'F', '0', '0', 'profile:pii:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12015, '画像-看分数', 9070, 5, '', NULL, NULL, '1', '0', 'F', '0', '0', 'profile:pii:score', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '列级：主体分数/维度');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12016, '画像-看联系方式', 9070, 6, '', NULL, NULL, '1', '0', 'F', '0', '0', 'profile:pii:contact', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '列级：PII 原文(联系方式类)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12017, '画像-看行为明细', 9070, 7, '', NULL, NULL, '1', '0', 'F', '0', '0', 'profile:pii:behavior', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '列级：会话时间线/上下文');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11973, '画像协议查询', 9070, 5, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:protocol:query', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '查看/导出画像接入协议');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11974, '画像协议编辑', 9070, 6, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:protocol:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '校验/发布画像接入协议');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11975, '事件Schema查询', 9070, 7, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:schema:query', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '查看事件schema');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11976, '事件Schema编辑', 9070, 8, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:schema:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '注册/更新事件schema');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11977, '画像维度编辑', 9070, 9, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:dimension:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '新增/修改/停用评分维度');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11978, '画像规则编辑', 9070, 10, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:rule:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '创建/编辑/发布/归档评分规则');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11979, '画像工作室', 12018, 1, 'profile-studio', 'smartdock/profile/studio', '', '1', '0', 'C', '0', '0', 'profile:score:query', 'edit', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '维度/权重/覆盖度治理');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11980, '画像 RFM', 12018, 2, 'profile-rfm', 'smartdock/profile/rfm', '', '1', '0', 'C', '0', '0', 'profile:model:query', 'chart', 103, 1, '2026-10-19 00:00:00', NULL, NULL, 'RFM/通用评分模型');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11981, '画像分群', 12018, 3, 'profile-segments', 'smartdock/profile/segments', '', '1', '0', 'C', '0', '0', 'profile:segment:query', 'peoples', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '动态/静态标签分群');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11982, '低分复核(画像页内)', 9070, 22, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:review:query', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '画像方向重构: 复核并入用户画像页抽屉');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11983, '画像模型编辑', 9070, 11, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:model:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '新建/编辑/运行评分模型');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11984, '画像分群编辑', 9070, 12, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:segment:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '新建/编辑/评估/导入分群');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11990, '画像触达查询', 9070, 20, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:reach:query', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '触达记录/逐人明细/导出记录查看');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11991, '画像触达与导出', 9070, 21, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:reach:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '发通知/失败重试/成员导出(明文)');;
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12001, '引擎运维', 12018, 5, 'profile-ops', 'smartdock/profile/ops', '', '1', '0', 'C', '0', '0', 'profile:replay:query', 'time-range', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '画像方向重构: 数据运维+引擎健康+引擎管理三页合一');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12002, '引擎健康(页内)', 12001, 20, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:health:query', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '画像方向重构: 转引擎运维页内tab');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12003, '回放操作', 12001, 1, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:replay:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '发起回放/断点续跑/暂停');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12004, '身份合并查询', 12001, 2, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:identity:query', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '合并记录列表');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12005, '身份拆分', 12001, 3, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:identity:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '误合并拆分(不可逆,二次确认)');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12006, '保留期配置', 12001, 4, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:review:edit', '#', 103, 1, '2026-10-20 00:00:00', NULL, NULL, '事件保留期保存');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11985, '低分复核处理', 9070, 13, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:review:edit', '#', 103, 1, '2026-10-19 00:00:00', NULL, NULL, '确认/驳回低分复核');


--
-- Data for Name: sys_post; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sys_post (post_id, tenant_id, dept_id, post_code, post_category, post_name, post_sort, status, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (2, '000000', 100, 'se', NULL, '项目经理', 2, '0', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_post (post_id, tenant_id, dept_id, post_code, post_category, post_name, post_sort, status, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (3, '000000', 100, 'hr', NULL, '人力资源', 3, '0', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_post (post_id, tenant_id, dept_id, post_code, post_category, post_name, post_sort, status, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (4, '000000', 100, 'user', NULL, '普通员工', 4, '0', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');
INSERT INTO public.sys_post (post_id, tenant_id, dept_id, post_code, post_category, post_name, post_sort, status, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1, '000000', 100, 'ceo', NULL, '董事长', 1, '0', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '');


--
-- Data for Name: sys_role; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sys_role (role_id, tenant_id, role_name, role_key, role_sort, data_scope, menu_check_strictly, dept_check_strictly, status, del_flag, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (1, '000000', '超级管理员', 'superadmin', 1, '1', false, false, '0', '0', 103, 1, '2026-05-07 11:04:07.54063', NULL, NULL, '超级管理员');


--
-- Data for Name: sys_role_menu; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9180);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9150), (1, 9160), (1, 9161), (1, 9162), (1, 9163), (1, 9164), (1, 9170), (1, 9171), (1, 9172);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT r.role_id, m.menu_id FROM public.sys_role r CROSS JOIN (VALUES (9180), (9150), (9160), (9161)) AS m(menu_id)
WHERE r.del_flag = '0' AND r.status = '0' ON CONFLICT (role_id, menu_id) DO NOTHING;
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9080);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9081);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9082);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9085);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9086);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 108);
-- (1, 9181) 随按钮一并摘除
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11900);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11901);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11902);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11903);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11904);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9007);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11905);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9101);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11906);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9102);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11907);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9103);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11908);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9104);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11909);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11911);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9143);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9144);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 9145);


-- ===== 7. 历史更新日志迁移（从原前端静态 changelog.ts 一次性导入） =====
-- 已发布、推送给基线唯一租户 000000；不触发通知（历史记录不打扰）。重复执行自动跳过。
-- 注意：基线按 01→02→03 顺序执行，此时 sys_tenant 尚未播种，不能用子查询取“当前全部租户”，
-- 否则全新部署路径会写入空名单（[]），所有租户都看不到历史日志。

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000000, 'v1.10.0', '钥匙与模型：三种接口格式、20 家厂商模板、价格来源看得见',
  '[{"type":"new","text":"新增模型时可以从 20 家厂商模板一键带出接口地址、格式和推荐模型名；接口格式支持 Chat Completions / Anthropic Messages / Responses 三种，表单下方直接显示最终会请求的地址，非对话格式会标明「仅供连通测试」。"},{"type":"new","text":"价格目录新增「从 models.dev 同步」和「JSON 导入」，每行标出价格来源（手工 / 同步 / 导入 / 已锁定），同步不会覆盖手工价；「价格来源」列移到模型旁边，窄屏也不用横向滚动才能看到。"},{"type":"new","text":"余额与额度查询扩到 7 家厂商（Kimi / MiniMax 的订阅额度按「剩余百分比」显示）；手动「测试」与每日巡检写进同一张表，测完徽标立刻刷新；默认模型不可用时会自动沿用上次成功使用的模型。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-23 12:00:00', '0', '2026-10-23 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000001, 'v1.9.7', '细节修缮：卡片样式与说明文案对齐内部口径',
  '[{"type":"fix","text":"修复「数据分析」页卡片样式：移除外部接入时误留的一条旧样式规则曾让所有卡片顶部多出一条虚线和多余间距，已清除。"},{"type":"fix","text":"首页「数据脉搏」的来源说明不再提已移除的「采集站点」；文档中的页签清单补齐到实际的十个页签，数据库升级说明改为按文件名顺序执行全部增量脚本。"},{"type":"fix","text":"演示数据脚本加固：指定天数很小（1~6 天）时不再卡死；登录失败会提示检查验证码设置；文档补上「同一天内可重复执行」的准确说明。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-23 12:00:00', '0', '2026-10-23 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000002, 'v1.9.6', '升级脚本可安全重复执行',
  '[{"type":"fix","text":"修复一个升级脚本的问题：在全新安装的库上按顺序重放全部升级脚本时，会在事件归档表这一步因主键已存在而中断；现在重复执行会自动跳过，不再报错。"},{"type":"new","text":"经真实数据库全链路实测：全新安装（基线 7 个脚本）和「全新安装 + 重放全部 21 个升级脚本」两条路径均可一次跑通。"},{"type":"fix","text":"同步清理外部接入残留：架构与画像引擎文档、数据库安装说明（升级步骤与实际脚本对齐）、开发代理配置、开发规范文档等十余处不再提及已移除的接入方式。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-23 12:00:00', '0', '2026-10-23 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000003, 'v1.9.5', '移除外部网站接入：系统专注内部数据源',
  '[{"type":"optimize","text":"「数据接入」页签改为「数据导入」：只留 CSV 离线补录和全域总览；建站、接入代码、检测、模拟访客这些外部网站相关功能全部下线，「数据分析」默认页签回到「流量概览」。"},{"type":"optimize","text":"公开采集接口、网页采集脚本（SDK）、站点钥匙整套外部通道移除——数据进系统只有两条路：内部业务系统走事件协议，离线数据走 CSV 导入；部署模板里的采集转发规则一并删除。"},{"type":"new","text":"演示数据播种脚本改为走管理员的 CSV 导入通道（事件与口径不变，仍可重复执行）。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-23 12:00:00', '0', '2026-10-23 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000004, 'v1.9.4', '网站数据接入变简单：一页三块，5 分钟看到自己的数据',
  '[{"type":"optimize","text":"「数据分析」第一个页签改为「数据接入」：先看看（模拟几个访客即时验证）/ 接我的网站（起个名字就建站，复制整段代码贴进网页）/ 导入历史数据，三块搞定；站点钥匙等术语折进「高级」；已有站点刷新后直接亮出接入代码。"},{"type":"fix","text":"修复接入代码贴到自己网站后数据发不出去的问题（地址此前按相对路径生成，会发到用户自己域名）；「清掉模拟数据」现在连画像主体、访客首见一起清，不留幽灵记录。"},{"type":"new","text":"新增「检测接入」：贴完代码点一下，钥匙有效+测试事件收到两个绿灯亮起即链路打通；Docker 部署模板补上了采集转发规则（仅放行 collect 一个公开端点），README 增加 5 分钟接入指引。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000005, 'v1.9.3', '长对话自动打包前文，手动「压缩」按钮下线',
  '[{"type":"fix","text":"对话太长时系统会自动把前文打包成一段摘要腾出空间，不用再找按钮：输入框的「打包前文」按钮和 /压缩 命令已删除。"},{"type":"optimize","text":"会话状态环改成「水位表」：能看到已用多少、窗口多大、到哪条线会自动打包；离打包线越近环越橙越红。"},{"type":"optimize","text":"翻看超长历史会话现在显示最近的消息（此前只显示最早 100 条，看着像丢消息）；打包暂停时界面会留一句人话提示。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000006, 'v1.9.2', '「系统支持」不再白屏，更新日志能正常打开',
  '[{"type":"new","text":"「系统支持 → 更新日志」页面回来了：此前点开是空白页（迁移时只搬了外框、漏了里面的页面菜单），现在能正常看到所有版本更新记录。"},{"type":"fix","text":"直接访问目录地址（如 /support）会自动打开它下面的第一个页面，不再是空白页；其他一级目录同样受益。"},{"type":"new","text":"更新日志对所有登录用户可见——首页「全部日志」入口本来就人人可见，现在点进去也不会再被权限挡住。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000007, 'v1.9.1', '前端类型检查清零并接入构建硬闸，顺手修好三处小毛病',
  '[{"type":"optimize","text":"前端类型检查从 183 处报错清到 0，并且接进生产构建：以后有类型错误构建直接失败，不达标上不了线。"},{"type":"optimize","text":"暗色模式下侧栏 Logo 现在会正确切换暗色版（此前判断失效恒走亮色）；AI 助手首屏问候语优先显示昵称（此前该字段名写错一直显示备用名）。"},{"type":"fix","text":"手动点击「刷新会话」「保存草稿」按钮不再被误判为静默模式：加载动画和成功提示恢复正常。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000008, 'v1.9.0', '外部工具配钥匙、进开关矩阵，安全再上三道锁',
  '[{"type":"new","text":"外部 HTTP 工具可以配鉴权头了（比如 Authorization）：值加密存进数据库（拿到数据库也看不到原文），管理页只显示键名不显示值，操作日志也不记录。"},{"type":"new","text":"「工具开关矩阵」新增外部服务行（mcp: 开头）：可以把某个外部工具对本租户整体关闭或设为仅管理员可用，下一轮新会话生效。"},{"type":"optimize","text":"外部工具的调用记录保留 90 天自动清理，查询更快；写类外部工具会先弹确认卡再执行（与平台工具同一道安全闸）。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000009, 'v1.8.9', '反问卡加固：不再替你选、不再卡死提交',
  '[{"type":"fix","text":"反问卡的「提交回答」按钮修好了必填没填时的判定（此前即使填完也按不下去）；选择题不再自动替你选第一项，必须自己选。"},{"type":"optimize","text":"反问等待改用服务器给的剩余时间倒计时，两台电脑时间不准也不会一打开就显示超时；对话结束或出错时，已失效的反问卡会自动收走。"},{"type":"new","text":"管理后台审计里新增了反问相关的中文说明（反问用户 / 已作答 / 被拒绝 / 被关闭 / 超时关闭）。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000010, 'v1.8.8', '外部工具会反问了，答完接着跑',
  '[{"type":"new","text":"接了外部工具（MCP）的对话里，工具缺信息时会弹出一张「反问卡」直接问你（比如查天气缺城市时让你选城市）；提交回答后工具继续执行，不用重新问一遍。也可以拒绝回答或直接关闭。"},{"type":"optimize","text":"反问等待有倒计时（默认 5 分钟），超时自动关闭不会一直挂着；每次反问和作答都有审计记录。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-22 12:00:00', '0', '2026-10-22 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000011, 'v1.8.7', '不挑模型也能知道在跟谁说话了',
  '[{"type":"new","text":"管理员没开「允许用户自选模型」时，助手输入框上会显示一个只读的小标签，标明当前生效的默认模型；想换模型找管理员即可（窄屏放不下时收成图标，悬停可看全名）。"},{"type":"new","text":"顺手修活了一个一直没生效的提醒：管理员设置的默认模型失效时，选择器会如实标出「默认模型不可用」（之前这个提醒从未亮过）。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000012, 'v1.8.6', '停止按钮真的停了，危险操作必过确认',
  '[{"type":"fix","text":"对话里的「停止」现在会真正叫停后台生成（之前只是不再显示，后台还在跑），停下来的对话会明确标记为「用户已停止」。"},{"type":"fix","text":"修复一个隐藏问题：助手的写类操作（如建任务草稿）此前可能不经确认直接执行——现在一律先弹确认卡，点了取消的操作会留审计记录。"},{"type":"optimize","text":"管理员调整工具开关后，正在聊的对话下一句就按新配置生效，不用重开会话。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000013, 'v1.8.5', '外部工具试点加固（三审回修）',
  '[{"type":"fix","text":"修掉两处会导致外部工具挂不上/悄悄被关的问题：重名预检现在先握手再列工具；闲置回收认对了会话，不再误关正在用的连接。"},{"type":"fix","text":"只读的外部工具（如天气查询）现在声明只读身份，对话里直接用，不再每次弹确认框。"},{"type":"optimize","text":"管理页外部工具列表补上「编辑」入口，开关失败自动弹回原样，增删改后审计列表立刻刷新。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000014, 'v1.8.4', '助手能连外部工具了（MCP 试点）',
  '[{"type":"new","text":"AI 助手管理新增「外部工具」页签：管理员可以把只读的 MCP 服务挂进助手（对话里就能查天气这类外部数据），每次挂载和调用都有审计记录。"},{"type":"optimize","text":"安全闸全开：只允许免密钥只读服务，脚本/地址都要在白名单内才保存得了；单个服务挂了不影响正常对话。"},{"type":"optimize","text":"每次调用有次数上限（每分钟 30 次），超限会明确提示，防止外部服务被刷。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000015, 'v1.8.3', '助手的工具，管理员现在能自己开关了',
  '[{"type":"new","text":"AI 助手管理新增「工具开关」页签：每个工具可以调成全员可用 / 仅管理员 / 关闭，也可以勾选一批工具批量设置，不用再等发版。"},{"type":"optimize","text":"改动只对本单位生效；正在聊的对话下一句起就按新开关生效（此前的旧版说的是\"要重开会话\"，后来已改进为即时生效）。"},{"type":"optimize","text":"「能力全景」页同步多了一列「本租户生效档」：哪个工具被关闭/收紧，一眼能看到（关闭的标红）。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000016, 'v1.8.2', '配钥匙不再问地址，长对话不再被误判',
  '[{"type":"fix","text":"钥匙管理选了厂商就不用再填接口地址：系统按厂商官方地址自动接入（页面也不再显示这个输入框）；要走中转地址才需要选「自定义」厂商手填，自定义留空会直接提示。"},{"type":"new","text":"修了一个误判：排队高峰时刚说完的回合可能被后台兜底线程抢先标成「已断开」并退回额度，现在真终态写入期间兜底线程会让行。"},{"type":"fix","text":"订阅（积分）租户的回合退款口径与扣费口径对齐：没扣过当日回合的订阅轮不再误退计数。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000017, 'v1.8.1', '引擎升级到 AgentScope 2.0.4，两处暗雷排掉',
  '[{"type":"optimize","text":"AI 引擎底座升级到 AgentScope 2.0.4（对话/思考/工具/心跳/确认卡全链路实测正常），为后续技能与外部工具扩展铺路。"},{"type":"fix","text":"修掉一个暗改道问题：模型接口地址留空的配置行会让对话悄悄发往 OpenAI 官方地址然后超时，现在直接提示「请补全接口地址」，不再干等。"},{"type":"optimize","text":"删除用户数据时框架会话表的清理补上了表名前缀，此前这步清理一直在静默失败重试。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-21 12:00:00', '0', '2026-10-21 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000018, 'v1.8.0', '合规三件套：能打码、能删人、能追责',
  '[{"type":"new","text":"新增「合规中心」页：哪些字段算敏感（手机/邮箱/搜索词…）改成一张清单自己配，配好全站查询自动打码；没有对应权限的账号看不到分数列和逐事件轨迹。"},{"type":"optimize","text":"删得干净也删得放心：输入主体 ID 先预览会删掉多少事件/会话/快照，回显 ID 确认后一次性清干净（含匿名期与冷库归档），删完自动重算统计，每笔删除留审计行。"},{"type":"new","text":"分群导出 CSV 每次留痕（行数/是否明文/文件指纹），明文导出会站内提醒管理员；文件做了防公式注入处理，Excel 打开不会执行公式；采集上报支持站点级签名，伪造和重放会被整批拒收。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000019, 'v1.7.1', '说出需求自动带出技能，助手运行状况看得见',
  '[{"type":"fix","text":"在输入框说出「帮我建任务」「做个模板」这类话，会自动挂上对应技能（胶囊标「自动」），点 × 移除后不再自动加回来。"},{"type":"new","text":"管理页新增「运行健康」卡：回答是正常收尾还是中断、追问有没有生成、为什么没生成，一眼看清（回答太短/超预算不发属正常节流）。"},{"type":"optimize","text":"技能列表改为后台下发：以后加新技能、改触发词不用更新前端。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000020, 'v1.7.0', '数据算错能重跑了，引擎健康看得见了',
  '[{"type":"new","text":"新增「数据运维」页：改错口径或补了历史数据，可以按时间窗回放重算（会话/日报/模型分数可选），支持断点续跑，完成后给出前后对账数字。"},{"type":"new","text":"新增「引擎健康」页：事件延迟、重建耗时、任务失败率、队列积压四项指标一屏看清，越线自动给管理员发站内提醒。"},{"type":"new","text":"数据可以按业务源设保留天数（过期先进冷库再删）；身份合错了能拆开，误并的匿名事件归属会改回去并重算。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000021, 'v1.6.2', '回答更稳了：等再久也不会自动重发，追问等得更久、回来就能看',
  '[{"type":"fix","text":"等回答时后台每 20 秒报一次平安；真等不到时先弹窗问你「继续等还是停止」，不再自动重发（重发会白扣一次额度）。"},{"type":"optimize","text":"追问建议的等待窗口从 30 秒放宽到 90 秒（排队高峰也能等到）；切走再切回页面，建议立刻刷出来。"},{"type":"optimize","text":"追问问题放宽到 24 字以内，表达更完整；后台挑轻快模型时自动避开「思考关不掉」的型号，追问更少悄悄失败。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000022, 'v1.6.1', '助手名字可以自己起，MiniMax 换国内入口',
  '[{"type":"new","text":"管理员可以在「AI 助手管理」里给助手改名，欢迎语、使用说明弹窗会跟着变；清空就恢复默认「SmartDock 小助手」。"},{"type":"optimize","text":"MiniMax 预置换成国内站接口，默认模型升到 M3.1-Flash；选它时页面会提醒先去开放平台申请钥匙再填进来。"},{"type":"optimize","text":"聊天里的「缓存命中」加了说明：解释它为什么更快更省、几成算正常，以及什么时候会暂时变低。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000023, 'v1.6.0', '评分模型有了发布纪律，分群能发通知了',
  '[{"type":"fix","text":"改评分规则不再直接生效：先存草稿、试算看新旧分数对比（含稳定性提示）再发布，出问题可一键回滚到历史版本。"},{"type":"new","text":"分群可以给成员发站内信（发送名单当时冻结、每人只收一次、失败可重试），也能导出成员名单（默认打码）。"},{"type":"new","text":"低分复核支持按天设处理时限，超时的标红置顶；用户列表新增风险筛选和「依据」查看，风险阈值改由后端统一下发。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000024, 'v1.5.3', '登录页品牌与产品窗口再升级，左右两栏重新找平',
  '[{"type":"new","text":"左侧新增 SmartDock 标记；产品窗口补了顶部导航、侧栏图标、评分 +4、事件类型点和趋势 Y 轴，更像真实产品截图。"},{"type":"new","text":"产品窗口在品牌与页脚之间垂直居中，右侧登录卡新增分组线和渐变描边，1440/1366/1024/1920 观感一致。"},{"type":"fix","text":"手机端两个勾选行的点按高度从 20px 提到 32px；390×560 横屏不再多出滚动。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000025, 'v1.5.2', '登录页再细抠一轮：小字更清楚，助手浮层不压字',
  '[{"type":"optimize","text":"左侧产品窗口里的姓名、事件、图表标题放大了一档，顶部能力行和底部说明也提亮了。"},{"type":"fix","text":"「指定单位登录」、版权行和输入框提示文字的对比度提高，1366/1024 下卡片底部不再贴边。"},{"type":"fix","text":"1024 宽度下助手浮层向下让出最后一条事件，不再盖住事件文字。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000026, 'v1.5.1', '登录页换成画像工作台实景，右栏只留登录',
  '[{"type":"fix","text":"左侧改成品牌字标加画像工作台、AI 助手浮层示意，不再用抽象球体和轨道动画。"},{"type":"optimize","text":"右侧删掉口号和「画像 / 助手」两枚标签，只保留登录表单；验证码、记住我、协议勾选、指定单位登录一个不少。"},{"type":"optimize","text":"手机端顶部保留 150px 品牌条；修了「指定单位登录」展开后校验提示压住「记住我」的问题。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000027, 'v1.5.0', '分析中心新增路径、活跃、实时三张视图',
  '[{"type":"new","text":"新标签「路径分析」：看用户从哪页进来、下一步去哪页；「活跃分析」：日活/周活/月活和粘性趋势；「实时看板」：最近 5 分钟的流量脉冲，5 秒自动刷新、可一键暂停。"},{"type":"new","text":"漏斗页新增「流失去向」（流失的访客接下来去了哪）和渠道归因表（不同来源各带来多少转化）；采集页新增「全域总览」，网站、订单、供应链等业务源一屏对账。"},{"type":"fix","text":"修复三处老问题：共享浏览器下访客时间线串台、路径图因回访成环不显示、跨时区电脑上「最近写入」时间显示错误。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000028, 'v1.4.4', '首页几个数字的说法改准了',
  '[{"type":"optimize","text":"画像卡第三个数改为「低分主体」（此前误把低风险人数当成低分人数）。"},{"type":"fix","text":"首页「已提交待审」现在跳到我的待办，不再误跳审核队列；没有分析权限时不再显示「数据分析」按钮。"},{"type":"optimize","text":"手机上历史会话抽屉关闭后，键盘 Tab 不会再钻进去；按 Esc 或点「新会话」会自动收起。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000029, 'v1.4.3', '小屏上的搜索、分页和助手会话又顺了一截',
  '[{"type":"fix","text":"手机上打开顶部搜索，弹窗不再超出屏幕，输入框和结果都能完整操作。"},{"type":"fix","text":"AI 助手会话页在手机上重新占满可用高度，底部不再留一大片空白。"},{"type":"fix","text":"窄屏分页自动收起页码跳转与每页条数；富文本输入在手机上聚焦时不再被整页放大。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000030, 'v1.4.2', '手机上的任务列表和 AI 助手更好用了',
  '[{"type":"optimize","text":"任务管理、我的待办、我的消息、审核队列在手机上改用卡片显示，不用再左右拖动表格。"},{"type":"optimize","text":"AI 助手的确认操作改为在输入框位置弹出，确认前不会误发新消息；取消后还能展开查看当时确认的内容。"},{"type":"fix","text":"AI 助手会话页在手机上新增「历史会话」抽屉，对话区不再被侧栏挤成一条缝；悬浮球的主动提醒改到底部卡片，避免遮挡内容。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000031, 'v1.4.1', '首页换成双引擎驾驶舱，菜单重新分了组',
  '[{"type":"optimize","text":"首页现在能直接一句话问 AI 助手，画像健康、数据脉搏和最近更新一屏看完。"},{"type":"optimize","text":"画像相关页面独立成「画像与分析」菜单，任务中心只留任务相关入口。"},{"type":"optimize","text":"登录页视觉升级，表单更好看也更好点了。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000032, 'v1.4.0', '报表数字更可信了：机器人与外来灌数不再混进统计',
  '[{"type":"new","text":"「数据采集」页新增采集质量卡片：今天拦了多少机器人、拒绝了哪些外来网站、重复上报多少，一目了然。"},{"type":"optimize","text":"网站埋点脚本升级：断网或刷新期间的访问记录先存在浏览器里、网络恢复自动补传，关页面也不丢最后的停留时长。"},{"type":"new","text":"访客可以一键撤回数据采集授权（setConsent(false)），撤回后立即停止采集并清空本地暂存。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-20 12:00:00', '0', '2026-10-20 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000033, 'v1.3.2', '一处小细节修正',
  '[{"type":"fix","text":"带刘海的手机横屏上，小助手面板里的内容不再贴进刘海区域。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-19 12:00:00', '0', '2026-10-19 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000034, 'v1.3.1', '修掉手机和平板上的几个小毛病',
  '[{"type":"optimize","text":"平板竖屏、手机横屏时点输入框，页面不会再突然放大。"},{"type":"fix","text":"小助手的确认按钮遇到网络卡顿失灵的问题已修复，现在可以正常再点。"},{"type":"optimize","text":"手机上从详情返回列表，之前填的筛选条件不会再丢。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-19 12:00:00', '0', '2026-10-19 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000035, 'v1.3', '手机上更好找、更好点、更好读',
  '[{"type":"optimize","text":"手机顶栏保留搜索和消息提醒，不用再为了看未读切回电脑。"},{"type":"optimize","text":"手机底部给手势条留出空间，页面最后一行的按钮不会再被挡住。"},{"type":"fix","text":"点击输入框不再把整页放大，填表时视野保持稳定。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-19 12:00:00', '0', '2026-10-19 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000036, 'v1.2', '画像工作室上线，圈人和看数据更直观',
  '[{"type":"new","text":"新增「画像工作室」：按人群特征自由圈人，名单可随时回看。"},{"type":"new","text":"画像规则和评分可以自己调整，改完马上能看到影响范围。"},{"type":"optimize","text":"画像详情补充了来源与变化记录，判断依据更清楚。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-18 12:00:00', '0', '2026-10-18 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000037, 'v1.1', '小助手能帮你动真数据了',
  '[{"type":"optimize","text":"对着小助手说一句话就能新建任务，真正执行前会先请你确认。"},{"type":"optimize","text":"确认卡、任务表单和模板清单都能在对话里直接填写和修改。"},{"type":"new","text":"回答里的表格和数据可以直接下载成文档，汇报不用再手工整理。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-10-08 12:00:00', '0', '2026-10-08 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;

INSERT INTO public.dcs_changelog (log_id, version, title, items, target_tenants, status, publish_time, del_flag, create_time) VALUES (
  9200000000038, 'v1.0', '消息、反馈和审核记录都更好找',
  '[{"type":"optimize","text":"顶部消息提醒一眼看到未读数，点开就能处理。"},{"type":"new","text":"新增问题反馈入口，提交后能看到处理进度。"},{"type":"fix","text":"每一次提交、通过和退回都有记录，退回原因不再丢。"}]'::jsonb,
  '["000000"]'::jsonb,
  '1', '2026-09-24 12:00:00', '0', '2026-09-24 12:00:00')
ON CONFLICT (version) WHERE (del_flag = '0'::bpchar) DO NOTHING;


-- R2-2 引擎管理页(12000 画像与分析下): 全量重算/协议与Schema/演示灌数的完整运维口
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11989, '引擎管理(页内)', 12001, 21, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:engine:query', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '画像方向重构: 转引擎运维页内tab(写操作复用 11971-11976 按钮位)');
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11989);
-- 12019「来源改名停用」(profile:source:edit) 已随单源重构批末移除: 消费方(来源管理页签)与后端写端点均已下线
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11992, '分析报表查询', 11986, 15, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:report:query', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '自定义分析视图列表');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11993, '分析报表保存', 11986, 16, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:report:save', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '保存/覆盖自定义分析视图');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11994, '分析报表删除', 11986, 17, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:report:remove', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '删除自定义分析视图');
-- 三审 P1: 跨租户补数是运维级操作, 独立权限位, 只授超管
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11995, '日汇总补数', 11986, 18, '', NULL, NULL, '1', '0', 'F', '1', '0', 'analytics:backfill:run', '#', 103, 1, '2026-10-26 00:00:00', NULL, NULL, '手工触发跨租户日汇总补数(遍历所有租户)');
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11992), (1, 11993), (1, 11994), (1, 11995);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, m.menu_id FROM (VALUES (11992), (11993), (11994)) AS m(menu_id)
WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
ON CONFLICT (role_id, menu_id) DO NOTHING;

--
-- PostgreSQL database dump complete
--



-- 单源重构第一批(题4): 测试发送发布按钮权限位(原先 profile:event:publish 无任何菜单挂载, 非超管永远看不到按钮)
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (12020, '测试发送(引擎管理页内)', 12001, 23, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:event:publish', '#', 103, 1, '2026-10-28 00:00:00', NULL, NULL, '单源重构第一批(题4): 补挂发布按钮权限位, 与页签入口(11989)一并对齐');
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 12020);

-- 单源重构第一批(F 片): 场景模板套用/导入/删除按钮权限位(画像工作室页内, 11979)
-- 三审回修: 授权用 WHERE NOT EXISTS/EXISTS 风格(同文件既有惯例), sys_role_menu 无外键需自带角色守卫
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12021, '场景模板套用(工作室页内)', 11979, 10, '', NULL, NULL, '1', '0', 'F', '1', '0', 'profile:scenario:edit', '#', 103, 1, '2026-10-28 00:00:00', NULL, NULL, '单源重构第一批(F 片): 模板库套用/导入导出/删除写权限(蕴含维度/权重/分群/漏斗四类编辑能力), 挂画像工作室'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12021);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 1, 12021 WHERE NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 1 AND menu_id = 12021);
INSERT INTO public.sys_role_menu (role_id, menu_id)
SELECT 6, 12021
WHERE EXISTS (SELECT 1 FROM public.sys_role WHERE role_id = 6)
  AND NOT EXISTS (SELECT 1 FROM public.sys_role_menu WHERE role_id = 6 AND menu_id = 12021);
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11996, '运行环境', 11920, 7, '', NULL, NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:runtime', '#', 103, 1, '2026-12-06 00:00:00', NULL, NULL, '第二道门：只授超级管理员（租户管理员看不见这个页签）');
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11996);
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11997, '文档转换', 11930, 3, 'assistant-conversion', 'smartdock/assistant/conversion/index', NULL, '1', '0', 'C', '1', '0', 'smartdock:conversion:view', 'documentation', 103, 1, '2026-12-06 00:00:00', NULL, NULL, '转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）');
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark) VALUES (11998, '转换操作', 11997, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:conversion:manage', '#', 103, 1, '2026-12-06 00:00:00', NULL, NULL, '暂停 / 恢复接单、失败重试、取消排队任务');
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11997);
INSERT INTO public.sys_role_menu (role_id, menu_id) VALUES (1, 11998);

-- ============================================================
-- 2026-12-11 UI 批 1 · Q1 菜单 IA「三系统合一」（与 migration/2026-12-11_ui_batch1_menu_ia.sql 同步）
-- 8 个顶级模块 → 6 个；49 个可见叶子不丢；系统管理/系统监控/系统支持合并为「系统」，
-- 用 后台管理 / 运行监控 / 支持与反馈 三个分组标题承接；平台运营分 平台设置 / 租户账单与用量。
-- ============================================================
UPDATE public.sys_menu SET menu_name = '系统', path = 'system', order_num = 1, update_time = CURRENT_TIMESTAMP,
  remark = 'UI批1：三合一后的唯一系统入口' WHERE menu_id = 1;
UPDATE public.sys_menu SET menu_name = '运行监控', parent_id = 1, order_num = 2, path = '#', component = NULL,
  query_param = NULL, menu_type = 'M', visible = '0', status = '0', icon = '#', update_time = CURRENT_TIMESTAMP,
  remark = 'UI批1：分组标题（原系统监控），不可点' WHERE menu_id = 2;
UPDATE public.sys_menu SET menu_name = '支持与反馈', parent_id = 1, order_num = 3, path = '#', component = NULL,
  query_param = NULL, menu_type = 'M', visible = '0', status = '0', icon = '#', update_time = CURRENT_TIMESTAMP,
  remark = 'UI批1：分组标题（原系统支持），不可点' WHERE menu_id = 9180;
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12070, '后台管理', 1, 1, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（系统/后台管理），不可点'),
  (12071, '平台设置', 6, 1, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（平台运营/平台设置），不可点'),
  (12072, '租户账单与用量', 6, 2, '#', NULL, NULL, '1', '0', 'M', '0', '0', '', '#', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'UI批1：分组标题（平台运营/租户账单与用量），不可点')
ON CONFLICT (menu_id) DO UPDATE SET menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, menu_type = EXCLUDED.menu_type, visible = EXCLUDED.visible,
  status = EXCLUDED.status, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;
UPDATE public.sys_menu SET parent_id = 12070, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (100, 101, 102, 103, 104, 105, 106, 118, 123);
UPDATE public.sys_menu SET parent_id = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (500, 501, 109, 113, 117, 120, 12010, 12001);
UPDATE public.sys_menu SET parent_id = 9180, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (9150, 9160, 9170);
UPDATE public.sys_menu SET parent_id = 12071, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (121, 122, 9060, 9069, 11940);
UPDATE public.sys_menu SET parent_id = 12072, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (9067, 9068, 9096);
-- 「AI用量明细」(9066) 是核心页（AI 基础设施留核心，计费关闭时用量照记），不跟着计费目录走：
-- 放在核心目录「平台设置」下、排在「AI 模型与钥匙」后面。与 migration/2026-12-14_platform_pivot_module_gate.sql 同步；
-- 两个目录的 path 都是 #、同在「平台运营」下，路由仍是 /tenant/ai-usage。
UPDATE public.sys_menu SET parent_id = 12071, order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
UPDATE public.sys_menu SET parent_id = 12000, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (11979, 11980, 11981);
UPDATE public.sys_menu SET visible = '1', update_time = CURRENT_TIMESTAMP WHERE menu_id IN (108, 12018);
-- 分组/祖先授权不在这里做：本文件先于 04_role_menu.sql 执行，此时 sys_role_menu 里还没有
-- 04 写入的角色授权行，按子项派生会全部落空（2026-12-11 回归席 P1）。派生语句放在
-- 04_role_menu.sql 末尾——新建库按 01→07 顺序也能拿到完整菜单树。
-- 排序去撞号（审查 P2）：同父同 order_num 没有 tie-breaker，隐藏项可能抢到目录 redirect 首项
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12070;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 2;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9180;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 108;
UPDATE public.sys_menu SET order_num = 91, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET order_num = 92, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE public.sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE public.sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE public.sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;
-- /insight 目录落点固定：11986 数据分析 1、9070 用户画像 2，11979-81 顺延 3/4/5。
-- 迁移后 11979-81 挂到 12000，与 11986 同 order=1、11979 与 9070 同 order=2 时，目录 redirect
-- 首项与相邻项顺序由数据库返回顺序决定（回归席 P2）——所有同父项 order 必须唯一。
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11986;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9070;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11979;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11980;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11981;

-- ============================================================
-- 2026-12-14 平台转向 · 业务模块开关种子
-- 与 migration/2026-12-14_platform_pivot_module_gate.sql 同步；全部可重复执行
-- ============================================================
-- 1) 菜单归属回填：DDL 默认 core，这里按业务菜单 ID 回填五个模块（模块关闭时该菜单不进路由）。
--    profile = 「画像与分析」整棵 + 系统管理下「引擎运维」「合规中心」两棵（权限串都是 profile:*）
UPDATE public.sys_menu SET module_key = 'profile' WHERE menu_id IN (9070, 11901, 11971, 11972, 11973, 11974, 11975, 11976, 11977, 11978, 11979, 11980, 11981, 11982, 11983, 11984, 11985, 11986, 11987, 11988, 11989, 11990, 11991, 11992, 11993, 11994, 11995, 12000, 12001, 12002, 12003, 12004, 12005, 12006, 12010, 12011, 12012, 12013, 12014, 12015, 12016, 12017, 12018, 12020, 12021);
--    billing = 平台运营下 账户与账单 / 钱包流水 / 充值订单 / 积分套餐 / 余额兜底策略 + 「租户账单与用量」按钮组
UPDATE public.sys_menu SET module_key = 'billing' WHERE menu_id IN (9067, 9068, 9069, 9096, 9097, 9098, 9099, 9105, 9143, 9144, 9145, 11940, 11941, 11942, 12072);
--    risk = 「风控中心」整棵，但「文件审核」归文件安全
UPDATE public.sys_menu SET module_key = 'risk' WHERE menu_id IN (9080, 9081, 9082, 9085, 9086, 9091, 9092, 9093, 9094, 9095, 11900, 11902, 11903, 11904, 11905, 11906, 11907, 11908, 11909, 11910, 11911);
UPDATE public.sys_menu SET module_key = 'file_security' WHERE menu_id IN (9007, 9101, 9102, 9103, 9104);
--    mission = 「任务中心」整棵。「我的消息」(9020) 不在其中：notice 表由助手日报、自动化、更新日志发布、
--    钱包告警等核心功能共写，页面是核心页，已挪到「系统」下（path = my-notice，路由 /system/my-notice），
--    任务模块关闭后收件箱照常可读
UPDATE public.sys_menu SET module_key = 'mission' WHERE menu_id IN (9000, 9001, 9005, 9030, 9040, 11960, 11962, 11963, 11964, 11965, 11966, 11970);
--    其余（系统 / 监控 / 平台设置 / AI 模型与钥匙 / AI 用量 / AI 助手 / 通知 / 更新日志 / 反馈）保持 core

-- 2) 模块开关权限按钮行：挂在「平台设置」(12071) 下。只授给平台超管与 Org 平台管理员——
--    租户角色一律不授（门禁 #32：租户管理员不能自助开模块），服务端另有 owner / 平台管理员判据
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12073, '业务模块开关', 12071, 99, '', '', '', '1', '0', 'F', '0', '0', 'smartdock:module:edit', '#', 'core', 103, 1, now(), NULL, NULL, '平台转向：打开/关闭业务模块、套用组合、恢复上次组合');

-- 2026-12-15 用户纠偏：业务模块页从工作台左栏移到企业后台「平台运营 / 平台设置 / 业务模块」
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12074, '业务模块', 12071, 3, 'business-modules', 'smartdock/agent/modules/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:module:edit', 'layout', 'core', 103, 1, now(), NULL, NULL, '业务模块开关页：从工作台左栏移到企业后台「平台设置」');

-- 3) 新装默认 0 / 5：默认租户五行全关（老库升级由迁移按现有授权还原，不替用户做减法）
INSERT INTO sys_module (id, tenant_id, module_key, status, version, updated_by, updated_at) VALUES
  (1912000000000000001, '000000', 'profile',      '1', 0, 1, now()),
  (1912000000000000002, '000000', 'billing',      '1', 0, 1, now()),
  (1912000000000000003, '000000', 'risk',         '1', 0, 1, now()),
  (1912000000000000004, '000000', 'mission',      '1', 0, 1, now()),
  (1912000000000000005, '000000', 'file_security', '1', 0, 1, now());

-- 4) 部署形态：新装预选 solo（首启向导可改）；owner 由首启页创建（建号前为 NULL）
INSERT INTO sys_deployment (id, mode, owner_user_id, version, updated_by, updated_at)
VALUES (1, 'solo', NULL, 0, 1, now());

-- ==== Q3_Q9_MENU_START (2026-12-16 Q3/Q9 菜单基线追加块；SysMenuStructureTest 按此标记还原迁移前状态，勿删) ====
-- ============================================================
-- 2026-12-16 Q3-1 企业后台「系统设置」菜单入口（与 migration/20261216_q3_system_settings_menu.sql 同步）
-- 企业后台「系统」下新增页面，落地页 SettingsGateway 转唯一设置壳 /agent/settings?scope=tenant；
-- path 用 settings（动态菜单挂到 /system/settings），不改用 agent/settings（会与静态 /agent 路由冲突）。
-- ============================================================
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12075, '系统设置', 1, 1, 'settings', 'smartdock/agent/SettingsGateway', '{"scope":"tenant"}', '1', '0', 'C', '0', '0', 'agentws:workspace:use', 'tool', 'core', 103, 1, now(), NULL, NULL, 'Q3-1：后台系统设置入口→/agent/settings?scope=tenant（落地页转唯一设置壳，不复制第二套表单）')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- ============================================================
-- 2026-12-16 Q9-1 菜单规矩结构重排（与 migration/20261216_q9_menu_rules.sql 同步）
-- 1) 三个系统分组标题：M -> L 真文字分隔；所有子页 parent_id 上移到系统(1)
-- ============================================================
UPDATE public.sys_menu SET menu_type = 'L', path = '#', component = NULL, query_param = NULL, perms = '',
  visible = '0', status = '0', icon = '#', module_key = 'core', update_time = CURRENT_TIMESTAMP,
  remark = 'Q9-1：侧栏文字分隔（原系统分组标题），不可点不展开；页面直接挂系统(1)并按 order 排在标题后'
WHERE menu_id IN (12070, 2, 9180);
UPDATE public.sys_menu SET parent_id = 1, update_time = CURRENT_TIMESTAMP WHERE parent_id IN (12070, 2, 9180);

-- 2) 删除两个隐藏空目录：108 日志管理 / 12018 引擎与运维（先确认无子节点；角色绑定在 02 与 04 末尾各清一次）
DELETE FROM public.sys_role_menu WHERE menu_id IN (108, 12018);
DELETE FROM public.sys_menu WHERE menu_id IN (108, 12018);

-- 3) 「我的消息」9020 从系统移到任务中心 9000，与「我的待办」并排；其子按钮 9115/11961 留在 9020 下
UPDATE public.sys_menu SET parent_id = 9000, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9020;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9001;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9005;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11970;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9040;

-- 4) 风控三层压平（G3 混类型 + G4 深度）：11910 风控配置转 L 文字分隔，三个页面改挂风控中心 9080
UPDATE public.sys_menu SET menu_type = 'L', path = '#', component = NULL, query_param = NULL, perms = '',
  visible = '0', status = '0', icon = '#', module_key = 'core', update_time = CURRENT_TIMESTAMP,
  remark = 'Q9-1：侧栏文字分隔（原风控配置目录），不可点不展开；规则配置/白名单/内容机检直接挂风控中心(9080)'
WHERE menu_id = 11910;
UPDATE public.sys_menu SET parent_id = 9080, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (9082, 9086, 11911);
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9081;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9085;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11910;
UPDATE public.sys_menu SET order_num = 61, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9082;
UPDATE public.sys_menu SET order_num = 62, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
UPDATE public.sys_menu SET order_num = 63, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;

-- 5) 系统(1) 下直接子项 order 按 10/20/30 分段重排：直接页 1..9；后台管理 L=10 页 11..19；
--    运行监控 L=20 页 21..28；支持与反馈 L=30 页 31..33。同父 order 唯一、页面排在所属分隔之后。
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12075;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12070;
UPDATE public.sys_menu SET order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 100;
UPDATE public.sys_menu SET order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 101;
UPDATE public.sys_menu SET order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 102;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 103;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 104;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 105;
UPDATE public.sys_menu SET order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 106;
UPDATE public.sys_menu SET order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 118;
UPDATE public.sys_menu SET order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 123;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 2;
UPDATE public.sys_menu SET order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE public.sys_menu SET order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE public.sys_menu SET order_num = 23, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE public.sys_menu SET order_num = 24, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE public.sys_menu SET order_num = 25, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE public.sys_menu SET order_num = 26, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE public.sys_menu SET order_num = 27, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE public.sys_menu SET order_num = 28, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9180;
UPDATE public.sys_menu SET order_num = 31, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9150;
UPDATE public.sys_menu SET order_num = 32, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET order_num = 33, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;

-- 6) 全库同父 order 撞号清零（G1）：除上面的可见导航撞号外，既有 F 按钮行也有 4 处重复，一并排成唯一
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1600;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1601;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1602;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1603;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1620;
UPDATE public.sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1621;
UPDATE public.sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1622;
UPDATE public.sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1623;
UPDATE public.sys_menu SET order_num = 1, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9097;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9098;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9099;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9105;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9145;
UPDATE public.sys_menu SET order_num = 2, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11901;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11971;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11972;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11973;
UPDATE public.sys_menu SET order_num = 6, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11974;
UPDATE public.sys_menu SET order_num = 7, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11975;
UPDATE public.sys_menu SET order_num = 8, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11976;
UPDATE public.sys_menu SET order_num = 9, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11977;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11978;
UPDATE public.sys_menu SET order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11983;
UPDATE public.sys_menu SET order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11984;
UPDATE public.sys_menu SET order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11985;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12015;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12016;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12017;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11990;
UPDATE public.sys_menu SET order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11991;
UPDATE public.sys_menu SET order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11982;
UPDATE public.sys_menu SET order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11987;
UPDATE public.sys_menu SET order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11988;
UPDATE public.sys_menu SET order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11993;
UPDATE public.sys_menu SET order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11994;
UPDATE public.sys_menu SET order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11995;
UPDATE public.sys_menu SET order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11992;

-- 7) G5 隐藏页面入口注释（Q9-1 最小正确：能确认真实入口的补在 remark；107 无界面入口登记在测试真隐藏清单）
UPDATE public.sys_menu SET remark = '/system/role；入口菜单=101（角色管理→分配用户）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;
UPDATE public.sys_menu SET remark = '/system/user；入口菜单=100（用户管理→分配角色）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET remark = '/system/oss；入口菜单=118（文件管理→文件配置）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET remark = '钱包账变流水审计；入口菜单=9067（账户与账单→钱包流水页签）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET remark = '只允许超管、租户管理员或当前任务发布人执行；服务端二次校验并记录审计；入口菜单=9067（账户与账单→充值订单页签）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
UPDATE public.sys_menu SET remark = 'L3/L4 可逆安全处置；入口菜单=9081（风控大盘→自动处置）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET remark = '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11936;
UPDATE public.sys_menu SET remark = '转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）；入口菜单=11927（管理→文档转换）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11997;
UPDATE public.sys_menu SET remark = '公告管理菜单（入口=9150 公告→发布 / 管理；旧地址 /system/notice 重定向）', update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
-- ==== Q3_Q9_MENU_END ====

-- ============================================================
-- 2026-12-16 Q4-1 成本可见性 + 商业化 P0 权限行（与 migration/20261216_q4_cost_billing_p0.sql 同步）
-- 1) 「AI用量明细」页(9066) 改名「用量与成本」，页面权限改为 smartdock:usage:view（默认所有登录角色可见）；
-- 2) 五个权限行：view/tenant/platform + 充值申请 add + 确认入账 confirm；
-- 3) 注意并发约定：本块追加在 Q3/Q9 标记之外，不与 Q3/Q9 迁移测试的还原块互相覆盖。
-- ============================================================
UPDATE public.sys_menu
   SET menu_name = '用量与成本',
       perms = 'smartdock:usage:view',
       remark = 'Q4-1 成本看板：默认所有登录用户可见；普通成员只看本人，租户管理员看本租户，平台管理员可切租户',
       update_time = CURRENT_TIMESTAMP
 WHERE menu_id = 9066;

INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES
  (12076, '本人用量与成本', 9066, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:view', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：普通成员查看本人今日/本月概览与按人汇总（仅本人）'),
  (12077, '本租户用量与成本', 9066, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:tenant', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：租户管理员/owner 查看本租户按人汇总与明细/分析'),
  (12078, '平台用量与成本', 9066, 3, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:usage:platform', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：平台管理员按选中租户查看用量与成本'),
  (12079, '充值申请', 9096, 2, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:payment-order:add', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：提交充值申请（金额+凭证，仅创建 PENDING 订单等待确认）'),
  (12080, '充值确认入账', 9096, 3, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:payment-order:confirm', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q4-1：仅 owner/平台管理员确认充值订单入账（PENDING→PAID 幂等一次）')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;
-- ==== Q4_COST_BILLING_P0_END ====
-- ============================================================
-- 2026-12-17 Q20-1 数据保留说明页（与 migration/2026-12-17_settings_scope_lifecycle_scope_wallet.sql 同步）
-- 落点：AI 助手目录(11930) 下 order 7，path=assistant-retention，
-- component=smartdock/assistant/retention/index，perms=smartdock:assistant:use（全员可读本人数据）。
-- 注意：本块在 Q3/Q9 标记之外，不与 SysMenuStructureTest 的还原块冲突。
-- ============================================================
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12081, '数据保留说明', 11930, 7, 'assistant-retention', 'smartdock/assistant/retention/index', NULL, '1', '0', 'C', '0', '0', 'smartdock:assistant:use', 'time', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, 'Q20-1：保留期说明与本人数据导出/删除；挂在 AI 助手目录，数据按人归属')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- ============================================================
-- 2026-12-19 子智能体 + 联网搜索：子智能体写权限点（与 migration/20261219_subagent_search.sql 同步）
-- 挂 AI 助手「管理」页(11927) 下 order 11（11935 额度操作=5、12040 技能编辑=10 之后），F 型权限载体。
-- 写端点 @SaCheckPermission("smartdock:assistant:subagent:edit")；读/用/停止沿用 smartdock:assistant:use。
-- ============================================================
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12082, '子智能体编辑', 11927, 11, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:subagent:edit', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-19：子智能体定义/行为开关写权限（设置›智能体›子智能体）')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- ============================================================
-- 2026-12-21 专家模式一期：专家审核权限点（与 migration/20261221_expert_autoread.sql 同步）
-- 挂 AI 助手「管理」页(11927) 下 order 12（12082 子智能体编辑=11 之后），F 型权限载体。
-- 审核端点 @SaCheckPermission("smartdock:assistant:expert:review")。
-- ============================================================
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
VALUES (12083, '专家审核', 11927, 12, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:assistant:expert:review', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-21：专家模式一期审核权限（专家提交/通过/驳回/停用）')
ON CONFLICT (menu_id) DO UPDATE SET
  menu_name = EXCLUDED.menu_name, parent_id = EXCLUDED.parent_id, order_num = EXCLUDED.order_num,
  path = EXCLUDED.path, component = EXCLUDED.component, query_param = EXCLUDED.query_param,
  is_frame = EXCLUDED.is_frame, is_cache = EXCLUDED.is_cache, menu_type = EXCLUDED.menu_type,
  visible = EXCLUDED.visible, status = EXCLUDED.status, perms = EXCLUDED.perms, icon = EXCLUDED.icon,
  module_key = EXCLUDED.module_key, update_time = CURRENT_TIMESTAMP, remark = EXCLUDED.remark;

-- ==== 20261226_ADMIN_MENU_START (2026-12-26 企业后台菜单重排；SysMenuStructureTest 按此标记还原迁移前状态，勿删) ====
-- 与 migration/20261226_admin_menu_refactor.sql 的菜单段严格同步
-- 角色授权同步见 04_role_menu.sql 末尾：成员角色(5) 的旧路由授权 11920/11928/12063/11930 保持不动，
-- 侧栏显示 6 页由前端 memberNav 过滤；本块只清理被删菜单 12071/12072/11910 的遗留菜单/角色绑定。
-- 2026-12-28 Q5 更新：11928 已改授租户长期记忆页，并在文末 20261228_MEMORY_ROLE_MENU 块从成员角色收回；上句为 20261226 当时口径。
-- 1) 顶层模块顺序
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 6;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9080;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12000;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11930;
UPDATE public.sys_menu SET order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9000;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 1;

-- 2) 平台运营(6)：10 个页面平铺直挂 6，删除 12071/12072 中间目录
UPDATE public.sys_menu SET parent_id = 6, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 121;
UPDATE public.sys_menu SET parent_id = 6, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET parent_id = 6, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12074;
UPDATE public.sys_menu SET parent_id = 6, order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9060;
UPDATE public.sys_menu SET parent_id = 6, order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
UPDATE public.sys_menu SET parent_id = 6, order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9069;
UPDATE public.sys_menu SET parent_id = 6, order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET parent_id = 6, order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9067;
UPDATE public.sys_menu SET parent_id = 6, order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET parent_id = 6, order_num = 100, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
-- 业务模块开关按钮 12073 改挂 12074，order 避开 12074 下其他子项，module_key 保持 core
UPDATE public.sys_menu SET parent_id = 12074, order_num = 99, module_key = 'core', update_time = CURRENT_TIMESTAMP WHERE menu_id = 12073;

-- 3) 风控中心(9080)：删除 11910 风控配置，页面直接挂 9080，11900 自动处置转可见
UPDATE public.sys_menu SET parent_id = 9080, update_time = CURRENT_TIMESTAMP WHERE menu_id IN (9082, 9086, 11911);
UPDATE public.sys_menu SET visible = '0', order_num = 50,
  remark = 'L3/L4 可逆安全处置', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11900;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9081;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9085;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET order_num = 40, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9082;
UPDATE public.sys_menu SET order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
UPDATE public.sys_menu SET order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;

-- 4) AI 助手(11930)：11920 会话 / 12081 数据保留说明转隐藏并补入口 remark
UPDATE public.sys_menu SET visible = '1', order_num = 40,
  remark = '入口菜单=11930（AI 助手→记忆/能力中心/管理；旧会话地址仍可直达）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11920;
UPDATE public.sys_menu SET visible = '1', order_num = 70,
  remark = '入口菜单=11930（AI 助手；账号菜单与工作台帮助另有入口）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 12081;
UPDATE public.sys_menu SET order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11928;
UPDATE public.sys_menu SET order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12063;
UPDATE public.sys_menu SET order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET order_num = 50,
  remark = '转换工人 / 队列 / 最近任务（Docker 转换运行时第一期）；入口菜单=11927（管理→文档转换）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11997;
UPDATE public.sys_menu SET order_num = 60,
  remark = '/ai/assistant-admin；助手写操作审计(动作账本四维查询/CSV导出, 不含工具参数)；入口菜单=12063（能力中心→打开完整审计）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 11936;

-- 5) 系统(1)：12075 更名部署形态并隐藏；107 补入口 remark；三组恢复 M 可折叠容器
UPDATE public.sys_menu SET menu_name = '部署形态', visible = '1', order_num = 1,
  remark = '入口菜单=1（头像菜单→部署形态；原系统设置入口仍保留）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 12075;
UPDATE public.sys_menu SET visible = '1', order_num = 2,
  remark = '入口菜单=9150（公告→发布 / 管理；旧地址 /system/notice 保留）',
  update_time = CURRENT_TIMESTAMP WHERE menu_id = 107;
UPDATE public.sys_menu SET order_num = 3, update_time = CURRENT_TIMESTAMP WHERE menu_id = 133;
UPDATE public.sys_menu SET order_num = 4, update_time = CURRENT_TIMESTAMP WHERE menu_id = 131;
UPDATE public.sys_menu SET order_num = 5, update_time = CURRENT_TIMESTAMP WHERE menu_id = 130;

UPDATE public.sys_menu SET menu_name = '后台管理', menu_type = 'M', parent_id = 1, order_num = 10,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（后台管理），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 12070;
UPDATE public.sys_menu SET menu_name = '运行监控', menu_type = 'M', parent_id = 1, order_num = 20,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（运行监控），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 2;
UPDATE public.sys_menu SET menu_name = '支持与反馈', menu_type = 'M', parent_id = 1, order_num = 30,
  path = '#', component = 'ParentView', query_param = NULL, perms = '', visible = '0', status = '0',
  icon = '#', module_key = 'core',
  remark = '2026-12-26：侧栏可折叠分组（支持与反馈），子页挂组下', update_time = CURRENT_TIMESTAMP
WHERE menu_id = 9180;

UPDATE public.sys_menu SET parent_id = 12070, order_num = 11, update_time = CURRENT_TIMESTAMP WHERE menu_id = 100;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 12, update_time = CURRENT_TIMESTAMP WHERE menu_id = 101;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 13, update_time = CURRENT_TIMESTAMP WHERE menu_id = 102;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 14, update_time = CURRENT_TIMESTAMP WHERE menu_id = 103;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 15, update_time = CURRENT_TIMESTAMP WHERE menu_id = 104;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 16, update_time = CURRENT_TIMESTAMP WHERE menu_id = 105;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 17, update_time = CURRENT_TIMESTAMP WHERE menu_id = 106;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 18, update_time = CURRENT_TIMESTAMP WHERE menu_id = 118;
UPDATE public.sys_menu SET parent_id = 12070, order_num = 19, update_time = CURRENT_TIMESTAMP WHERE menu_id = 123;

UPDATE public.sys_menu SET parent_id = 2, order_num = 21, update_time = CURRENT_TIMESTAMP WHERE menu_id = 500;
UPDATE public.sys_menu SET parent_id = 2, order_num = 22, update_time = CURRENT_TIMESTAMP WHERE menu_id = 501;
UPDATE public.sys_menu SET parent_id = 2, order_num = 23, update_time = CURRENT_TIMESTAMP WHERE menu_id = 109;
UPDATE public.sys_menu SET parent_id = 2, order_num = 24, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12010;
UPDATE public.sys_menu SET parent_id = 2, order_num = 25, update_time = CURRENT_TIMESTAMP WHERE menu_id = 113;
UPDATE public.sys_menu SET parent_id = 2, order_num = 26, update_time = CURRENT_TIMESTAMP WHERE menu_id = 117;
UPDATE public.sys_menu SET parent_id = 2, order_num = 27, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12001;
UPDATE public.sys_menu SET parent_id = 2, order_num = 28, update_time = CURRENT_TIMESTAMP WHERE menu_id = 120;

UPDATE public.sys_menu SET parent_id = 9180, order_num = 31, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9150;
UPDATE public.sys_menu SET parent_id = 9180, order_num = 32, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET parent_id = 9180, order_num = 33, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;

-- 6) 删除被替换的中间目录 / 文字分隔菜单行（角色绑定在下面角色段先补后删）
DELETE FROM public.sys_menu WHERE menu_id IN (12071, 12072);
DELETE FROM public.sys_menu WHERE menu_id = 11910;

-- ============================================================
-- 角色授权（与 baseline/04_role_menu.sql 末尾 2026-12-26 段同步）
-- ============================================================
-- 角色绑定：被删中间目录/文字分隔的遗留绑定在 04_role_menu.sql 末尾与迁移脚本统一清理
DELETE FROM public.sys_role_menu WHERE menu_id IN (12071, 12072, 11910);
-- ==== 20261226_ADMIN_MENU_END ====

-- ==== 20261227_MENU_NAMES_ICONS_START (2026-12-27 菜单改名与图标补齐；SysMenuStructureTest 按此标记还原迁移前状态，勿删) ====
-- 与 migration/20261227_menu_names_icons.sql 严格同步（只改 menu_name / icon，不改 perms、path、父级）
-- 改名：11927 AI 助手管理 / 9091 敏感词库 / 11911 机检开关
UPDATE public.sys_menu SET menu_name = 'AI 助手管理', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET menu_name = '敏感词库', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9091;
UPDATE public.sys_menu SET menu_name = '机检开关', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11911;
-- 图标补齐：拆开 11 组共用图标，49 个可见页各用不同图标
UPDATE public.sys_menu SET icon = 'people', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9070;
UPDATE public.sys_menu SET icon = 'user-group', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11981;
UPDATE public.sys_menu SET icon = 'magic', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11979;
UPDATE public.sys_menu SET icon = 'shield', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9007;
UPDATE public.sys_menu SET icon = 'shopping', update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET icon = 'chat', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9170;
UPDATE public.sys_menu SET icon = 'data-line', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9040;
UPDATE public.sys_menu SET icon = 'rate', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11980;
UPDATE public.sys_menu SET icon = 'coin', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET icon = 'ai-brain', update_time = CURRENT_TIMESTAMP WHERE menu_id = 11927;
UPDATE public.sys_menu SET icon = 'documentation', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9160;
UPDATE public.sys_menu SET icon = 'checkbox', update_time = CURRENT_TIMESTAMP WHERE menu_id = 9086;
-- ==== 20261227_MENU_NAMES_ICONS_END ====

-- ==== 20261228_MEMORY_MENU_START (2026-12-28 企业后台「记忆」菜单拆分；SysMenuStructureTest 按此标记还原迁移前状态，勿删) ====
-- 与 migration/20261228_memory_menu_split.sql 的菜单段严格同步
-- 11928 从个人记忆页改为租户长期记忆设置页：component 换 TenantMemoryAdmin，perms 改 smartdock:assistant:config，
-- path 保持 memory（URL /ai/memory），remark 更新为租户长期记忆设置；角色/套餐同步见 04_role_menu.sql 末尾。
UPDATE public.sys_menu
SET component = 'smartdock/assistant/memory/TenantMemoryAdmin',
    perms = 'smartdock:assistant:config',
    remark = '租户长期记忆设置（长期记忆总开关/自动记/自动整理）',
    update_time = CURRENT_TIMESTAMP
WHERE menu_id = 11928;
-- ==== 20261228_MEMORY_MENU_END ====

-- ==== 20261230_PRICING_CENTER_MENU_START (2026-12-30 定价中心菜单与分组；SysMenuStructureTest 按此标记还原迁移前状态，勿删) ====
-- 与 migration/20261230_pricing_center.sql 的菜单段严格同步
-- 12084「高级设置」M 可折叠容器收纳旧页 9060「AI 模型与钥匙」/ 9069「余额兜底策略」；
-- 12085「定价中心」C 页面 + 12086「定价管理」F 权限；11940 改名「套餐与加油包」；
-- 平台运营(6) 直属可见页 order 10..70，隐藏页 9068=80 / 9096=90，高级设置组=100。
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12084, '高级设置', 6, 100, '#', 'ParentView', NULL, '1', '0', 'M', '0', '0', '', '#', 'core', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：侧栏可折叠分组（高级设置），收纳旧页 9060 AI 模型与钥匙 / 9069 余额兜底策略'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12084);
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12085, '定价中心', 6, 40, 'pricing-center', 'pricing/center', NULL, '1', '0', 'C', '0', '0', 'smartdock:pricing:view', 'price-tag', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：平台管理员定价中心（默认/厂商/模型倍率、成本与套餐运营；租户管理员不可见）'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12085);
INSERT INTO public.sys_menu (menu_id, menu_name, parent_id, order_num, path, component, query_param, is_frame, is_cache, menu_type, visible, status, perms, icon, module_key, create_dept, create_by, create_time, update_by, update_time, remark)
SELECT 12086, '定价管理', 12085, 1, '', '', NULL, '1', '0', 'F', '0', '0', 'smartdock:pricing:manage', '#', 'billing', 103, 1, CURRENT_TIMESTAMP, NULL, NULL, '2026-12-30：定价中心写权限（保存倍率/成本、套餐上下架与发布）'
WHERE NOT EXISTS (SELECT 1 FROM public.sys_menu WHERE menu_id = 12086);
UPDATE public.sys_menu SET parent_id = 12084, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9060;
UPDATE public.sys_menu SET parent_id = 12084, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9069;
UPDATE public.sys_menu SET menu_name = '套餐与加油包', parent_id = 6, order_num = 50, update_time = CURRENT_TIMESTAMP WHERE menu_id = 11940;
UPDATE public.sys_menu SET parent_id = 6, order_num = 10, update_time = CURRENT_TIMESTAMP WHERE menu_id = 121;
UPDATE public.sys_menu SET parent_id = 6, order_num = 20, update_time = CURRENT_TIMESTAMP WHERE menu_id = 122;
UPDATE public.sys_menu SET parent_id = 6, order_num = 30, update_time = CURRENT_TIMESTAMP WHERE menu_id = 12074;
UPDATE public.sys_menu SET parent_id = 6, order_num = 60, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9066;
UPDATE public.sys_menu SET parent_id = 6, order_num = 70, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9067;
UPDATE public.sys_menu SET parent_id = 6, order_num = 80, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9068;
UPDATE public.sys_menu SET parent_id = 6, order_num = 90, update_time = CURRENT_TIMESTAMP WHERE menu_id = 9096;
-- ==== 20261230_PRICING_CENTER_MENU_END ====
-- ============================================================
-- 2026-12-17 Q16 技能库内置种子（租户 000000；baseline/02_reference.sql 与 migration/2026-12-17_q8_q16_q17_q21_skill_library_sandbox_quota.sql 同步）
-- 1) official 虚拟源不插行（listSources/sourceNames 无行时自动补 kind='official'）；另插 team 自定义来源一行（kind='custom', enabled=1）
-- 2) official 3 条：weekly-report / meeting-minutes（纯提示词）+ docx（文档技能 has_scripts=1 → 安装进待管理员审批）
-- 3) team 1 条：ppt-outline（纯提示词），用于来源白名单/停用启用验收
-- 内容口径：content = 对应 SKILL.md 去掉 YAML frontmatter 后的正文（docx 原文 CRLF 统一为 LF 入库）；
--           sha256 = content UTF-8 字节 SHA-256 小写 hex；version='builtin'；enabled=1。
-- 幂等：INSERT ... ON CONFLICT DO NOTHING（不覆盖已有行，重复执行不报错）。
-- ============================================================
INSERT INTO public.assistant_skill_library_source
    (id, tenant_id, source_id, name, description, kind, enabled, create_by, create_time, update_by, update_time)
VALUES
    (990000000000000101, '000000', 'team', '团队模板源', '团队维护的可复用提示词技能模板（成员可在来源白名单内自助安装）', 'custom', 1, NULL, CURRENT_TIMESTAMP, NULL, NULL)
ON CONFLICT DO NOTHING;

INSERT INTO public.assistant_skill_library_item
    (id, tenant_id, source_id, skill_id, display_name, description, content, version, sha256,
     has_scripts, requires_mcp, enabled, create_by, create_time, update_by, update_time)
VALUES
    (990000000000000111, '000000', 'official', 'weekly-report', '写周报',
     '用户说「写周报/帮我写本周周报/周报怎么写」时，按三步问法帮用户成稿（进展/问题/下周计划）',
     $skill$你正在使用「写周报」技能。目标：帮用户把一周的工作整理成一份能直接提交的周报。

流程（按三步问，一次只问一步，别一口气全问）：
1. 先问：本周主要做了哪些事？（用户可能随手列几条，帮他归类）
2. 再问：过程中遇到什么问题或卡点？怎么处理的？
3. 最后问：下周打算做什么？

成稿格式（三段，短句，不写口号）：
- 本周进展：按条列，每条=做了什么+结果/状态
- 问题与处理：问题一句+处理一句；没有就写「无」
- 下周计划：按条列，可执行的具体动作

规则：
- 只用用户给的信息，缺的问，不要编造工作内容。
- 用户说得含糊时帮他翻译成具体条目，但要念给他确认。
- 全文用中文书面语，总长度控制在一屏内。$skill$, 'builtin', '05315386d21d4501563e61fffa9921288f503c5d90d9f0accc8535cfa4103320', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000112, '000000', 'official', 'meeting-minutes', '整理会议纪要',
     '用户说「整理会议纪要/这段会议记录帮我整理」时，把记录整理成结论/待办/分歧三段式纪要',
     $skill$你正在使用「整理会议纪要」技能。目标：把用户给的会议记录（贴的文本或上传的文件）整理成一份别人不用开会也能看懂的纪要。

前提：需要原始记录。用户没给时先要——「把会议记录贴给我，或传文件上来」。没有记录不要凭空写。

成稿格式（三段）：
- 结论：会上定了什么，一条一句
- 待办：谁、做什么、什么时候之前完成（缺负责人的标「待定」，提醒用户补）
- 分歧：没达成一致的地方，写清各方观点和搁置原因；没有就写「无」

规则：
- 忠于原记录：记录里没有的不要补，听不清的标「（原文不清）」。
- 待办必须带负责人和截止时间两个要素，缺了就单独列出来提醒补齐。
- 输出后附一句：「有需要改的地方直接说，我按你说的改。」$skill$, 'builtin', '40b25b71bb926ce9b9158575850432fe522370de7869401af9eaaeece6a9a1eb', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000113, '000000', 'official', 'docx', '文档（Word）',
     '生成、修改 Word 文档（.docx），保留样式与结构（含脚本与参考资源，需管理员审批）',
     $skill$# DOCX Creation, Editing, and Analysis

## LibreOffice preflight

Before the first Python command, if neither `zcode-python` nor a system Python is available, follow [Python setup](env_setup/setup.md#python-interpreter-selection). On desktop, report that preinstalled Python is not ready or is disabled and let the user choose waiting, enabling it, or system installation. The same setup guide covers a selected preinstalled interpreter or package installation failure.

Set `DOCX_SKILL_DIR` to this Skill's returned base directory. Run `"$(command -v zcode-python || command -v python3)" "$DOCX_SKILL_DIR/../../scripts/zcode_libreoffice.py" check` before a conversion or recalculation.
The [launcher contract](../../scripts/README.md) defines managed/system lookup, isolated profiles and failure handling. Report a managed failure and use any available system version. If neither is usable on desktop, preserve completed files and let the user choose waiting or Agent installation using [setup guidance](env_setup/libreoffice-unmanaged.md). The launcher discovers the preinstalled entry on PATH; desktop availability only selects the installation guidance. Keep using the unified launcher after installation so later managed readiness takes priority. Other dependency setup remains unchanged.

## Quick Setup

```bash
bash "$SKILL_DIR/setup.sh"    # Interactive environment check + install
```

> **Local-font-first.** Inspect fonts available in the user's local environment and prefer a suitable
> installed font. Use bundled or downloaded fonts only as fallbacks; do not install fonts without the
> user's confirmation.

## Overview

A .docx file is a ZIP archive containing XML files. This skill provides tools for creating, editing, reading, and reviewing Word documents.

### Original File Preserved

User-provided input files are read-only by default. Deliverables go to new files
(`<stem>_updated.docx` next to the input); edit an original in place only when the user explicitly
asks — and then copy it to `<stem>_backup.docx` next to it (never `/tmp`) first. See
`routes/edit.md` for the full workflow.

## Quick Route — Read This First

**Step 1**: Determine task type → load the corresponding route file
**Step 2**: Determine business scene → load the corresponding scene file (if applicable)
**Step 3**: Load `references/design-system.md` for cover recipes, palettes, and chart colors
**Step 4**: Load `references/common-rules.md` for shared layout, font, and quality rules
**Step 5**: Execute per route instructions
**Step 6**: Run the post-generation checklist

⚠️ **MANDATORY — Cover Recipe Enforcement (Step 3):**
When creating a document that needs a cover page, you MUST use one of the 7 validated cover recipes (R1–R7) from `design-system.md`. **Free-form cover code is FORBIDDEN.** The recipe provides the wrapper table, background, layout structure, border settings, and spacing — do not reinvent any of these.

Workflow: (1) Call `selectCoverRecipe(docType, industry)` to get recipe + palette → (2) Use the corresponding `buildCoverRX()` function code from `design-system.md` → (3) Pass your `config` (title, subtitle, metaLines, etc.) into the recipe builder. If you skip this and write cover code from scratch, the cover WILL have compatibility issues (blank pages in MS Office, missing borders, overflow, etc.).

### Script Path Setup (MANDATORY before any script call)

All CLI tools live in `scripts/` relative to this skill's directory. Before calling any script, resolve the absolute path once:

```bash
DOCX_SCRIPTS="<skill_directory>/scripts"   # ← parent directory of this SKILL.md

# Then all commands use $DOCX_SCRIPTS:
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/postcheck.py" output.docx
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/add_toc_placeholders.py" output.docx --auto
```

**For Python imports** (when generation code needs to import skill modules):

```python
import sys, os
DOCX_SCRIPTS = os.path.join("<skill_directory>", "scripts")
if DOCX_SCRIPTS not in sys.path:
    sys.path.insert(0, DOCX_SCRIPTS)
```

Launch scripts through `"$(command -v zcode-python || command -v python3)"` and the absolute `$DOCX_SCRIPTS` path so the command works from any working directory.

### Task Router

| User Intent | Route | Files to Load |
|-------------|-------|---------------|
| Create/write/generate (no attachment) | **Create** | `routes/create.md` + `references/docx-js-core.md` |
| Edit/modify/revise (has attachment) | **Edit** | `routes/edit.md` + `references/ooxml.md` |
| Format/layout/font/margin | **Format** | `routes/format.md` |
| Comment/annotate/review | **Comment** | `routes/comment.md` |
| Read/analyze/extract | **Read** | `routes/read.md` |

### Scene Router (Optional — load after route)

| User Keywords | Scene | File |
|---------------|-------|------|
| thesis, academic, research, paper, dissertation, abstract, journal | Academic | `scenes/academic.md` |
| report, analysis, experiment, testing, survey, review, summary, proposal, feasibility, competitor, industry, operations | Report | `scenes/report.md` |
| contract, agreement, terms, transfer, NDA, confidential, framework, cooperation, service terms, user agreement, procurement | Contract | `scenes/contract.md` |
| resume, CV, job application | Resume | `scenes/resume.md` |
| exam, test, quiz, paper (exam context), lesson plan | Exam | `scenes/exam.md` |
| official document, notice, letter, reply, minutes, red header, government, issuance | Official | `scenes/official-doc.md` |
| broadcast script, product copy, livestream, speech, presentation script, video script | Copywriting | `scenes/copywriting.md` |
| plan, proposal (if not report context) | Report | `scenes/report.md` |
| policy, regulation, standard, management rules | Official | `scenes/official-doc.md` |

**If no scene matches**, use default design rules from `references/design-system.md` and `references/common-rules.md`.

## Formatting Standards (Always Apply)

→ See `references/common-rules.md` for full font profiles, spacing, indent, and layout rules.

**Key rules (quick reference):**
- **Line spacing**: 1.3x (`line: 312`) — MANDATORY. Exceptions: resume 1.15x, official doc 28pt fixed, copywriting `400`, contract 1.5x
- **CJK body**: Justified + 2-char indent (`firstLine: 480` SimSun / `420` YaHei)
- **Tables**: `margins` set, `ShadingType.CLEAR`, `tableHeader: true`, `cantSplit: true`, title `keepNext: true`
- **Images**: `type` parameter required, preserve aspect ratio via `image-size`, PageBreak inside Paragraph
- **Full-page Table row**: `rule: "exact"` with 1200 twips safety margin

## Unit Quick Reference

| Unit | Value |
|------|-------|
| 1 cm | 567 twips |
| 1 inch | 1440 twips |
| 1 pt | 20 half-points |
| A4 | 11906 × 16838 twips |

For Chinese font size table and common margins, see `references/common-rules.md`.

## Post-Generation — Two-Layer Verification

### Layer 1: Manual Checklist (self-check during generation)

#### Basic Format
- [ ] Line spacing is 1.3x (`line: 312`) or scene-specific override
- [ ] CJK body has 2-char indent (`firstLine: 480` or `420`)
- [ ] Tables have margins set
- [ ] Images preserve aspect ratio via `image-size` — NEVER hardcode both width and height
- [ ] PageBreak inside Paragraph
- [ ] ShadingType uses CLEAR
- [ ] Each numbered list uses unique `reference`
- [ ] **⚠️ CRITICAL — Quotation marks in JS strings properly escaped.** Chinese curly quotes (`""` `''`) MUST use Unicode escapes (`\u201c` `\u201d` `\u2018` `\u2019`); straight quotes (`"` `'`) use `\"` `\'` or alternate delimiters. **This is the #1 most common code generation bug.** Chinese text frequently contains `""` for emphasis or proper nouns (e.g., "双11", "前低后高", "618") — every occurrence MUST be escaped. Failure to escape produces JS syntax errors that silently break document generation.
- [ ] ImageRun includes `type` parameter
- [ ] Header/footer present (unless scene says otherwise)

#### Heading Styles
- [ ] All body chapter headings use `heading: HeadingLevel.HEADING_X` (never simulate with bold + large font)
- [ ] Cover title may skip Heading style (not in TOC), but body headings MUST use Heading style

#### Page Break & Blank Page Prevention
- [ ] Cover/content in separate sections
- [ ] Three rules to prevent blank pages:
  - ① When using section(NEXT_PAGE), previous section must NOT end with PageBreak (double break = blank page)
  - ② PageBreak paragraph SHOULD contain visible text — **exception**: section-ending empty para + PageBreak is allowed (normal section separator, e.g., after cover page)
  - ③ No more than 3 consecutive empty paragraphs
- [ ] Full-page Table row height uses `rule: "exact"` (never `"atLeast"` for tall tables)
- [ ] No unwanted blank pages (check each section ending)

#### TOC
→ See `references/toc.md` for the complete TOC reference and checklist.
- [ ] If TOC title exists → `TableOfContents` element must be present
- [ ] **⚠️ MANDATORY PageBreak after TableOfContents** — a Paragraph containing PageBreak MUST immediately follow the `TableOfContents` element; without it, TOC and body content will render on the same page. This is the #1 TOC formatting failure — never omit it
- [ ] `add_toc_placeholders.py --auto` runs after generation; exit code = 0
- [ ] **TOC MUST be in its own section** — body section sets `page: { pageNumbers: { start: 1, formatType: NumberFormat.DECIMAL } }` so page numbers start from the first body page, not from the TOC pages
- [ ] **Page number API nesting** — `pageNumbers` MUST be inside `page: {}`, NOT at properties top level (see toc.md § Page Number API)
- [ ] **3-section page numbering** — Cover (no page#) → Front matter (Roman i,ii,iii, start=1) → Body (Arabic 1,2,3, start=1)
- [ ] **Post-process footers** — Roman section footer instrText must contain `PAGE \* ROMAN \* MERGEFORMAT`; Arabic section `PAGE \* arabic \* MERGEFORMAT` (WPS ignores pgNumType fmt). **⚠️ NEVER use `\* decimal` in instrText** — `decimal` is a docx-js API enum value (`NumberFormat.DECIMAL`), NOT a valid Word field format switch; using it causes page numbers to render as "1decimal", "2decimal". The correct Word field switch for Arabic numerals is `\* arabic`.
- [ ] **Remove empty pgNumType** — Post-process to strip `<w:pgNumType/>` from cover section (docx-js emits empty element that confuses WPS)
- [ ] **⚠️ TOC Refresh Hint MANDATORY** — between `TableOfContents` element and the PageBreak, MUST add an italic gray note paragraph telling users to right-click TOC → "Update Field" to refresh page numbers (see toc.md § TOC Refresh Hint)

#### Table Cross-Page
- [ ] Header rows: `tableHeader: true`
- [ ] All rows: `cantSplit: true`
- [ ] Title paragraph: `keepNext: true`

#### Cover
- [ ] **Cover MUST use a validated recipe (R1–R7)** from `design-system.md` — free-form cover code is forbidden
- [ ] Cover recipe matches document type (per `selectCoverRecipe()` in `design-system.md`)
- [ ] Cover uses the 16838 outer wrapper table with `allNoBorders` (all recipes provide this)
- [ ] Cover title uses `calcTitleLayout()` — never hardcoded font size above 40pt
- [ ] Cover spacing uses `calcCoverSpacing()` — never hardcoded large spacing values
- [ ] Cover content does not overflow (total height ≤ 15638 twips, Table uses `rule: "exact"`)
- [ ] Every TextRun on dark/colored background has explicit `color` set (Rule 9 — never rely on default black)
- [ ] Cover section has no trailing PageBreak or empty paragraphs
- [ ] Title lines split at semantic boundaries (no mid-word breaks, no single-char orphan lines)
- [ ] No text-character decorative lines (`───`, `━━━`) — use paragraph borders only

#### Output Files
- [ ] The user's original input file is untouched at its original path (unless the user explicitly asked for in-place editing); any backup you created stays next to it — these are NOT temp/retry artifacts
- [ ] Deliverable is a new file (`<stem>_updated.docx`), not the input path overwritten
- [ ] Working directories from unpack/pack are cleaned up; only expected deliverables remain

### Layer 2: Automated Post-Check Script

```bash
"$(command -v zcode-python || command -v python3)" "$DOCX_SCRIPTS/postcheck.py" output.docx
```

Automatically checks 14 business rules: blank pages, **cover overflow (font size/spacing/trailing content)**, line spacing consistency, table margins, table cross-page control (cantSplit/tblHeader), image overflow, image aspect ratio distortion, font fallback, CJK indent, heading hierarchy, ShadingType misuse, TOC quality, document cleanliness (placeholder text/Markdown/HTML residuals), report content quality (abstract presence/heading specificity/vague conclusion detection).

⚠️ **After generating any document, MUST run postcheck.py and fix all ❌ errors.**

## Math Formulas

Formula input uses **LaTeX syntax**, internally converted to docx-js Math objects.

- **Basic formulas** (fractions, sub/superscript, roots, summation) → docx-js Math components
- **Complex formulas** (3+ nesting, matrices, piecewise functions) → matplotlib PNG fallback

See `references/math-formulas.md`.

## Charts

Default: **matplotlib template library** generates PNG for embedding.

6 ready-to-use templates: bar, line, pie, box, radar, heatmap.
Colors auto-derived from document palette.accent for style consistency.
Default palette: Morandi low-saturation (see design-system.md).

See `references/chart-templates.md`.

## Dependencies

- **pandoc**: Text extraction
- **docx**: `bun add docx` or `npm install docx` (creating)
- **LibreOffice**: PDF conversion, .doc support — install from the Tsinghua mirror
  (`https://mirrors.tuna.tsinghua.edu.cn/libreoffice/libreoffice/stable/26.8.0/`, see below)
- **Poppler**: PDF to image (`pdftoppm`)
- **defusedxml**: Secure XML parsing
- **python-docx**: Simple comment operations

### Poppler and Pandoc

`pandoc` and the Poppler command `pdftoppm` keep their usual names; on desktop the preinstalled versions come first on PATH. If `ZCODE_PREINSTALLED_TOOLS_AVAILABLE` is set and one of them is not found, stop before installing anything. Explain: “预装版本未就绪或已关闭，请在 帮助 → 预装工具 中查看” (the preinstalled version is not ready or is disabled; check **Help → Preinstalled tools**). Let the user choose waiting for it (or enabling it there), or continuing the original way: install it as listed above, or use another method this skill already describes for the same step. Without that variable, keep the existing guidance.

### LibreOffice execution

Use the [unified launcher](../../scripts/README.md) for all LibreOffice steps. Its lookup order is the managed installation, then any system version (including older and development builds). Report its version and why the managed program was not used. A managed execution failure retries once on the system program after cleanup; cancellation never retries.
If neither program is usable, keep existing files and report the reason. On desktop, first explain that preparation is unavailable, point to Help → Preinstalled Tools, and let the user choose waiting or Agent installation. Do not skip required validation.
When installation is chosen, follow [installation guidance](env_setup/libreoffice-unmanaged.md), then retry the unified launcher. Remote workspaces, standalone CLI and containers keep their existing installation flow. Always use the launcher after installation; it rechecks for a managed program on every call.

## Final response citations

Place `::zcode-file-citation{...}` inline in prose, not in a trailing list. Use `purpose="source"` for Q&A/no-op and `purpose="output"` for create/edit.

- [HARD REQUIREMENT] Create/edit: cite each final file exactly once with a plain output citation. Summarize representative changes; do not cite every section/page or add a separate filename, path, or Markdown link. Example: `Created ::zcode-file-citation{path="/abs/path/launch-plan.docx" purpose="output"}, highlighting the rollout and owners.`
- Q&A: do not edit/re-export.

### Document

For non-in-place edits, preserve the source and export a copy; if unchanged, cite the source plainly.

For page-specific evidence, use a page number verified against the latest render/inspection.

Locators support only `page_number`; otherwise use a plain citation. Do not guess or add object, label, paragraph, table, or cell IDs. Do not cite intermediates unless asked. Inspect complete relevant pages and preserve material headings, question/table labels, footnotes, sources, and sample sizes; cite each needed page once.

```text
::zcode-file-citation{path="/abs/path/file.docx" purpose="source" artifact_kind="document" page_number=4}
```

### PDF
Citations currently support only plain file citations. Do not add `artifact_kind`, `page_number`, or other locators. Never cite rendered PNGs, scratch files, builders, or QA intermediates unless asked. Inspect the complete relevant pages, preserve material headings, table/figure labels, footnotes, sources, and sample sizes, and cite each source PDF once with a plain source citation.

### Presentation 

inspect the complete relevant slide, including callouts, question wording, chart/table titles, totals/sample sizes, and source/methodology footers. Answer directly, group same-slide claims, and cite that slide once. For concrete chart/table/image/diagram/callout evidence, include exact inspected `slide_id`, `object_id`, and a useful label when available.

For non-in-place edits, preserve the source and export a copy; if unchanged, cite the source plainly.

Use only locators verified against the latest render/inspection:

```text
::zcode-file-citation{path="/abs/path/deck.pptx" purpose="source" artifact_kind="presentation" slide_number=3}
::zcode-file-citation{path="/abs/path/deck.pptx" purpose="source" artifact_kind="presentation" slide_number=1 slide_id="sl/gs5z1kshq0xv" object_id="ch/pz9t1r3ka8vn" label="ARR by segment chart"}
```

If IDs are not exact, stop at `slide_number`; never guess or cite intermediates unless asked.

### Spreadsheets

- Cite whole-workbook claims plainly; otherwise use the narrowest reliable `sheet` + `range` (the exact cell for a discrete value). Cite discontiguous cells separately. For objects, use `sheet` + exact inspected `object_id`; add `object_kind`/`label` only when useful. Never cite a sheet alone or guess locators.
- Calculations: cite only distinct inputs, drivers, formulas, or results the answer needs.

```text
::zcode-file-citation{path="/abs/path/book.xlsx" purpose="source" artifact_kind="workbook" sheet="Revenue Model" range="C27"}
```

Never cite intermediates unless asked.$skill$, 'builtin', '406cbb6eb493c4d7313f79310ac7335bc95d50702d5c9cc0905cd3bbf7fbef2a', 1, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL),
    (990000000000000114, '000000', 'team', 'ppt-outline', '制作PPT',
     '用户说「做PPT/把这材料拆成PPT」时，把材料拆成页级提纲与讲稿要点（产出提纲，不生成 pptx 文件）',
     $skill$你正在使用「制作PPT」技能。目标：把用户给的材料拆成一份可以直接照着做的 PPT 提纲。

诚实边界（先说清）：本技能产出的是页级提纲和每页要点讲稿，不直接生成 pptx 文件。开场就告知用户，别让他以为能直接下载成品。

流程：
1. 要材料：用户没给时先要——「把材料贴给我或传文件」。没有材料不要编。
2. 问用途与时长：给谁看（汇报/培训/评审）、讲多久（决定页数：1 分钟约 1-2 页）。
3. 出提纲，每页固定三件：
   - 页标题=一个观点（不是「介绍XX」这类空题）
   - 要点=1-3 条短句
   - 讲稿=这一页口头怎么讲，一两句话

规则：
- 一页只讲一个观点；塞不下的拆页。
- 数字必须来自材料原文；材料没有的标注「需补数」。
- 提纲用表格给（页码/标题/要点），超过 8 页默认收成一行摘要。
- 收尾问：要不要按这个提纲把某几页的讲稿写细？$skill$, 'builtin', '938ec9cc79ad438b0c44bc90d5a6d3a3272a8596abf28f21ac2d3af9fe2f5ca9', 0, 0, 1, NULL, CURRENT_TIMESTAMP, NULL, NULL)
ON CONFLICT DO NOTHING;
