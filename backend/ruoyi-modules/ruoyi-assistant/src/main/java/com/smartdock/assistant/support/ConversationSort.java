package com.smartdock.assistant.support;

/**
 * 会话列表排序方式（Q6，2026-12-27 契约 §5）：六值一一映射，未知/空值回落默认 lastMsgDesc。
 */
public enum ConversationSort {

    LAST_MSG_DESC("lastMsgDesc"),
    LAST_MSG_ASC("lastMsgAsc"),
    CREATE_DESC("createDesc"),
    CREATE_ASC("createAsc"),
    ARCHIVED_DESC("archivedDesc"),
    ARCHIVED_ASC("archivedAsc");

    private final String wireValue;

    ConversationSort(String wireValue) {
        this.wireValue = wireValue;
    }

    /** 对外入参值（camelCase 原文）。 */
    public String wireValue() {
        return wireValue;
    }

    /** 解析入参；null / 空白 / 未知值一律回落默认 lastMsgDesc，不报错。 */
    public static ConversationSort parse(String value) {
        if (value == null) {
            return LAST_MSG_DESC;
        }
        String trimmed = value.trim();
        for (ConversationSort sort : values()) {
            if (sort.wireValue.equals(trimmed)) {
                return sort;
            }
        }
        return LAST_MSG_DESC;
    }
}
