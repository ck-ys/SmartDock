-- 2026-12-12 思考参数 option-map：能力目录新增 option_map 列 + 9 行种子补表达式
--
-- 背景：拍板页 .workshop/plans/20261212-thinking-option-map-board.html（v2）Q1-1/Q5-1/Q8-1。
--       原翻译层只有两条硬编码通道（TIERS→reasoning_effort / SWITCH→thinking.type），
--       qwen 的 enable_thinking、step-5 的 output_config.effort、MiniMax 的
--       thinking.type=adaptive 等都发不出去；平衡档还直接跳过。
--       本批照本地 ZCode 的 optionSpecs.reasoningLevel.map：每行一段受限表达式，
--       以原生档为唯一变量求值成任意 JSON 补丁。
--
-- 改动：① ai_model_capability 加可空列 option_map（空 = 由 tier_kind + semantic_map
--         自动合成，等价旧行为，零行为变化）；
--       ② 只给 6 种形状 / 9 行 SEED 写表达式：deepseek-v4 系（DEEPSEEK/OPENCODE）、
--          qwen3.7 系（含 ^qwen.*$ 宽兜底）、step-5 系（STEPFUN/OPENCODE）、
--          MiniMax-M3.1-Flash、OPENROUTER 的 ^deepseek/.*$。
--
-- 口径：只 UPDATE source='SEED' AND tenant_id='000000' 的固定 id 行；
--       MANUAL 行（租户覆盖）一律不碰——它们留空时按自身 tier_kind+semantic_map
--       自动合成（与今天行为一致），要改形状由租户在覆盖弹窗里填。
--
-- 可重复执行：ADD COLUMN IF NOT EXISTS + 按主键 UPDATE 同值（重复跑无副作用）。
-- 注意：本文件只改结构与本批种子；新表的建表语句见 baseline/01_schema.sql。

ALTER TABLE public.ai_model_capability
    ADD COLUMN IF NOT EXISTS option_map text;

-- DEEPSEEK ^deepseek-v4.*$：关思考只发 thinking.type=disabled；其余档同时发开关与档位
UPDATE public.ai_model_capability SET option_map = 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}'
WHERE id = 2026100900000000101 AND source = 'SEED' AND tenant_id = '000000';

-- DEEPSEEK ^deepseek.*$（宽兜底，同形状）
UPDATE public.ai_model_capability SET option_map = 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}'
WHERE id = 2026100900000000102 AND source = 'SEED' AND tenant_id = '000000';

-- OPENCODE ^deepseek-v4.*$（同形状）
UPDATE public.ai_model_capability SET option_map = 'reasoningLevel == "disabled" ? {"thinking":{"type":"disabled"}} : {"thinking":{"type":"enabled"},"reasoning_effort":reasoningLevel}'
WHERE id = 2026101200000000153 AND source = 'SEED' AND tenant_id = '000000';

-- QWEN ^qwen3.7.*$：千问认 enable_thinking（布尔），不认 OpenAI 的 thinking.type
UPDATE public.ai_model_capability SET option_map = '{"enable_thinking": reasoningLevel == "enabled"}'
WHERE id = 2026100900000000141 AND source = 'SEED' AND tenant_id = '000000';

-- QWEN ^qwen.*$（宽兜底，同形状）
UPDATE public.ai_model_capability SET option_map = '{"enable_thinking": reasoningLevel == "enabled"}'
WHERE id = 2026100900000000142 AND source = 'SEED' AND tenant_id = '000000';

-- STEPFUN ^step-5.*$：档位藏在 output_config.effort 里
UPDATE public.ai_model_capability SET option_map = '{"output_config": {"effort": reasoningLevel}}'
WHERE id = 2026101200000000151 AND source = 'SEED' AND tenant_id = '000000';

-- OPENCODE ^step-5.*$（同形状）
UPDATE public.ai_model_capability SET option_map = '{"output_config": {"effort": reasoningLevel}}'
WHERE id = 2026101200000000152 AND source = 'SEED' AND tenant_id = '000000';

-- MINIMAX ^MiniMax-M3.1-Flash.*$：adaptive 开思考 + output_config.effort 定档
UPDATE public.ai_model_capability SET option_map = '{"thinking": {"type": "adaptive"}, "output_config": {"effort": reasoningLevel}}'
WHERE id = 2026100900000000121 AND source = 'SEED' AND tenant_id = '000000';

-- OPENROUTER ^deepseek/.*$：关思考发 reasoning.enabled=false，其余发 reasoning.effort
UPDATE public.ai_model_capability SET option_map = 'reasoningLevel == "disabled" ? {"reasoning":{"enabled":false}} : {"reasoning":{"effort":reasoningLevel}}'
WHERE id = 2026101200000000161 AND source = 'SEED' AND tenant_id = '000000';
