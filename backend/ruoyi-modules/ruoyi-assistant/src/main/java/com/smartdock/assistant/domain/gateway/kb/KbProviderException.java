package com.smartdock.assistant.domain.gateway.kb;

/**
 * 外部知识库调用异常（带错误分类与 HTTP 状态码；message 只含可读描述，不含密钥 / 查询原文）。
 */
public class KbProviderException extends RuntimeException {

    private final KbErrorType errorType;
    private final int httpStatus;

    public KbProviderException(KbErrorType errorType, int httpStatus, String message) {
        super(message);
        this.errorType = errorType;
        this.httpStatus = httpStatus;
    }

    public KbProviderException(KbErrorType errorType, String message) {
        this(errorType, 0, message);
    }

    public KbErrorType errorType() {
        return errorType;
    }

    public int httpStatus() {
        return httpStatus;
    }
}
