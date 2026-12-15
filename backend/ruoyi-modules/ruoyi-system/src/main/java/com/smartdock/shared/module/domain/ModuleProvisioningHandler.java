package com.smartdock.shared.module.domain;

/**
 * 模块第一次被某个租户打开时要补的初始数据（比如风控的默认规则）。
 *
 * <p>各业务模块自己实现并注册成 Bean；{@link ModuleSwitchService} 在开关事务里调用，抛异常会让整个开关回滚。</p>
 *
 * <p>建租户时不跑它：新租户五个模块全关，等 owner 打开哪个再补哪个。
 * 不随模块开关走的核心数据请实现 {@link TenantCoreProvisioner}，不要往这个接口上挂。</p>
 *
 * <p><b>租户上下文</b>：调用时不保证线程上有租户上下文——实现里必须显式写 tenantId
 * （实体 setTenantId + 绕开租户插件），不要依赖租户插件自动填充。</p>
 *
 * @author smartdock
 */
public interface ModuleProvisioningHandler {

    /** 给哪个模块补数据 */
    String moduleKey();

    /**
     * 补数据。必须幂等：同一个租户可能被调用多次（关了再开）。
     *
     * @param tenantId 要补数据的租户
     */
    void provision(String tenantId);
}
