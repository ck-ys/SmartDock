package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 记忆自动记跳过规则与提取结果解析（P1-6，纯函数无 Spring 依赖）。
 *
 * <p>跳过判定按顺序：开关 → 本轮已显式保存 → 没有合格用户文本 → 记忆已满 → 今日到量；
 * 命中永久原因直接跳过，不建任务行/不调模型；可重试原因进重试排期。</p>
 */
public final class AssistantMemoryAutoRules {

    /** 每个回合最多记下的条数（提示词要求 ≤3，解析后二次封顶） */
    public static final int MAX_PER_TURN = 3;
    /** 可重试失败最多重试次数（第 1/2/3 次分别隔 1/5/15 分钟） */
    public static final int MAX_RETRIES = 3;

    // 跳过原因码：永久（不重试）
    public static final String SWITCH_OFF = "SWITCH_OFF";
    public static final String EXPLICIT_SAVED = "EXPLICIT_SAVED";
    public static final String NO_USER_TEXT = "NO_USER_TEXT";
    public static final String MEMORY_FULL = "MEMORY_FULL";
    public static final String TURN_GONE = "TURN_GONE";
    public static final String QUOTA = "QUOTA";
    // 跳过原因码：可重试
    public static final String MODEL_ERROR = "MODEL_ERROR";
    public static final String PARSE_ERROR = "PARSE_ERROR";
    public static final String SAVE_FAILED = "SAVE_FAILED";

    private static final Set<String> PERMANENT_SKIPS = Set.of(
        SWITCH_OFF, EXPLICIT_SAVED, NO_USER_TEXT, MEMORY_FULL, TURN_GONE, QUOTA);
    private static final Set<String> RETRYABLE_SKIPS = Set.of(MODEL_ERROR, PARSE_ERROR, SAVE_FAILED);

    private static final Set<String> STOP_WORDS = Set.of(
        "好", "好的", "嗯", "继续", "谢谢", "可以", "行", "ok", "go", "是的", "对", "不用", "取消");

    /** 句末标点（中英文常见全/半角），比较口水词前剥掉 */
    private static final Pattern TRAILING_PUNCT =
        Pattern.compile("[\\s。．.!！?？,，、;；:：~～…]+$");
    private static final Pattern LEADING_OR_TRAILING_SPACE = Pattern.compile("^\\s+|\\s+$");

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 对话尾巴里的一条消息（role=user/assistant；content 原文，可带空白） */
    public record Msg(String role, String content) {
    }

    /** 模型输出解析结果：parsed=false 表示整体不是合法 JSON 或形状不对，memories 恒非 null */
    public record Extraction(List<Extracted> memories, boolean parsed) {
    }

    /** 一条提取出的记忆卡（`applies_when` → appliesWhen，`memory_type` → memoryType） */
    public record Extracted(String title, String summary, String content, String why,
                            String appliesWhen, String memoryType) {
    }

    private AssistantMemoryAutoRules() {
    }

    /** 口水词判定：去首尾空白、忽略大小写、忽略句末标点后比对固定词表 */
    public static boolean isStopWord(String text) {
        if (text == null) {
            return false;
        }
        String normalized = LEADING_OR_TRAILING_SPACE.matcher(text).replaceAll("");
        while (true) {
            String stripped = TRAILING_PUNCT.matcher(normalized).replaceFirst("");
            if (stripped.equals(normalized)) {
                break;
            }
            normalized = stripped;
        }
        return STOP_WORDS.contains(normalized.toLowerCase(Locale.ROOT));
    }

