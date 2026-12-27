package com.smartdock.assistant.support;

import java.security.SecureRandom;

/**
 * 分享 token 生成与格式校验（Q8-S，2026-12-27 契约 §5）：32 位 base62（A-Za-z0-9），
 * 使用 {@link SecureRandom} 生成；格式校验拒绝短串、超长串与非法字符。
 */
public final class ShareTokenGenerator {

    public static final int TOKEN_LENGTH = 32;

    private static final String ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private static final SecureRandom RANDOM = new SecureRandom();

    private ShareTokenGenerator() {
    }

    /** 生成一个新的 32 位随机 token。 */
    public static String generate() {
        return generate(RANDOM);
    }

    /** 使用指定随机源生成（单测可注入固定边界的 SecureRandom）。 */
    static String generate(SecureRandom random) {
        SecureRandom source = random == null ? RANDOM : random;
        StringBuilder out = new StringBuilder(TOKEN_LENGTH);
        for (int i = 0; i < TOKEN_LENGTH; i++) {
            int index = source.nextInt(ALPHABET.length());
            out.append(ALPHABET.charAt(index));
        }
        return out.toString();
    }

    /** 是否 32 位纯 ASCII 字母数字。 */
    public static boolean isValidFormat(String token) {
        if (token == null || token.length() != TOKEN_LENGTH) {
            return false;
        }
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            boolean digit = c >= '0' && c <= '9';
            boolean upper = c >= 'A' && c <= 'Z';
            boolean lower = c >= 'a' && c <= 'z';
            if (!digit && !upper && !lower) {
                return false;
            }
        }
        return true;
    }
}
