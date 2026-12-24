package com.smartdock.assistant.domain.gateway.kb;

/**
 * 外部知识库文档状态（统一投影）：parse_status（pending/processing/completed/failed）
 * 统一映射为 UPLOADING / PARSING / READY / FAILED。
 */
public record KbDocumentStatus(
    String externalDocId,
    String fileName,
    String uploadStatus,
    String errorMessage
) {

    public static final String UPLOADING = "UPLOADING";
    public static final String PARSING = "PARSING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";

    /** 把外部 parse_status 归一为本地台账状态 */
    public static String normalizeParseStatus(String parseStatus) {
        if (parseStatus == null) {
            return PARSING;
        }
        return switch (parseStatus.trim().toLowerCase()) {
            case "completed", "ready", "success" -> READY;
            case "failed", "error" -> FAILED;
            case "pending", "processing", "queued", "running" -> PARSING;
            default -> PARSING;
        };
    }
}
