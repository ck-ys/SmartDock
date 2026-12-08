package com.smartdock.assistant.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 工人令牌的比对——控制器里的那道检查和「先验令牌、再收请求体」的过滤器（{@link ConverterTokenFilter}）
 * 共用这一份，别写两遍。
 *
 * <p>令牌没配置 = 空串 = 永远不通过，不做「空令牌也能进」的降级；比较用常量时间的
 * {@link MessageDigest#isEqual}；不通过时给工人看的那句原因不透露「差几位」。</p>
 */
final class ConverterTokens {

    private ConverterTokens() {
    }

    /** 配置值规整后的样子：前后空白去掉，没配（null）当空串 */
    static String normalize(String configured) {
        return configured == null ? "" : configured.trim();
    }

    /** 通过返回 null；不通过返回原因（给工人看的人话，不告诉对方「差几位」） */
    static String rejectReason(String normalized, String header) {
        if (normalized.isEmpty()) {
            return "转换接口没有配置令牌（SMARTDOCK_CONVERTER_TOKEN）";
        }
        byte[] expected = normalized.getBytes(StandardCharsets.UTF_8);
        byte[] given = (header == null ? "" : header).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, given) ? null : "令牌不对";
    }
}
