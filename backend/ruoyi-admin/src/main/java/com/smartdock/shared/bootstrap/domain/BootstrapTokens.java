package com.smartdock.shared.bootstrap.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 首启口令的判定（B5 §3）：从配置项 smartdock.bootstrap.token（兼容环境变量）读取，长度 ≥ 16 才算配置好；比对用常量时间。
 *
 * <p>没配 = 空串 = 永远不通过，不做「空口令也能进」的降级；不通过时给前端的话不透露「差几位」。</p>
 *
 * @author smartdock
 */
public final class BootstrapTokens {

    /** 配置视为有效的下限 */
    public static final int MIN_LENGTH = 16;

    private BootstrapTokens() {
    }

    /** 配置值规整：前后空白去掉，null 当空串 */
    public static String normalize(String configured) {
        return configured == null ? "" : configured.trim();
    }

    /** 已配置且够长 */
    public static boolean configured(String normalized) {
        return normalized != null && normalized.length() >= MIN_LENGTH;
    }

    /** 常量时间比对；两边都先转 UTF-8 */
    public static boolean matches(String normalized, String given) {
        byte[] expected = (normalized == null ? "" : normalized).getBytes(StandardCharsets.UTF_8);
        byte[] actual = (given == null ? "" : given).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }
}
