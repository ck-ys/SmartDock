package com.smartdock.shared.module.domain;

import org.dromara.common.tenant.helper.TenantHelper;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 业务模块开关的读口。别的域只认这个接口，不直接查 sys_module。
 *
 * <p>口径：</p>
 * <ul>
 *   <li>状态按请求直读数据库，不做本地缓存——开关一改，下一次请求就生效，多实例天然一致。</li>
 *   <li>缺行按「关」处理；读状态失败抛 {@link ModuleGateException}，不静默放行。</li>
 *   <li>拿不到租户上下文（定时任务 / 异步线程）时一律按「关」处理——调用方必须显式传 tenantId。</li>
 * </ul>
 *
 * @author smartdock
 */
public interface ModuleGate {

    /**
     * 模块是否打开。
     *
     * @param tenantId  租户；为空一律返回 false
     * @param moduleKey 业务模块 key
     * @return 打开 = true
     */
    boolean isEnabled(String tenantId, String moduleKey);

    /**
     * 模块没打开就抛 {@link ModuleDisabledException}；状态读不出来抛 {@link ModuleGateException}。
     */
    void requireEnabled(String tenantId, String moduleKey);

    /**
     * 一次读出某租户五个模块的状态（一次查询）。
     *
     * @return key = 模块 key，value = 是否打开；五个模块都在里面
     */
    Map<String, Boolean> statusByModule(String tenantId);

    /**
     * 某模块开着哪些租户（只含启用、未删除的租户）。跨租户的后台任务用它枚举这一轮要处理谁；
     * 返回空 = 没有租户开着，这一轮跳过。
     *
     * @throws ModuleGateException 状态读不出来——调用方按 fail-soft：跳过这一轮 + 记一条 warn，不中断主流程
     */
    List<String> openTenantIds(String moduleKey);

    /**
     * 某租户五个模块的「版本号」：每行记（version + 1）再求和，没有行 = 0。模块每开关一次就变，
     * 缺的行被补上也会变——给「装配指纹」判断要不要重建用（模块一开关，旧会话的下一请求即重建）。
     *
     * @throws ModuleGateException 状态读不出来；调用方按 fail-closed 处理（工具面：当作关闭，不注册、不执行）
     */
    long version(String tenantId);

    /** 当前租户下模块是否打开；拿不到租户按关处理 */
    default boolean isEnabled(String moduleKey) {
        return isEnabled(TenantHelper.getTenantId(), moduleKey);
    }

    /** 当前租户下模块没打开就抛异常 */
    default void requireEnabled(String moduleKey) {
        requireEnabled(TenantHelper.getTenantId(), moduleKey);
    }

    /** 某租户下关着的模块 key */
    default Set<String> closedModuleKeys(String tenantId) {
        Set<String> closed = new HashSet<>();
        for (Map.Entry<String, Boolean> e : statusByModule(tenantId).entrySet()) {
            if (!Boolean.TRUE.equals(e.getValue())) {
                closed.add(e.getKey());
            }
        }
        return closed;
    }
}
