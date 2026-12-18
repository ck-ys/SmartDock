package com.smartdock.shared.module.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 依赖业务模块的功能（技能 / 自动化模板）可用性判定（平台转向 Q6-1，2026-12-15）。
 *
 * <p>列表要能标灰并给出「需开启任务模块（含画像）」这样的人话原因，所以模块关着不能再静默隐藏。
 * 判定只看模块 key 与模块注册表的硬依赖闭包：「任务」依赖「画像」，两者都关时说全；
 * 只关任务时说任务，避免误导用户以为开了任务还缺画像。</p>
 *
 * @author smartdock
 */
public final class ModuleAvailability {

    /** 可用性结果：available=true 时 disabledReason 恒为空串 */
    public record Result(boolean available, String disabledReason) {

        public static final Result AVAILABLE = new Result(true, "");

        public Result {
            disabledReason = disabledReason == null ? "" : disabledReason;
        }
    }

    private ModuleAvailability() {
    }

    /**
     * 单个模块依赖的可用性（空 / core = 核心功能，恒可用）。
     *
     * @param moduleKey     功能所属业务模块 key（空或 core 表示不依赖模块）
     * @param closedModules 本租户当前关闭的业务模块 key 集合（null/空 = 全部可用）
     */
    public static Result of(String moduleKey, Set<String> closedModules) {
        String key = moduleKey == null ? "" : moduleKey.trim();
        if (key.isEmpty() || ModuleKeys.CORE.equals(key)) {
            return Result.AVAILABLE;
        }
        Set<String> closed = closedModules == null ? Set.of() : closedModules;

        // 已知业务模块连硬依赖一起判：打开任务必然连带打开画像（ModuleSwitchService 的依赖闭包）
        List<String> required = new ArrayList<>();
        required.add(key);
        if (ModuleRegistry.isModule(key)) {
            required.addAll(ModuleRegistry.transitiveDependencies(key));
        }
        List<String> closedRequired = required.stream()
            .filter(closed::contains)
            .distinct()
            .toList();
        if (closedRequired.isEmpty()) {
            return Result.AVAILABLE;
        }
        boolean directClosed = closed.contains(key);
        List<String> closedDepLabels = closedRequired.stream()
            .filter(k -> !k.equals(key))
            .map(ModuleAvailability::labelOf)
            .toList();
        if (!directClosed) {
            // 直接模块开着但上游依赖关着（脏数据兜底）：仍然不可用，原因指向缺的依赖
            return new Result(false, "需开启" + String.join("、", closedDepLabels) + "模块");
        }
        String label = labelOf(key);
        if (closedDepLabels.isEmpty()) {
            return new Result(false, "需开启" + label + "模块");
        }
        return new Result(false, "需开启" + label + "模块（含" + String.join("、", closedDepLabels) + "）");
    }

    /** 人话模块名：已知走注册表 label（画像 / 任务 …），未知 key 原样展示避免 NPE */
    private static String labelOf(String moduleKey) {
        return ModuleRegistry.isModule(moduleKey) ? ModuleRegistry.get(moduleKey).label() : moduleKey;
    }
}
