package com.smartdock.assistant.domain.vo;

/**
 * 连接测试结果（WP2 四态）：CONNECTED / UNAUTHORIZED / FAILED / UNCONFIGURED；
 * message 是可读提示，绝不包含密钥内容。
 */
public record KbTestResultVo(
    String status,
    String message,
    Long durationMs,
    String testTicket
) {

    /** 兼容旧调用：不带短期测试凭据 */
    public KbTestResultVo(String status, String message, Long durationMs) {
        this(status, message, durationMs, null);
    }

    public static final String CONNECTED = "CONNECTED";
    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String FAILED = "FAILED";
    public static final String UNCONFIGURED = "UNCONFIGURED";

    public static KbTestResultVo connected(String message, long durationMs) {
        return new KbTestResultVo(CONNECTED, message, durationMs);
    }

    public static KbTestResultVo unauthorized(String message, long durationMs) {
        return new KbTestResultVo(UNAUTHORIZED, message, durationMs);
    }

    public static KbTestResultVo failed(String message, long durationMs) {
        return new KbTestResultVo(FAILED, message, durationMs);
    }

    public static KbTestResultVo unconfigured(String message) {
        return new KbTestResultVo(UNCONFIGURED, message, 0L);
    }
}
