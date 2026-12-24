package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.subagent.SubagentParentSnapshot;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 父会话快照内存仓（第三期，计划 §7.5 / §7.8）：根会话装配完成后把
 * {@code SubagentDispatchContext.snapshot()} 存进来，确认开团时取用；
 * 未命中（实例重启/缓存淘汰/跨实例）时由确认流程经只读网关兜底重建。
 *
 * <p>只放内存、不落库、不写日志（快照含 parentConfig 内存对象，绝不序列化）；
 * TTL 2 小时、上限 512 条、按访问序 LRU 淘汰。</p>
 */
@Component
public class SubagentParentSnapshotRegistry {

    public static final long TTL_MS = 2 * 60 * 60 * 1000L;
    public static final int MAX_ENTRIES = 512;

    private record Entry(SubagentParentSnapshot snapshot, long expireAt) {
    }

    private final Map<String, Entry> cache = Collections.synchronizedMap(
        new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
                return size() > MAX_ENTRIES;
            }
        });

    private static String key(String tenantId, Long userId, String threadId) {
        return tenantId + "|" + userId + "|" + threadId;
    }

    public void put(String tenantId, Long userId, String threadId, SubagentParentSnapshot snapshot) {
        if (tenantId == null || tenantId.isBlank() || userId == null
            || threadId == null || threadId.isBlank() || snapshot == null) {
            return;
        }
        cache.put(key(tenantId, userId, threadId), new Entry(snapshot, System.currentTimeMillis() + TTL_MS));
    }

    public SubagentParentSnapshot get(String tenantId, Long userId, String threadId) {
        if (tenantId == null || tenantId.isBlank() || userId == null
            || threadId == null || threadId.isBlank()) {
            return null;
        }
        String k = key(tenantId, userId, threadId);
        synchronized (cache) {
            Entry e = cache.get(k);
            if (e == null) {
                return null;
            }
            if (System.currentTimeMillis() >= e.expireAt()) {
                cache.remove(k);
                return null;
            }
            return e.snapshot();
        }
    }

    public void remove(String tenantId, Long userId, String threadId) {
        if (tenantId == null || tenantId.isBlank() || userId == null
            || threadId == null || threadId.isBlank()) {
            return;
        }
        cache.remove(key(tenantId, userId, threadId));
    }

    public int size() {
        return cache.size();
    }
}
