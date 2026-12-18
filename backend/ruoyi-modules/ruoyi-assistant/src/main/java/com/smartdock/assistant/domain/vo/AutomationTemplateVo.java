package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.util.List;

/**
 * 定时任务模板视图（平台转向 Q6-1，2026-12-15）。
 *
 * <p>字段与前端 {@code agent/automation/templates.ts} 对齐（key / title / desc / prompt /
 * scheduleType / scheduleTime / weekdays）；模块未开的模板不隐藏，下发 available=false 与
 * disabledReason 供前端标灰并说明依赖。</p>
 */
@Data
public class AutomationTemplateVo {

    private String key;
    private String title;
    private String desc;
    private String prompt;
    /** DAILY / WEEKLY */
    private String scheduleType;
    private String scheduleTime;
    /** 1=周一 … 7=周日（仅 WEEKLY 用，空列表=不按周） */
    private List<Integer> weekdays;
    /** 依赖的业务模块 key（四个模板都依赖任务模块） */
    private List<String> requiredModules;
    /** 依赖模块都开着 = true；模块未开时前端标灰而不是隐藏 */
    private boolean available;
    /** 不可用的人话原因（可用时为空串），如「需开启任务模块（含画像）」 */
    private String disabledReason;
}
