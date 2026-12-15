package com.smartdock.shared.module.domain;

import java.util.List;

/**
 * 部署级熔断的登记口（拍板 §3.4.5）：每个模块的运维开关（如 {@code rollout.*}）由各自的组件报上来，
 * 模块目录页据此显示「部署级熔断」——模块开着、但运维把它的某项能力关了，页面上不能假装它开着。
 *
 * <p>规矩：熔断状态与 {@code sys_module} 的开关状态<b>分列保存，只在展示层叠加</b>，不许合成一个布尔。
 * 实现类只报事实（哪一项、现在开没开），不判权限、不改状态。</p>
 *
 * @author smartdock
 */
public interface ModuleBreakerContributor {

    /** 本组件管的全部熔断项，每项写明属于哪个业务模块；没有就返回空列表 */
    List<ModuleBreaker> breakers();

    /**
     * 一项部署级开关。
     *
     * @param moduleKey 属于哪个业务模块（五个 key 之一）
     * @param itemKey   开关名（同一模块内不许重复）
     * @param label     给人看的名字
     * @param on        现在开着没有
     */
    record ModuleBreaker(String moduleKey, String itemKey, String label, boolean on) {
    }
}
