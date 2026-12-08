package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 转换运行时的运营开关（全局一行，tenant_id=000000，设计页 §10.2，2026-12-06）。
 *
 * <p>只存「暂停接单」：总开关仍是配置 {@code assistant.conversion.enabled}（默认关）。
 * 暂停后不接新任务，已排队的任务保留；恢复后继续接。</p>
 */
@Data
@TableName("assistant_conversion_setting")
public class AssistantConversionSetting implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    /** '1'=暂停接单 */
    private String paused;

    private Long updateBy;

    private Date updateTime;
}
