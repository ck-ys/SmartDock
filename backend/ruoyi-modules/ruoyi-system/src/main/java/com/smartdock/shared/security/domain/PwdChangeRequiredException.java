package com.smartdock.shared.security.domain;

/**
 * 已登录用户还没改掉初始密码，被硬闸拦下（B5 §2.3）。
 *
 * <p>由 {@code PwdChangeRequiredExceptionHandler} 渲染成前端认得的形状：
 * HTTP 200 + {@code code=403} + {@code data.errorCode=PWD_CHANGE_REQUIRED}。</p>
 *
 * @author smartdock
 */
public class PwdChangeRequiredException extends RuntimeException {

    /** 前端按这个错误码弹「必须先改密码」的强制门 */
    public static final String ERROR_CODE = "PWD_CHANGE_REQUIRED";

    /** 给人看的一句话 */
    public static final String MESSAGE = "请先修改密码后再继续";

    public PwdChangeRequiredException() {
        super(MESSAGE);
    }
}
