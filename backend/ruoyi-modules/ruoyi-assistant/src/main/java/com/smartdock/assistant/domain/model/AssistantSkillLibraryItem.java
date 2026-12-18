package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 技能库可安装条目（Q16）：来源下的纯提示词技能包或需审批的资源/MCP 包。
 * content=SKILL.md 正文；has_scripts/requires_mcp 标记是否必须管理员审批。
 */
@Data
@TableName("assistant_skill_library_item")
public class AssistantSkillLibraryItem implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String tenantId;
    private String sourceId;
    private String skillId;
    private String displayName;
    private String description;
    private String content;
    private String version;
    private String sha256;
    /** 1=含 scripts/references/assets 等资源包，须管理员审批 */
    private Integer hasScripts;
    /** 1=需要连接/MCP，须管理员审批 */
    private Integer requiresMcp;
    private Integer enabled;
    private Long createBy;
    private Date createTime;
    private Long updateBy;
    private Date updateTime;
}
