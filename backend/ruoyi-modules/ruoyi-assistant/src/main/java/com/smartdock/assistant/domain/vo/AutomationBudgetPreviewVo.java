package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 自动化「试运行」预算预估（计费运营闭环批 Q1，2026-12-13）。
 *
 * <p>只读预演：按最近一次成功运行的实际消耗估本次，叠上本周已用，告诉用户
 * 「预算内 / 会转审批 / 会被拦」。不调用模型、不扣费、不写运行记录。</p>
 */
@Data
public class AutomationBudgetPreviewVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long automationId;

    private String title;

    /** Q4-1：本租户计费模块是否开启（真实布尔；前端据此隐藏预算数字，缺字段按开启兼容） */
    private Boolean billingEnabled;

    /** 估算依据：最近一次成功运行 id；null=没有历史（首次运行按 0 估） */
    private Long basedOnRunId;

    /** 本次预估消耗（积分；钱包按 1 元=100 积分折算） */
    private long estimatedCredits;

    /** 本周已用（自然周，周一 00:00 GMT+8 起） */
    private long weeklyUsed;

    /** 本周预算；0=未设 */
    private long weeklyBudget;

    /** 单次预算；0=未设 */
    private long perRunBudget;

    private boolean overWeekly;

    private boolean overPerRun;

    /** true=这次运行会转审批（设置了审批人）或直接拦（没设审批人） */
    private boolean wouldBlock;

    /** 超预算时：true=会转审批；false=没设审批人，会直接拦截（Q1 板三态口径） */
    private boolean approvalRequired;

    /** 是否已有历史运行可供估算 */
    private boolean hasHistory;

    /** 给用户看的人话结论 */
    private String reasonText;
}
