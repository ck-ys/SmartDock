package com.smartdock.assistant.domain.bo;

import lombok.Data;

/**
 * 新建/编辑自动化的提交体（2026-11-05 自动化批）。
 *
 * <p>日程支持每天/每周几 + HH:mm，以及 Q5（2026-12-27 对齐 ZCode）新增的间隔类型
 * MINUTE / HOUR / DAY / WEEK / MONTH / YEAR（配 scheduleInterval 1–200），不收 cron。
 * 校验在 service 层做，以便返回中文错误而不是框架校验消息。</p>
 */
@Data
public class AutomationBo {

    private String title;

    /** 一句话任务：模型到点自己挑技能/只读工具（题1 乙） */
    private String prompt;

    /** DAILY / WEEKLY；Q5（2026-12-27 对齐 ZCode）间隔类型 MINUTE / HOUR / DAY / WEEK / MONTH / YEAR */
    private String scheduleType;

    /** Q5 间隔（1–200，仅间隔类型必填） */
    private Integer scheduleInterval;

    /** HH:mm */
    private String scheduleTime;

    /** 每周几：ISO 1=周一 … 7=周日，逗号分隔 */
    private String weekdays;

    /** 只读外部服务：逗号分隔的 serverName；不传/空=不挂任何外部工具（默认关） */
    private String mcpServers;

    /** 计费批 Q8=1：每周最多消耗积分；null/0=不限 */
    private Integer budgetWeeklyCredits;

    /** 计费批 Q8=1：单次运行最多消耗积分；null/0=不限 */
    private Integer budgetPerRunCredits;

    /** 计费批 Q8=1：超预算审批人用户 ID；null=不审批，直接拦截 */
    private Long approverUserId;
}
