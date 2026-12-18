package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 技能安装审批请求（Q16）：含 scripts/references/assets 或连接/MCP 的包不自动启用，
 * 必须落在本表待管理员审批；纯提示词不落本表直接安装。request_id 租户内唯一。
 */
@Data
@TableName("assistant_skill_install_request")
public class AssistantSkillInstallRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String requestId;
    private String tenantId;
    private String skillId;
    private String displayName;
    private String description;
    private String content;
    private String sourceId;
    private String source;
    private String version;
    private String sha256;
    private Integer hasScripts;
    private Integer requiresMcp;
    /** PENDING / APPROVED / REJECTED */
    private String status;
    private Long requestedBy;
    private Date requestedAt;
    private Long reviewedBy;
    private Date reviewedAt;
    private String rejectReason;
}
