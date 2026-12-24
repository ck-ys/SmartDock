package com.smartdock.assistant.domain.gateway.kb;

/**
 * SSRF 出站校验异常：code 写进 message 前缀，前端可识别 {@code PRIVATE_NETWORK_CONFIRM_REQUIRED}
 * 并弹内网确认框；{@code SSRF_BLOCKED} 一律拒绝（云元数据 / link-local）。
 */
public class KbSsrfException extends RuntimeException {

    public enum Code {
        INVALID_URL,
        PRIVATE_NETWORK_CONFIRM_REQUIRED,
        SSRF_BLOCKED
    }

    private final Code code;

    public KbSsrfException(Code code, String message) {
        super(code.name() + ": " + message);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
