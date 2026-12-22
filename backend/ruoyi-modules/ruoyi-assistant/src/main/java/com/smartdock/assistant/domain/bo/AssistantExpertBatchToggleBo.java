package com.smartdock.assistant.domain.bo;

import java.util.List;

/**
 * 专家批量启停入参（专家模式一期）：ids 逐条校验逐条执行，不整批回滚。
 */
public record AssistantExpertBatchToggleBo(
    List<Long> ids,
    Boolean enabled
) {
}
