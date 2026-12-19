package com.smartdock.assistant.domain.bo;

/**
 * 子智能体模型/推理档行内覆盖（PUT /defs/{id}/override）。
 *
 * <p>两项都可为 null（显式清空=回继承父会话）；传了就按本租户可用 CHAT 校验。</p>
 */
public record AssistantSubagentOverrideBo(Long modelConfigId, String thinkTier) {
}
