package com.smartdock.shared.security.domain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 库值（{@code '1'} / {@code '0'}）与入参布尔之间的唯一换算（B5 §2.4）。
 *
 * <p>管理员新增用户时 {@code pwdChangeRequired} 是可选的：传 true 置一、不传按零——
 * 演示种子脚本会用这个接口建账号后直接登录，默认 true 会把它们全挡住。</p>
 *
 * @author smartdock
 */
@Tag("local")
class PwdChangeFlagsTest {

    @Test
    void 新增用户传true置一_不传或false置零() {
        assertEquals("1", PwdChangeFlags.of(Boolean.TRUE));
        assertEquals("0", PwdChangeFlags.of(Boolean.FALSE));
        assertEquals("0", PwdChangeFlags.of(null), "不传 = 不要求改密（演示种子脚本依赖这个默认值）");
    }

    @Test
    void 只认字符串1为要求改密() {
        assertTrue(PwdChangeFlags.isRequired("1"));
        assertFalse(PwdChangeFlags.isRequired("0"));
        assertFalse(PwdChangeFlags.isRequired(null));
        assertFalse(PwdChangeFlags.isRequired("true"), "库值只有 '1'/'0'，布尔字面量不算");
    }
}
