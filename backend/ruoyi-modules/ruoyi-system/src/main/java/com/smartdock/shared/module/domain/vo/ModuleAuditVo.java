package com.smartdock.shared.module.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 一条开关审计。
 *
 * @author smartdock
 */
@Data
public class ModuleAuditVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    private String moduleKey;

    /** ENABLE 打开 / DISABLE 关闭 */
    private String action;

    private String beforeStatus;

    private String afterStatus;

    private Long version;

    private String batchId;

    private Long actorUserId;

    /** 操作人昵称；系统动作（迁移）为空 */
    private String actorName;

    private String actorIp;

    /** 手填原因，或系统固定值 */
    private String reason;

    private Date createdAt;
}
