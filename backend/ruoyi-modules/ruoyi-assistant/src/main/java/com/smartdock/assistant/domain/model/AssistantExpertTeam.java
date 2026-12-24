package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 专家团（第三期，计划 §5.1）：团名 + 主理人（会话绑定的 expert_id）+ 1–4 位成员。
 * 软删走 {@code del_flag='1'}（手写 eq 谓词，不用 @TableLogic）；唯一名在库层唯一索引兜底。
 */
@Data
@TableName("assistant_expert_team")
public class AssistantExpertTeam implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    private String name;

    private String description;

    /** 主理人专家 id（assistant_subagent_def.id） */
    private Long leadExpertId;

    private Integer sort;

    private Long createDept;

    private Long createBy;

    private LocalDateTime createTime;

    private Long updateBy;

    private LocalDateTime updateTime;

    private String delFlag;
}
