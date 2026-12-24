package com.smartdock.assistant.domain.vo;

import java.util.List;

/**
 * 知识库检索结果（供 WP3 工具层消费）：status 取 OK / EMPTY / DEGRADED / BLOCKED；
 * 失败时 references 恒为空列表，绝不伪造引用。
 */
public record KbSearchResultVo(
    String status,
    String errorType,
    String message,
    List<KbReferenceVo> references
) {

    public static final String STATUS_OK = "OK";
    public static final String STATUS_EMPTY = "EMPTY";
    public static final String STATUS_DEGRADED = "DEGRADED";
    public static final String STATUS_BLOCKED = "BLOCKED";

    public KbSearchResultVo {
        references = references == null ? List.of() : List.copyOf(references);
    }
}
