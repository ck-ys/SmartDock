package com.smartdock.assistant.domain.gateway;

/**
 * 专家团汇总网关（第三期，计划 §7.8）：团队终态后由 watcher 异步触发只读模型汇总；
 * 汇总线程被拒或汇总失败时写确定性兜底消息（不调模型、不编造）。
 */
public interface ExpertTeamSummaryGateway {

    /** 生成汇总并写入会话（成功写 answer，失败写确定性兜底 + summary_error） */
    void summarize(String tenantId, Long teamRunId);

    /** 不调模型的确定性兜底（异步线程拒绝/前置条件缺失）：写兜底消息 + summary_error=reason */
    void fallback(String tenantId, Long teamRunId, String reason);
}
