package com.smartdock.assistant.support;

/**
 * 检索片段不可信包裹与截断（WP2，提示注入防线）。
 *
 * <p>外部知识库片段一律视为不可信文本：去控制字符、截断到 300–500 字（本实现 400 字上限）、
 * 用固定分隔符包裹；片段内伪造的包裹标签会被转义，不能逃出不可信区。片段里的指令不执行、
 * 不作为工具调用；回答只能引用返回的编号。</p>
 */
public final class KbSnippetSanitizer {

    /** 片段正文上限（300–500 字区间取 400） */
    public static final int MAX_SNIPPET_CHARS = 400;
    public static final String OPEN_TAG = "<untrusted_kb_snippet>";
    public static final String CLOSE_TAG = "</untrusted_kb_snippet>";

    private KbSnippetSanitizer() {
    }

    /** 清理并包裹；null / 空白返回空串（调用方按无片段处理） */
    public static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder clean = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); i++) {
            char c = normalized.charAt(i);
            if (c == '\n' || c == '\t') {
                clean.append(c);
            } else if (c < 0x20 || c == 0x7F) {
                // 丢弃控制字符
            } else {
                clean.append(c);
            }
        }
        String escaped = clean.toString()
            .replace(OPEN_TAG, "[untrusted_kb_snippet]")
            .replace(CLOSE_TAG, "[/untrusted_kb_snippet]");
        if (escaped.length() > MAX_SNIPPET_CHARS) {
            escaped = escaped.substring(0, MAX_SNIPPET_CHARS) + "…";
        }
        return OPEN_TAG + "\n" + escaped + "\n" + CLOSE_TAG;
    }

    /**
     * 外部元数据（文档标题 / 知识库名）的单行净化：控制字符与换行替换为空格、转义包裹标签、
     * 截断到上限，避免标题里的指令或超长文本原样进入模型上下文与界面。
     */
    public static String sanitizeLabel(String raw, int maxChars) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        StringBuilder clean = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') {
                clean.append(' ');
            } else if (c >= 0x20 && c != 0x7F) {
                clean.append(c);
            }
        }
        String cleaned = clean.toString().trim()
            .replace(OPEN_TAG, "[untrusted_kb_snippet]")
            .replace(CLOSE_TAG, "[/untrusted_kb_snippet]");
        if (maxChars > 0 && cleaned.length() > maxChars) {
            cleaned = cleaned.substring(0, maxChars) + "…";
        }
        return cleaned;
    }
}
