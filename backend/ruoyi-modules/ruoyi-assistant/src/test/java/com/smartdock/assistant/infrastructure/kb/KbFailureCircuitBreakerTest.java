package com.smartdock.assistant.infrastructure.kb;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 熔断器纯单测（WP2）：同一连接 30 秒窗口内连续 5 次失败打开 30 秒；
 * 半开只放一个探测，探测成功关闭、失败重新打开。
 */
@Tag("local")
class KbFailureCircuitBreakerTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final KbFailureCircuitBreaker breaker =
        new KbFailureCircuitBreaker(5, 30_000L, 30_000L, now::get);

    @Test
    void fiveFailuresWithinWindowOpensForThirtySeconds() {
        Long conn = 11L;
        for (int i = 0; i < 4; i++) {
            assertThat(breaker.tryAcquire(conn)).isTrue();
            breaker.recordFailure(conn);
        }
        assertThat(breaker.tryAcquire(conn)).as("第 5 次仍放行").isTrue();
        breaker.recordFailure(conn);
        assertThat(breaker.tryAcquire(conn)).as("第 5 次失败后打开，后续请求被拒").isFalse();

        now.addAndGet(29_999L);
        assertThat(breaker.tryAcquire(conn)).as("30 秒内保持打开").isFalse();

        now.addAndGet(1L);
        assertThat(breaker.tryAcquire(conn)).as("到期后放一个半开探测").isTrue();
        assertThat(breaker.tryAcquire(conn)).as("探测在途时其它请求被拒").isFalse();
    }

    @Test
    void abandonedHalfOpenProbeTimesOutAndAllowsNewProbe() {
        Long conn = 16L;
        failTimes(conn, 5);
        now.addAndGet(30_000L);
        assertThat(breaker.tryAcquire(conn)).as("首个半开探测放行").isTrue();
        assertThat(breaker.tryAcquire(conn)).as("探测在途时其它请求被拒").isFalse();
        now.addAndGet(29_999L);
        assertThat(breaker.tryAcquire(conn)).as("未到探测超时仍被拒").isFalse();
        now.addAndGet(1L);
        assertThat(breaker.tryAcquire(conn)).as("探测异常终止超时后可重新半开").isTrue();
    }

    @Test
    void halfOpenProbeSuccessClosesCircuit() {
        Long conn = 12L;
        failTimes(conn, 5);
        now.addAndGet(30_000L);
        assertThat(breaker.tryAcquire(conn)).isTrue();
        breaker.recordSuccess(conn);
        assertThat(breaker.tryAcquire(conn)).isTrue();
        assertThat(breaker.tryAcquire(conn)).isTrue();
    }

    @Test
    void halfOpenProbeFailureReopensForAnotherThirtySeconds() {
        Long conn = 13L;
        failTimes(conn, 5);
        now.addAndGet(30_000L);
        assertThat(breaker.tryAcquire(conn)).isTrue();
        breaker.recordFailure(conn);
        assertThat(breaker.tryAcquire(conn)).isFalse();
        now.addAndGet(29_999L);
        assertThat(breaker.tryAcquire(conn)).isFalse();
        now.addAndGet(1L);
        assertThat(breaker.tryAcquire(conn)).isTrue();
    }

    @Test
    void failuresOutsideWindowDoNotOpen() {
        Long conn = 14L;
        for (int i = 0; i < 5; i++) {
            assertThat(breaker.tryAcquire(conn)).isTrue();
            breaker.recordFailure(conn);
            now.addAndGet(30_001L);
        }
        assertThat(breaker.tryAcquire(conn)).as("窗口外失败不累计").isTrue();
    }

    @Test
    void successResetsFailureCount() {
        Long conn = 15L;
        failTimes(conn, 4);
        breaker.recordSuccess(conn);
        failTimes(conn, 4);
        assertThat(breaker.tryAcquire(conn)).as("成功清零后 4 次失败不打开").isTrue();
    }

    @Test
    void differentConnectionsAreIsolated() {
        failTimes(1L, 5);
        assertThat(breaker.tryAcquire(1L)).isFalse();
        assertThat(breaker.tryAcquire(2L)).isTrue();
    }

    private void failTimes(Long conn, int times) {
        for (int i = 0; i < times; i++) {
            breaker.recordFailure(conn);
        }
    }
}
