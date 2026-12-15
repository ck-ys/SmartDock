package com.smartdock.market.domain;

/**
 * 扩展类别的安装处理器（平台转向 B6，2026-12-14）。
 *
 * <p>模仿 {@code ModuleProvisioningHandler} + {@code TenantCoreProvisioner} 的分层方式：
 * 接口放在低层（com.smartdock.market.domain），实现写在各自的域——技能包与连接器在
 * ruoyi-assistant（com.smartdock.assistant.market），主题在 ruoyi-system
 * （com.smartdock.market.service）。Spring 收集全部实现 Bean，市场服务按 kind 派发。</p>
 *
 * <p><b>租户上下文</b>：实现里不许依赖线程上的租户上下文，tenantId 由市场服务显式传入
 * （安装 / 启停 / 卸载写的是目标租户的数据，动态租户切换态不可靠）。</p>
 *
 * <p><b>事务</b>：处理器在市场服务的安装 / 启停 / 卸载事务里被调用，抛异常会让整笔回滚
 * （安装行与副作用同事务），不要吞异常。</p>
 *
 * @author smartdock
 */
public interface ExtensionKindHandler {

    /** 处理哪类扩展：SysExtension.KIND_* 三值之一 */
    String kind();

    /**
     * 装进目标租户（幂等 upsert：装过再装不产生重复数据）。
     *
     * @param ext     扩展条目（含 payload）
     * @param tenantId 目标租户
     * @param userId  操作人（写审计位用）
     * @return 引用：连接器返回 mcp_server 行 id 的字符串，其余类别返回 null
     */
    String install(SysExtension ext, String tenantId, Long userId);

    /**
     * 装完之后安装行的初始启停。
     *
     * <p>默认装完即启用；连接器覆盖为「以平台里服务行的启停为准」（服务行是平台级一份，
     * 管理员可能早就把它配好并启用了）。</p>
     *
     * @param ref {@link #install} 返回的引用（连接器为 mcp_server 行 id，其余类别为 null）
     */
    default boolean enabledOnInstall(String refId) {
        return true;
    }

    /** 启用 / 停用：技能包=行 disabled 翻转；连接器=mcp 行 enabled 翻转；主题=色板行建/删 */
    void setEnabled(SysExtension ext, String tenantId, boolean enabled);

    /** 卸载（保留数据）：删处理器装进来的行；使用统计 / 调用审计不动 */
    void uninstall(SysExtension ext, String tenantId);
}
