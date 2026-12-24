package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 知识库连接出参（WP2）：只回状态 / 掩码 / 允许范围，永不返回明文密钥或密文。
 */
public record KbConnectionVo(
    boolean configured,
    Long id,
    String provider,
    String providerDisplayName,
    String displayName,
    String baseUrl,
    String workspaceRef,
    String authType,
    String credentialMask,
    List<String> allowedKbIds,
    Map<String, String> kbNames,
    Integer timeoutMs,
    boolean enabled,
    boolean allowPrivateNetwork,
    String lastTestStatus,
    LocalDateTime lastTestAt,
    String lastTestMessage
) {

    public KbConnectionVo {
        allowedKbIds = allowedKbIds == null ? List.of() : List.copyOf(allowedKbIds);
        kbNames = kbNames == null ? Map.of() : Map.copyOf(kbNames);
    }

    /** 非配置管理者视角：去掉工作空间标识等连接内部细节，只保留可读状态与掩码 */
    public KbConnectionVo withoutWorkspaceRef() {
        if (workspaceRef == null) {
            return this;
        }
        return new KbConnectionVo(configured, id, provider, providerDisplayName, displayName, baseUrl,
            null, authType, credentialMask, allowedKbIds, kbNames, timeoutMs, enabled,
            allowPrivateNetwork, lastTestStatus, lastTestAt, lastTestMessage);
    }

    /** 未配置空态：不展示空表单，前端据此只给「配置连接」 */
    public static KbConnectionVo unconfigured() {
        return new KbConnectionVo(false, null, null, null, null, null, null, null, null,
            List.of(), Map.of(), null, false, false, null, null, null);
    }
}
