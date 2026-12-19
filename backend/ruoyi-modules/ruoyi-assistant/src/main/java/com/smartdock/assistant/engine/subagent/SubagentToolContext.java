package com.smartdock.assistant.engine.subagent;

import java.util.function.Supplier;

/**
 * 子体执行上下文 ThreadLocal（执行计划 §5.1）：子体线程里可读父/子身份与 runId。
 *
 * <p>注意 Reactor 会在切换线程后回调流事件与工具执行；代码不得把「只在当前线程 set 过」当作
 * 跨线程可见——真正跨线程需要的身份都随构造器/方法参数显式传递，本上下文供同线程工具直读与
 * 日志归因使用。作用域用 try/finally 恢复，嵌套时不丢外层值。</p>
 */
public final class SubagentToolContext {

    public record Scope(String tenantId, Long userId, String parentThreadId, String parentRunId,
                        String runId, String childKey, String defSlug) {
    }

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private SubagentToolContext() {
    }

    public static Scope current() {
        return CURRENT.get();
    }

    public static Scope enter(Scope scope) {
        Scope prev = CURRENT.get();
        CURRENT.set(scope);
        return prev;
    }

    /** 恢复到 enter 之前的值（null=清空） */
    public static void restore(Scope prev) {
        if (prev == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(prev);
        }
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static <T> T run(Scope scope, Supplier<T> body) {
        Scope prev = enter(scope);
        try {
            return body.get();
        } finally {
            restore(prev);
        }
    }

    public static void run(Scope scope, Runnable body) {
        run(scope, () -> {
            body.run();
            return null;
        });
    }
}
