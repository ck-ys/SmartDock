package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 专家团一次开团记录（第三期，计划 §5.1）：计划 → 确认 → 成员并发运行 → 汇总。
 * 状态：pending_confirm | running | completed | partial | failed | cancelled；
 * {@code lock_version} 做确认/取消/停止/收尾的 CAS；计划与确认时冻结的成员快照各存 jsonb。
 */
@Data
@TableName("assistant_expert_team_run")
public class AssistantExpertTeamRun implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    private Long userId;

    private Long teamId;

    private String teamName;

    private String parentThreadId;

    private String parentRunId;

    private String question;

    private String planJson;

    private String memberSnapshotJson;

    private String status;

    private String cancelReason;

    private Long summaryMessageId;

    private String summaryError;

    private LocalDateTime confirmedAt;

    private LocalDateTime startedAt;

    private LocalDateTime endedAt;

    private Integer lockVersion;

    private Long createBy;

    private LocalDateTime createTime;

    private Long updateBy;

    private LocalDateTime updateTime;
}
