package com.smartdock.shared.security.web;

import com.smartdock.shared.deployment.domain.OwnerOnlyException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 把 owner 专属接口的异常渲染成前端认得的形状（HTTP 200，状态在 body 的 code 里）：
 * {@code code=403, msg="只有 owner 能修改这项配置", data.errorCode=OWNER_ONLY}。
 *
 * @author smartdock
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE + 2)
public class OwnerOnlyExceptionHandler {

    public static final int FORBIDDEN = 403;

    @ExceptionHandler(OwnerOnlyException.class)
    public OwnerOnlyResponse handle(OwnerOnlyException e) {
        return new OwnerOnlyResponse(FORBIDDEN, OwnerOnlyException.MESSAGE,
            new OwnerOnlyResponse.Detail(OwnerOnlyException.ERROR_CODE));
    }

    /**
     * @param code 状态码：403 只有 owner 能改
     * @param msg  给人看的一句话
     * @param data 机器读的错误码
     */
    public record OwnerOnlyResponse(int code, String msg, Detail data) {

        /** @param errorCode 固定 OWNER_ONLY */
        public record Detail(String errorCode) {
        }
    }
}
