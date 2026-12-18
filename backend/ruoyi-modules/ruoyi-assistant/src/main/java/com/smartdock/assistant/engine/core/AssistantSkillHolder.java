package com.smartdock.assistant.engine.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 技能选择会话级暂存（五需求批 R1，2026-10-13；Q15 2026-12-16 扩展消息级多技能 mention）。
 *
 * <p><b>旧口径</b>：前端 Composer 技能胶囊经 AGUI forwardedProps.skillId 逐请求上行；resolver
 * 写入本表（不携带=null 即清除——胶囊摘掉当轮即恢复普通对话）。注入装饰器按 threadId 读取。</p>
 *
 * <p><b>Q15 新口径</b>：请求可带 {@code mentionedSkillIds: string[]}，一句话可提多个技能；
 * 适配器在每次 run 入口按本条消息覆盖写入（缺省即清空，下一条消息绝不继承）。旧
 * {@code skillId} 保留为读侧降级：只有当本条消息没有 {@code mentionedSkillIds} 字段时，
 * 装饰器才回退读单值 {@link #get(String)}。</p>
 */
public final class AssistantSkillHolder {

    /** 会话粒度；上限保护同 ThinkingTierHolder */
    private static final Map<String, String> BY_THREAD = new ConcurrentHashMap<>();
    /** Q15：消息级多技能 mention（present=true 表示本条消息明确带了 mentionedSkillIds） */
    private static final Map<String, MentionState> MENTIONS = new ConcurrentHashMap<>();
    /** Q8/Q19：会话作用域（personal / company / team / tenant）；缺省 tenant */
    private static final Map<String, String> SCOPES = new ConcurrentHashMap<>();
    private static final AtomicLong MENTION_GEN = new AtomicLong();
    private static final int CAP = 50_000;
    private static final int MENTION_MAX = 20;

    private AssistantSkillHolder() {
    }

    /** 一条消息的 mention 状态；present=false 表示本条消息未携带 mentionedSkillIds（可降级旧 skillId）。 */
    public record MentionState(boolean present, List<String> ids, long generation) {
        public MentionState {
            ids = ids == null ? List.of() : List.copyOf(ids);
        }
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    /** rawSkillId=null/空白/未知 id 一律清除（防脏值滞留后续轮次）。
     *  5b 三审回修（dspro P1-3）：显式带租户判存——本调用方在框架流线程，
     *  无参版会兜底 000000 视图，租户私有新增技能被误判未知而静默清除 */
    public static void set(String threadId, Object rawSkillId, String tenantId) {
        if (threadId == null || threadId.isBlank()) {
            return;
        }
        if (BY_THREAD.size() > CAP) {
            BY_THREAD.clear();
        }
        String id = rawSkillId == null ? null : String.valueOf(rawSkillId).trim();
        if (id == null || id.isEmpty() || !SkillAssets.exists(id, tenant(tenantId))) {
            BY_THREAD.remove(threadId);
            return;
        }
        BY_THREAD.put(threadId, id);
    }

    /** 当前会话选中的技能 id；未选返回 null */
    public static String get(String threadId) {
        return threadId == null ? null : BY_THREAD.get(threadId);
    }

    /**
     * Q15：写入本条消息提及的技能列表（按租户已知技能过滤、去重、保序、上限 20）。
     * rawIds=null 等价于 {@link #clearMentioned(String)}（未携带字段）。
     */
    public static void setMentioned(String threadId, Object rawIds, String tenantId) {
        if (threadId == null || threadId.isBlank()) {
            return;
        }
        if (rawIds == null) {
            clearMentioned(threadId);
            return;
        }
        if (MENTIONS.size() > CAP) {
            MENTIONS.clear();
        }
        String tn = tenant(tenantId);
        List<String> ids = parseMentionIds(rawIds);
        List<String> known = new ArrayList<>(ids.size());
        for (String id : ids) {
            if (SkillAssets.exists(id, tn) && !known.contains(id)) {
                known.add(id);
            }
        }
        long gen = MENTION_GEN.incrementAndGet();
        MENTIONS.put(threadId, new MentionState(true, known, gen));
    }

    /** Q15：本条消息未携带 mentionedSkillIds（下一条不继承 / 显式空数组也要清空）。 */
    public static void clearMentioned(String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return;
        }
        if (MENTIONS.size() > CAP) {
            MENTIONS.clear();
        }
        long gen = MENTION_GEN.incrementAndGet();
        MENTIONS.put(threadId, new MentionState(false, List.of(), gen));
    }

    /** 读取本条消息 mention 状态；无记录返回 null。 */
    public static MentionState mentions(String threadId) {
        return threadId == null ? null : MENTIONS.get(threadId);
    }

    /** 当前会话提及的技能 id（无 mention 或未携带字段返回空列表）。 */
    public static List<String> mentionedIds(String threadId) {
        MentionState s = mentions(threadId);
        return s != null && s.present() ? s.ids() : List.of();
    }

    /**
     * forwardedProp 反序列化兼容：AGUI 通常给 Collection，单测/特殊客户端可能给数组、
     * CSV 字符串或 JSON 数组字符串。纯函数（单测锚点）。
     */
    public static List<String> parseMentionIds(Object raw) {
        if (raw == null) {
            return List.of();
        }
        Collection<?> values;
        if (raw instanceof Collection<?> c) {
            values = c;
        } else if (raw instanceof Object[] arr) {
            values = List.of(arr);
        } else if (raw instanceof String s) {
            String text = s.trim();
            if (text.isEmpty()) {
                return List.of();
            }
            if (text.startsWith("[")) {
                try {
                    values = MAPPER.readValue(text, List.class);
                } catch (Exception e) {
                    return List.of();
                }
            } else {
                values = List.of(text.split(","));
            }
        } else {
            values = List.of(raw);
        }
        Set<String> out = new LinkedHashSet<>();
        for (Object v : values) {
            if (v == null) {
                continue;
            }
            String id = String.valueOf(v).trim();
            if (!id.isEmpty() && id.length() <= 64) {
                out.add(id);
            }
            if (out.size() >= MENTION_MAX) {
                break;
            }
        }
        return List.copyOf(out);
    }

    /** Q8/Q19：写入本会话作用域；非法/缺省按 tenant（后端不得被伪造头放宽）。 */
    public static void setScope(String threadId, Object rawScope) {
        if (threadId == null || threadId.isBlank()) {
            return;
        }
        if (SCOPES.size() > CAP) {
            SCOPES.clear();
        }
        SCOPES.put(threadId, normalizeScope(rawScope));
    }

    public static String scope(String threadId) {
        if (threadId == null) {
            return "tenant";
        }
        return SCOPES.getOrDefault(threadId, "tenant");
    }

    public static String normalizeScope(Object raw) {
        if (raw == null) {
            return "tenant";
        }
        String v = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return switch (v) {
            case "personal", "company", "team" -> v;
            default -> "tenant";
        };
    }

    private static String tenant(String tenantId) {
        return tenantId == null || tenantId.isBlank()
            ? DatabaseSkillRepository.GLOBAL_TENANT : tenantId;
    }
}
