package com.smartdock.shared.security.web;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.stp.StpUtil;
import com.smartdock.shared.security.service.UserStateGuard;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 认证链路状态守卫拦截器（Q20-1）：Sa-Token 登录校验之后执行，旧 token 遇到停用/删除/改角色/
 * 单位停用或到期时直接踢掉并返回未登录，避免旧 token 继续访问。
 *
 * @author smartdock
 */
public class UserStateInterceptor implements HandlerInterceptor {

    private final UserStateGuard guard;

    public UserStateInterceptor(UserStateGuard guard) {
        this.guard = guard;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (request.getDispatcherType() == DispatcherType.ASYNC) {
            return true;
        }
        if (!StpUtil.isLogin()) {
            return true;
        }
        LoginUser loginUser = LoginHelper.getLoginUser();
        String deny = guard.check(loginUser);
        if (deny == null) {
            return true;
        }
        String loginId = StpUtil.getLoginIdAsString();
        try {
            StpUtil.kickout(loginId);
        } catch (Exception ignored) {
            // 踢失败也继续拒绝本次请求；token 侧自然过期兜底
        }
        throw NotLoginException.newInstance(StpUtil.getLoginType(), "-101", deny, StpUtil.getTokenValue());
    }
}
