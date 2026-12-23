package com.smartdock.assistant.domain.bo;

/**
 * 专家审核入参（专家模式一期）：decision=approve|reject，reject 必填 reason（≤500 字），
 * lockVersion 为审核人看到的乐观锁版本（并发审核/编辑冲突回 409）。
 */
public record AssistantExpertReviewBo(
    String decision,
    String reason,
    Integer lockVersion
) {
}
