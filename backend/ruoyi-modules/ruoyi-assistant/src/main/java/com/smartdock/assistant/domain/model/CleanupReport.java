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
 * 个人数据清理报告（Q20-1）。每次个人内容清除留一份可查/可导出的审计记录。
 */
@Data
@TableName("assistant_cleanup_report")
public class CleanupReport implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    private Long userId;

    private Long requestedBy;

    /** 清理范围：PERSONAL / PERSONAL+AUDIT_ANON */
    private String mode;

    /** 各表清除计数 JSON（表名→行数） */
    private String tableCounts;

    /** 删除的工作区文件数 */
    private Integer fileCount;

    private Integer transferredAutomations;

    private Integer cancelledAutomations;

    /** 财务/审计匿名化记录保留截止日（注销场景随整包备份保留 N 年） */
    private Date retentionUntil;

    private Date createTime;

    /** 列表/详情查询附带的操作人显示名（非表列） */
    @TableField(exist = false)
    private String operatorName;
}
