package com.smartdock.assistant.service;

import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.domain.ModuleRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 自动化与业务模块开关的判定缝（平台转向 B2，2026-12-14；计划 §3.4.3 / 门禁 #26）。
 *
 * <p><b>为什么需要</b>：自动化是无人值守运行，引用过某个模块（画像/任务/…）的自动化在
 * 该模块关闭后继续按日程跑，只会每分钟烧一次模型调用再失败。口径：准备跑之前检查
 * {@code used_modules}，有关着的模块 → 暂停一次（写 {@code paused_by_module}、通知 owner、
 * 不执行、不计失败）；模块重开后自动恢复（清暂停、通知一次、按原开关继续排程）。</p>
 *
 * <p><b>失败口径</b>：{@link ModuleGate#isEnabled} 自身对读失败按「关」处理（fail-closed），
 * 读到不状态时暂停而不是照跑——误暂停的代价（恢复后自动继续）小于误跑的代价（每分钟烧钱）。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AutomationModuleGuard {

    /** used_modules / paused_by_module 只认这五个业务模块 key（core 不参与暂停判定） */
    private static final Set<String> MODULE_KEYS = Set.of(
        ModuleKeys.PROFILE, ModuleKeys.BILLING, ModuleKeys.RISK,
        ModuleKeys.MISSION, ModuleKeys.FILE_SECURITY);

    private final ModuleGate moduleGate;

    /**
     * used_modules 里第一个被关闭的模块；空/NULL=没有引用模块或全部可用。
     *
     * @return null = 可以跑；非 null = 应先暂停（返回用于展示/落库的模块 key）
     */
    public String firstClosedModule(String tenantId, String usedModulesCsv) {
        for (String key : parse(usedModulesCsv)) {
            if (!moduleGate.isEnabled(tenantId, key)) {
                return key;
            }
        }
        return null;
    }

    /**
     * 列表展示用：本租户当前关闭的业务模块 key 集合（平台转向 Q6-1，2026-12-15）。
     *
     * <p>失败口径与技能的可见性判定一致：这里只用于列表标灰/说明依赖，不是安全边界，
     * 模块状态读失败时按全部可用放行并告警，避免一次 DB 抖动把模板全标灰。执行面仍由
     * {@link #firstClosedModule} 按 fail-closed 拦截。</p>
     */
    public Set<String> closedModules(String tenantId) {
        try {
            Map<String, Boolean> status = moduleGate.statusByModule(tenantId);
            Set<String> closed = new LinkedHashSet<>();
            for (String key : ModuleRegistry.moduleKeys()) {
                if (!Boolean.TRUE.equals(status == null ? null : status.get(key))) {
                    closed.add(key);
                }
            }
            return Set.copyOf(closed);
        } catch (Exception e) {
            log.warn("[Automation] 租户 {} 模块状态读取失败，模板可用性按全部可用（执行面仍拦）: {}",
                tenantId, e.getMessage());
            return Set.of();
        }
    }

    /** 人话模块名（通知/报错用） */
    public static String labelOf(String moduleKey) {
        if (moduleKey == null) {
            return "未知";
        }
        return switch (moduleKey) {
            case ModuleKeys.PROFILE -> "画像与分析";
            case ModuleKeys.BILLING -> "计费";
            case ModuleKeys.RISK -> "风控";
            case ModuleKeys.MISSION -> "任务";
            case ModuleKeys.FILE_SECURITY -> "文件安全";
            default -> moduleKey;
        };
    }

    /** 手动运行被暂停时的可读错误（不抛 500） */
    public static String pausedMessage(String moduleKey) {
        return "引用的模块「" + labelOf(moduleKey) + "」已关闭，已暂停；打开模块后自动恢复";
    }

    /** 逗号串 → 去重后的模块 key 列表（忽略空段与未知值；history 脏值不扩散） */
    public static List<String> parse(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String part : csv.split(",")) {
            String key = part.trim();
            if (MODULE_KEYS.contains(key)) {
                out.add(key);
            }
        }
        return new ArrayList<>(out);
    }

    /** 并集（保持已有顺序，新模块追加；纯函数，单测直调） */
    public static String merge(String currentCsv, Set<String> used) {
        Set<String> all = new LinkedHashSet<>(parse(currentCsv));
        if (used != null) {
            for (String key : used) {
                if (key != null && MODULE_KEYS.contains(key.trim())) {
                    all.add(key.trim());
                }
            }
        }
        return all.isEmpty() ? null : String.join(",", all);
    }
}
