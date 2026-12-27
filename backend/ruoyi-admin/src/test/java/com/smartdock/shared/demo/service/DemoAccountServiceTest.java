package com.smartdock.shared.demo.service;

import org.dromara.common.core.constant.TenantConstants;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 演示账号判定（演示模式板 Q1 / Q7，2026-12-24 回执）：谁是演示账号。
 *
 * <p>纯函数 + 真实构造器：开关、账号名、默认租户、「演示成员」角色、非超管五条同时成立才算。
 * 重点钉住三种「配错了也不能放行」：同名但没角色 / 超管 / 开关关着。</p>
 *
 * @author smartdock
 */
@Tag("local")
class DemoAccountServiceTest {

    private static final String TENANT = TenantConstants.DEFAULT_TENANT_ID;
    private static final Set<String> DEMO_ROLES = Set.of("demo_member");

    private static DemoAccountService service(boolean enabled, String username) {
        return new DemoAccountService(enabled, username);
    }

    @Test
    void 开关关着_谁都不算演示账号() {
        assertFalse(service(false, "demo").isEnabled());
        // 身份判定不跟开关走：关掉开关只挡新的演示登录，已经在演示的人仍受防盗锁与菜单收窄保护
        assertTrue(service(false, "demo").isDemoAccount(TENANT, "demo", 2L, DEMO_ROLES));
    }

    @Test
    void 五条都成立_才算演示账号() {
        DemoAccountService service = service(true, "demo");

        assertTrue(service.isEnabled());
        assertEquals("demo", service.username());
        assertTrue(service.isDemoAccount(TENANT, "demo", 2L, DEMO_ROLES));
        // 演示成员角色和别的角色并存也算（只认「有没有」，不认「只有」）
        assertTrue(service.isDemoAccount(TENANT, "demo", 2L, Set.of("member", DemoAccountService.DEMO_ROLE_KEY)));
    }

    @Test
    void 同名但没有演示成员角色_不算() {
        assertFalse(service(true, "demo").isDemoAccount(TENANT, "demo", 2L, Set.of("member")));
        assertFalse(service(true, "demo").isDemoAccount(TENANT, "demo", 2L, null));
    }

    @Test
    void 超级管理员_即使带演示角色_也不算() {
        assertFalse(service(true, "admin").isDemoAccount(TENANT, "admin", 1L, DEMO_ROLES));
    }

    @Test
    void 账号名或租户对不上_不算() {
        DemoAccountService service = service(true, "demo");

        assertFalse(service.isDemoAccount(TENANT, "demo2", 2L, DEMO_ROLES));
        assertFalse(service.isDemoAccount(TENANT, "Demo", 2L, DEMO_ROLES), "账号名区分大小写");
        assertFalse(service.isDemoAccount("900001", "demo", 2L, DEMO_ROLES), "别的租户里的同名账号");
    }

    @Test
    void 配置的账号名空白_等于没配_谁都不算() {
        assertFalse(service(true, "").isDemoAccount(TENANT, "", 2L, DEMO_ROLES));
        assertFalse(service(true, "  ").isDemoAccount(TENANT, "", 2L, DEMO_ROLES));
        assertFalse(service(true, null).isDemoAccount(TENANT, null, 2L, DEMO_ROLES));
    }

    @Test
    void 配置里的首尾空格要剪掉_配置服务为空时不抛错() {
        DemoAccountService service = new DemoAccountService(true, "  demo ", null);

        assertEquals("demo", service.username());
        assertTrue(service.isDemoAccount(TENANT, "demo", 2L, DEMO_ROLES));
    }

    @Test
    void 开关值解析统一口径() {
        assertTrue(DemoAccountService.parseSwitchValue("true"));
        assertTrue(DemoAccountService.parseSwitchValue(" TRUE "));
        assertTrue(DemoAccountService.parseSwitchValue("on"));
        assertTrue(DemoAccountService.parseSwitchValue("1"));
        assertFalse(DemoAccountService.parseSwitchValue("false"));
        assertFalse(DemoAccountService.parseSwitchValue("0"));
        assertFalse(DemoAccountService.parseSwitchValue(""));
        assertFalse(DemoAccountService.parseSwitchValue(null));
    }
}