    /**
     * 锚点消息之前、同一会话同一人的对话尾巴里，最后一条助手消息之后是否至少有一条
     * 合格的用户消息：去首尾空白后字数 ≥4 且不是口水词。
     *
     * <p>最后一条助手之后没有新的用户话（如定时自动化任务、确认卡续跑的回合）返回 false。
     * 没有助手消息时（首次对话）从列表开头看用户消息。</p>
     */
    public static boolean hasQualifiedUserText(List<Msg> tail) {
        if (tail == null || tail.isEmpty()) {
            return false;
        }
        int lastAssistant = -1;
        for (int i = 0; i < tail.size(); i++) {
            Msg m = tail.get(i);
            if (m != null && roleIs(m.role(), "assistant")) {
                lastAssistant = i;
            }
        }
        for (int i = lastAssistant + 1; i < tail.size(); i++) {
            Msg m = tail.get(i);
            if (m == null || m.content() == null || !roleIs(m.role(), "user")) {
                continue;
            }
            String trimmed = m.content().trim();
            if (trimmed.length() >= 4 && !isStopWord(trimmed)) {
                return true;
            }
        }
        return false;
    }

    private static boolean roleIs(String role, String expected) {
        return role != null && expected.equalsIgnoreCase(role.trim());
    }

    /** 第 1/2/3 次重试分别隔 1/5/15 分钟；超过 MAX_RETRIES 或非正数返回空（不再重试） */
    public static OptionalInt delayMinutesForRetry(int retryNumber) {
        return switch (retryNumber) {
            case 1 -> OptionalInt.of(1);
            case 2 -> OptionalInt.of(5);
            case 3 -> OptionalInt.of(15);
            default -> OptionalInt.empty();
        };
    }

    /**
     * 解析模型回的结构化输出：{"memories":[{"title","summary","content","why","applies_when","memory_type"}]}。
     *
     * <p>容忍代码围栏与前后说明文字（取第一个 { 到最后一个 }）；memories 缺键算空列表且解析成功；
     * content 为空的条目丢弃；超过 MAX_PER_TURN 只取前 3 条有效条目；不是合法 JSON → parsed=false。</p>
     */
    public static Extraction parseExtraction(String modelOutput) {
        if (modelOutput == null || modelOutput.isBlank()) {
            return new Extraction(List.of(), false);
        }
        int start = modelOutput.indexOf('{');
        int end = modelOutput.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return new Extraction(List.of(), false);
        }
        String json = modelOutput.substring(start, end + 1);
        try {
            JsonNode root = JSON.readTree(json);
            if (root == null || !root.isObject()) {
                return new Extraction(List.of(), false);
            }
            JsonNode memories = root.get("memories");
            if (memories == null || memories.isNull()) {
                return new Extraction(List.of(), true);
            }
            if (!memories.isArray()) {
                return new Extraction(List.of(), false);
            }
            List<Extracted> out = new ArrayList<>();
            for (JsonNode item : memories) {
                if (out.size() >= MAX_PER_TURN) {
                    break;
                }
                if (item == null || !item.isObject()) {
                    continue;
                }
                String content = textOrNull(item.get("content"));
                if (content == null || content.isBlank()) {
                    continue;
                }
                out.add(new Extracted(
                    textOrNull(item.get("title")),
                    textOrNull(item.get("summary")),
                    content,
                    textOrNull(item.get("why")),
                    textOrNull(item.get("applies_when")),
                    textOrNull(item.get("memory_type"))));
            }
            return new Extraction(List.copyOf(out), true);
        } catch (Exception e) {
            return new Extraction(List.of(), false);
        }
    }

    private static String textOrNull(JsonNode field) {
        if (field == null || field.isNull()) {
            return null;
        }
        return field.isContainerNode() ? field.toString() : field.asText();
    }

    /** 是否永久跳过原因（不重试）：SWITCH_OFF/EXPLICIT_SAVED/NO_USER_TEXT/MEMORY_FULL/TURN_GONE/QUOTA */
    public static boolean isPermanentSkip(String reason) {
        return reason != null && PERMANENT_SKIPS.contains(reason);
    }

    /** 是否可重试原因：MODEL_ERROR/PARSE_ERROR/SAVE_FAILED */
    public static boolean isRetryableSkip(String reason) {
        return reason != null && RETRYABLE_SKIPS.contains(reason);
    }
}
