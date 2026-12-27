package com.smartdock.shared.demo.service;

import cn.dev33.satoken.stp.StpUtil;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.smartdock.shared.demo.domain.bo.DemoLoginBo;
import com.smartdock.shared.demo.domain.vo.DemoConfigVo;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.vo.SysClientVo;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.service.ISysClientService;
import org.dromara.web.domain.vo.LoginVo;
import org.dromara.web.service.SysLoginService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 演示登录（演示模式板 Q1-1，2026-12-24 回执）：登录页一键进演示账号的后端口径。
 *
 * <p>真实 Service + 假依赖 + 静态桩：证明「哪些情况必须拒绝、拒绝时写不写登录日志、
 * 放行时签的是短命会话」。</p>
 * <ul>
 *   <li>拒绝路径：开关关着 / 客户端不合法 / 账号不存在 / 账号停用 / 配成了超管 / 没有演示成员角色——
 *       六种都不签发凭证；</li>
 *   <li>日志：账号相关的拒绝记一条登录失败（不含密码 / 令牌）；开关关着、客户端不合法不写库（免得被探测刷日志表）；</li>
 *   <li><b>不覆盖</b>：真 Redis 里的凭证与会话、限流注解的实际拦截、页面点击——由活体验证与
 *       {@code DemoModeContractTest} 的注解守卫负责。</li>
 * </ul>
 *
 * @author smartdock
 */
@Tag("local")
class DemoLoginServiceTest {

    private static final String TENANT = "000000";
    private static final String CLIENT = "e5cd7e4891bf95d1d19206ce24a7b32e";
    private static final long FOUR_HOURS = 4 * 60 * 60L;
    private static final long THIRTY_MINUTES = 30 * 60L;

    private final DemoAccountService demo = mock(DemoAccountService.class);
    private final ISysClientService clientService = mock(ISysClientService.class);
    private final SysLoginService loginService = mock(SysLoginService.class);
    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final DemoLoginService service = new DemoLoginService(demo, clientService, loginService, userMapper);

    private static DemoLoginBo bo() {
        DemoLoginBo bo = new DemoLoginBo();
        bo.setClientId(CLIENT);
        return bo;
    }

    private static SysClientVo client() {
        SysClientVo client = new SysClientVo();
        client.setClientId(CLIENT);
        client.setClientKey("pc");
        client.setGrantType("password,social");
        client.setDeviceType("pc");
        client.setStatus("0");
        return client;
    }

    private static SysUserVo user(long userId, String status) {
        SysUserVo user = new SysUserVo();
        user.setUserId(userId);
        user.setTenantId(TENANT);
        user.setUserName("demo");
        user.setStatus(status);
        return user;
    }

    /** 账号存在且带演示成员角色：这是「其它条件都满足」的底座，各用例只改其中一个条件 */
    private void stubHealthyAccount(SysUserVo user) {
        when(demo.isEnabled()).thenReturn(true);
        when(demo.username()).thenReturn("demo");
        when(clientService.queryByClientId(CLIENT)).thenReturn(client());
        when(userMapper.selectVoOne(any(Wrapper.class))).thenReturn(user);
        when(demo.isDemoAccount(eq(TENANT), eq("demo"), any(), any())).thenReturn(true);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(user.getUserId());
        loginUser.setTenantId(TENANT);
        loginUser.setUsername("demo");
        when(loginService.buildLoginUser(user)).thenReturn(loginUser);
    }

