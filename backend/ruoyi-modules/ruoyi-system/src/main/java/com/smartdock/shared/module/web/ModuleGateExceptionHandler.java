package com.smartdock.shared.module.web;

import com.smartdock.shared.module.domain.ModuleDisabledException;
import com.smartdock.shared.module.domain.ModuleGateException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 把模块闸的两种异常渲染成前端认得的形状（HTTP 200，状态在 body 的 code 里，与本仓权限失败同一口径）：
 *
 * <ul>
 *   <li>模块没打开：code=403，data.errorCode=MODULE_DISABLED，data.moduleKey=是哪个模块；前端不弹通用报错，
 *       显示「功能未开启」的内联空态。</li>
 *   <li>状态读不出来：code=503，data.errorCode=MODULE_STATE_UNAVAILABLE——明确拒绝，不静默放行。</li>
 * </ul>
 *
 * @author smartdock
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ModuleGateExceptionHandler {

    public static final int FORBIDDEN = 403;
    public static final int UNAVAILABLE = 503;

    @ExceptionHandler(ModuleDisabledException.class)
    public ModuleGateResponse disabled(ModuleDisabledException e) {
        return new ModuleGateResponse(FORBIDDEN, e.getMessage(),
            new ModuleGateResponse.Detail(ModuleDisabledException.ERROR_CODE, e.getModuleKey()));
    }

    @ExceptionHandler(ModuleGateException.class)
    public ModuleGateResponse unavailable(ModuleGateException e) {
        return new ModuleGateResponse(UNAVAILABLE, "暂时读不到业务模块的状态，请稍后重试",
            new ModuleGateResponse.Detail(ModuleGateException.ERROR_CODE, null));
    }

    /**
     * @param code 状态码：403 模块未开启 / 503 状态读不出来
     * @param msg  给人看的一句话
     * @param data 机器读的错误码与模块 key
     */
    public record ModuleGateResponse(int code, String msg, Detail data) {

        /**
         * @param errorCode MODULE_DISABLED / MODULE_STATE_UNAVAILABLE
         * @param moduleKey 是哪个模块；状态读不出来时为空
         */
        public record Detail(String errorCode, String moduleKey) {
        }
    }
}
