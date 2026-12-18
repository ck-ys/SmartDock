package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/** 数据保留说明页 API（Q20-1）：对全体成员生效的固定保留口径。 */
@Data
public class RetentionPolicyVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private int messageRetentionDays;
    private int conversationRetentionDays;
    private int sessionRetentionDays;
    private int actionRetentionDays;
    private int writeAuditRetentionDays;
    private int workspaceRetentionDays;
    private int draftRetentionDays;
    private int remindBeforeDays;
    private int auditBackupRetentionYears;
    private boolean pinnedExempt;
    private boolean draftExcludedFromList;
    private boolean auditAnonymized;
    private boolean appliesToAllMembers;
    private boolean pinnedSessionExempt;
    private boolean remindOnce;
    private String nonComplianceNotice;
}
