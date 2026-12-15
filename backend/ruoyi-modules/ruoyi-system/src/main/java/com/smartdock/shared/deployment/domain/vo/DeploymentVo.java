package com.smartdock.shared.deployment.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 部署形态（给设置页与前端判断用）。
 *
 * @author smartdock
 */
@Data
public class DeploymentVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** solo / shared / org */
    private String mode;

    /** 单人 / 小团队 / 组织 */
    private String modeLabel;

    /** 平台 owner 的账号 id（org 下可能为空） */
    private Long ownerUserId;

    /** 当前登录者是不是 owner */
    private Boolean owner;

    /** 当前登录者能不能改部署形态（平台超管或 owner） */
    private Boolean canChange;

    /** 未删除的租户数 */
    private Long tenantCount;

    /** 启用账号数 */
    private Long userCount;

    private Long version;

    private Date updatedAt;

    /** true = owner 还没确认过形态（新装首启 / 老库升级后），前端要弹一次形态向导 */
    private boolean setupPending;

    /** 按租户数 / 启用账号数算的建议形态：只建议，不强制 */
    private String suggestedMode;

    /** 现在能不能回退一级；solo 已是最低一级，checks 为空 */
    private DeploymentDowngradeVo downgrade;
}
