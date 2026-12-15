package com.smartdock.assistant.service;

/**
 * 自动化运行计费上下文（2026-12-11 计费批 Q8/Q9）。
 *
 * <p>自动化一次运行可能连续调多次模型，每次调用有自己的 request_id；预算汇总与
 * 运行导出要按「哪次运行」聚合，所以在执行线程上挂一个 runId，装饰器落账时
 * 带进两本流水的 {@code automation_run_id}。</p>
 *
 * <p>只在自动化执行线程内设置，用完必须 {@link #clear()}（线程池复用，不清会串号）。</p>
 */
public final class AutomationBillingContext {

    private static final ThreadLocal<Long> RUN_ID = new ThreadLocal<>();

    private AutomationBillingContext() {
    }

    public static void set(Long runId) {
        if (runId == null) {
            RUN_ID.remove();
        } else {
            RUN_ID.set(runId);
        }
    }

    public static Long currentRunId() {
        return RUN_ID.get();
    }

    public static void clear() {
        RUN_ID.remove();
    }
}
