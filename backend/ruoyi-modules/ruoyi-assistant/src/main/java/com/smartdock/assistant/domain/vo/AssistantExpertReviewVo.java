package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;

/**
 * 专家审核记录条目（专家模式一期）：只读，按时间倒序返回。
 */
public record AssistantExpertReviewVo(
    String action,
    String reason,
    String operatorName,
    LocalDateTime createTime
) {
}
