package com.smartdock.shared.bootstrap.domain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 首启口令的判定（B5 §3）：从配置项（兼容环境变量）读取，长度 ≥ 16 才算配置好；
 * 比对用常量时间，不告诉对方「差几位」。
 *
 * @author smartdock
 */
@Tag("local")
class BootstrapTokensTest {

    @Test
    void 没配或太短都算没配置好() {
        assertFalse(BootstrapTokens.configured(BootstrapTokens.normalize(null)));
        assertFalse(BootstrapTokens.configured(BootstrapTokens.normalize("")));
        assertFalse(BootstrapTokens.configured(BootstrapTokens.normalize("   ")));
        assertFalse(BootstrapTokens.configured(BootstrapTokens.normalize("123456789012345")));
        assertTrue(BootstrapTokens.configured(BootstrapTokens.normalize("1234567890123456")));
    }

    @Test
    void 前后空白去掉() {
        assertEquals("0123456789abcdef", BootstrapTokens.normalize("  0123456789abcdef  "));
        assertEquals("", BootstrapTokens.normalize(null));
    }

    @Test
    void 口令一致才通过() {
        String expected = "0123456789abcdef";
        assertTrue(BootstrapTokens.matches(expected, "0123456789abcdef"));
        assertFalse(BootstrapTokens.matches(expected, "0123456789abcdeF"));
        assertFalse(BootstrapTokens.matches(expected, ""));
        assertFalse(BootstrapTokens.matches(expected, "0123456789abcdefg"));
    }
}
