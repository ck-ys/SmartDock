package com.smartdock.shared.module.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 业务模块开关审计表 sys_module_audit（与状态同事务写入，只增不删）。
 *
 * @author smartdock
 */
@Data
@TableName("sys_module_audit")
public class SysModuleAudit implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id")
    private Long id;

    /** 租户 */
    private String tenantId;

    /** profile / billing / risk / mission / file_security */
    private String moduleKey;

    /** ENABLE 打开 / DISABLE 关闭 */
    private String action;

    /** 改之前：0=开 1=关 */
    private String beforeStatus;

    /** 改之后：0=开 1=关 */
    private String afterStatus;

    /** 改完后的版本号 */
    private Long version;

    /** 同一次操作的批次号（关闭全部 / 恢复上次 / 一键开关连带的模块共用） */
    private String batchId;

    /** 操作人 */
    private Long actorUserId;

    /** 操作来源 IP */
    private String actorIp;

    /** 原因：手填，或系统固定值 close_all / restore_last / apply_recommended:<preset> / migration_dependency_repair */
    private String reason;

    private Date createdAt;
}
