package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantMessage;
import org.dromara.common.core.exception.ServiceException;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 分享回合选择（Q8-S，2026-12-27 契约 §5）：空 turn_indexes = 全部已完成回合；指定编号只取对应已完成回合；
 * 无 assistant 回复或仅有 partial 回答的回合不输出；system 分隔条与已 superseded 的行不分享。
 */
public final class ShareTurns {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String ROLE_USER = "user";
    private static final String ROLE_ASSISTANT = "assistant";
    private static final String END_REASON_PARTIAL = "partial";
    /** D-06：单次创建分享最多选择的回合数（防超大数组写库与公开读取时整段解析）。 */
    private static final int MAX_SELECTED_TURNS = 1000;
    /** D-06：允许的最大回合编号（与分页上界同量级）。 */
    private static final int MAX_TURN_INDEX = 100_000;

    private ShareTurns() {
    }

    /** 分享输出的一条消息（回合编号从 0 起，按未 superseded 的活跃 user 回合重新编号）。 */
    public record TurnMessage(int index, String role, String content, Date createTime) {
    }

    /** 分享可选回合（契约 P1：服务端权威回合序号，供前端勾选面板直接使用；messageId=用户消息行 id）。 */
    public record TurnOption(int index, Long messageId, String prompt, String summary, boolean completed) {
    }

    private static final int SUMMARY_MAX_LENGTH = 120;

    /** 规范化创建分享时传入的回合编号：null/空→空表；null 元素、负数或超上限→400；去重升序。 */
    public static List<Integer> normalizeIndexes(List<Integer> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        if (input.size() > MAX_SELECTED_TURNS) {
            throw new ServiceException("回合编号不合法", 400);
        }
        TreeSet<Integer> sorted = new TreeSet<>();
        for (Integer index : input) {
            if (index == null || index < 0 || index > MAX_TURN_INDEX) {
                throw new ServiceException("回合编号不合法", 400);
            }
            sorted.add(index);
        }
        return List.copyOf(sorted);
    }

    /** 回合编号编码为 JSON 数组文本；空/null→null（契约口径：全部已完成回合）。 */
    public static String encodeIndexes(List<Integer> indexes) {
        if (indexes == null || indexes.isEmpty()) {
            return null;
        }
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < indexes.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(indexes.get(i));
        }
        return out.append(']').toString();
    }

    /** 解析库内 turn_indexes；脏数据/非数组/非法元素按空或忽略处理，解析失败不抛异常。 */
    public static List<Integer> parseIndexes(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = OBJECT_MAPPER.readTree(raw);
            if (root == null || !root.isArray()) {
                return List.of();
            }
            TreeSet<Integer> sorted = new TreeSet<>();
            for (JsonNode node : root) {
                if (node == null || node.isNull() || !node.isIntegralNumber() || !node.canConvertToInt()) {
                    continue;
                }
                int value = node.intValue();
                if (value >= 0) {
                    sorted.add(value);
                }
            }
            return List.copyOf(sorted);
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * 选出可分享的已完成回合消息（按回合顺序、回合内保持原消息顺序）。
     * selectedTurnIndexes 为空 = 全部已完成回合；指定时只取这些编号，未完成回合即使被选中也不输出。
     */
    public static List<TurnMessage> select(List<AssistantMessage> messages, List<Integer> selectedTurnIndexes) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        List<TurnBuilder> turns = buildTurns(messages);
        if (turns.isEmpty()) {
            return List.of();
        }
        Set<Integer> selected = selectedTurnIndexes == null || selectedTurnIndexes.isEmpty()
            ? null : new TreeSet<>(selectedTurnIndexes);
        List<TurnMessage> out = new ArrayList<>();
        for (TurnBuilder turn : turns) {
            if (!turn.completed()) {
                continue;
            }
            if (selected != null && !selected.contains(turn.index)) {
                continue;
            }
            out.add(turn.user);
            out.addAll(turn.assistants);
        }
        return out;
    }

    /**
     * 列出全部回合（含未完成）的权威序号与摘要：与 {@link #select} 同一套 buildTurns 口径，
     * 前端勾选面板据此发 turnIndexes，避免 UI 合成轮/失败发送轮/截断历史造成序号错位。
     */
    public static List<TurnOption> summarize(List<AssistantMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        List<TurnBuilder> turns = buildTurns(messages);
        if (turns.isEmpty()) {
            return List.of();
        }
        List<TurnOption> out = new ArrayList<>(turns.size());
        for (TurnBuilder turn : turns) {
            out.add(new TurnOption(turn.index, turn.userMessageId, turn.user.content(),
                summarizeAssistants(turn.assistants), turn.completed()));
        }
        return out;
    }

    private static String summarizeAssistants(List<TurnMessage> assistants) {
        if (assistants.isEmpty()) {
            return "";
        }
        StringBuilder raw = new StringBuilder();
        for (TurnMessage assistant : assistants) {
            if (raw.length() > 0) {
                raw.append(' ');
            }
            raw.append(assistant.content());
        }
        String normalized = raw.toString().replaceAll("\\s+", " ").trim();
        return normalized.length() > SUMMARY_MAX_LENGTH
            ? normalized.substring(0, SUMMARY_MAX_LENGTH) + "…" : normalized;
    }

    private static List<TurnBuilder> buildTurns(List<AssistantMessage> messages) {
        List<TurnBuilder> turns = new ArrayList<>();
        TurnBuilder current = null;
        int nextIndex = 0;
        for (AssistantMessage message : messages) {
            if (message == null || message.getSupersededAt() != null) {
                continue;
            }
            String role = message.getRole();
            if (ROLE_USER.equals(role)) {
                current = new TurnBuilder(nextIndex, message.getId(),
                    toTurnMessage(nextIndex, ROLE_USER, message));
                nextIndex++;
                turns.add(current);
            } else if (ROLE_ASSISTANT.equals(role)) {
                if (current == null) {
                    continue;
                }
                if (END_REASON_PARTIAL.equalsIgnoreCase(trimToEmpty(message.getEndReason()))) {
                    continue;
                }
                current.assistants.add(toTurnMessage(current.index, ROLE_ASSISTANT, message));
            }
        }
        return turns;
    }

    private static TurnMessage toTurnMessage(int index, String role, AssistantMessage message) {
        String content = message.getContent() == null ? "" : message.getContent();
        return new TurnMessage(index, role, content, message.getCreateTime());
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static final class TurnBuilder {
        private final int index;
        private final Long userMessageId;
        private final TurnMessage user;
        private final List<TurnMessage> assistants = new ArrayList<>();

        private TurnBuilder(int index, Long userMessageId, TurnMessage user) {
            this.index = index;
            this.userMessageId = userMessageId;
            this.user = user;
        }

        private boolean completed() {
            return !assistants.isEmpty();
        }
    }
}
