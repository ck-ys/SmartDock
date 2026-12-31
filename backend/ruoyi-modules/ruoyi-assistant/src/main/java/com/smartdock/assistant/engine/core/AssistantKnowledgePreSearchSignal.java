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

    /** 提交本回合系统先查结果（threadId 为空忽略；同 thread 覆盖） */
    public synchronized void submit(String threadId, Payload payload) {
        if (threadId == null || threadId.isBlank() || payload == null) {
            return;
        }
        pending.put(threadId, payload);
    }

    /** enricher 取走并清除；无记录返回 null */
    public synchronized Payload take(String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return null;
        }
        return pending.remove(threadId);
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
