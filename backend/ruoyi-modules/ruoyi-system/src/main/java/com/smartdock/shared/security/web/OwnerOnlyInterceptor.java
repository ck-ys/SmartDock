package com.smartdock.shared.security.web;

import com.smartdock.shared.deployment.domain.OwnerOnly;
import com.smartdock.shared.deployment.domain.OwnerOnlyException;
import com.smartdock.shared.deployment.service.DeploymentService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * owner 专属接口硬闸（B5 §5）：Solo / Shared 下只有平台 owner 能调带 {@code @OwnerOnly} 的写接口。
 *
 * <p>排在强制改密闸之后（见 {@link OwnerOnlyWebConfig}），仍在 Sa-Token 的业务拦截器之前。
 * 没登录的请求不在这里拦，交给登录校验回 401。Org 形态不生效（走角色权限）；超管身份不豁免；
 * 形态读不出来（行缺失 / mode 不认识）一律拒绝（fail-closed）。</p>
 *
 * <p>拒绝时抛 {@link OwnerOnlyException}，由 {@link OwnerOnlyExceptionHandler} 渲染成
 * HTTP 200 + {@code code=403} + {@code data.errorCode=OWNER_ONLY}。</p>
 *
 * @author smartdock
 */
@RequiredArgsConstructor
public class OwnerOnlyInterceptor implements HandlerInterceptor {

    private final DeploymentService deploymentService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod) || request.getDispatcherType() != DispatcherType.REQUEST) {
            return true;
        }
        if (!ownerOnly(handlerMethod)) {
            return true;
        }
        if (!LoginHelper.isLogin()) {
            return true;
        }
        if (!deploymentService.passesOwnerOnlyGate(LoginHelper.getUserId())) {
            throw new OwnerOnlyException();
        }
        return true;
    }

    /** 方法上的注解优先，类上的注解兜底（注解没有属性，两者取其一即可） */
    private static boolean ownerOnly(HandlerMethod handlerMethod) {
        return handlerMethod.getMethodAnnotation(OwnerOnly.class) != null
            || AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), OwnerOnly.class) != null;
    }
}
