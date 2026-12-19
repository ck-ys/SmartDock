package com.smartdock.assistant.engine.subagent;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** 单测故障注入：按 runId 让指定存储方法前 N 次抛瞬时异常，之后恢复正常。 */
class FaultySubagentRunStore extends InMemorySubagentRunStore {

    private final Map<String, AtomicInteger> failFindRun = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> failMarkRunning = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> failFinishRun = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> failCancelWaiting = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> appendCalls = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> failAppendOnCall = new ConcurrentHashMap<>();

    void failFindRunTimes(String runId, int times) {
        failFindRun.put(runId, new AtomicInteger(times));
    }

    void failMarkRunningTimes(String runId, int times) {
        failMarkRunning.put(runId, new AtomicInteger(times));
    }

    void failFinishRunTimes(String runId, int times) {
        failFinishRun.put(runId, new AtomicInteger(times));
    }

    void failCancelWaitingTimes(String runId, int times) {
        failCancelWaiting.put(runId, new AtomicInteger(times));
    }

    /** 该 run 第 callNumber 次 appendEvent 调用抛一次瞬时异常（从 1 计数，后续调用恢复正常） */
    void failAppendEventOnCall(String runId, int callNumber) {
        failAppendOnCall.put(runId, new AtomicInteger(callNumber));
    }

    @Override
    public synchronized SubagentEventRow appendEvent(String tenantId, Long userId, String parentThreadId,
                                                     String runId, String type, String payloadJson) {
        int call = appendCalls.computeIfAbsent(runId, k -> new AtomicInteger()).incrementAndGet();
        AtomicInteger target = failAppendOnCall.get(runId);
        if (target != null && target.get() == call) {
            failAppendOnCall.remove(runId);
            throw new IllegalStateException("simulated transient appendEvent failure run=" + runId
                + " call=" + call);
        }
        return super.appendEvent(tenantId, userId, parentThreadId, runId, type, payloadJson);
    }

    @Override
    public synchronized Optional<SubagentRunRow> findRun(String tenantId, String runId) {
        consumeOrThrow(failFindRun, runId, "findRun");
        return super.findRun(tenantId, runId);
    }

    @Override
    public synchronized boolean markRunning(String tenantId, String runId, String ownerInstance,
                                            Instant startedAt, Instant heartbeatAt) {
        consumeOrThrow(failMarkRunning, runId, "markRunning");
        return super.markRunning(tenantId, runId, ownerInstance, startedAt, heartbeatAt);
    }

    @Override
    public synchronized boolean finishRun(String tenantId, String runId, String terminalStatus,
                                           String resultSummary, String errorMessage, String usageJson,
                                           Instant endedAt, long elapsedMs) {
        consumeOrThrow(failFinishRun, runId, "finishRun");
        return super.finishRun(tenantId, runId, terminalStatus, resultSummary, errorMessage, usageJson,
            endedAt, elapsedMs);
    }

    public synchronized boolean cancelWaitingWithDone(String tenantId, String runId, Instant now) {
        consumeOrThrow(failCancelWaiting, runId, "cancelWaitingWithDone");
        return super.cancelWaitingWithDone(tenantId, runId, now);
    }

    private static void consumeOrThrow(Map<String, AtomicInteger> counters, String runId, String method) {
        AtomicInteger counter = counters.get(runId);
        if (counter == null) {
            return;
        }
        while (true) {
            int remaining = counter.get();
            if (remaining <= 0) {
                return;
            }
            if (counter.compareAndSet(remaining, remaining - 1)) {
                throw new IllegalStateException("simulated transient " + method + " failure run=" + runId);
            }
        }
    }
}
