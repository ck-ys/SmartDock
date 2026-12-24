package com.smartdock.assistant.domain.vo;

import com.smartdock.assistant.domain.gateway.kb.ProviderCapabilities;

/**
 * 知识库类型与能力清单出参（WP2，只返回静态元数据）。
 */
public record KbProviderVo(
    String type,
    String displayName,
    boolean available,
    String availabilityText,
    ProviderCapabilities capabilities
) {
}
