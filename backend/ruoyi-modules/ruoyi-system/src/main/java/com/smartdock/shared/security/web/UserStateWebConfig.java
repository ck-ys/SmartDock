package com.smartdock.shared.security.web;

import com.smartdock.shared.security.service.UserStateGuard;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 把认证链路状态守卫挂到 MVC：Sa-Token 业务拦截器（order 0）之后执行，
 * 保证只有已登录请求才做状态校验。
 *
 * @author smartdock
 */
@Configuration
public class UserStateWebConfig implements WebMvcConfigurer {

    /** 顺序：Sa-Token 0 → 状态守卫 10 */
    public static final int ORDER = 10;

    private final UserStateGuard guard;

    public UserStateWebConfig(UserStateGuard guard) {
        this.guard = guard;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new UserStateInterceptor(guard))
            .addPathPatterns("/**")
            .order(ORDER);
    }
}
