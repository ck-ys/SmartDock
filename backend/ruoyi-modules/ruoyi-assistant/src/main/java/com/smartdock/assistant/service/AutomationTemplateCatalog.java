package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.AutomationTemplateVo;
import com.smartdock.shared.module.domain.ModuleAvailability;
import com.smartdock.shared.module.domain.ModuleKeys;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 定时任务模板目录（批 A Q3 四卡，2026-11-14 拍板案1）及模块可用性（平台转向 Q6-1，2026-12-15）。
 *
 * <p><b>为什么四个模板都依赖任务模块</b>：逐条核对 prompt——写周报/查逾期/每日摘要/文档同步
 * 都让助手查询「任务」数据（任务提供器的 query_tasks / query_my_todos，模块 key=mission）；
 * 任务模块在注册表里硬依赖画像，所以两者都关时原因是「需开启任务模块（含画像）」。</p>
 *
 * <p>纯静态目录：不查库、不依赖 Spring，单测直接构造关闭模块集验证标灰与可运行。</p>
 *
 * @author smartdock
 */
public final class AutomationTemplateCatalog {

    /** 模板定义（只放与前端展示/预填一致的元数据 + 真实模块依赖） */
    public record Template(String key, String title, String desc, String prompt,
                           String scheduleType, String scheduleTime, List<Integer> weekdays,
                           String requiredModule) {
    }

    private static final List<Template> TEMPLATES = List.of(
        new Template("weekly", "写周报",
            "每周五 17:00 汇总本周任务完成与延期，产出周报草稿",
            "把这周我名下任务的完成情况汇总成一段周报草稿：完成了什么、延期了什么、下周要盯什么。数据以工具返回为准，查不到的直说。",
            "WEEKLY", "17:00", List.of(5), ModuleKeys.MISSION),
        new Template("overdue", "查逾期",
            "每天 09:00 列出过了截止时间还没完成的任务",
            "把已经过了截止时间还没完成的任务列出来，按超期天数排序，标出每条的责任人；没有逾期的也明说一句「本周无逾期」。",
            "DAILY", "09:00", List.of(), ModuleKeys.MISSION),
        new Template("digest", "每日摘要",
            "每天 08:00 一段晨间摘要，今天到期和我负责的重点",
            "把今天到期和我负责的任务汇总成一段晨间摘要，两三句话说清今天的重点和要注意的截止时间。",
            "DAILY", "08:00", List.of(), ModuleKeys.MISSION),
        new Template("docsync", "文档同步",
            "每周一 09:00 把上周变化整理成可归档的简报文档",
            "把上周的任务进展整理成一份简报文档（Markdown）：按任务分组、写清状态变化，可直接粘贴归档。",
            "WEEKLY", "09:00", List.of(1), ModuleKeys.MISSION)
    );

    private AutomationTemplateCatalog() {
    }

    /** 全部模板定义（顺序与前端一致：写周报/查逾期/每日摘要/文档同步） */
    public static List<Template> all() {
        return TEMPLATES;
    }

    /**
     * 模板列表（带模块可用性）：模块未开的模板不隐藏，标灰并写明依赖原因。
     *
     * @param closedModules 本租户当前关闭的业务模块 key 集合（null/空=全部可用）
     */
    public static List<AutomationTemplateVo> list(Set<String> closedModules) {
        List<AutomationTemplateVo> out = new ArrayList<>(TEMPLATES.size());
        for (Template t : TEMPLATES) {
            ModuleAvailability.Result avail = ModuleAvailability.of(t.requiredModule(), closedModules);
            AutomationTemplateVo vo = new AutomationTemplateVo();
            vo.setKey(t.key());
            vo.setTitle(t.title());
            vo.setDesc(t.desc());
            vo.setPrompt(t.prompt());
            vo.setScheduleType(t.scheduleType());
            vo.setScheduleTime(t.scheduleTime());
            vo.setWeekdays(t.weekdays());
            vo.setRequiredModules(List.of(t.requiredModule()));
            vo.setAvailable(avail.available());
            vo.setDisabledReason(avail.disabledReason());
            out.add(vo);
        }
        return out;
    }
}
