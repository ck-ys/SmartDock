package com.smartdock.assistant.engine.subagent;

import io.agentscope.core.model.ChatUsage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 子体模型调用用量旁路累加器（执行计划 §5.1 / 数据边界补充）。
 *
 * <p>由 {@code BillingModelDecorator#usageObserver} 在每个模型调用落账时回调；只累计真实回传的
 * {@code ChatUsage}（{@code usage == null} 的估算调用不累加，也不把估算值伪装成真实 token）。
 * 若一次真实 usage 都没拿到，{@link #toMap()} 里四个 token 字段写 {@code null}（不编造）。</p>
 */
public final class SubagentUsageCollector {

    private final AtomicLong inputTokens = new AtomicLong();
    private final AtomicLong outputTokens = new AtomicLong();
    private final AtomicLong cachedTokens = new AtomicLong();
    private final AtomicLong totalTokens = new AtomicLong();
    private final AtomicLong calls = new AtomicLong();
    private final AtomicLong realCalls = new AtomicLong();

    /** 供 BillingModelDecorator 回调：usage 为 null = 模型没回传（估算兜底），不计入真实 token */
    public void accept(ChatUsage usage, boolean estimated) {
        calls.incrementAndGet();
        if (usage == null) {
            return;
        }
        int in = Math.max(0, usage.getInputTokens());
        int out = Math.max(0, usage.getOutputTokens());
        int cached = Math.max(0, usage.getCachedTokens());
        int total = usage.getTotalTokens() > 0 ? usage.getTotalTokens() : in + out;
        inputTokens.addAndGet(in);
        outputTokens.addAndGet(out);
        cachedTokens.addAndGet(cached);
        totalTokens.addAndGet(total);
        realCalls.incrementAndGet();
    }

    public long calls() {
        return calls.get();
    }

    public long realCalls() {
        return realCalls.get();
    }

    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean real = realCalls.get() > 0;
        out.put("inputTokens", real ? inputTokens.get() : null);
        out.put("outputTokens", real ? outputTokens.get() : null);
        out.put("cachedTokens", real ? cachedTokens.get() : null);
        out.put("totalTokens", real ? totalTokens.get() : null);
        out.put("modelCalls", calls.get());
        return out;
    }

    public String toJson() {
        try {
            return SubagentJson.MAPPER.writeValueAsString(toMap());
        } catch (Exception e) {
            throw new IllegalStateException("usage_json 序列化失败", e);
        }
    }
}
