package com.smartdock.shared.security.web;

import com.smartdock.shared.deployment.service.DeploymentService;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 把 owner 专属接口硬闸挂到 MVC：排在强制改密闸之后（-90 → 本闸 -80），Sa-Token 业务拦截器之前。
 *
 * @author smartdock
 */
@Configuration
public class OwnerOnlyWebConfig implements WebMvcConfigurer {

    /** owner 闸的顺序：模块闸 -100 → 强制改密 -90 → 本闸 -80 → Sa-Token 0 */
    public static final int ORDER = PwdChangeRequiredWebConfig.ORDER + 10;

    private final DeploymentService deploymentService;

    public OwnerOnlyWebConfig(DeploymentService deploymentService) {
        this.deploymentService = deploymentService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry mvcRegistry) {
        mvcRegistry.addInterceptor(new OwnerOnlyInterceptor(deploymentService))
            .addPathPatterns("/**")
            .order(ORDER);
    }
}
