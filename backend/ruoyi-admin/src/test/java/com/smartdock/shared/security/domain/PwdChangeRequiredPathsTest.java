package com.smartdock.shared.security.domain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 强制改密期间的放行清单（B5 §2.3）：登录 / 登出 / 租户选择 / 验证码 / 忘记密码 / 首启 /
 * getInfo / 改密本身必须能过；其余接口一律拦。
 *
 * <p>清单是「路径 + 方法」两条一起判：例如 {@code /system/user/profile/updatePwd} 只放 PUT，
 * 别的动词打进同一个路径不能借道。</p>
 *
 * @author smartdock
 */
@Tag("local")
class PwdChangeRequiredPathsTest {

    @Test
    void 登录登出与租户选择放行() {
        assertTrue(PwdChangeRequiredPaths.isExempt("POST", "/auth/login"));
        assertTrue(PwdChangeRequiredPaths.isExempt("POST", "/auth/logout"));
        assertTrue(PwdChangeRequiredPaths.isExempt("GET", "/auth/tenant/list"));
        assertTrue(PwdChangeRequiredPaths.isExempt("GET", "/auth/tenant/listByLoginId"));
    }

    @Test
    void 验证码三条通道都放行() {
        assertTrue(PwdChangeRequiredPaths.isExempt("GET", "/auth/code"));
        assertTrue(PwdChangeRequiredPaths.isExempt("GET", "/resource/sms/code"));
        assertTrue(PwdChangeRequiredPaths.isExempt("GET", "/resource/email/code"));
    }

    @Test
    void 忘记密码与首启整段放行_不挑方法() {
        assertTrue(PwdChangeRequiredPaths.isExempt("GET", "/auth/pwd-reset/code"));
        assertTrue(PwdChangeRequiredPaths.isExempt("POST", "/auth/pwd-reset/commit"));
        assertTrue(PwdChangeRequiredPaths.isExempt("GET", "/auth/bootstrap/status"));
        assertTrue(PwdChangeRequiredPaths.isExempt("POST", "/auth/bootstrap"));
    }

    @Test
    void 只放getInfo与updatePwd_不改其它系统接口() {
        assertTrue(PwdChangeRequiredPaths.isExempt("GET", "/system/user/getInfo"));
        assertTrue(PwdChangeRequiredPaths.isExempt("PUT", "/system/user/profile/updatePwd"));
        assertFalse(PwdChangeRequiredPaths.isExempt("GET", "/system/user/list"));
        assertFalse(PwdChangeRequiredPaths.isExempt("PUT", "/system/user/profile"));
    }

    @Test
    void 路径前缀不放宽_相似路径不能借道() {
        assertFalse(PwdChangeRequiredPaths.isExempt("POST", "/auth/pwd-reset-x"));
        assertFalse(PwdChangeRequiredPaths.isExempt("POST", "/auth/bootstrapX"));
        assertFalse(PwdChangeRequiredPaths.isExempt("GET", "/auth/login"));
        assertFalse(PwdChangeRequiredPaths.isExempt("GET", "/fixture/business"));
    }

    @Test
    void 路径与方法要配对_同路径换动词不能借道() {
        assertFalse(PwdChangeRequiredPaths.isExempt("GET", "/system/user/profile/updatePwd"));
        assertFalse(PwdChangeRequiredPaths.isExempt("POST", "/system/user/profile/updatePwd"));
        assertFalse(PwdChangeRequiredPaths.isExempt("PUT", "/auth/login"));
        assertFalse(PwdChangeRequiredPaths.isExempt("DELETE", "/auth/tenant/list"));
    }

    @Test
    void 空方法或空路径一律拒绝() {
        assertFalse(PwdChangeRequiredPaths.isExempt(null, "/auth/login"));
        assertFalse(PwdChangeRequiredPaths.isExempt("POST", null));
        assertFalse(PwdChangeRequiredPaths.isExempt(null, null));
    }
}