    private void assertRefused(String expectedLogFragment, boolean writesLoginLog) {
        ServiceException ex;
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.dynamic(anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());
            ex = assertThrows(ServiceException.class, () -> service.login(bo()));
        }
        assertEquals(DemoLoginService.REFUSAL_MESSAGE, ex.getMessage(),
            "对外的说法要统一、不透露是哪一步没过（账号在不在、有没有角色都不告诉调用方）");
        if (writesLoginLog) {
            verify(loginService, times(1)).recordLogininfor(eq(TENANT), eq("demo"), eq(Constants.LOGIN_FAIL), eq(expectedLogFragment));
        } else {
            verify(loginService, never()).recordLogininfor(any(), any(), any(), any());
        }
    }

    // ------------------------------------------------------------------
    // 登录页配置
    // ------------------------------------------------------------------

    @Test
    void 开关开着_配置只下发开关与账号名_不下发密码() {
        when(demo.isEnabled()).thenReturn(true);
        when(demo.username()).thenReturn("demo");

        DemoConfigVo config = service.config();

        assertTrue(config.enabled());
        assertEquals("demo", config.username());
        for (var c : DemoConfigVo.class.getRecordComponents()) {
            assertTrue(!c.getName().equalsIgnoreCase("password"));
        }
    }

    @Test
    void 开关关着_配置只有enabled等于false_不暴露账号密码() {
        when(demo.isEnabled()).thenReturn(false);
        when(demo.username()).thenReturn("demo");

        DemoConfigVo config = service.config();

        assertFalse(config.enabled());
        assertEquals("", config.username());
        for (var c : DemoConfigVo.class.getRecordComponents()) {
            assertTrue(!c.getName().equalsIgnoreCase("password"));
        }
    }

    // ------------------------------------------------------------------
    // 拒绝路径
    // ------------------------------------------------------------------

    @Test
    void 开关关着_拒绝_不查库也不写登录日志() {
        when(demo.isEnabled()).thenReturn(false);

        assertRefused("", false);
        verifyNoInteractions(clientService, userMapper);
    }

    @Test
    void 客户端不存在_停用_或不允许密码登录_都拒绝且不去找账号() {
        when(demo.isEnabled()).thenReturn(true);
        when(clientService.queryByClientId("no-such-client")).thenReturn(null);
        SysClientVo disabled = client();
        disabled.setStatus("1");
        when(clientService.queryByClientId("disabled")).thenReturn(disabled);
        SysClientVo noPassword = client();
        noPassword.setGrantType("sms");
        when(clientService.queryByClientId("sms-only")).thenReturn(noPassword);

        for (String clientId : new String[]{"no-such-client", "disabled", "sms-only"}) {
            DemoLoginBo bo = new DemoLoginBo();
            bo.setClientId(clientId);
            assertThrows(ServiceException.class, () -> service.login(bo), clientId);
        }
        verifyNoInteractions(userMapper);
        verify(loginService, never()).recordLogininfor(any(), any(), any(), any());
    }

    @Test
    void 演示账号不存在_拒绝_记登录失败日志() {
        when(demo.isEnabled()).thenReturn(true);
        when(demo.username()).thenReturn("demo");
        when(clientService.queryByClientId(CLIENT)).thenReturn(client());
        when(userMapper.selectVoOne(any(Wrapper.class))).thenReturn(null);

        assertRefused("演示账号不存在或已停用", true);
    }

    @Test
    void 演示账号已停用_拒绝() {
        stubHealthyAccount(user(2L, "1"));

        assertRefused("演示账号不存在或已停用", true);
    }

    @Test
    void 配成了超级管理员_即使角色判定放行_也拒绝() {
        stubHealthyAccount(user(1L, "0"));

        assertRefused("超级管理员不能作为演示账号", true);
    }

    @Test
    void 同名但没有演示成员角色_拒绝() {
        stubHealthyAccount(user(2L, "0"));
        when(demo.isDemoAccount(eq(TENANT), eq("demo"), any(), any())).thenReturn(false);

        assertRefused("该账号没有演示成员角色", true);
    }

    // ------------------------------------------------------------------
    // 放行路径
    // ------------------------------------------------------------------

    @Test
    void 条件齐全_签发短命会话_最长四小时_无操作三十分钟过期() {
        stubHealthyAccount(user(2L, "0"));
        ArgumentCaptor<SaLoginParameter> model = ArgumentCaptor.forClass(SaLoginParameter.class);

        LoginVo loginVo;
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class);
             MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            tenant.when(() -> TenantHelper.dynamic(anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());
            stp.when(StpUtil::getTokenValue).thenReturn("demo-token");
            stp.when(StpUtil::getTokenTimeout).thenReturn(FOUR_HOURS);

            loginVo = service.login(bo());

            login.verify(() -> LoginHelper.login(any(LoginUser.class), model.capture()), times(1));
        }

        assertEquals(FOUR_HOURS, model.getValue().getTimeout());
        assertEquals(THIRTY_MINUTES, model.getValue().getActiveTimeout());
        assertEquals(-1, model.getValue().getMaxLoginCount(),
            "共享演示账号必须 maxLoginCount=-1，否则 Sa-Token 默认 12 上限会把第 1 个访客踢下线");
        assertEquals("pc", model.getValue().getDeviceType());
        assertEquals("demo-token", loginVo.getAccessToken());
        assertEquals(CLIENT, loginVo.getClientId());
        assertNull(loginVo.getRefreshToken());
        verify(loginService, never()).recordLogininfor(any(), any(), any(), any());
    }

    @Test
    void 拒绝路径一律不签发凭证() {
        when(demo.isEnabled()).thenReturn(true);
        when(clientService.queryByClientId(CLIENT)).thenReturn(client());

        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class);
             MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class)) {
            tenant.when(() -> TenantHelper.dynamic(anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());

            assertThrows(ServiceException.class, () -> service.login(bo()));

            login.verify(() -> LoginHelper.login(any(), any()), never());
        }
    }

    @Test
    void 对外拒绝文案里不出现账号_角色这些内部判断() {
        when(demo.isEnabled()).thenReturn(true);
        when(demo.username()).thenReturn("demo");
        when(clientService.queryByClientId(CLIENT)).thenReturn(client());
        when(userMapper.selectVoOne(any(Wrapper.class))).thenReturn(null);

        ServiceException ex = assertThrows(ServiceException.class, () -> service.login(bo()));

        String message = ex.getMessage();
        assertTrue(!message.contains("demo") && !message.contains("角色") && !message.contains("超"),
            "对外只说「暂时进不了」，内部原因只进日志：" + message);
    }
}
