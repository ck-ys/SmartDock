package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;

/**
 * 知识库文档台账出参（WP2）：不含凭据 / 外库地址 / 文档正文。
 *
 * <p>{@code origin} 区分本系统上传（LOCAL）与外部知识库自带文档（EXTERNAL）；外部文档只读，
 * 不落本地台账（{@code id=null}），请到知识库服务里管理。</p>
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
    LocalDateTime updateTime,
    String origin,
    boolean readOnly
) {

    public static final String ORIGIN_LOCAL = "LOCAL";
    public static final String ORIGIN_EXTERNAL = "EXTERNAL";
}
