package com.smartdock.shared.security.web;

import com.smartdock.shared.security.domain.PwdChangeRequiredException;
import com.smartdock.shared.security.domain.PwdChangeRequiredPaths;
import com.smartdock.shared.security.service.PwdChangeFlagService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 强制改密硬闸（B5 §2.3）：已登录且 {@code pwd_change_required='1'} 时，除放行清单外一律拒绝。
 *
 * <p>排在模块闸之后（见 {@link PwdChangeRequiredWebConfig}），但仍在 Sa-Token 的业务拦截器之前：
 * 读登录态只用 {@link LoginHelper#isLogin()}，不依赖 Sa-Token 拦截器先跑过。没登录的请求不在这里拦，
 * 交给登录校验回 401。标记按请求直读库，管理员刚重置完立刻生效。</p>
 *
 * <p>拒绝时抛 {@link PwdChangeRequiredException}，由 {@link PwdChangeRequiredExceptionHandler}
 * 渲染成 HTTP 200 + {@code code=403} + {@code data.errorCode=PWD_CHANGE_REQUIRED}。</p>
 *
 * @author smartdock
 */
@RequiredArgsConstructor
public class PwdChangeRequiredInterceptor implements HandlerInterceptor {

    private final PwdChangeFlagService pwdChangeFlagService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod) || request.getDispatcherType() != DispatcherType.REQUEST) {
            return true;
        }
        if (!LoginHelper.isLogin()) {
            return true;
        }
        String path = pathWithinApplication(request);
        if (PwdChangeRequiredPaths.isExempt(request.getMethod(), path)) {
            return true;
        }
        if (pwdChangeFlagService.isRequired(LoginHelper.getUserId())) {
            throw new PwdChangeRequiredException();
        }
        return true;
    }

    /** 去掉 contextPath，只留应用内路径；清单按应用内路径匹配 */
    private static String pathWithinApplication(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }
}
