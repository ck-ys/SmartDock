package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 专家批量启停结果（专家模式一期）：逐条校验逐条执行，成功的 id 以字符串回 ok，
 * 失败的回 failed（id + 原因）；跨租户 id 与不存在同一句原因，不泄露存在性。
 */
public record AssistantExpertBatchToggleVo(
    List<String> ok,
    List<Failed> failed
) {
    /** 单条失败项 */
    public record Failed(Long id, String reason) {
    }
}
