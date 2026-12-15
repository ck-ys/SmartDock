package com.smartdock.shared.deployment.domain;

/**
 * 当前登录人不是平台 owner，被 owner 专属接口拦下（B5 §5）。
 *
 * <p>由 {@code OwnerOnlyExceptionHandler} 渲染成前端认得的形状：
 * HTTP 200 + {@code code=403} + {@code data.errorCode=OWNER_ONLY}。</p>
 *
 * @author smartdock
 */
public class OwnerOnlyException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** 前端按这个错误码提示「只有 owner 能改」 */
    public static final String ERROR_CODE = "OWNER_ONLY";

    /** 给人看的一句话 */
    public static final String MESSAGE = "只有 owner 能修改这项配置";

    public OwnerOnlyException() {
        super(MESSAGE);
    }
}
