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

    private ShareTurns() {
    }

    /** 分享输出的一条消息（回合编号从 0 起，按未 superseded 的活跃 user 回合重新编号）。 */
    public record TurnMessage(int index, String role, String content, Date createTime) {
    }

    /** 规范化创建分享时传入的回合编号：null/空→空表；null 元素或负数→400；去重升序。 */
    public static List<Integer> normalizeIndexes(List<Integer> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        TreeSet<Integer> sorted = new TreeSet<>();
        for (Integer index : input) {
            if (index == null || index < 0) {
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
                current = new TurnBuilder(nextIndex++,
                    toTurnMessage(nextIndex - 1, ROLE_USER, message));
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
        private final TurnMessage user;
        private final List<TurnMessage> assistants = new ArrayList<>();

        private TurnBuilder(int index, TurnMessage user) {
            this.index = index;
            this.user = user;
        }

        private boolean completed() {
            return !assistants.isEmpty();
        }
    }
}
