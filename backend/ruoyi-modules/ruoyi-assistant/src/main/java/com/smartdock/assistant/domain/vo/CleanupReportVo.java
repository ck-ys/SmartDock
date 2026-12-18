package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/** 个人数据清理报告 VO（Q20-1）。字段名与 FE 审计页对齐，并保留旧字段兼容。 */
@Data
public class CleanupReportVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String tenantId;
    private Long userId;
    private Long requestedBy;
    private String operatorName;
    private String mode;
    private String tableCounts;
    private Integer fileCount;
    private Integer transferredAutomations;
    private Integer cancelledAutomations;
    private Integer automationTransferredCount;
    private Integer automationCancelledCount;
    private Date retentionUntil;
    private String retentionDeadline;
    private Date createTime;
}
