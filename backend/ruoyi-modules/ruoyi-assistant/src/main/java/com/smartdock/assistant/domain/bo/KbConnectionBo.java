package com.smartdock.assistant.domain.bo;

import java.util.List;
import java.util.Map;

/**
 * 知识库连接保存 / 测试入参（WP2）。
 *
 * <p>{@code apiKey} 只收明文用于加密，永不回显、不进操作日志；编辑时留空表示沿用已有密文。
 * {@code allowedKbIds} 为 null 表示不改范围、空列表表示清空；{@code kbNames} 为 id→名称映射。</p>
 */
public record KbConnectionBo(
    String provider,
    String displayName,
    String baseUrl,
    String workspaceRef,
    String apiKey,
    Boolean allowPrivateNetwork,
    Integer timeoutMs,
    Boolean enabled,
    List<String> allowedKbIds,
    Map<String, String> kbNames,
    String testTicket
) {

    /** 兼容旧调用：不带测试凭据（等价于未测试通过，保存时按原规则清空最近测试状态） */
    public KbConnectionBo(String provider, String displayName, String baseUrl, String workspaceRef,
                          String apiKey, Boolean allowPrivateNetwork, Integer timeoutMs, Boolean enabled,
                          List<String> allowedKbIds, Map<String, String> kbNames) {
        this(provider, displayName, baseUrl, workspaceRef, apiKey, allowPrivateNetwork, timeoutMs,
            enabled, allowedKbIds, kbNames, null);
    }
}
