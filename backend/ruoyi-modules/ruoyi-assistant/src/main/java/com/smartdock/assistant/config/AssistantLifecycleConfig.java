package com.smartdock.assistant.config;

import com.smartdock.assistant.service.TenantLifecycleService;
import org.dromara.system.event.TenantLifecycleEvent;
import org.dromara.system.event.UserLifecycleEvent;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 用户/租户生命周期事件桥（Q20-1）：系统侧通过 Spring 事件解耦通知助手模块，
 * 这里用 ApplicationListener 接收 PayloadApplicationEvent 并委派给 TenantLifecycleService。
 */
@Configuration
public class AssistantLifecycleConfig {

    @Bean
    public ApplicationListener<ApplicationEvent> assistantLifecycleListener(TenantLifecycleService service) {
        return new ApplicationListener<ApplicationEvent>() {
            @Override
            public void onApplicationEvent(ApplicationEvent event) {
                if (!(event instanceof PayloadApplicationEvent<?> payload)) {
                    return;
                }
                Object value = payload.getPayload();
                if (value instanceof UserLifecycleEvent userEvent) {
                    service.onUser(userEvent);
                } else if (value instanceof TenantLifecycleEvent tenantEvent) {
                    service.onTenant(tenantEvent);
                }
            }
        };
    }
}
