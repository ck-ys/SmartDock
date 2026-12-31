package com.smartdock.assistant.engine.tools;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 知识库检索工具的「每回合最多 2 次」与阻断状态守卫（WP3）。
 *
 * <p>按 threadId 分桶、线程安全、有界清理（最多 256 个会话桶，超出淘汰最久未用）。
 * 同一 agent 的中间件与工具实例共享同一个守卫：工具调用先 {@link #tryAcquire(String)}，
 * 超限直接返回人话（不调用检索服务）；命中 BLOCK 后 {@link #markBlocked(String)}，
 * 由 {@code AssistantKnowledgeBlockMiddleware} 在 acting 批结束后取走并发出停止事件。</p>
 */
public final class KnowledgeSearchGuard {

    /** 每回合最多检索次数（冻结口径） */
    public static final int MAX_CALLS_PER_TURN = 2;

    /** 最多跟踪的会话桶数（防止异常 threadId 无限增长） */
    static final int MAX_TRACKED_TURNS = 256;

    private static final String DEFAULT_KEY = "__default__";

    private final int maxCallsPerTurn;
    private final Map<String, TurnState> turns = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, TurnState> eldest) {
            return size() > MAX_TRACKED_TURNS;
        }
    };

    public KnowledgeSearchGuard() {
        this(MAX_CALLS_PER_TURN);
    }

    /** 测试接缝：可调每回合上限；生产恒 {@link #MAX_CALLS_PER_TURN} */
    public KnowledgeSearchGuard(int maxCallsPerTurn) {
        this.maxCallsPerTurn = Math.max(1, maxCallsPerTurn);
    }

    /** 新一轮开始（onAgent 钩子调用）：清空该会话的计数与阻断状态 */
    public synchronized void beginTurn(String threadId) {
        state(threadId).reset();
    }

    /** 申请一次检索额度：未超限返回 true 并计数；超限返回 false（不调用检索服务） */
    public synchronized boolean tryAcquire(String threadId) {
        TurnState s = state(threadId);
        if (s.calls >= maxCallsPerTurn) {
            return false;
        }
        s.calls++;
        return true;
    }

    /** 每回合只做一次系统先查：首次调用返回 true 并占位，同回合后续返回 false */
    public synchronized boolean tryBeginPreSearch(String threadId) {
        TurnState s = state(threadId);
        if (s.preSearchStarted) {
            return false;
        }
        s.preSearchStarted = true;
        return true;
    }

    /** 本回合系统先查是否已占位（诊断/测试用） */
    public synchronized boolean isPreSearchStarted(String threadId) {
        return state(threadId).preSearchStarted;
    }

    /** 标记本回合命中 BLOCK（后续调用直接返回 BLOCKED，不再打检索服务） */
    public synchronized void markBlocked(String threadId) {
        state(threadId).blocked = true;
    }

    /** 当前回合是否已阻断 */
    public synchronized boolean isBlocked(String threadId) {
        return state(threadId).blocked;
    }

    /**
     * 取走阻断标记（中间件在 acting 批结束后调用）：有则返回 true 并清除，
     * 无则返回 false。每回合只应触发一次停止事件。
     */
    public synchronized boolean consumeBlocked(String threadId) {
        TurnState s = state(threadId);
        if (!s.blocked) {
            return false;
        }
        s.blocked = false;
        return true;
    }

    /** 测试/诊断：当前跟踪的会话桶数 */
    synchronized int trackedTurns() {
        return turns.size();
    }

    private TurnState state(String threadId) {
        String key = threadId == null || threadId.isBlank() ? DEFAULT_KEY : threadId;
        return turns.computeIfAbsent(key, k -> new TurnState());
    }

    private static final class TurnState {
        int calls;
        boolean blocked;
        boolean preSearchStarted;

        void reset() {
            calls = 0;
            blocked = false;
            preSearchStarted = false;
        }
    }
}
