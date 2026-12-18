package com.smartdock.shared.invite.domain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 邀请令牌生成与哈希（Q5-1）：32 字节安全随机、URL 安全无 padding；库内只存 SHA-256 小写 hex。
 *
 * @author smartdock
 */
@Tag("local")
class InviteTokensTest {

    private static final Pattern URL_SAFE_NO_PADDING = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    @Test
    void 生成令牌是43位url安全字符_每次不同() {
        String first = InviteTokens.generate();
        String second = InviteTokens.generate();
        assertTrue(URL_SAFE_NO_PADDING.matcher(first).matches(), "令牌格式不对: " + first);
        assertTrue(URL_SAFE_NO_PADDING.matcher(second).matches(), "令牌格式不对: " + second);
        assertNotEquals(first, second);

        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            assertTrue(seen.add(InviteTokens.generate()), "连续生成出现重复令牌");
        }
    }

    @Test
    void 哈希是sha256小写hex_且可复算() throws Exception {
        String raw = "token-for-test";
        String hash = InviteTokens.hash(raw);
        assertTrue(SHA256_HEX.matcher(hash).matches(), "哈希格式不对: " + hash);
        String expected = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        assertEquals(expected, hash);
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            InviteTokens.hash("hello"), "算法锚点必须是 SHA-256，防止被悄悄换掉");
    }

    @Test
    void 哈希不含明文令牌_null按空串处理() {
        String token = InviteTokens.generate();
        String hash = InviteTokens.hash(token);
        assertTrue(hash.matches("^[0-9a-f]{64}$"));
        assertTrue(!hash.contains(token));
        assertEquals(InviteTokens.hash(""), InviteTokens.hash(null));
    }
}
