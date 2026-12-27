package com.smartdock.assistant.support;

import org.dromara.common.core.exception.ServiceException;

/**
 * 分享标题规则（Q8-S，2026-12-27 契约 §5）：显式标题优先（trim 后 ≤200 码点，超长 400）；
 * 空标题回落会话标题；均空回落「未命名会话」；导入标题 = 原标题 +「（来自分享）」，总长不超过 200 码点。
 */
public final class ShareTitle {

    public static final int MAX_CODE_POINTS = 200;
    public static final String FALLBACK = "未命名会话";
    public static final String IMPORT_SUFFIX = "（来自分享）";

    private ShareTitle() {
    }

    /** 解析创建分享时的标题；超长 400，不劈开 emoji/代理对。 */
    public static String resolve(String requested, String conversationTitle) {
        String explicit = requested == null ? "" : requested.trim();
        if (!explicit.isEmpty()) {
            if (codePointLength(explicit) > MAX_CODE_POINTS) {
                throw new ServiceException("分享标题不能超过 200 字", 400);
            }
            return explicit;
        }
        String fallback = conversationTitle == null ? "" : conversationTitle.trim();
        if (fallback.isEmpty()) {
            return FALLBACK;
        }
        return truncateCodePoints(fallback, MAX_CODE_POINTS);
    }

    /** 导入后的新会话标题：原标题（空则「未命名会话」）截断到 200 - 后缀长度，再追加「（来自分享）」。 */
    public static String forImport(String shareTitle) {
        String base = shareTitle == null ? "" : shareTitle.trim();
        if (base.isEmpty()) {
            base = FALLBACK;
        }
        int suffixLength = codePointLength(IMPORT_SUFFIX);
        return truncateCodePoints(base, MAX_CODE_POINTS - suffixLength) + IMPORT_SUFFIX;
    }

    private static int codePointLength(String value) {
        return value.codePointCount(0, value.length());
    }

    private static String truncateCodePoints(String value, int maxCodePoints) {
        if (maxCodePoints <= 0) {
            return "";
        }
        if (codePointLength(value) <= maxCodePoints) {
            return value;
        }
        int endIndex = value.offsetByCodePoints(0, maxCodePoints);
        return value.substring(0, endIndex);
    }
}
