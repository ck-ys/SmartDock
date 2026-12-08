package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.service.AssistantConversionService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * 文档转换健康检查（Docker 转换运行时设计页 §09，2026-12-06）。
 *
 * <p>三档：没排队任务 → UP（工人全掉线也不影响用户）；有排队却 60 秒没有工人心跳 → DOWN；
 * 管理员暂停接单 → 返回 UP + 「暂停接单」说明（暂停是运营动作，不是故障）。</p>
 *
 * <p>容器 CPU / 内存 / OOM 不在这里看：那要 cAdvisor / Docker Engine API，设计页把它列为以后可选。</p>
 */
@Component
@RequiredArgsConstructor
public class AssistantConversionHealthIndicator implements HealthIndicator {

    private final AssistantConversionService service;

    @Override
    public Health health() {
        AssistantConversionService.HealthVo h;
        try {
            h = service.health();
        } catch (RuntimeException e) {
            return Health.down().withDetail("reason", "转换状态查不到：" + e.getMessage()).build();
        }
        if (h.up()) {
            return Health.up().withDetail("detail", h.message()).build();
        }
        return Health.down().withDetail("detail", h.message()).build();
    }
}
