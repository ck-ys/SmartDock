package com.smartdock.shared.module.web;

import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleKeys;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 业务模块闸：接口所属模块没打开就不放行。
 *
 * <p>排在 Sa-Token 的拦截器之前（见 {@link ModuleGateWebConfig}），所以先于登录校验与注解鉴权。
 * 没登录的请求不在这里拦，交给 Sa-Token 回 401；登录了的请求直接读库判模块，没打开抛
 * {@link com.smartdock.shared.module.domain.ModuleDisabledException}（渲染成 code=403 + MODULE_DISABLED）。</p>
 *
 * <p>非 Controller 的处理器（静态资源等）与异步二次分发（SSE 的 ASYNC 段）直接放行：同步段已经判过。</p>
 *
 * @author smartdock
 */
@RequiredArgsConstructor
public class ModuleGateInterceptor implements HandlerInterceptor {

    private final ModuleEndpointRegistry registry;
    private final ModuleGate moduleGate;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod) || request.getDispatcherType() != DispatcherType.REQUEST) {
            return true;
        }
        String module = registry.moduleOf(handlerMethod);
        if (ModuleKeys.CORE.equals(module) || !LoginHelper.isLogin()) {
            return true;
        }
        moduleGate.requireEnabled(module);
        return true;
    }
}
