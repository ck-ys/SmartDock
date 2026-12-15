package com.smartdock.shared.security.web;

import com.smartdock.shared.module.web.ModuleGateWebConfig;
import com.smartdock.shared.security.service.PwdChangeFlagService;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 把强制改密硬闸挂到 MVC：排在业务模块闸之后（模块没开先报模块）、Sa-Token 业务拦截器之前。
 *
 * @author smartdock
 */
@Configuration
public class PwdChangeRequiredWebConfig implements WebMvcConfigurer {

    /** 强制改密闸的顺序：模块闸 -100 → 本闸 -90 → Sa-Token 0 */
    public static final int ORDER = ModuleGateWebConfig.ORDER + 10;

    private final PwdChangeFlagService pwdChangeFlagService;

    public PwdChangeRequiredWebConfig(PwdChangeFlagService pwdChangeFlagService) {
        this.pwdChangeFlagService = pwdChangeFlagService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry mvcRegistry) {
        mvcRegistry.addInterceptor(new PwdChangeRequiredInterceptor(pwdChangeFlagService))
            .addPathPatterns("/**")
            .order(ORDER);
    }
}
