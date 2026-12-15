package com.smartdock.shared.deployment.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 部署形态表 sys_deployment（全局单行，id 固定 1；没有 tenant_id，已进 tenant.excludes）。
 *
 * @author smartdock
 */
@Data
@TableName("sys_deployment")
public class SysDeployment implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id")
    private Long id;

    /** solo / shared / org */
    private String mode;

    /** 平台 owner（solo / shared 必有；第一个账号）。org 可空 */
    private Long ownerUserId;

    /** 乐观锁版本号 */
    private Long version;

    /** owner 确认过形态的时间；空 = 还没确认过（新装首启 / 老库升级后），要弹一次形态向导 */
    private Date confirmedAt;

    private Long updatedBy;

    private Date updatedAt;
}
