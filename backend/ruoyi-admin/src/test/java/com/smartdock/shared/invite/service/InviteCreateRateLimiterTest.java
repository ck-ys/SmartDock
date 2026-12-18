package com.smartdock.shared.invite.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 创建邀请限流（Q5-1）：按租户 + 邀请人每小时 20 次固定窗口，Redis 原子自增；首次自增补 TTL，已有 TTL 不重置。
 *
 * @author smartdock
 */
@Tag("local")
class InviteCreateRateLimiterTest {

    private final RedissonClient redissonClient = mock(RedissonClient.class);
    private final RAtomicLong counter = mock(RAtomicLong.class);
    private final InviteCreateRateLimiter limiter = new InviteCreateRateLimiter(redissonClient);

    private void stubCounter(String tenantId, long inviterUserId, long value, long ttl) {
        when(redissonClient.getAtomicLong("smartdock:invite:create:" + tenantId + ":" + inviterUserId))
            .thenReturn(counter);
        when(counter.incrementAndGet()).thenReturn(value);
        when(counter.remainTimeToLive()).thenReturn(ttl);
    }

    @Test
    void 首次自增补一小时过期_窗口内放行() {
        stubCounter("000000", 7L, 1L, -1L);
        assertTrue(limiter.tryAcquire("000000", 7L));
        verify(counter).expire(Duration.ofHours(1));
    }

    @Test
    void 未达上限放行_且不重置已有窗口() {
        stubCounter("000000", 7L, 20L, 1234L);
        assertTrue(limiter.tryAcquire("000000", 7L));
        verify(counter, never()).expire(any(Duration.class));
    }

    @Test
    void 超过每小时20次拒绝() {
        stubCounter("000000", 7L, 21L, 1234L);
        assertFalse(limiter.tryAcquire("000000", 7L));
        verify(counter, never()).expire(any(Duration.class));
    }

    @Test
    void 限流键按租户与邀请人隔离() {
        stubCounter("t-a", 7L, 1L, -1L);
        assertTrue(limiter.tryAcquire("t-a", 7L));
        verify(redissonClient).getAtomicLong("smartdock:invite:create:t-a:7");
    }
}
