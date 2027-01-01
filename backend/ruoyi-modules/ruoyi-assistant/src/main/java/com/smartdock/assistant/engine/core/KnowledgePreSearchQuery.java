package com.smartdock.assistant.engine.core;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;

import java.util.List;

/**
 * 审慎专家系统先查的检索查询纯函数：以最后一条 USER 消息为主；若存在上一轮 QA 且本轮
 * 属于追问（短句 ≤30 字，或关键词开头/结尾），把上一轮问/答拼在查询里，总长截到 500 字。
 *
 * <p>拼接格式：{@code 上一轮问：… 上一轮答：… 本轮问：…}；本轮问题始终保留完整，
 * 超出 500 字时优先从上一轮回答尾部截断（保留上一轮提问与回答要点）。</p>
 */
public final class KnowledgePreSearchQuery {

    /** 单次检索查询最大字符数（与 knowledge_search 工具入参上限一致） */
    public static final int MAX_QUERY_CHARS = 500;

    /** 追问短句阈值（≤ 该字数视为追问） */
    public static final int FOLLOW_UP_MAX_CHARS = 30;

    private static final int PREV_QUESTION_MAX_CHARS = 120;
    private static final int MIN_CONTEXT_BUDGET = 20;

    private static final String MARK_PREV_Q = "上一轮问：";
    private static final String MARK_PREV_A = " 上一轮答：";
    private static final String MARK_CURRENT = " 本轮问：";

    private static final String[] FOLLOW_UP_TOKENS = {
        "那", "这", "它", "其", "还有", "继续", "另外", "为什么", "怎么", "如何", "呢", "吗", "？", "?"
    };

    private KnowledgePreSearchQuery() {
    }

    /**
     * 从推理消息序列生成检索查询；没有可用 USER 文本返回空串。
     */
    public static String compose(List<Msg> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        int currentIdx = lastUserIndex(messages, messages.size() - 1);
        if (currentIdx < 0) {
            return "";
        }
        String current = normalizeText(textOf(messages.get(currentIdx)));
        if (current.isEmpty()) {
            return "";
        }
        int prevUserIdx = lastUserIndex(messages, currentIdx - 1);
        if (prevUserIdx < 0) {
            return clip(current, MAX_QUERY_CHARS);
        }
        String prevQ = normalizeText(textOf(messages.get(prevUserIdx)));
        String prevA = lastAssistantText(messages, prevUserIdx + 1, currentIdx);
        if (prevQ.isEmpty() || prevA.isEmpty() || !isFollowUp(current)) {
            return clip(current, MAX_QUERY_CHARS);
        }
        return composeWithPrevious(current, prevQ, prevA);
    }

    /**
     * 本轮问题（最后一条 USER 文本，归一化并裁剪到 500 字）：只用于写调用日志，
     * 不含上一轮问答，避免把上一轮助手回答写进 kb_call_log。
     */
    public static String currentQuestion(List<Msg> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        int currentIdx = lastUserIndex(messages, messages.size() - 1);
        if (currentIdx < 0) {
            return "";
        }
        String current = normalizeText(textOf(messages.get(currentIdx)));
        return current.isEmpty() ? "" : clip(current, MAX_QUERY_CHARS);
    }

    /** 本轮文本是否按追问处理（短句 ≤30 字，或关键词开头/结尾） */
    public static boolean isFollowUp(String text) {
        if (text == null) {
            return false;
        }
        String normalized = normalizeText(text);
        if (normalized.isEmpty()) {
            return false;
        }
        if (codePointLength(normalized) <= FOLLOW_UP_MAX_CHARS) {
            return true;
        }
        for (String token : FOLLOW_UP_TOKENS) {
            if (normalized.startsWith(token) || normalized.endsWith(token)) {
                return true;
            }
        }
        return false;
    }

    private static String composeWithPrevious(String current, String prevQ, String prevA) {
        String cur = clip(current, MAX_QUERY_CHARS);
        int fixed = codePointLength(MARK_PREV_Q) + codePointLength(MARK_PREV_A)
            + codePointLength(MARK_CURRENT);
        int remaining = MAX_QUERY_CHARS - codePointLength(cur) - fixed;
        if (remaining < MIN_CONTEXT_BUDGET) {
            return cur;
        }
        int qCap = Math.min(PREV_QUESTION_MAX_CHARS, Math.max(1, remaining / 2));
        String q = clip(prevQ, qCap);
        int aCap = Math.max(0, remaining - codePointLength(q));
        String a = clip(prevA, aCap);
        String composed = MARK_PREV_Q + q + MARK_PREV_A + a + MARK_CURRENT + cur;
        return codePointLength(composed) <= MAX_QUERY_CHARS
            ? composed : clip(composed, MAX_QUERY_CHARS);
    }

    private static int lastUserIndex(List<Msg> messages, int fromIndex) {
        int start = Math.min(fromIndex, messages.size() - 1);
        for (int i = start; i >= 0; i--) {
            Msg m = messages.get(i);
            if (m != null && m.getRole() == MsgRole.USER) {
                return i;
            }
        }
        return -1;
    }

    private static String lastAssistantText(List<Msg> messages, int fromExclusive, int toExclusive) {
        for (int i = toExclusive - 1; i >= fromExclusive; i--) {
            Msg m = messages.get(i);
            if (m != null && m.getRole() == MsgRole.ASSISTANT) {
                String text = normalizeText(m.getTextContent());
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        return "";
    }

    private static String textOf(Msg msg) {
        if (msg == null) {
            return "";
        }
        String text = msg.getTextContent();
        return text == null ? "" : text;
    }

    /** 归并空白、去控制字符与格式字符、去首尾空白（查询进日志与检索都只保留可读文本） */
    static String normalizeText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        boolean pendingSpace = false;
        for (int i = 0; i < raw.length(); ) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                if (sb.length() > 0) {
                    pendingSpace = true;
                }
                continue;
            }
            if (Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT) {
                continue;
            }
            if (pendingSpace) {
                sb.append(' ');
                pendingSpace = false;
            }
            sb.appendCodePoint(cp);
        }
        return sb.toString();
    }

    /** 按 Unicode 码点截断到 max 字；被截断时末位为省略号 */
    static String clip(String text, int max) {
        if (text == null || text.isEmpty() || max <= 0) {
            return "";
        }
        if (codePointLength(text) <= max) {
            return text;
        }
        if (max == 1) {
            return "…";
        }
        int end = text.offsetByCodePoints(0, max - 1);
        return text.substring(0, end) + "…";
    }

    private static int codePointLength(String text) {
        return text == null ? 0 : text.codePointCount(0, text.length());
    }
}
