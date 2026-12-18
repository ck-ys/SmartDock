package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 技能库来源（Q16，2026-12-16）：平台官方（official）或租户管理员配置的来源。
 * 来源白名单/启用状态由本表 + 自助安装策略共同决定；表按租户隔离（显式 tenant_id）。
 */
@Data
@TableName("assistant_skill_library_source")
public class AssistantSkillLibrarySource implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;
    private String tenantId;
    /** 来源标识（official / 租户自定义 slug） */
    private String sourceId;
    private String name;
    private String description;
    /** official=平台官方；tenant=租户管理员配置 */
    private String kind;
    /** 1=启用 0=停用 */
    private Integer enabled;
    private Long createBy;
    private Date createTime;
    private Long updateBy;
    private Date updateTime;
}
