package com.smartdock.shared.invite.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 邀请令牌的生成与哈希（Q5-1）。
 *
 * <p>令牌是 32 字节安全随机数的 base64url 无 padding 文本，只在创建响应里出现一次；
 * 数据库只落它的 SHA-256 hex（64 位小写），泄漏表也不能反推明文令牌。</p>
 *
 * @author smartdock
 */
public final class InviteTokens {

    /** 32 字节随机数：足够抗枚举，同时 base64url 长度可控 */
    private static final int TOKEN_BYTES = 32;

    private static final SecureRandom RANDOM = new SecureRandom();

    private InviteTokens() {
    }

    /** 生成新的明文邀请令牌（base64url，无 padding） */
    public static String generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** SHA-256 hex（小写 64 位）；空值按空串处理，避免调用方空指针 */
    public static String hash(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest((rawToken == null ? "" : rawToken).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException e) {
            // JDK 必须提供 SHA-256；走到这里说明运行环境损坏，不能静默降级成明文存储
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
