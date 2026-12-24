package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 开团记录视图（第三期，契约 §6.2）：plan 来自 plan_json，version 优先取确认时冻结快照；
 * members 来自 subagent 运行行（未启动成员合成「未启动」行）；leadTokens 含主理人出计划消息 + 汇总消息。
 */
public record AssistantExpertTeamRunVo(
    String id,
    String teamId,
    String teamName,
    String userId,
    String threadId,
    String parentRunId,
    String question,
    String status,
    String cancelReason,
    Plan plan,
    List<AssistantExpertTeamRunMemberVo> members,
    Long leadTokens,
    String summaryMessageId,
    String summaryError,
    LocalDateTime createdAt,
    LocalDateTime confirmedAt,
    LocalDateTime startedAt,
    LocalDateTime endedAt,
    boolean canConfirm,
    boolean canCancel,
    boolean canStop
) {

    public record Plan(List<AssistantExpertTeamRunPlanStepVo> members) {
    }
}
