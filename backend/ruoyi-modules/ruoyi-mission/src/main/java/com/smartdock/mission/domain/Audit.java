package com.smartdock.mission.domain;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 微核心: 审核决定(PASS/REJECT), 追加式留痕。
 *
 * @author smartdock
 */
@Data
@TableName("audit")
public class Audit implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String DECISION_PASS = "PASS";
    public static final String DECISION_REJECT = "REJECT";

    @TableId
    private Long id;

    private String tenantId;

    private Long submissionId;

    private Long taskId;

    private Long auditorUserId;

    /** 审核人显示名（Q5.6：查询时批量回填，不落库；无值由前端回退显示 auditorUserId） */
    @TableField(exist = false)
    private String auditorName;

    /** PASS / REJECT */
    private String decision;

    private String comment;

    private Date createTime;
}
