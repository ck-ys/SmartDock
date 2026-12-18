package com.smartdock.shared.invite.service;

import lombok.RequiredArgsConstructor;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 创建邀请的限流（Q5-1）：按「租户 + 邀请人」做每小时固定窗口计数，Redis 原子自增，分布式一致。
 *
 * <p>只限制创建入口，失败也计入次数；不依赖调用方已登录的具体账号是否合法。</p>
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
public class InviteCreateRateLimiter {

    /** 每个邀请人每小时最多创建 20 条邀请 */
    public static final int LIMIT_PER_WINDOW = 20;

    /** 计数窗口固定 1 小时 */
    public static final Duration WINDOW = Duration.ofHours(1);

    private static final String KEY_PREFIX = "smartdock:invite:create:";

    private final RedissonClient redissonClient;

    /**
     * 尝试占用一次创建额度。
     *
     * @return true = 允许创建；false = 超过窗口上限
     */
    public boolean tryAcquire(String tenantId, Long inviterUserId) {
        String key = KEY_PREFIX + tenantId + ":" + inviterUserId;
        RAtomicLong counter = redissonClient.getAtomicLong(key);
        long current = counter.incrementAndGet();
        // 首次自增的键没有 TTL：补上窗口过期，避免计数器永久驻留
        if (counter.remainTimeToLive() < 0) {
            counter.expire(WINDOW);
        }
        return current <= LIMIT_PER_WINDOW;
    }
}
