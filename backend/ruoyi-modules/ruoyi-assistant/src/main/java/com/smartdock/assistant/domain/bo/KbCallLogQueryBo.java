package com.smartdock.assistant.domain.bo;

/**
 * 知识库检索日志查询入参（Q4-1）：租户由登录态注入，不在本对象出现；
 * pageNum / pageSize 未传按默认（1 / 20，上限 100）；status 仅 OK/EMPTY/DEGRADED/BLOCKED/ERROR；
 * from / to 支持 {@code yyyy-MM-dd} 与 ISO 本地时间。
 */
public record KbCallLogQueryBo(
    Integer pageNum,
    Integer pageSize,
    String status,
    Long connectionId,
    String keyword,
    String from,
    String to
) {
}
