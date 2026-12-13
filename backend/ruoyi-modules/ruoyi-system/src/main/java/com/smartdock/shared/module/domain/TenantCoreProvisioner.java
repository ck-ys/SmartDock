package com.smartdock.shared.module.domain;

/**
 * 新建租户时要补的「核心」初始数据：助手配置、租户钱包、文件审查配置这一类——不随业务模块开关走的表。
 *
 * <p>各模块自己实现并注册成 Bean；{@link com.smartdock.shared.module.service.TenantCoreProvisioners} 在建租户的
 * 同一个事务里按 {@link #order()} 从小到大各调一次。抛异常 = 整个建租户回滚，不要吞。</p>
 *
 * <p>业务模块的初始数据（比如风控默认规则）不走这里：等 owner 打开那个模块时由 {@link ModuleProvisioningHandler} 补。</p>
 *
 * <p><b>租户上下文</b>：调用时线程上没有租户上下文（建租户没有设置动态租户），实现里必须显式写 tenantId，
 * 不要依赖租户插件自动填充。</p>
 *
 * @author smartdock
 */
public interface TenantCoreProvisioner {

    /** 执行顺序，小的先跑；相同按类名排，保证每次顺序一致 */
    int order();

    /**
     * 补核心数据。必须幂等：同一个租户可能被调用多次。
     *
     * @param tenantId 新租户
     */
    void provision(String tenantId);
}
