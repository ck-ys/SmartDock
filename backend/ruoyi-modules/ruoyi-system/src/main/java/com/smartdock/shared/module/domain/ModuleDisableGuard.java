package com.smartdock.shared.module.domain;

/**
 * 关闭某个业务模块前的校验钩子。
 *
 * <p>各业务模块自己实现并注册成 Bean；{@code ModuleSwitchService} 在把该模块从开切成关、
 * 写库之前调用，抛异常会让整个开关事务回滚。只校验关闭方向：打开模块不调用本钩子。</p>
 *
 * <p><b>租户上下文</b>：调用时线程上不保证有租户上下文，实现必须显式使用传入的 tenantId
 * （查询绕开租户插件），不要靠框架上下文猜。</p>
 *
 * @author smartdock
 */
public interface ModuleDisableGuard {

    /** 给哪个模块把关（与 sys_module.module_key 同值域） */
    String moduleKey();

    /**
     * 关闭该模块前的写前断言。不满足条件抛异常，整个开关事务回滚。
     *
     * @param tenantId 要关闭模块的租户
     */
    void assertCanDisable(String tenantId);
}
