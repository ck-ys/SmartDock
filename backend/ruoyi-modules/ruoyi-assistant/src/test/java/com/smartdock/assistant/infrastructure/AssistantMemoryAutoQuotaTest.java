package com.smartdock.assistant.infrastructure;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.redisson.api.RScript;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆自动记每日调用上限（P1-4）：键格式/东八区日期、上限比较、Redis 故障 fail-closed。
 */
@Tag("local")
class AssistantMemoryAutoQuotaTest {

    private static final String TENANT = "000000";
    private static final Long USER = 1001L;

    @Test
    void keyFormatIsTenantDateUser() {
        assertEquals("t:000000:quota:memauto:20261220:1001",
            AssistantMemoryAutoQuota.key(TENANT, USER, LocalDate.of(2026, 12, 20)));
        assertEquals("Asia/Shanghai", AssistantMemoryAutoQuota.TZ.getId(), "日界固定东八区");
    }

    @Test
    void dateFollowsEastEightAcrossUtcMidnight() {
        // UTC 2026-12-20 15:59:59 = 东八区 2026-12-20 23:59:59
        assertEquals("t:000000:quota:memauto:20261220:1001",
            AssistantMemoryAutoQuota.key(TENANT, USER, Instant.parse("2026-12-20T15:59:59Z")));
        // UTC 2026-12-20 16:00:00 = 东八区 2026-12-21 00:00:00 —— 必须翻到新一天
        assertEquals("t:000000:quota:memauto:20261221:1001",
            AssistantMemoryAutoQuota.key(TENANT, USER, Instant.parse("2026-12-20T16:00:00Z")));
    }

    @Test
    void nonPositiveLimitRejectsWithoutTouchingRedis() {
        AtomicInteger calls = new AtomicInteger();
        AssistantMemoryAutoQuota quota = new AssistantMemoryAutoQuota((mode, lua, type, keys, args) -> {
            calls.incrementAndGet();
            return 1L;
        });
        assertFalse(quota.tryAcquire(TENANT, USER, 0), "limit=0 一律拒绝（自动调用不做）");
        assertFalse(quota.tryAcquire(TENANT, USER, -1), "负数同样拒绝");
        assertEquals(0, calls.get(), "被拒不调用 Redis、不计数");
    }

    @Test
    void tryAcquireCountsAtomicallyUpToLimitAndPassesScriptArgs() {
        AtomicInteger used = new AtomicInteger();
        AtomicReference<RScript.Mode> mode = new AtomicReference<>();
        AtomicReference<RScript.ReturnType> returnType = new AtomicReference<>();
        AtomicReference<List<Object>> capturedKeys = new AtomicReference<>();
        AtomicReference<List<Object>> capturedArgs = new AtomicReference<>();
        AssistantMemoryAutoQuota quota = new AssistantMemoryAutoQuota((m, lua, type, keys, args) -> {
            mode.set(m);
            returnType.set(type);
            capturedKeys.set(keys);
            capturedArgs.set(args);
            int limit = Integer.parseInt(String.valueOf(args.get(0)));
            int current = used.get();
            if (current >= limit) {
                return 0L;
            }
            used.incrementAndGet();
            return 1L;
        });

        assertTrue(quota.tryAcquire(TENANT, USER, 2), "第 1 次放行");
        assertTrue(quota.tryAcquire(TENANT, USER, 2), "第 2 次放行");
        assertFalse(quota.tryAcquire(TENANT, USER, 2), "达到上限后拒绝且不再计数");
        assertEquals(2, used.get(), "用量恰好等于上限");
        assertEquals(RScript.Mode.READ_WRITE, mode.get());
        assertEquals(RScript.ReturnType.INTEGER, returnType.get());
        String today = LocalDate.now(AssistantMemoryAutoQuota.TZ).format(AssistantMemoryAutoQuota.DAY);
        assertEquals(List.of("t:000000:quota:memauto:" + today + ":1001"), capturedKeys.get());
        assertEquals("2", String.valueOf(capturedArgs.get().get(0)), "ARGV[1]=上限");
        assertEquals("93600000", String.valueOf(capturedArgs.get().get(1)), "ARGV[2]=26 小时毫秒 TTL");
    }

    @Test
    void redisFailureIsFailClosedAndLogsWarn() {
        Logger logger = (Logger) LoggerFactory.getLogger(AssistantMemoryAutoQuota.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        boolean result;
        try {
            AssistantMemoryAutoQuota quota = new AssistantMemoryAutoQuota((mode, lua, type, keys, args) -> {
                throw new RuntimeException("redis down");
            });
            result = quota.tryAcquire(TENANT, USER, 60);
        } finally {
            logger.detachAppender(appender);
        }
        assertFalse(result, "Redis 不可用必须 fail-closed，不放行");
        assertTrue(appender.list.stream().anyMatch(e -> e.getLevel() == Level.WARN
                && e.getFormattedMessage().contains("fail-closed")),
            "必须打一条 warn 日志说明 fail-closed");
    }

    @Test
    void usedTodayReadsCounterAndDegradesToZeroOnFailure() {
        AtomicReference<RScript.Mode> mode = new AtomicReference<>();
        AssistantMemoryAutoQuota reads = new AssistantMemoryAutoQuota((m, lua, type, keys, args) -> {
            mode.set(m);
            return "7";
        });
        assertEquals(7L, reads.usedToday(TENANT, USER));
        assertEquals(RScript.Mode.READ_ONLY, mode.get(), "展示读只读");

        AssistantMemoryAutoQuota empty = new AssistantMemoryAutoQuota((m, lua, type, keys, args) -> null);
        assertEquals(0L, empty.usedToday(TENANT, USER));

        AssistantMemoryAutoQuota broken = new AssistantMemoryAutoQuota((m, lua, type, keys, args) -> {
            throw new RuntimeException("redis down");
        });
        assertEquals(0L, broken.usedToday(TENANT, USER), "读失败展示按 0 降级");
    }
}
