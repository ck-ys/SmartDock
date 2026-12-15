package com.smartdock.shared.security.web;

import com.smartdock.shared.security.domain.PwdChangeRequiredException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 把强制改密硬闸的异常渲染成前端认得的形状（HTTP 200，状态在 body 的 code 里）：
 * {@code code=403, msg="请先修改密码后再继续", data.errorCode=PWD_CHANGE_REQUIRED}。
 *
 * @author smartdock
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class PwdChangeRequiredExceptionHandler {

    public static final int FORBIDDEN = 403;

    @ExceptionHandler(PwdChangeRequiredException.class)
    public PwdChangeRequiredResponse handle(PwdChangeRequiredException e) {
        return new PwdChangeRequiredResponse(FORBIDDEN, PwdChangeRequiredException.MESSAGE,
            new PwdChangeRequiredResponse.Detail(PwdChangeRequiredException.ERROR_CODE));
    }

    /**
     * @param code 状态码：403 必须先改密
     * @param msg  给人看的一句话
     * @param data 机器读的错误码
     */
    public record PwdChangeRequiredResponse(int code, String msg, Detail data) {

        /** @param errorCode 固定 PWD_CHANGE_REQUIRED */
        public record Detail(String errorCode) {
        }
    }
}
