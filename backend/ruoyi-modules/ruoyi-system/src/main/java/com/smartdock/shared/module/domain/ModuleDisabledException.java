package com.smartdock.shared.module.domain;

import lombok.Getter;

/**
 * 业务模块没打开，入口不放行。
 *
 * <p>接口层渲染成 code=403 + MODULE_DISABLED；工具 / 定时任务调用链上直接抛，由各自的 fail-soft 口径处理。</p>
 *
 * @author smartdock
 */
@Getter
public class ModuleDisabledException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** 对外错误码：前端据此显示「功能未开启」的内联空态，而不是通用报错 */
    public static final String ERROR_CODE = "MODULE_DISABLED";

    private final String moduleKey;

    private final String tenantId;

    public ModuleDisabledException(String moduleKey, String tenantId) {
        super(message(moduleKey, tenantId));
        this.moduleKey = moduleKey;
        this.tenantId = tenantId;
    }

    private static String message(String moduleKey, String tenantId) {
        String label = ModuleRegistry.isModule(moduleKey) ? ModuleRegistry.get(moduleKey).label() : moduleKey;
        return "「" + label + "」模块未开启，请联系 owner 或平台管理员在「业务模块」里打开";
    }
}
