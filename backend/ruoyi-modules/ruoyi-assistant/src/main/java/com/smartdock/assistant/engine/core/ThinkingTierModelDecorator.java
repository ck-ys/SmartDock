package com.smartdock.assistant.engine.core;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import lombok.extern.slf4j.Slf4j;
import com.smartdock.assistant.service.CapabilityService.CapabilityVo;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

/**
 * 思考档位模型装饰器（AU-03 → 批2 双层档位，2026-10-09；2026-12-12 改 option-map 补丁）。
 *
 * <p>档位经 {@link AssistantThinkingTierHolder} 按 threadId 读取（fast/balanced/deep=用户
 * 唯一语义词汇）；{@link SemanticThinkingParams} 按能力目录产出请求体补丁——有 option_map
 * 表达式就是任意键（thinking / enable_thinking / reasoning_effort / output_config.effort…），
 * 没有就按 tier_kind 自动合成（等价旧行为）。补丁逐键铺进 AgentScope 的
 * additionalBodyParams（未知键会落到 extraParams 并展平进请求体）；
 * reasoning_effort 仍走 GenerateOptions 的原生字段（框架已保证序列化）。</p>
 *
 * <p>能力目录行在 Agent 装配期解析一次注入（每模型一次，非每请求查库）；表达式编译结果
 * 按原文缓存，每请求只求值。</p>
 */
@Slf4j
public class ThinkingTierModelDecorator implements Model {

    private final Model delegate;
    private final String threadId;
    /** 当前模型能力（null=未解析，按不注入处理，行为同 balanced） */
    private final CapabilityVo capability;

    public ThinkingTierModelDecorator(Model delegate, String threadId) {
        this(delegate, threadId, null);
    }

    public ThinkingTierModelDecorator(Model delegate, String threadId, CapabilityVo capability) {
        this.delegate = delegate;
        this.threadId = threadId;
        this.capability = capability;
    }

    @Override
    public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        String tier = AssistantThinkingTierHolder.get(threadId);
        Map<String, Object> patch = SemanticThinkingParams.build(capability, tier);
        if (patch.isEmpty()) {
            return delegate.stream(messages, tools, options);
        }
        GenerateOptions.Builder inject = GenerateOptions.builder();
        // reasoning_effort 走框架原生字段（AgentScope 已保证序列化），其余键走 additionalBodyParams
        Object effort = patch.get("reasoning_effort");
        if (effort instanceof String s && !s.isBlank()) {
            inject.reasoningEffort(s);
        }
        for (Map.Entry<String, Object> e : patch.entrySet()) {
            if ("reasoning_effort".equals(e.getKey())) {
                continue;
            }
            inject.additionalBodyParam(e.getKey(), e.getValue());
        }
        // mergeOptions(a,b)=a 的非空字段优先：档位置前=用户当次选择胜过请求级默认
        GenerateOptions merged = GenerateOptions.mergeOptions(inject.build(), options);
        // 仅需注入的档位才打（不支持的模型不刷日志）；E2E 靠这行核实参数链路到达
        log.info("[AssistantThinkingTier] thread={} tier={} kind={} patch={}",
            threadId, tier, capability == null ? "NONE" : capability.getTierKind(), patch);
        return delegate.stream(messages, tools, merged);
    }

    @Override
    public String getModelName() {
        return delegate.getModelName();
    }

    @Override
    public int getContextWindowSize() {
        return delegate.getContextWindowSize();
    }
}
