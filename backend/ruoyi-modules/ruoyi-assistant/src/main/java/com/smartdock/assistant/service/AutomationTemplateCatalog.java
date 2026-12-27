package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.vo.AutomationTemplateVo;

import java.util.ArrayList;
import java.util.List;

/**
 * 定时任务模板目录（批 A Q3 四卡，2026-11-14 拍板案1；Q5 2026-12-27 对齐 ZCode 换成平台通用四项）。
 *
 * <p>四条模板是 写周报 / 每日工作摘要 / 文档同步 / 每周回顾，与前端
 * {@code agent/automation/templates.ts} 逐字一致；每条 prompt 只承诺自动化真实具备的能力
 * （只读查询 + 汇总 + 通知/会话），不再依赖任务 demo，所以任何租户都可用、不按模块标灰。</p>
 *
 * <p>纯静态目录：不查库、不依赖 Spring，单测直接验证条目与可用性。</p>
 *
 * @author smartdock
 */
public final class AutomationTemplateCatalog {

    /** 模板定义（只放与前端展示/预填一致的元数据） */
    public record Template(String key, String title, String desc, String prompt,
                           String scheduleType, String scheduleTime, List<Integer> weekdays) {
    }

    private static final List<Template> TEMPLATES = List.of(
        new Template("weekly", "写周报",
            "每周五 17:00 把本周工作进展汇总成周报",
            "把这周的工作进展汇总成一段周报草稿：做了什么、哪些延期了、下周要关注什么。数据以工具返回为准，查不到的直说。",
            "WEEKLY", "17:00", List.of(5)),
        new Template("digest", "每日工作摘要",
            "每天 08:00 把昨天的工作进展和今天的重点汇总",
            "把昨天的工作进展和今天要关注的重点汇总成一段摘要，两三句话说清。数据以工具返回为准，查不到的直说。",
            "DAILY", "08:00", List.of()),
        new Template("docsync", "文档同步",
            "每周一 09:00 把上周变化整理成可归档的简报",
            "把上周的变化整理成一份简报文档（Markdown）：按主题分组、写清变化内容，可直接粘贴归档。数据以工具返回为准，查不到的直说。",
            "WEEKLY", "09:00", List.of(1)),
        new Template("review", "每周回顾",
            "每周五 18:00 回顾本周完成与没做完的事",
            "回顾这周完成和没做完的事：列出已完成的、没做完的及原因，并给下周排个优先级。数据以工具返回为准，查不到的直说。",
            "WEEKLY", "18:00", List.of(5))
    );

    private AutomationTemplateCatalog() {
    }

    /** 全部模板定义（顺序与前端一致：写周报/每日工作摘要/文档同步/每周回顾） */
    public static List<Template> all() {
        return TEMPLATES;
    }

    /** 模板列表（四条都不依赖业务模块：全部可用、无标灰原因） */
    public static List<AutomationTemplateVo> list() {
        List<AutomationTemplateVo> out = new ArrayList<>(TEMPLATES.size());
        for (Template t : TEMPLATES) {
            AutomationTemplateVo vo = new AutomationTemplateVo();
            vo.setKey(t.key());
            vo.setTitle(t.title());
            vo.setDesc(t.desc());
            vo.setPrompt(t.prompt());
            vo.setScheduleType(t.scheduleType());
            vo.setScheduleTime(t.scheduleTime());
            vo.setWeekdays(t.weekdays());
            vo.setRequiredModules(List.of());
            vo.setAvailable(true);
            vo.setDisabledReason("");
            out.add(vo);
        }
        return out;
    }
}
