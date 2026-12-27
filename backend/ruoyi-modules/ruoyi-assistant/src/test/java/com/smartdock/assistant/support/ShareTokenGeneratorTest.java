package com.smartdock.assistant.support;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 分享 token 生成（§5 Q8-S）：32 位 base62（A-Za-z0-9），来自 SecureRandom；格式校验拒绝短串/非法字符。
 */
@Tag("local")
class ShareTokenGeneratorTest {

    @Test
    void 生成32位字母数字随机串() {
        String token = ShareTokenGenerator.generate();
        assertThat(token).hasSize(32);
        assertThat(token).matches("[A-Za-z0-9]{32}");
        assertThat(ShareTokenGenerator.isValidFormat(token)).isTrue();
    }

    @Test
    void 连续生成不重复() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String token = ShareTokenGenerator.generate();
            assertThat(ShareTokenGenerator.isValidFormat(token)).isTrue();
            assertThat(seen.add(token)).as("200 次生成不应碰撞（第 %d 次）", i).isTrue();
        }
    }

    @Test
    void 使用传入的SecureRandom且字符集受控() {
        SecureRandom random = new SecureRandom() {
            @Override
            public int nextInt(int bound) {
                // 非法 bound 也必须触发异常（验证生成器按字符集长度调用 SecureRandom）
                if (bound <= 0) {
                    throw new IllegalArgumentException("bad bound");
                }
                return bound - 1;
            }
        };
        String token = ShareTokenGenerator.generate(random);
        assertThat(token).hasSize(32).matches("[A-Za-z0-9]{32}");
    }

    @Test
    void 格式校验拒绝空值外币与错误长度() {
        assertThat(ShareTokenGenerator.isValidFormat(null)).isFalse();
        assertThat(ShareTokenGenerator.isValidFormat("")).isFalse();
        assertThat(ShareTokenGenerator.isValidFormat("abc123")).isFalse();
        assertThat(ShareTokenGenerator.isValidFormat("a".repeat(31))).isFalse();
        assertThat(ShareTokenGenerator.isValidFormat("a".repeat(33))).isFalse();
        assertThat(ShareTokenGenerator.isValidFormat("a".repeat(31) + "-")).isFalse();
        assertThat(ShareTokenGenerator.isValidFormat("a".repeat(31) + "_")).isFalse();
        assertThat(ShareTokenGenerator.isValidFormat("a".repeat(31) + "中")).isFalse();
        assertThat(ShareTokenGenerator.isValidFormat("A".repeat(32))).isTrue();
    }
}
