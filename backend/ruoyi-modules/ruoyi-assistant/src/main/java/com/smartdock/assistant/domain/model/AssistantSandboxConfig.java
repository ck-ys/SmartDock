package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * Q17（2026-12-16 拍板）：平台级沙箱资源参数（全局一行 tenant_id=000000）。
 *
 * <p>字段说明：CPU 按核整数（1–64）、内存 MiB（128–65536）、写盘看门狗软上限 MiB
 * （128–1048576，注意是看门狗软上限不是 Docker 硬配额）。保存只对之后新建的沙箱生效，
 * 正在运行的沙箱保持启动时配置。</p>
 */
@Data
@TableName("assistant_sandbox_config")
public class AssistantSandboxConfig implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 全局行固定 000000 */
    private String tenantId;

    /** CPU 核数 */
    private Integer cpu;

    /** 内存 MiB（连续大写字段：MyBatis-Plus 默认推导成 memory_mi_b，必须钉死真实列名） */
    @TableField("memory_mib")
    private Integer memoryMiB;

    /** 工作区磁盘 watchdog 软上限 MiB（非硬配额；同上，默认推导成 disk_watchdog_mi_b） */
    @TableField("disk_watchdog_mib")
    private Integer diskWatchdogMiB;

    private Long updateBy;

    private Date updateTime;
}
