package com.smartdock.shared.module.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 五个业务模块的注册表（写死在代码里，顺序 = 依赖顺序：被依赖的在前）。
 *
 * <p>可选集成不进 dependsOn：只给降级提示，不进依赖闭包（拍板 §3.3）。四条可选集成——
 * 风控 → 画像、文件安全 → 任务、计费 → 任务、画像 → 任务。</p>
 *
 * @author smartdock
 */
public final class ModuleRegistry {

    private static final List<ModuleDef> ORDERED = List.of(
        new ModuleDef(ModuleKeys.PROFILE, "画像", "用户画像、分群、评分模型与行为分析",
            List.of(), List.of(ModuleKeys.MISSION), "/insight/profile"),
        new ModuleDef(ModuleKeys.BILLING, "计费", "钱包、充值订单、套餐与加油包、服务费规则",
            List.of(), List.of(ModuleKeys.MISSION), "/tenant/account-billing"),
        new ModuleDef(ModuleKeys.RISK, "风控", "风险事件、规则、白名单与自动处置",
            List.of(), List.of(ModuleKeys.PROFILE), "/risk/dashboard"),
        new ModuleDef(ModuleKeys.MISSION, "任务", "多任务采集、我的待办与审核",
            List.of(ModuleKeys.PROFILE), List.of(), "/smartdock/mission"),
        new ModuleDef(ModuleKeys.FILE_SECURITY, "文件安全", "上传文件的审核与内容防护",
            List.of(ModuleKeys.RISK), List.of(ModuleKeys.MISSION), "/risk/file-review")
    );

    private static final Map<String, ModuleDef> BY_KEY = new LinkedHashMap<>();

    static {
        validate(ORDERED);
        for (ModuleDef def : ORDERED) {
            BY_KEY.put(def.key(), def);
        }
    }

    /**
     * 注册表自检（包可见是为了单测能直接打它）：写错的依赖和可选集成在类加载时就报错，不留到运行时才发现。
     */
    static void validate(List<ModuleDef> defs) {
        Set<String> allKeys = new HashSet<>();
        for (ModuleDef def : defs) {
            if (!allKeys.add(def.key())) {
                throw new IllegalStateException("模块 key 重复：" + def.key());
            }
        }
        Map<String, ModuleDef> seen = new LinkedHashMap<>();
        for (ModuleDef def : defs) {
            seen.put(def.key(), def);
            for (String dep : def.dependsOn()) {
                if (!seen.containsKey(dep)) {
                    // 被依赖的模块必须排在前面，闭包计算才能一趟扫完
                    throw new IllegalStateException("模块 " + def.key() + " 依赖的 " + dep + " 没有排在它前面");
                }
            }
            for (String optional : def.optionalIntegrations()) {
                // 可选集成只是提示，不能悄悄变成第二条依赖：不许指自己、不许指不存在的模块、不许和硬依赖重叠
                // （可以指向排在后面的模块，所以拿全量 key 比，不拿正在填的 seen 比）
                if (optional.equals(def.key()) || !allKeys.contains(optional)) {
                    throw new IllegalStateException("模块 " + def.key() + " 的可选集成 " + optional + " 不是别的业务模块");
                }
                if (def.dependsOn().contains(optional)) {
                    throw new IllegalStateException("模块 " + def.key() + " 把 " + optional + " 同时写进了硬依赖和可选集成");
                }
            }
        }
    }

    private ModuleRegistry() {
    }

    /** 全部业务模块，按依赖顺序 */
    public static List<ModuleDef> all() {
        return ORDERED;
    }

    /** 五个业务模块的 key，按依赖顺序 */
    public static List<String> moduleKeys() {
        return ORDERED.stream().map(ModuleDef::key).toList();
    }

    /** 取定义；key 不在注册表里直接抛错（启动期就会暴露拼错的问题） */
    public static ModuleDef get(String key) {
        ModuleDef def = BY_KEY.get(key);
        if (def == null) {
            throw new IllegalArgumentException("未知的业务模块：" + key);
        }
        return def;
    }

    /** 是否是五个业务模块之一（core 不算） */
    public static boolean isModule(String key) {
        return BY_KEY.containsKey(key);
    }

    /** 是否是合法的归属值：core 或五个业务模块之一 */
    public static boolean isKnown(String key) {
        return ModuleKeys.CORE.equals(key) || BY_KEY.containsKey(key);
    }

    /** 直接依赖 key 的模块（key 关掉时它们也要跟着关） */
    public static List<String> dependentsOf(String key) {
        List<String> result = new ArrayList<>();
        for (ModuleDef def : ORDERED) {
            if (def.dependsOn().contains(key)) {
                result.add(def.key());
            }
        }
        return List.copyOf(result);
    }

    /** key 可选集成到的模块：这些关着时 key 照样能开，只是对应功能降级（只给目录页做提示） */
    public static List<String> optionalIntegrationsOf(String key) {
        return get(key).optionalIntegrations();
    }

    /** key 的全部上游（直接依赖 + 间接依赖），按依赖顺序 */
    public static List<String> transitiveDependencies(String key) {
        List<String> result = new ArrayList<>();
        collectDependencies(key, result);
        return ORDERED.stream().map(ModuleDef::key).filter(result::contains).toList();
    }

    /** key 的全部下游（直接依赖它的 + 间接依赖它的），按依赖倒序（先关最下游） */
    public static List<String> transitiveDependents(String key) {
        List<String> result = new ArrayList<>();
        collectDependents(key, result);
        List<String> reversed = new ArrayList<>(ORDERED.stream().map(ModuleDef::key).filter(result::contains).toList());
        Collections.reverse(reversed);
        return List.copyOf(reversed);
    }

    private static void collectDependencies(String key, List<String> acc) {
        for (String dep : get(key).dependsOn()) {
            if (acc.add(dep)) {
                collectDependencies(dep, acc);
            }
        }
    }

    private static void collectDependents(String key, List<String> acc) {
        for (String dependent : dependentsOf(key)) {
            if (acc.add(dependent)) {
                collectDependents(dependent, acc);
            }
        }
    }
}
