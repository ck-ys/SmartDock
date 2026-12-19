package com.smartdock.assistant.support;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 子智能体运行 7 态与合法迁移（执行计划 §3.2，2026-12-19）。
 *
 * <p>状态：{@code running/waiting/blocked} 为活跃态（等待可排队的算活跃），
 * {@code completed/failed/cancelled/lost} 为终态；终态不可再迁（幂等停止/收尾都靠这条）。
 * 迁移表按计划 §3.2：waiting → running；running → blocked/终态；blocked → running/failed/cancelled。</p>
 *
 * <p><b>与计划的补充</b>：{@code waiting} 额外允许直接落到 {@code failed/cancelled/lost}——
 * 排队中的任务被父会话停止（{@link #CANCELLED}）或启动前恢复检查判丢（{@link #LOST}）时
 * 没有 running 阶段可走；不补这三条会让等待行永远卡在活跃态。终态集合与计划完全一致。</p>
 */
public final class SubagentRunStatus {

    public static final String RUNNING = "running";
    public static final String WAITING = "waiting";
    public static final String BLOCKED = "blocked";
    public static final String COMPLETED = "completed";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";
    public static final String LOST = "lost";

    /** 活跃态：目录「正在运行」分组（board 口径 running/waiting/blocked） */
    public static final Set<String> ACTIVE =
        Collections.unmodifiableSet(new LinkedHashSet<>(Set.of(RUNNING, WAITING, BLOCKED)));
    /** 终态：目录「已结束」分组，写 ended_at/elapsed_ms，不可再迁 */
    public static final Set<String> ENDED =
        Collections.unmodifiableSet(new LinkedHashSet<>(Set.of(COMPLETED, FAILED, CANCELLED, LOST)));
    public static final Set<String> ALL;

    private static final Map<String, Set<String>> TRANSITIONS;

    static {
        Set<String> all = new LinkedHashSet<>();
        all.addAll(ACTIVE);
        all.addAll(ENDED);
        ALL = Collections.unmodifiableSet(all);

        Map<String, Set<String>> m = new LinkedHashMap<>();
        m.put(WAITING, Set.of(RUNNING, FAILED, CANCELLED, LOST));
        m.put(RUNNING, Set.of(BLOCKED, COMPLETED, FAILED, CANCELLED, LOST));
        m.put(BLOCKED, Set.of(RUNNING, FAILED, CANCELLED));
        m.put(COMPLETED, Set.of());
        m.put(FAILED, Set.of());
        m.put(CANCELLED, Set.of());
        m.put(LOST, Set.of());
        TRANSITIONS = Collections.unmodifiableMap(m);
    }

    private SubagentRunStatus() {
    }

    public static boolean isKnown(String status) {
        return status != null && ALL.contains(status);
    }

    public static boolean isTerminal(String status) {
        return status != null && ENDED.contains(status);
    }

    public static boolean isActive(String status) {
        return status != null && ACTIVE.contains(status);
    }

    /** 合法迁移判定（同态不算迁移，返回 false，避免把「重复写同一状态」当合法变更） */
    public static boolean canTransition(String from, String to) {
        if (!isKnown(from) || !isKnown(to) || from.equals(to)) {
            return false;
        }
        return TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    /** 迁移目标集合（只读视图，供运行器/测试对照） */
    public static Set<String> nextOf(String from) {
        return TRANSITIONS.getOrDefault(from, Set.of());
    }
}
