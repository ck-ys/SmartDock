package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.core.optionmap.OptionMap;
import com.smartdock.assistant.engine.core.optionmap.OptionMapException;
import com.smartdock.assistant.service.CapabilityService.CapabilityVo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 语义思考档 → 请求体补丁（批2 双层档位；2026-12-12 起改为 option-map 表达式）。
 *
 * <p>语义档即 {@link AssistantThinkingTierHolder} 的 fast/balanced/deep（用户唯一词汇，
 * 跨模型不变）；本件按能力目录把语义档翻译成"当前模型该在请求体里带上什么"：</p>
 * <ol>
 *   <li>能力行有 {@code option_map}（照 ZCode 的受限表达式）→ 以原生档值为唯一变量求值，
 *       得到任意 JSON 对象（thinking.type / enable_thinking / reasoning_effort /
 *       output_config.effort … 一次可写多个键）；</li>
 *   <li>没有表达式 → 按 {@code tier_kind} + 原生档值自动合成（等价旧的两通道行为：
 *       TIERS→reasoning_effort、SWITCH→thinking.type、NONE→不发）；</li>
 *   <li>语义映射缺该档的键 → 不发（保守，交服务端默认）。</li>
 * </ol>
 *
 * <p><b>平衡档不再跳过</b>（2026-12-12 拍板「显式下发」）：只要 {@code semantic_map}
 * 里有 BALANCED，就照它发——把行为从服务端默认收回到我们自己手里。</p>
 *
 * <p>表达式在装配期只解析一次（{@link OptionMap} 按原文缓存）；运行时求值失败时
 * 记 WARN 并退回自动合成，既不静默也不让一条坏规则打断整次对话。</p>
 */
public final class SemanticThinkingParams {

    private static final Logger log = LoggerFactory.getLogger(SemanticThinkingParams.class);

    private SemanticThinkingParams() {
    }

    /** 按能力目录翻译语义档（capability 为 null 按 NONE 处理=不注入） */
    public static Map<String, Object> build(CapabilityVo capability, String tier) {
        if (capability == null) {
            return Map.of();
        }
        String key = semanticKey(tier);
        Map<String, String> semanticMap = capability.getSemanticMap();
        String nativeValue = semanticMap == null ? null : semanticMap.get(key);
        if (nativeValue == null || nativeValue.isBlank()) {
            return Map.of();
        }
        String expression = capability.getOptionMap();
        if (expression != null && !expression.isBlank()) {
            try {
                return OptionMap.evaluate(expression, nativeValue);
            } catch (OptionMapException e) {
                log.warn("[AssistantThinkingTier] 补丁表达式求值失败，按能力类型自动合成 tier={} key={} native={} expr={} 原因={}",
                    tier, key, nativeValue, expression, e.getMessage());
                return autoCompose(capability.getTierKind(), nativeValue);
            }
        }
        return autoCompose(capability.getTierKind(), nativeValue);
    }

    /**
     * 没有表达式时的等价合成（= 2026-12-12 之前的两通道行为）。
     * 单独抽出是为了让"留空"有一个写死的、可单测的定义。
     */
    public static Map<String, Object> autoCompose(String tierKind, String nativeValue) {
        if (tierKind == null) {
            return Map.of();
        }
        return switch (tierKind) {
            // 可调档：走 reasoning_effort（OpenAI 兼容面，DS/GLM 官方枚举）
            case "TIERS" -> Map.of("reasoning_effort", nativeValue);
            // 仅开关：走请求体 thinking.type（LongCat enabled/disabled、M3 adaptive/disabled）
            case "SWITCH" -> {
                Map<String, Object> thinking = new LinkedHashMap<>();
                thinking.put("type", nativeValue);
                Map<String, Object> patch = new LinkedHashMap<>();
                patch.put("thinking", thinking);
                yield patch;
            }
            // 不支持思考：任何语义档都不发参数
            default -> Map.of();
        };
    }

    /** tier 值归一（holder fast/balanced/deep → 语义键；未知值按 BALANCED 保守） */
    public static String semanticKey(String tier) {
        if (AssistantThinkingTierHolder.TIER_FAST.equals(tier)) {
            return "FAST";
        }
        if (AssistantThinkingTierHolder.TIER_DEEP.equals(tier)) {
            return "DEEP";
        }
        return "BALANCED";
    }
}
