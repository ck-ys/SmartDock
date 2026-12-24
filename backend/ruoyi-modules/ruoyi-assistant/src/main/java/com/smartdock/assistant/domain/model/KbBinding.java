package com.smartdock.assistant.domain.model;

import java.util.List;

/**
 * 专家知识来源绑定（冻结形状，与 assistant_subagent_def.kb_binding 同构）：
 * {@code {connectionId, kbIds, topK, scoreThreshold, failurePolicy, enabled}}。
 *
 * <p>{@code enabled=false} 或 {@code kbIds} 为空按「无知识来源」处理。快照里不含地址 / 密钥 / token。</p>
 */
public record KbBinding(
    Long connectionId,
    List<String> kbIds,
    int topK,
    double scoreThreshold,
    String failurePolicy,
    boolean enabled
) {

    public static final String POLICY_DEGRADE = "DEGRADE";
    public static final String POLICY_BLOCK = "BLOCK";

    public KbBinding {
        kbIds = kbIds == null ? List.of() : List.copyOf(kbIds);
    }

    /** 是否真正生效（启用且有库） */
    public boolean effective() {
        return enabled && !kbIds.isEmpty();
    }
}
