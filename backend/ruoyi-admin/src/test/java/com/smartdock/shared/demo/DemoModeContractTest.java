package com.smartdock.shared.demo;

import cn.dev33.satoken.annotation.SaIgnore;
import com.smartdock.shared.demo.controller.DemoLoginController;
import com.smartdock.shared.demo.domain.bo.DemoLoginBo;
import com.smartdock.shared.demo.service.DemoAccountService;
import com.smartdock.shared.deployment.service.OwnerTransferService;
import com.smartdock.shared.invite.service.UserInviteService;
import com.smartdock.shared.security.domain.DefaultPasswordDetector;
import com.smartdock.shared.security.service.PwdChangeFlagService;
import com.smartdock.shared.ui.service.ThemePaletteService;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.ratelimiter.annotation.RateLimiter;
import org.dromara.common.ratelimiter.enums.LimitType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.controller.system.SysUserController;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.domain.vo.UserInfoVo;
import org.dromara.system.service.ISysDeptService;
import org.dromara.system.service.ISysPostService;
import org.dromara.system.service.ISysRoleService;
import org.dromara.system.service.ISysTenantService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * 演示模式契约（演示模式板 Q1 / Q7 / Q8，2026-12-24 回执）：把「默认关」「匿名入口必带限流」
 * 「登录人信息里的演示标志真的接了线」钉成门禁——任何一条松了，公开演示入口就会变成后门或常开。
 *
 * @author smartdock
 */
@Tag("local")
class DemoModeContractTest {

    private static final String CLASSES = "target/classes/";
    private static final long USER_ID = 2L;
    private static final Set<String> DEMO_ROLES = Set.of("demo_member");

    @Test
    void 配置项走环境变量兜底_默认关() throws Exception {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
            .load("application.yml", new FileSystemResource(CLASSES + "application.yml"));
        assertFalse(sources.isEmpty());
        Map<String, Object> found = new HashMap<>();
        for (PropertySource<?> ps : sources) {
            for (String key : List.of("smartdock.demo.enabled", "smartdock.demo.username")) {
                if (ps.getProperty(key) != null) {
                    found.put(key, ps.getProperty(key));
                }
            }
        }
        assertEquals("${DEMO_MODE:false}", String.valueOf(found.get("smartdock.demo.enabled")), "总开关默认必须是关");
        assertEquals("${DEMO_USERNAME:demo}", String.valueOf(found.get("smartdock.demo.username")));
        assertFalse(found.containsKey("smartdock.demo.password"), "Q4-1：启动配置也不再放演示密码");
    }

    @Test
    void DEMO_MODE的on和off_能被SpringBoot的布尔转换认出来() {
        ApplicationConversionService conversion = new ApplicationConversionService();

        assertTrue(conversion.convert("on", Boolean.class));
        assertFalse(conversion.convert("off", Boolean.class));
        Boolean empty = conversion.convert("", Boolean.class);
        assertTrue(empty == null || !empty, "空值不能被当成开");
    }

    @Test
    void 演示登录接口是匿名的_且两个方法都带按IP限流() {
        assertNotNull(DemoLoginController.class.getAnnotation(SaIgnore.class), "登录页未登录就要调，必须匿名可达");

        RateLimiter login = find("login").getAnnotation(RateLimiter.class);
        assertNotNull(login, "免验证码的登录入口必须限流");
        assertEquals(LimitType.IP, login.limitType());
        assertTrue(login.time() == 60 && login.count() <= 10,
            "每分钟每 IP 至多 10 次，实际 time=" + login.time() + " count=" + login.count());

        RateLimiter config = find("config").getAnnotation(RateLimiter.class);
        assertNotNull(config, "配置接口也匿名，同样要限流");
        assertEquals(LimitType.IP, config.limitType());
        // 配置接口每次打开登录页都调：同一出口 IP 一分钟几十上百人打开登录页是正常的，上限不能低到把真人挡在外面
        assertTrue(config.time() == 60 && config.count() >= 200,
            "配置接口每分钟每 IP 至少 200 次，实际 time=" + config.time() + " count=" + config.count());
    }

    @Test
    void 演示登录只收clientId_不收用户名和密码() {
        assertEquals(1, DemoLoginBo.class.getDeclaredFields().length, "入参只有一个 clientId");
        assertEquals("clientId", DemoLoginBo.class.getDeclaredFields()[0].getName(),
            "调用方不能指定账号——服务端自己认演示账号");
    }

    @Test
    void 登录人信息里的演示标志_接的是演示账号判定() {
        ISysUserService userService = mock(ISysUserService.class);
        DemoAccountService demoAccountService = mock(DemoAccountService.class);
        SysUserController controller = new SysUserController(userService, mock(ISysRoleService.class),
            mock(ISysPostService.class), mock(ISysDeptService.class), mock(ISysTenantService.class),
            mock(ThemePaletteService.class), mock(PwdChangeFlagService.class), new DefaultPasswordDetector(),
            mock(UserInviteService.class), mock(OwnerTransferService.class), demoAccountService);

        SysUserVo user = new SysUserVo();
        user.setUserId(USER_ID);
        user.setUserName("demo");
        user.setTenantId("000000");
        user.setPassword("changed-hash");
        when(userService.selectUserById(USER_ID)).thenReturn(user);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(USER_ID);
        loginUser.setUserType("00");
        loginUser.setRolePermission(DEMO_ROLES);

        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);
            tenant.when(TenantHelper::isEnable).thenReturn(false);
            when(demoAccountService.isDemoAccount(anyString(), anyString(), anyLong(), anySet())).thenReturn(true);

            R<UserInfoVo> response = controller.getInfo();

            assertEquals(200, response.getCode());
            assertTrue(response.getData().isDemoAccount(), "演示账号登录后，登录人信息里 demoAccount=true");
            Mockito.verify(demoAccountService).isDemoAccount("000000", "demo", USER_ID, DEMO_ROLES);
        }
    }

    @Test
    void 判定说不算_登录人信息里就不带演示标志() {
        ISysUserService userService = mock(ISysUserService.class);
        SysUserController controller = new SysUserController(userService, mock(ISysRoleService.class),
            mock(ISysPostService.class), mock(ISysDeptService.class), mock(ISysTenantService.class),
            mock(ThemePaletteService.class), mock(PwdChangeFlagService.class), new DefaultPasswordDetector(),
            mock(UserInviteService.class), mock(OwnerTransferService.class), mock(DemoAccountService.class));

        SysUserVo user = new SysUserVo();
        user.setUserId(USER_ID);
        user.setUserName("member");
        user.setTenantId("000000");
        user.setPassword("changed-hash");
        when(userService.selectUserById(USER_ID)).thenReturn(user);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(USER_ID);
        loginUser.setUserType("00");

        try (MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);
            tenant.when(TenantHelper::isEnable).thenReturn(false);

            R<UserInfoVo> response = controller.getInfo();

            assertFalse(response.getData().isDemoAccount(), "正式账号 / 旧版后端没下发时一律 false");
        }
    }

    private static Method find(String name) {
        for (Method m : DemoLoginController.class.getDeclaredMethods()) {
            if (m.getName().equals(name)) {
                return m;
            }
        }
        throw new IllegalStateException("DemoLoginController 缺方法 " + name);
    }
}
