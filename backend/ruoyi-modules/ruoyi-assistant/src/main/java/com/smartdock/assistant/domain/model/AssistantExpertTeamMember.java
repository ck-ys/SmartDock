package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 专家团成员（第三期，计划 §5.1）：团与成员的 1–4 条关联，按 sort 升序展示。
 * 物理删除由 service 在改团时整组替换（deleteByTeam + insertBatch）。
 */
@Data
@TableName("assistant_expert_team_member")
public class AssistantExpertTeamMember implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    private Long teamId;

    /** 成员专家 id（assistant_subagent_def.id） */
    private Long expertId;

    private Integer sort;

    private LocalDateTime createTime;
}
