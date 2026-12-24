package com.smartdock.assistant.engine.core;

import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 专家团计划信号仓（第三期，计划 §7.4）：submit_team_plan 工具把派工计划存进来，
 * {@link AssistantEventEnricher} 同回合取走并转发 {@code team_plan} CUSTOM 帧给前端。
 * 键=tenantId:userId:threadId（防跨租户/跨用户同 threadId 串信号）、TTL 30 分钟、上限 128 条按插入序淘汰。
 */
@Component
public class AssistantTeamPlanSignal {

    public static final long TTL_MS = 30 * 60 * 1000L;
    public static final int MAX_ENTRIES = 128;

    public record PlanMember(String expertId, String name, String color, String icon, String task, Integer version) {
    }

    public record TeamPlanPayload(String teamRunId, String teamId, String teamName, String leadName,
                                  List<PlanMember> members, String question) {
    }

    private record Entry(TeamPlanPayload payload, long expireAt) {
    }

    private final Map<String, Entry> signals;
    private final long ttlMs;

    public AssistantTeamPlanSignal() {
        this(TTL_MS);
    }

    /** 单测可调 TTL 的构造（0=立即过期）。 */
    public AssistantTeamPlanSignal(long ttlMs) {
        this.ttlMs = Math.max(0L, ttlMs);
        this.signals = Collections.synchronizedMap(new LinkedHashMap<>(32, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > MAX_ENTRIES;
            }
        });
    }

    private static String key(String tenantId, Long userId, String threadId) {
        if (tenantId == null || tenantId.isBlank() || userId == null) {
            return null;
        }
        return tenantId + ":" + userId + ":" + threadId;
    }

    public void submit(String tenantId, Long userId, String threadId, TeamPlanPayload payload) {
        String k = threadId == null || threadId.isBlank() ? null : key(tenantId, userId, threadId);
        if (k == null || payload == null) {
            return;
        }
        signals.put(k, new Entry(payload, System.currentTimeMillis() + ttlMs));
    }

    /** 取走并消费（单飞行回合：同 thread 同时至多一个 run 在跑）。过期/不存在返回 null。 */
    public TeamPlanPayload take(String tenantId, Long userId, String threadId) {
        String k = threadId == null || threadId.isBlank() ? null : key(tenantId, userId, threadId);
        if (k == null) {
            return null;
        }
        synchronized (signals) {
            Entry e = signals.remove(k);
            if (e == null) {
                return null;
            }
            if (System.currentTimeMillis() >= e.expireAt()) {
                return null;
            }
            return e.payload();
        }
    }
}
