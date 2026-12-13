package com.smartdock.assistant.engine.core;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 自动化运行的「用过的业务模块」暂存（平台转向 B2，2026-12-14）。
 *
 * <p>业务工具适配器在真正执行前把 provider 的 moduleKey 记到当前 threadId 名下；
 * {@code AutomationRunner} 一次运行结束后按 threadId 取走（drain）并并入
 * {@code automation.used_modules}。只记自动化线程（threadId 前缀 {@code auto-}，
 * 与 {@code AutomationRunner.THREAD_PREFIX} 同值）——聊天会话不消费这份数据，
 * 全记会变成无界缓存。</p>
 *
 * <p>threadId 每条自动化运行一个（{@code auto-<runId>}），运行结束即取走；
 * 异常退出未取走的残留按容量上限整体清空，与助手其它 Holder 的 CAP 纪律同款。</p>
 *
 * @author smartdock
 */
public final class ModuleToolUsage {

    /** 与 AutomationRunner.THREAD_PREFIX 同值（engine/core 不反向依赖 service，故在此留字面量） */
    static final String AUTOMATION_THREAD_PREFIX = "auto-";

    private static final int CAP = 5_000;

    private static final Map<String, Set<String>> BY_THREAD = new ConcurrentHashMap<>();

    private ModuleToolUsage() {
    }

    /** 记一次业务模块使用（非自动化线程 / 空模块 key 直接忽略） */
    public static void record(String threadId, String moduleKey) {
        if (threadId == null || !threadId.startsWith(AUTOMATION_THREAD_PREFIX)) {
            return;
        }
        if (moduleKey == null || moduleKey.isBlank()) {
            return;
        }
        if (BY_THREAD.size() > CAP) {
            BY_THREAD.clear();
        }
        BY_THREAD.computeIfAbsent(threadId, k -> ConcurrentHashMap.newKeySet()).add(moduleKey);
    }

    /** 取走并清空某线程记录（运行结束时调一次；没有记录=空集） */
    public static Set<String> drain(String threadId) {
        if (threadId == null) {
            return Set.of();
        }
        Set<String> used = BY_THREAD.remove(threadId);
        return used == null ? Set.of() : Set.copyOf(used);
    }
}
