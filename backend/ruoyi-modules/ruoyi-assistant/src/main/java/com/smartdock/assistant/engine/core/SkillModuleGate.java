package com.smartdock.assistant.engine.core;

import com.smartdock.shared.module.domain.ModuleAvailability;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleKeys;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.SpringUtils;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 技能跟随模块开关的判定缝（平台转向 B2，2026-12-14；计划 §3.8）。
 *
 * <p><b>口径</b>：技能自身的 {@code moduleKey}（内置 frontmatter / 在线行 {@code module_key}）
 * 指向某个业务模块时，该模块在该租户关着 → 技能不列出、不注入、不能自取。空 moduleKey =
 * 核心技能，恒可见。</p>
 *
 * <p><b>失败口径</b>：这里只是「可见性」（省 token、防误导），不是安全边界——技能正文背后
 * 的能力一律仍由工具闸拦（模块关着的工具执行时 DENY）。因此模块状态读失败时按全部可见
 * 放行并告警，不让一次 DB 抖动把整个技能目录清空；SkillAssets 类注释写明「技能不绕过工具闸」。</p>
 *
 * @author smartdock
 */
@Slf4j
public final class SkillModuleGate {

    private SkillModuleGate() {
    }

    /**
     * 本租户当前关闭的业务模块集合（不含 core；空集=全部模块可用 / Spring 未就绪的纯单测）。
     * {@code ModuleGate.statusByModule} 对读失败抛 {@link com.smartdock.shared.module.domain.ModuleGateException}，
     * 这里按放行处理并告警（见类注释的失败口径）。
     */
    public static Set<String> closedModules(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return Set.of();
        }
        ModuleGate gate;
        try {
            gate = SpringUtils.getBean(ModuleGate.class);
        } catch (Exception noSpring) {
            // 纯单测 / 应用启动早期：没有模块闸就没有开关语义，技能照常可见
            return Set.of();
        }
        try {
            Map<String, Boolean> status = gate.statusByModule(tenantId);
            Set<String> closed = new LinkedHashSet<>();
            for (Map.Entry<String, Boolean> e : status.entrySet()) {
                if (!ModuleKeys.CORE.equals(e.getKey()) && !Boolean.TRUE.equals(e.getValue())) {
                    closed.add(e.getKey());
                }
            }
            return Set.copyOf(closed);
        } catch (Exception e) {
            log.warn("[skill-module] 租户 {} 模块状态读取失败，技能可见性按全部放行（工具执行面仍拦）: {}",
                tenantId, e.getMessage());
            return Set.of();
        }
    }

    /** 单技能可见性：空/核心 moduleKey 恒可见；否则看模块是否在关闭集里 */
    public static boolean visible(String moduleKey, Set<String> closedModules) {
        if (moduleKey == null || moduleKey.isBlank() || ModuleKeys.CORE.equals(moduleKey)) {
            return true;
        }
        return closedModules == null || !closedModules.contains(moduleKey);
    }

    /**
     * 平台转向 Q6-1（2026-12-15）：列表用的可用性与人话原因。
     *
     * <p>模型侧可见性仍走 {@link #visible}（模块关着不注入、不自取）；列表端点改为不隐藏，
     * 用本方法把依赖未开模块的技能标灰并写清原因（如「需开启任务模块（含画像）」）。</p>
     */
    public static ModuleAvailability.Result availability(String moduleKey, Set<String> closedModules) {
        return ModuleAvailability.of(moduleKey, closedModules);
    }
}
