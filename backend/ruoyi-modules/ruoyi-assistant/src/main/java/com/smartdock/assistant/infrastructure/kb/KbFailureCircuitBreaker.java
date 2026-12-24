package com.smartdock.assistant.infrastructure.kb;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 知识库失败熔断器（WP2，按连接独立、内存态）：30 秒窗口内失败达到 5 次打开 30 秒；
 * 打开期间直接拒绝（{@code CIRCUIT_OPEN}）；到期后半开放一个探测请求，探测成功关闭、
 * 失败重新打开 30 秒。
 */
@Component
public class KbFailureCircuitBreaker {

    public static final int DEFAULT_FAILURE_THRESHOLD = 5;
    public static final long DEFAULT_WINDOW_MS = 30_000L;
    public static final long DEFAULT_OPEN_MS = 30_000L;

    private final int failureThreshold;
    private final long windowMs;
    private final long openMs;
    private final LongSupplier clock;
    private final ConcurrentHashMap<Long, ConnectionState> states = new ConcurrentHashMap<>();

    @Autowired
    public KbFailureCircuitBreaker() {
        this(DEFAULT_FAILURE_THRESHOLD, DEFAULT_WINDOW_MS, DEFAULT_OPEN_MS, System::currentTimeMillis);
    }

    KbFailureCircuitBreaker(int failureThreshold, long windowMs, long openMs, LongSupplier clock) {
        this.failureThreshold = failureThreshold;
        this.windowMs = windowMs;
        this.openMs = openMs;
        this.clock = clock;
    }

    /** 是否放行本次请求（打开状态返回 false；到期后只放一个半开探测） */
    public boolean tryAcquire(Long connectionId) {
        if (connectionId == null) {
            return true;
        }
        ConnectionState state = states.computeIfAbsent(connectionId, id -> new ConnectionState());
        long now = clock.getAsLong();
        synchronized (state) {
            if (!state.open) {
                return true;
            }
            if (state.probeInFlight) {
                // 探测请求异常终止（如 Error）未回报结果时，超时后允许重新探测，避免熔断永久卡死
                if (now - state.probeStartedAt < openMs) {
                    return false;
                }
                state.probeInFlight = false;
            }
            if (now < state.openUntil) {
                return false;
            }
            // 半开：只放一个探测
            state.probeInFlight = true;
            state.probeStartedAt = now;
            return true;
        }
    }

    /** 记录成功：清零失败计数并关闭熔断 */
    public void recordSuccess(Long connectionId) {
        if (connectionId == null) {
            return;
        }
        ConnectionState state = states.computeIfAbsent(connectionId, id -> new ConnectionState());
        synchronized (state) {
            state.failures.clear();
            state.open = false;
            state.probeInFlight = false;
            state.openUntil = 0L;
        }
    }

    /** 记录失败：窗口内达到阈值即打开；半开探测失败重新打开 */
    public void recordFailure(Long connectionId) {
        if (connectionId == null) {
            return;
        }
        ConnectionState state = states.computeIfAbsent(connectionId, id -> new ConnectionState());
        long now = clock.getAsLong();
        synchronized (state) {
            if (state.open) {
                // 半开探测失败或打开期间再次失败：重新计时打开
                state.openUntil = now + openMs;
                state.probeInFlight = false;
                return;
            }
            while (!state.failures.isEmpty() && now - state.failures.peekFirst() > windowMs) {
                state.failures.pollFirst();
            }
            state.failures.addLast(now);
            if (state.failures.size() >= failureThreshold) {
                state.open = true;
                state.openUntil = now + openMs;
                state.probeInFlight = false;
                state.failures.clear();
            }
        }
    }

    private static final class ConnectionState {
        private boolean open;
        private boolean probeInFlight;
        private long probeStartedAt;
        private long openUntil;
        private final Deque<Long> failures = new ArrayDeque<>();
    }
}
