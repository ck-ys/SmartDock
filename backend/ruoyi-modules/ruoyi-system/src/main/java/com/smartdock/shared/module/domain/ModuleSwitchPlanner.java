package com.smartdock.shared.module.domain;

import org.dromara.common.core.exception.ServiceException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 开关的「算账」部分：给定当前状态和想改成的样子，算出要动哪几行、按什么顺序动。
 *
 * <p>纯函数、不碰数据库——依赖闭包、幂等、顺序这些规则在这里一次写死，单测直接打这里。</p>
 *
 * <p>顺序约定：先关（从最下游往上游关），再开（从上游往下游开）。任何时候都不会出现
 * 「任务开着但画像关着」「文件安全开着但风控关着」。</p>
 *
 * @author smartdock
 */
public final class ModuleSwitchPlanner {

    /** 推荐组合：只开画像 + 任务 */
    public static final String PRESET_MINIMAL = "MINIMAL";

    /** 全部关闭（关之前开着的那组留底，可一键恢复） */
    public static final String PRESET_CLOSE_ALL = "CLOSE_ALL";

    private ModuleSwitchPlanner() {
    }

    /**
     * 一个模块的变更：enable = true 是打开，false 是关闭。
     */
    public record Change(String moduleKey, boolean enable) {
    }

    /** 五个模块全关的目标状态（可改的 Map） */
    public static Map<String, Boolean> allClosed() {
        Map<String, Boolean> target = new HashMap<>();
        for (ModuleDef def : ModuleRegistry.all()) {
            target.put(def.key(), false);
        }
        return target;
    }

    /**
     * 组合对应的目标状态（五个模块都给全）。
     *
     * @throws IllegalArgumentException 组合名不认识——「全部关闭」是重操作，不能因为拼错名字就静默执行
     */
    public static Map<String, Boolean> presetTarget(String preset) {
        Map<String, Boolean> target = allClosed();
        if (PRESET_MINIMAL.equals(preset)) {
            target.put(ModuleKeys.PROFILE, true);
            target.put(ModuleKeys.MISSION, true);
        } else if (!PRESET_CLOSE_ALL.equals(preset)) {
            throw new IllegalArgumentException("未知的业务模块组合：" + preset);
        }
        return target;
    }

    /**
     * 单个模块的开关。
     *
     * @param current 当前状态（缺的 key 按关处理）
     * @param key     要动的模块
     * @param open    true = 打开
     * @param cascade 打开时依赖没开 / 关闭时还有模块依赖它：true = 连带处理，false = 拒绝并说明原因
     * @return 要做的变更；状态本来就是这样时返回空列表
     * @throws ServiceException 依赖不满足且不允许连带处理
     */
    public static List<Change> planSwitch(Map<String, Boolean> current, String key, boolean open, boolean cascade) {
        ModuleDef def = ModuleRegistry.get(key);
        if (open == isOpen(current, key)) {
            return List.of();
        }
        Map<String, Boolean> target = new HashMap<>(current);
        target.put(key, open);
        if (open) {
            List<String> missing = ModuleRegistry.transitiveDependencies(key).stream()
                .filter(dep -> !isOpen(current, dep)).toList();
            if (!missing.isEmpty()) {
                if (!cascade) {
                    throw new ServiceException("打开「" + def.label() + "」要先打开「" + labels(missing)
                        + "」。请先打开它们，或选「连带打开」一次打开");
                }
                missing.forEach(dep -> target.put(dep, true));
            }
        } else {
            List<String> order = ModuleRegistry.moduleKeys();
            List<String> blockedBy = ModuleRegistry.transitiveDependents(key).stream()
                .filter(dep -> isOpen(current, dep))
                .sorted(Comparator.comparingInt(order::indexOf)).toList();
            if (!blockedBy.isEmpty()) {
                if (!cascade) {
                    throw new ServiceException("「" + labels(blockedBy) + "」依赖「" + def.label()
                        + "」。请先关闭它们，或选「连带关闭」一起关闭");
                }
                blockedBy.forEach(dep -> target.put(dep, false));
            }
        }
        // 这里不需要再校验整个目标状态：连带打开补的是「全部上游的闭包」，新打开的模块依赖必然已开；
        // 库里原本就有的违例也不归单次开关管（修违例另算：打开被依赖的模块，或连带关掉依赖者）。
        // 这条不变量由 ModuleSwitchPlannerTest 穷举全部 640 种组合钉住。
        return diff(current, target);
    }

    /**
     * 把当前状态变成目标状态。目标里「开着却依赖一个关着的模块」直接拒绝——这是数据不变量，不许出现。
     * 套用组合、恢复上次组合走这里：它们给出的是完整的目标状态，所以整个状态都要合法。
     */
    public static List<Change> planTarget(Map<String, Boolean> current, Map<String, Boolean> target) {
        for (ModuleDef def : ModuleRegistry.all()) {
            if (!isOpen(target, def.key())) {
                continue;
            }
            for (String dep : def.dependsOn()) {
                if (!isOpen(target, dep)) {
                    throw new ServiceException("「" + def.label() + "」依赖「" + ModuleRegistry.get(dep).label() + "」，不能只开前者");
                }
            }
        }
        return diff(current, target);
    }

    /** 当前状态与目标状态的差异，按「先关（下游→上游）、再开（上游→下游）」排好序 */
    private static List<Change> diff(Map<String, Boolean> current, Map<String, Boolean> target) {
        List<Change> changes = new ArrayList<>();
        // 先关：从最下游往上游
        for (int i = ModuleRegistry.all().size() - 1; i >= 0; i--) {
            String key = ModuleRegistry.all().get(i).key();
            if (isOpen(current, key) && !isOpen(target, key)) {
                changes.add(new Change(key, false));
            }
        }
        // 再开：从上游往下游
        for (ModuleDef def : ModuleRegistry.all()) {
            if (!isOpen(current, def.key()) && isOpen(target, def.key())) {
                changes.add(new Change(def.key(), true));
            }
        }
        return List.copyOf(changes);
    }

    /** 开着的、依赖 key 的模块（决定 key 现在能不能单独关）；没有就返回空 */
    public static List<String> openDependents(Map<String, Boolean> current, String key) {
        return ModuleRegistry.dependentsOf(key).stream().filter(dep -> isOpen(current, dep)).toList();
    }

    public static boolean isOpen(Map<String, Boolean> state, String key) {
        return Boolean.TRUE.equals(state.get(key));
    }

    private static String labels(List<String> keys) {
        return keys.stream().map(k -> ModuleRegistry.get(k).label()).collect(Collectors.joining("」「"));
    }
}
