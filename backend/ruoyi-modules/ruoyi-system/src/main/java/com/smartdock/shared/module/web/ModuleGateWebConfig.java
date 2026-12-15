package com.smartdock.shared.module.web;

import com.smartdock.shared.module.domain.ModuleGate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 把业务模块闸挂到 MVC。用显式 order 排在 Sa-Token 的拦截器（默认 order 0）之前，不靠配置类的加载顺序。
 *
 * @author smartdock
 */
@Configuration
public class ModuleGateWebConfig implements WebMvcConfigurer {

    /** 模块闸的顺序：越小越先执行 */
    public static final int ORDER = -100;

    private final ObjectProvider<ModuleEndpointRegistry> registry;
    private final ObjectProvider<ModuleGate> moduleGate;

    public ModuleGateWebConfig(ObjectProvider<ModuleEndpointRegistry> registry, ObjectProvider<ModuleGate> moduleGate) {
        this.registry = registry;
        this.moduleGate = moduleGate;
    }

    @Override
    public void addInterceptors(InterceptorRegistry mvcRegistry) {
        mvcRegistry.addInterceptor(new ModuleGateInterceptor(registry.getObject(), moduleGate.getObject()))
            .addPathPatterns("/**")
            .order(ORDER);
    }
}
