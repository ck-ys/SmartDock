package com.smartdock.shared.module.domain;

/**
 * 业务模块 key（与 sys_module.module_key、sys_menu.module_key 的值域一一对应）。
 *
 * <p>core 是哨兵值：核心端点与核心菜单，不随业务模块开关变化。</p>
 *
 * @author smartdock
 */
public final class ModuleKeys {

    /** 核心（不随业务模块开关） */
    public static final String CORE = "core";

    /** 画像与分析 */
    public static final String PROFILE = "profile";

    /** 计费（钱包 / 充值 / 积分 / 服务费） */
    public static final String BILLING = "billing";

    /** 风控 */
    public static final String RISK = "risk";

    /** 任务 */
    public static final String MISSION = "mission";

    /** 文件安全 */
    public static final String FILE_SECURITY = "file_security";

    private ModuleKeys() {
    }
}
