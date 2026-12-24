package com.smartdock.assistant.domain.gateway.kb;

import java.nio.file.Path;

/**
 * 待上传文件描述（临时文件直传外部知识库，用完即删；台账不保存文档本体）。
 */
public record KbUploadFile(
    String fileName,
    String mimeType,
    Path path,
    long sizeBytes
) {
}
