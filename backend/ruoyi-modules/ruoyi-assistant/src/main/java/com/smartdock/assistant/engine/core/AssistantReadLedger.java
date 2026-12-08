package com.smartdock.assistant.engine.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 「读过」账本（写文件总板 v1.2 Q8-1，2026-12-06）：先读过才能改 ＋ 带版本号。
 *
 * <p>助手每用 read_file 读完一个文件，就记下它当时的「版本号」（改时间 ＋ 大小）。改文件的两道防线都问这里：</p>
 * <ol>
 *   <li>确认卡之前（{@link AssistantToolGuard}）：账本里没有这个文件 → 拒绝，让它先读——没读过的调用根本不出卡；</li>
 *   <li>动手时（写工具在会话锁里再对一次）：文件现在的版本号和账本里记的对不上 → 不写，让它重新读。</li>
 * </ol>
 *
 * <p>按会话（threadId）分开记，只在内存里、进程重启就没有。账本丢了只会「多读一遍」，不会放行不该放行的改动——
 * 安全靠版本号兜底，不靠账本活得久。</p>
 *
 * <p>上下文压缩之后账本作废（{@link AssistantCompactionMiddleware} 调 {@link #clear}）：微压缩清掉旧的
 * 工具结果、全量摘要换成一段小结之后，文件内容已经不在模型眼前了，再改之前要重新读。</p>
 *
 * <p>上限：最多记 500 个会话、每个会话 500 个文件，超了淘汰最久没碰的（账本不能变成内存泄漏点）。</p>
 */
public final class AssistantReadLedger {

    /** 版本号：文件最后一次修改的时间（毫秒）＋ 大小（字节）。两样都对得上才算同一版 */
    public record Stamp(long modifiedAt, long size) {
        boolean sameAs(Stamp other) {
            return other != null && modifiedAt == other.modifiedAt && size == other.size();
        }
    }

    /** 核对结论 */
    public enum Verdict {
        /** 账本里有，而且就是现在这一版 */
        FRESH,
        /** 账本里没有：这个会话没读过它（或者读过之后上下文被压缩了） */
        NOT_READ,
        /** 账本里有，但文件已经不是读的时候那一版 */
        STALE
    }

    private static final int MAX_THREADS = 500;
    private static final int MAX_FILES_PER_THREAD = 500;

    /** 会话 → （文件 → 读的时候记下的版本号）。访问顺序的 LinkedHashMap：超上限时淘汰最久没碰的会话 */
    private static final Map<String, Map<String, Stamp>> BY_THREAD = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Map<String, Stamp>> eldest) {
            return size() > MAX_THREADS;
        }
    };

    private AssistantReadLedger() {
    }

    /** 读过 / 自己写过某个文件之后记一笔（同一个文件只留最新的一笔） */
    public static void record(String threadId, String key, Stamp stamp) {
        if (threadId == null || threadId.isBlank() || key == null || stamp == null) {
            return;
        }
        synchronized (BY_THREAD) {
            Map<String, Stamp> files = BY_THREAD.computeIfAbsent(threadId, k -> new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Stamp> eldest) {
                    return size() > MAX_FILES_PER_THREAD;
                }
            });
            files.put(key, stamp);
        }
    }

    /** 读的时候记下的版本号；这个会话没读过回 null */
    public static Stamp lastSeen(String threadId, String key) {
        if (threadId == null || key == null) {
            return null;
        }
        synchronized (BY_THREAD) {
            // 两次 get 顺手把它碰成「最近用过」（没记过的不建条目，不会因为被查过就排到前面去）
            Map<String, Stamp> files = BY_THREAD.get(threadId);
            return files == null ? null : files.get(key);
        }
    }

    /** 文件现在这一版（{@code now}）和读的时候记的对不对得上 */
    public static Verdict verify(String threadId, String key, Stamp now) {
        if (now == null) {
            return Verdict.NOT_READ;
        }
        Stamp seen = lastSeen(threadId, key);
        if (seen == null) {
            return Verdict.NOT_READ;
        }
        return seen.sameAs(now) ? Verdict.FRESH : Verdict.STALE;
    }

    /** 会话的账本整本作废（上下文压缩之后 / 会话删除）：再改之前要重新读 */
    public static void clear(String threadId) {
        if (threadId == null) {
            return;
        }
        synchronized (BY_THREAD) {
            BY_THREAD.remove(threadId);
        }
    }
}
