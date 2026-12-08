package com.smartdock.assistant.engine.conversion;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 数据库轮询门铃（Docker 转换运行时设计页 §06 兜底档，2026-12-06）。
 *
 * <p>不依赖任何 MQ：{@link #publish} 什么都不用做（5 秒补扫会捡到任务），
 * {@link #await} 短睡一下让认领循环别把 CPU 打满。正确性与 Redis 档完全一样，只是延迟高一点。</p>
 */
@Component
@ConditionalOnProperty(name = "assistant.conversion.queue.provider", havingValue = "db")
public class DbConversionQueue implements ConversionQueuePort {

    private static final Duration MAX_SLEEP = Duration.ofMillis(500);

    @Override
    public void publish(ConversionTaskNotify notify) {
        // 数据库即队列：任务已经落库，补扫会捡起来
    }

    @Override
    public boolean await(Duration timeout) {
        long ms = Math.min(Math.max(1L, timeout.toMillis()), MAX_SLEEP.toMillis());
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    @Override
    public String providerName() {
        return "数据库轮询";
    }

    @Override
    public boolean healthy() {
        return true;
    }
}
