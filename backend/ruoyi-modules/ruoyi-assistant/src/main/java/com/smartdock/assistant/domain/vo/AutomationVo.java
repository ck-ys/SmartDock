package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.util.List;

/**
 * 自动化卡片视图（2026-11-05 自动化批）。时间字段统一返回 {@code yyyy-MM-dd HH:mm} 字符串，
 * 前端直接展示，不做时区二次换算（后端固定 GMT+8）。
 */
@Data
public class AutomationVo {

    private Long id;
    private String title;
    private String prompt;
    private String scheduleType;
    /** Q5 间隔（1–200；仅间隔类型有值） */
    private Integer scheduleInterval;
    private String scheduleTime;
    private String weekdays;

    /** 只读外部服务白名单（逗号分隔；空=没挂） */
    private String mcpServers;

    /** 实际用过的业务模块（平台转向 B2；空=还没用过；前端用来显示「已暂停：模块未开启」） */
    private List<String> usedModules;
    /** 因哪个模块关闭而暂停（null=未暂停） */
    private String pausedByModule;
    /** 人话日程：每天 09:00 / 每周一、三 09:00 */
    private String scheduleText;

    /** 1=开 0=停 */
    private String enabled;
    /** 1=系统内置（只读卡片） */
    private String builtin;

    private String nextRunAt;
    private String lastRunAt;
    private String lastStatus;
    private Integer consecutiveFailures;

    /** 计费批 Q8=1：周预算 / 单次预算（积分）；null=不限 */
    private Integer budgetWeeklyCredits;
    private Integer budgetPerRunCredits;
    /** 计费批 Q8=1：超预算审批人用户 ID 与展示名（null=不审批） */
    private Long approverUserId;
    private String approverName;
    /** 计费批 Q8=1：本周已用积分（预付层 + 钱包兜底折算；只用于展示/预算，不改余额） */
    private Long weeklyUsedCredits;
    /** Q4-1：本租户计费模块是否开启（真实布尔；前端据此隐藏预算数字，缺字段按开启兼容） */
    private Boolean billingEnabled;

    /** 已跑次数 / 成功次数（卡片「已跑 N 次」） */
    private int runCount;
    private int successCount;

    private boolean canEdit;
    private boolean canToggle;
}
