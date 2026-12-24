package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;

/**
 * 知识库文档台账出参（WP2）：不含凭据 / 外库地址 / 文档正文。
 */
public record KbDocumentVo(
    Long id,
    Long connectionId,
    String kbId,
    String externalDocId,
    String fileName,
    String mimeType,
    Long sizeBytes,
    String uploadStatus,
    String errorMessage,
    LocalDateTime createTime,
    LocalDateTime updateTime
) {
}
