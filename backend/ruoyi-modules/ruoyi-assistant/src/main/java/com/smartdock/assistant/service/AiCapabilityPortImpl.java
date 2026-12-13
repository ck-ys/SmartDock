package com.smartdock.assistant.service;

import lombok.RequiredArgsConstructor;
import com.smartdock.assistant.engine.core.AssistantThinkingTierHolder;
import com.smartdock.assistant.engine.core.SemanticThinkingParams;
import com.smartdock.ai.AiCapabilityPort;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * {@link AiCapabilityPort} 实现（业务反馈 #14 追加 Q6-A，2026-10-16；2026-12-12 改补丁）。
 * 复用助手侧能力目录 + 语义档翻译，为 ai-billing 后台链产出完整的请求体补丁。
 *
 * <p>2026-12-12 前的注释写着"后台链是 Spring AI OpenAiChatOptions，1.1.5 无 extra body，
 * 故 SWITCH 一律返回 null"——这个结论已被 jar 实测推翻：{@code OpenAiChatOptions} 有
 * {@code getExtraBody/setExtraBody}，{@code ChatCompletionRequest} 末尾的 extraBody 带
 * {@code @JsonAnyGetter} 会展平进请求体。本实现因此不再对 SWITCH 截断，直接返回整个补丁。
 * TIERS/SWITCH/NONE 的差异全部收敛在 {@link SemanticThinkingParams} 一处。</p>
 */
@Service
@RequiredArgsConstructor
public class AiCapabilityPortImpl implements AiCapabilityPort {

    private final CapabilityService capabilityService;

    @Override
    public Map<String, Object> resolveBackendThinkingPatch(String tenantId, String provider,
                                                           String modelName, String semanticTier) {
        if (semanticTier == null || semanticTier.isBlank()) {
            return null;
        }
        CapabilityService.CapabilityVo cap = capabilityService.matchCapability(tenantId, provider, modelName);
        // 存储是语义键大写(FAST/BALANCED/DEEP)，SemanticThinkingParams 归一入口收小写词汇
        String tier = switch (semanticTier.toUpperCase()) {
            case "FAST" -> AssistantThinkingTierHolder.TIER_FAST;
            case "DEEP" -> AssistantThinkingTierHolder.TIER_DEEP;
            default -> AssistantThinkingTierHolder.TIER_BALANCED;
        };
        return SemanticThinkingParams.build(cap, tier);
    }
}
