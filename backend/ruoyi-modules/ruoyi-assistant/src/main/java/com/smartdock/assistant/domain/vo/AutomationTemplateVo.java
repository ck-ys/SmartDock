package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.util.List;

/**
 * 定时任务模板视图（平台转向 Q6-1，2026-12-15；Q5 2026-12-27 对齐 ZCode 换平台通用四项）。
 *
 * <p>字段与前端 {@code agent/automation/templates.ts} 对齐（key / title / desc / prompt /
 * scheduleType / scheduleTime / weekdays）。四条模板都不依赖业务模块，所以 available 恒为 true、
 * requiredModules 恒为空；后三个字段留给将来再出现「依赖某模块」的模板时复用。</p>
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
    /** 依赖的业务模块 key（当前四个模板都不依赖，恒为空） */
    private List<String> requiredModules;
    /** 依赖模块都开着 = true；模块未开时前端标灰而不是隐藏（当前恒为 true） */
    private boolean available;
    /** 不可用的人话原因（可用时为空串） */
    private String disabledReason;
}
