package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 租户自助安装策略（Q16）：是否开放成员自助安装、是否允许成员导入自定义纯提示词技能、
 * 允许的来源白名单（逗号分隔存库，API 输出为数组）。无行=默认开启、允许导入、全部启用来源。
 */
@Data
@TableName("assistant_skill_self_install_policy")
public class AssistantSkillSelfInstallPolicy implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "tenant_id", type = IdType.INPUT)
    private String tenantId;
    /** 1=允许成员自助安装 0=关闭 */
    private Integer enabled;
    /** 1=允许成员导入纯提示词技能 0=禁止 */
    private Integer allowImport;
    /** 来源白名单（逗号分隔；空=不额外限制，所有启用来源可用） */
    private String allowedSourceIds;
    private Long updateBy;
    private Date updateTime;
}
