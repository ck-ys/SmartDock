package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 技能库操作审计（Q16）：安装/导入/待审批/批准/驳回/停用/启用/卸载/策略变更全链路留痕。
 * 显式 tenant_id 隔离，operator_id 记录操作人，source/version/sha256 记录来源与内容指纹。
 */
@Data
@TableName("assistant_skill_audit")
public class AssistantSkillAudit implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String tenantId;
    private String skillId;
    private String action;
    private String source;
    private String version;
    private String sha256;
    private Long operatorId;
    private String detail;
    private Date createTime;
}
