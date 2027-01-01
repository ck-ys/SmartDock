package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.domain.vo.KbReferenceVo;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统先查信号仓：中间件在首轮推理前提交结果，{@link AssistantEventEnricher} 取走并转发
 * CUSTOM {@code knowledge_pre_search} 帧（字段契约：status / references / query）。
 */
@Component
public class AssistantKnowledgePreSearchSignal {

    /** 最多缓存的待转发信号数（防止异常 threadId 无限增长） */
    static final int MAX_PENDING = 128;

    private final Map<String, Payload> pending = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Payload> eldest) {
            return size() > MAX_PENDING;
        }
    };

    /** 信号载荷（status OK/EMPTY/DEGRADED/BLOCKED + references + query） */
    public record Payload(String status, List<KbReferenceVo> references, String query) {

        public Map<String, Object> toValue() {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("status", status == null ? "" : status);
            value.put("references", referencesValue(references));
            value.put("query", query == null ? "" : query);
            return value;
        }
    }

    /** 提交本回合系统先查结果（键含租户+用户+线程，防跨租户同 threadId 串号；空线程忽略；同键覆盖） */
    public synchronized void submit(String tenantId, Long userId, String threadId, Payload payload) {
        String key = key(tenantId, userId, threadId);
        if (key == null || payload == null) {
            return;
        }
        pending.put(key, payload);
    }

    /** enricher 取走并清除；无记录返回 null */
    public synchronized Payload take(String tenantId, Long userId, String threadId) {
        String key = key(tenantId, userId, threadId);
        if (key == null) {
            return null;
        }
        return pending.remove(key);
    }

    /** 新一轮开始时清掉上一轮未被消费的残留信号，避免跨轮泄漏到非审慎回合 */
    public synchronized void clear(String tenantId, Long userId, String threadId) {
        String key = key(tenantId, userId, threadId);
        if (key != null) {
            pending.remove(key);
        }
    }

    /** 是否存在该 threadId 的待转发信号（不消费；enricher 用来避免每批事件都查 run 归属） */
    public synchronized boolean hasPendingThread(String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return false;
        }
        String suffix = "|" + threadId;
        for (String key : pending.keySet()) {
            if (key.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    /** 拼接复合键；threadId 为空返回 null；租户段带长度前缀避免分隔符撞键 */
    static String key(String tenantId, Long userId, String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return null;
        }
        String tenant = tenantId == null ? "" : tenantId;
        String user = userId == null ? "" : String.valueOf(userId);
        return tenant.length() + ":" + tenant + "|" + user + "|" + threadId;
    }

    static List<Map<String, Object>> referencesValue(List<KbReferenceVo> references) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (references == null) {
            return out;
        }
        for (KbReferenceVo ref : references) {
            if (ref == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("index", ref.index());
            item.put("fileName", ref.fileName());
            item.put("snippet", ref.snippet());
            item.put("page", ref.page());
            item.put("kbName", ref.kbName());
            item.put("score", ref.score());
            out.add(item);
        }
        return out;
    }
}
