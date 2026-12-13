package com.smartdock.shared.module.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 业务模块开关表 sys_module（每租户五行，缺行按关处理）。
 *
 * <p>故意不继承 BaseEntity：这张表没有 create_* / update_* 那组列，继承会让 MyBatis-Plus 生成不存在的列。</p>
 *
 * @author smartdock
 */
@Data
@TableName("sys_module")
public class SysModule implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id")
    private Long id;

    /** 租户 */
    private String tenantId;

    /** profile / billing / risk / mission / file_security */
    private String moduleKey;

    /** 0=开 1=关 */
    private String status;

    /** 每次开关 +1 */
    private Long version;

    /** 最后操作人 */
    private Long updatedBy;

    /** 最后操作时间 */
    private Date updatedAt;

    public boolean isOpen() {
        return "0".equals(status);
    }
}
