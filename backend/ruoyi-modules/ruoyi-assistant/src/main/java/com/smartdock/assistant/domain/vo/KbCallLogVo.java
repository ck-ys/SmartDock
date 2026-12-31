package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;

/**
 * 知识库检索日志单条出参（Q4-1）：只含展示所需字段，不回 userId / 凭据 / 回答 / 片段。
 * 旧行 queryText 为 null（前端回落显示「（仅哈希）」）。
 */
public record KbCallLogVo(
    Long id,
    Long connectionId,
    String connectionName,
    Long expertId,
    String queryText,
    String queryHash,
    Integer hitCount,
    Integer durationMs,
    String status,
    String errorType,
    LocalDateTime createTime,
    /** 触发方式：SYSTEM=系统先查，TOOL=模型自查；旧行 null */
    String triggerType
) {
}
