package com.smartdock.assistant.support;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantMemory;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 记忆自动整理纯函数口径（P3-2，2026-12-20）。
 *
 * <p>全部静态无状态：正文归一（{@link #normalizeContent}）、免费规则去重分组
 * （{@link #dedupByContent}）、模型计划解析（{@link #parsePlan}，容忍代码围栏与前后杂字）、
 * 计划校验（{@link #validatePlan}，逐条丢弃非法项并写明原因）、摘要拼句（{@link #summaryText}）、
 * 「改了什么」JSON 往返（{@link #toChangesJson} / {@link #parseChanges}）。</p>
 *
 * <p>口径（计划 §6 D11/D12/D13）：归一后一字不差算重复；每组留最近用过的那条
 * （{@code last_used_at} 新 → {@code update_time} 新 → id 大）；合并计划最多 10 组、归档最多 5 条；
 * 新文字逐字段先脱敏再按列宽截断（title 40 / summary 80 / content 200 / why 300 / applies_when 300）。</p>
 */
public final class AssistantMemoryConsolidationRules {

    public static final String TRIGGER_COUNT_40 = "COUNT_40";
    public static final String TRIGGER_DAILY_5 = "DAILY_5";
    public static final String MODE_PREVIEW = "PREVIEW";
    public static final String MODE_AUTO = "AUTO";
    public static final String ST_PLANNED = "PLANNED";
    public static final String ST_PREVIEW = "PREVIEW";
    public static final String ST_APPLIED = "APPLIED";
    public static final String ST_DISCARDED = "DISCARDED";
    public static final String ST_RESTORED = "RESTORED";
    public static final String ST_FAILED = "FAILED";
    public static final String ST_PARTIAL = "PARTIAL";

    public static final int MAX_MERGES = 10;
    public static final int MAX_ARCHIVED = 5;
    public static final int PROMPT_CONTENT_MAX = 500;

    /** 正文列宽（与 assistant_memory.content 一致） */
    private static final int CONTENT_MAX = 200;

    /** 句末标点集合（归一与去重时去掉） */
    private static final String TRAILING_PUNCT = "。．.!！?？;；";

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TextFields(String title, String summary, String content, String why, String appliesWhen)
        implements Serializable {
    }

    public record RawMerge(Long keeperId, List<Long> absorbedIds, String title, String summary,
                           String content, String why, String appliesWhen) {
    }

    public record Plan(List<RawMerge> merges, List<Long> archivedIds, boolean parsed) {
    }

    public record ValidatedMerge(Long keeperId, List<Long> absorbedIds, String title, String summary,
                                 String content, String why, String appliesWhen) {
    }

    public record ValidatedPlan(List<ValidatedMerge> merges, List<Long> archivedIds, List<String> dropped) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AbsorbedItem(Long id, String title, String content, TextFields before)
        implements Serializable {
        public AbsorbedItem(Long id, String title, String content) {
            this(id, title, content, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MergeChange(Long keeperId, String keeperTitle, TextFields before, TextFields after,
                              List<AbsorbedItem> absorbed) implements Serializable {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ArchivedItem(Long id, String title, TextFields before) implements Serializable {
        public ArchivedItem(Long id, String title) {
            this(id, title, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoneItem(Long id, String content, TextFields before) implements Serializable {
        public GoneItem(Long id, String content) {
            this(id, content, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RuleDedupGroup(Long keeperId, String keeperTitle, List<GoneItem> gone,
                                 TextFields keeperBefore) implements Serializable {
        public RuleDedupGroup(Long keeperId, String keeperTitle, List<GoneItem> gone) {
            this(keeperId, keeperTitle, gone, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Changes(List<MergeChange> merges, List<ArchivedItem> archived,
                          List<RuleDedupGroup> ruleDedup, String summaryText) implements Serializable {
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private AssistantMemoryConsolidationRules() {
    }

    /**
     * 正文归一：去首尾空白、连续空白压成一个空格、转小写、去句末标点 {@code 。．.!！?？;；}。
     * null / 空白 / 只有标点 → 空串（不参与去重分组）。
     */
    public static String normalizeContent(String content) {
        if (content == null) {
            return "";
        }
        String s = content.trim();
        if (s.isEmpty()) {
            return "";
        }
        s = s.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        int end = s.length();
        while (end > 0 && TRAILING_PUNCT.indexOf(s.charAt(end - 1)) >= 0) {
            end--;
        }
        s = s.substring(0, end).trim();
        if (s.isEmpty()) {
            return "";
        }
        return s;
    }

    /** 展示标题：有标题用标题（去空白），没有用正文前 20 字兜底 */
    public static String displayTitle(AssistantMemory memory) {
        if (memory == null) {
            return "";
        }
        String title = memory.getTitle();
        if (title != null && !title.isBlank()) {
            return title.trim();
        }
        return AssistantMemoryCards.titleFallback(memory.getContent());
    }

    /** 记忆的 5 个文字字段（文档 / 快照前后对照用）：空白文字归一为 null */
    public static TextFields fieldsOf(AssistantMemory memory) {
        if (memory == null) {
            return new TextFields(null, null, null, null, null);
        }
        return new TextFields(blankToNull(memory.getTitle()), blankToNull(memory.getSummary()),
            memory.getContent(), blankToNull(memory.getWhy()), blankToNull(memory.getAppliesWhen()));
    }

    /**
     * 免费规则去重：归一正文一字不差的算一组；每组留最近用过的那条
     * （last_used_at 新 → update_time 新 → id 大），其余列进 gone（按 id 升序）。
     * 空归一正文与单条组跳过。
     */
    public static List<RuleDedupGroup> dedupByContent(List<AssistantMemory> active) {
        if (active == null || active.isEmpty()) {
            return List.of();
        }
        Map<String, List<AssistantMemory>> groups = new LinkedHashMap<>();
        for (AssistantMemory m : active) {
            if (m == null) {
                continue;
            }
            String key = normalizeContent(m.getContent());
            if (key.isEmpty()) {
                continue;
            }
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
        }
        List<RuleDedupGroup> out = new ArrayList<>();
        for (List<AssistantMemory> group : groups.values()) {
            if (group.size() < 2) {
                continue;
            }
            AssistantMemory keeper = group.stream().max(KEEPER_ORDER).orElse(group.get(0));
            List<GoneItem> gone = new ArrayList<>();
            List<AssistantMemory> rest = new ArrayList<>(group);
            rest.remove(keeper);
            rest.sort(Comparator.comparing(AssistantMemory::getId, Comparator.nullsLast(Comparator.naturalOrder())));
            for (AssistantMemory m : rest) {
                gone.add(new GoneItem(m.getId(), m.getContent(), fieldsOf(m)));
            }
            out.add(new RuleDedupGroup(keeper.getId(), displayTitle(keeper), gone, fieldsOf(keeper)));
        }
        return out;
    }

    /** 去重时选保留条的排序：last_used_at 新 → update_time 新 → id 大（null 视为最旧，id 大者胜） */
    private static final Comparator<AssistantMemory> KEEPER_ORDER = Comparator
        .comparingLong((AssistantMemory m) -> timeOf(m.getLastUsedAt()))
        .thenComparingLong(m -> timeOf(m.getUpdateTime()))
        .thenComparingLong(m -> m.getId() == null ? Long.MIN_VALUE : m.getId());

    private static long timeOf(Date d) {
        return d == null ? Long.MIN_VALUE : d.getTime();
    }

    /**
     * 解析模型输出的整理计划：容忍代码围栏与前后杂字（取第一个 '{' 到最后一个 '}'）；
     * 结构不对（非对象 / merges 或 archived_ids 不是数组）返回 {@code parsed=false}；
     * 超过 10 组 / 5 条归档按上限截断。
     */
    public static Plan parsePlan(String modelOutput) {
        Plan empty = new Plan(List.of(), List.of(), false);
        if (modelOutput == null || modelOutput.isBlank()) {
            return empty;
        }
        int start = modelOutput.indexOf('{');
        int end = modelOutput.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return empty;
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(modelOutput.substring(start, end + 1));
        } catch (Exception e) {
            return empty;
        }
        if (root == null || !root.isObject()) {
            return empty;
        }
        JsonNode mergesNode = root.get("merges");
        if (mergesNode != null && !mergesNode.isNull() && !mergesNode.isArray()) {
            return empty;
        }
        JsonNode archivedNode = root.get("archived_ids");
        if (archivedNode != null && !archivedNode.isNull() && !archivedNode.isArray()) {
            return empty;
        }
        List<RawMerge> merges = new ArrayList<>();
        if (mergesNode != null && mergesNode.isArray()) {
            for (JsonNode item : mergesNode) {
                if (merges.size() >= MAX_MERGES) {
                    break;
                }
                if (item == null || !item.isObject()) {
                    continue;
                }
                Long keeperId = toLong(item.get("keeper_id"));
                if (keeperId == null) {
                    continue;
                }
                List<Long> absorbed = new ArrayList<>();
                JsonNode absorbedNode = item.get("absorbed_ids");
                if (absorbedNode != null && absorbedNode.isArray()) {
                    for (JsonNode idNode : absorbedNode) {
                        Long id = toLong(idNode);
                        if (id != null) {
                            absorbed.add(id);
                        }
                    }
                }
                merges.add(new RawMerge(keeperId, absorbed, textOf(item.get("title")),
                    textOf(item.get("summary")), textOf(item.get("content")), textOf(item.get("why")),
                    textOf(item.get("applies_when"))));
            }
        }
        List<Long> archivedIds = new ArrayList<>();
        if (archivedNode != null && archivedNode.isArray()) {
            for (JsonNode idNode : archivedNode) {
                if (archivedIds.size() >= MAX_ARCHIVED) {
                    break;
                }
                Long id = toLong(idNode);
                if (id != null) {
                    archivedIds.add(id);
                }
            }
        }
        return new Plan(merges, archivedIds, true);
    }

    private static Long toLong(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isIntegralNumber() && node.canConvertToLong()) {
            return node.longValue();
        }
        if (node.isTextual()) {
            try {
                return Long.parseLong(node.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static String textOf(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isTextual() ? node.asText() : node.asText(null);
    }

    /**
     * 计划校验（纯函数）：编号必须在快照里；一个编号最多用一次；不能自己并自己；
     * 归档不能与合并组重叠；新文字逐个先脱敏再按列宽截断，content 为空该组丢弃。
     * 逐条丢弃并写明原因（{@link ValidatedPlan#dropped()}）。
     */
    public static ValidatedPlan validatePlan(Plan plan, List<AssistantMemory> snapshot,
                                             AssistantPiiFilter piiFilter, String tenantId) {
        List<ValidatedMerge> valid = new ArrayList<>();
        List<Long> archived = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        if (plan == null || !plan.parsed()) {
            return new ValidatedPlan(valid, archived, dropped);
        }
        Map<Long, AssistantMemory> byId = new LinkedHashMap<>();
        if (snapshot != null) {
            for (AssistantMemory m : snapshot) {
                if (m != null && m.getId() != null) {
                    byId.put(m.getId(), m);
                }
            }
        }
        Set<Long> usedIds = new LinkedHashSet<>();
        if (plan.merges() != null) {
            for (RawMerge raw : plan.merges()) {
                if (raw == null) {
                    continue;
                }
                Long keeperId = raw.keeperId();
                String tag = "合并组 #" + keeperId;
                if (keeperId == null || !byId.containsKey(keeperId)) {
                    dropped.add(tag + "：保留条不在快照");
                    continue;
                }
                List<Long> absorbedIds = raw.absorbedIds() == null ? List.of() : raw.absorbedIds();
                if (absorbedIds.isEmpty()) {
                    dropped.add(tag + "：被并入列表为空");
                    continue;
                }
                if (absorbedIds.contains(keeperId)) {
                    dropped.add(tag + "：自己并自己");
                    continue;
                }
                boolean missing = false;
                for (Long id : absorbedIds) {
                    if (id == null || !byId.containsKey(id)) {
                        dropped.add(tag + "：被并入条 #" + id + " 不在快照");
                        missing = true;
                        break;
                    }
                }
                if (missing) {
                    continue;
                }
                if (usedIds.contains(keeperId)) {
                    dropped.add(tag + "：保留条编号已被前面的组使用");
                    continue;
                }
                Set<Long> seenAbsorbed = new HashSet<>();
                Long dupAbsorbed = null;
                boolean dupWithinGroup = false;
                for (Long id : absorbedIds) {
                    if (usedIds.contains(id)) {
                        dupAbsorbed = id;
                        break;
                    }
                    if (!seenAbsorbed.add(id)) {
                        dupAbsorbed = id;
                        dupWithinGroup = true;
                        break;
                    }
                }
                if (dupAbsorbed != null) {
                    dropped.add(tag + (dupWithinGroup
                        ? "：编号 #" + dupAbsorbed + " 同组重复"
                        : "：编号 #" + dupAbsorbed + " 已被前面的组使用"));
                    continue;
                }
                String content = AssistantMemoryCards.cleanOptional(raw.content(), CONTENT_MAX, piiFilter, tenantId);
                if (content == null) {
                    dropped.add(tag + "：正文为空");
                    continue;
                }
                String title = AssistantMemoryCards.cleanOptional(raw.title(), AssistantMemoryCards.TITLE_MAX,
                    piiFilter, tenantId);
                if (title == null) {
                    title = AssistantMemoryCards.titleFallback(content);
                }
                String summary = AssistantMemoryCards.cleanOptional(raw.summary(), AssistantMemoryCards.SUMMARY_MAX,
                    piiFilter, tenantId);
                String why = AssistantMemoryCards.cleanOptional(raw.why(), AssistantMemoryCards.WHY_MAX,
                    piiFilter, tenantId);
                String appliesWhen = AssistantMemoryCards.cleanOptional(raw.appliesWhen(),
                    AssistantMemoryCards.APPLIES_MAX, piiFilter, tenantId);
                valid.add(new ValidatedMerge(keeperId, List.copyOf(absorbedIds), title, summary, content, why,
                    appliesWhen));
                usedIds.add(keeperId);
                usedIds.addAll(absorbedIds);
            }
        }
        Set<Long> seenArchived = new HashSet<>();
        if (plan.archivedIds() != null) {
            for (Long id : plan.archivedIds()) {
                if (id == null) {
                    continue;
                }
                if (!byId.containsKey(id)) {
                    dropped.add("归档条 #" + id + "：不在快照");
                    continue;
                }
                if (usedIds.contains(id)) {
                    dropped.add("归档条 #" + id + "：与合并组重叠");
                    continue;
                }
                if (!seenArchived.add(id)) {
                    dropped.add("归档条 #" + id + "：重复");
                    continue;
                }
                archived.add(id);
            }
        }
        return new ValidatedPlan(valid, archived, dropped);
    }

    /** 摘要拼句：只列非零项，全零给「没有需要整理的改动」 */
    public static String summaryText(int mergedGroups, int archivedCount, int ruleDedupCount) {
        List<String> parts = new ArrayList<>();
        if (mergedGroups > 0) {
            parts.add("合并 " + mergedGroups + " 组");
        }
        if (archivedCount > 0) {
            parts.add("归档 " + archivedCount + " 条");
        }
        if (ruleDedupCount > 0) {
            parts.add("去重 " + ruleDedupCount + " 条");
        }
        if (parts.isEmpty()) {
            return "没有需要整理的改动";
        }
        return String.join("、", parts);
    }

    /** 「改了什么」→ JSON（changes_json 列） */
    public static String toChangesJson(Changes changes) {
        try {
            return MAPPER.writeValueAsString(changes);
        } catch (Exception e) {
            throw new IllegalStateException("整理 changes JSON 序列化失败", e);
        }
    }

    /** JSON → 「改了什么」：空 / 坏 JSON 返回 null；缺失的列表归一为空列表 */
    public static Changes parseChanges(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Changes c = MAPPER.readValue(json, Changes.class);
            if (c == null) {
                return null;
            }
            return new Changes(c.merges() == null ? List.of() : c.merges(),
                c.archived() == null ? List.of() : c.archived(),
                c.ruleDedup() == null ? List.of() : c.ruleDedup(),
                c.summaryText() == null ? "" : c.summaryText());
        } catch (Exception e) {
            return null;
        }
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
