package com.smartdock.shared.module.domain;

/**
 * 模块状态读不出来（数据库不可达等）。入口按 fail-closed 处理：接口层渲染成 code=503，不放行。
 *
 * @author smartdock
 */
public class ModuleGateException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** 对外错误码 */
    public static final String ERROR_CODE = "MODULE_STATE_UNAVAILABLE";

    public ModuleGateException(String message, Throwable cause) {
        super(message, cause);
    }
}
