package com.smartdock.shared.security.web;

import cn.hutool.crypto.digest.BCrypt;
import com.smartdock.shared.invite.domain.InviteRegistration;
import com.smartdock.shared.invite.service.UserInviteService;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.core.domain.model.RegisterBody;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.log.event.LogininforEvent;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.config.properties.CaptchaProperties;
import org.dromara.system.domain.SysUser;
import org.dromara.system.domain.bo.SysUserBo;
import org.dromara.system.mapper.SysUserMapper;
import org.dromara.system.service.ISysConfigService;
import org.dromara.system.service.ISysUserService;
import org.dromara.web.service.SysRegisterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.MessageSource;

import java.util.Locale;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 注册开关矩阵（Q5-1 硬口径）：
 * 带 inviteCode 必须邀请有效、以邀请所属单位为准，且有效邀请即使 registerUser=false 也允许；
 * 不带 inviteCode 维持原行为（registerUser=true 才允许）；无邀请 / 无效邀请一律拒绝。
 *
 * @author smartdock
 */
@Tag("local")
class SysRegisterServiceTest {

    private final ISysUserService userService = mock(ISysUserService.class);
    private final SysUserMapper userMapper = mock(SysUserMapper.class);
    private final ISysConfigService configService = mock(ISysConfigService.class);
    private final UserInviteService inviteService = mock(UserInviteService.class);
    private final CaptchaProperties captchaProperties = new CaptchaProperties();
    private final SysRegisterService service = new SysRegisterService(
        userService, userMapper, captchaProperties, configService, inviteService);

    private ConfigurableApplicationContext context;

    @BeforeEach
    void setUp() {
        captchaProperties.setEnable(false);
        context = mock(ConfigurableApplicationContext.class);
        MessageSource messageSource = mock(MessageSource.class);
        when(messageSource.getMessage(anyString(), any(), any(Locale.class)))
            .thenAnswer(inv -> inv.getArgument(0));
        when(context.getBean(MessageSource.class)).thenReturn(messageSource);
        new SpringUtils().setApplicationContext(context);
    }

    private static RegisterBody body(String tenantId, String username, String password, String inviteCode) {
        RegisterBody body = new RegisterBody();
        body.setTenantId(tenantId);
        body.setUsername(username);
        body.setPassword(password);
        body.setUserType("sys_user");
        body.setInviteCode(inviteCode);
        body.setNickName(" 新人 ");
        body.setPhonenumber(" 13800002222 ");
        body.setEmail(" NEW@Example.com ");
        return body;
    }

    private LogininforEvent publishedEvent() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(context).publishEvent(captor.capture());
        assertTrue(captor.getValue() instanceof LogininforEvent);
        return (LogininforEvent) captor.getValue();
    }

    private static MockedStatic<TenantHelper> tenantPassThrough() {
        MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
        tenant.when(() -> TenantHelper.dynamic(anyString(), any(Runnable.class))).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(1)).run();
            return null;
        });
        tenant.when(() -> TenantHelper.dynamic(anyString(), any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(1)).get());
        return tenant;
    }

    @Test
    void 开关开_无邀请走普通注册_字段完整且记审计() {
        when(configService.selectRegisterEnabled("000000")).thenReturn(true);
        when(userMapper.exists(any())).thenReturn(false);
        when(userService.registerUser(any(SysUserBo.class), eq("000000"))).thenReturn(true);

        try (MockedStatic<TenantHelper> ignored = tenantPassThrough()) {
            service.register(body("000000", "newbie", "secret1", null));
        }

        ArgumentCaptor<SysUserBo> cap = ArgumentCaptor.forClass(SysUserBo.class);
        verify(userService).registerUser(cap.capture(), eq("000000"));
        SysUserBo bo = cap.getValue();
        assertEquals("newbie", bo.getUserName());
        assertEquals("新人", bo.getNickName());
        assertEquals("13800002222", bo.getPhonenumber());
        assertEquals("new@example.com", bo.getEmail());
        assertEquals("sys_user", bo.getUserType());
        assertTrue(BCrypt.checkpw("secret1", bo.getPassword()));
        verify(inviteService, never()).registerWithInvite(any(), anyString());

        LogininforEvent event = publishedEvent();
        assertEquals("000000", event.getTenantId());
        assertEquals("newbie", event.getUsername());
        assertEquals(Constants.REGISTER, event.getStatus());
    }

    @Test
    void 开关关_无邀请拒绝_不建用户() {
        when(configService.selectRegisterEnabled("000000")).thenReturn(false);
        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.register(body("000000", "newbie", "secret1", "  ")));
        assertEquals("当前系统没有开启注册功能！", ex.getMessage());
        verify(userService, never()).registerUser(any(), anyString());
        verify(inviteService, never()).registerWithInvite(any(), anyString());
    }

    @Test
    void 开关关_带有效邀请仍允许注册_按邀请单位记审计_不走普通注册() {
        when(inviteService.registerWithInvite(any(SysUserBo.class), eq("raw-invite")))
            .thenReturn(new InviteRegistration("t-invite", 88L, 5L, "invited"));

        service.register(body("client-tenant", "invited", "secret1", " raw-invite "));

        ArgumentCaptor<SysUserBo> cap = ArgumentCaptor.forClass(SysUserBo.class);
        verify(inviteService).registerWithInvite(cap.capture(), eq("raw-invite"));
        SysUserBo bo = cap.getValue();
        assertTrue(BCrypt.checkpw("secret1", bo.getPassword()), "密码必须先 BCrypt 再交给邀请注册");
        assertEquals("invited", bo.getUserName());
        verify(configService, never()).selectRegisterEnabled(anyString());
        verify(userService, never()).registerUser(any(), anyString());
        verify(userMapper, never()).exists(any());

        LogininforEvent event = publishedEvent();
        assertEquals("t-invite", event.getTenantId(), "审计租户必须取邀请所属单位，不是客户端传的");
        assertEquals("invited", event.getUsername());
        assertEquals(Constants.REGISTER, event.getStatus());
        LogininforEvent raw = event;
        assertFalse(String.valueOf(raw.getMessage()).contains("raw-invite"), "日志不得出现邀请明文");
    }

    @Test
    void 开关开_带无效邀请拒绝_不回落普通注册() {
        when(configService.selectRegisterEnabled("000000")).thenReturn(true);
        when(inviteService.registerWithInvite(any(SysUserBo.class), eq("bad-invite")))
            .thenThrow(new ServiceException("邀请链接无效或已失效"));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> service.register(body("000000", "newbie", "secret1", "bad-invite")));
        assertEquals("邀请链接无效或已失效", ex.getMessage());
        verify(configService, never()).selectRegisterEnabled(anyString());
        verify(userService, never()).registerUser(any(), anyString());
        verify(inviteService).registerWithInvite(any(SysUserBo.class), eq("bad-invite"));
    }

    @Test
    void 开关关_带无效邀请拒绝() {
        when(inviteService.registerWithInvite(any(SysUserBo.class), eq("bad-invite")))
            .thenThrow(new ServiceException("邀请链接无效或已失效"));
        assertThrows(ServiceException.class,
            () -> service.register(body("000000", "newbie", "secret1", "bad-invite")));
        verify(userService, never()).registerUser(any(), anyString());
    }

    @Test
    void 开关开_带有效邀请走邀请注册_不走普通注册() {
        when(configService.selectRegisterEnabled("000000")).thenReturn(true);
        when(inviteService.registerWithInvite(any(SysUserBo.class), eq("raw-invite")))
            .thenReturn(new InviteRegistration("t-invite", 88L, 5L, "invited"));
        service.register(body("000000", "invited", "secret1", "raw-invite"));
        verify(userService, never()).registerUser(any(), anyString());
        verify(configService, never()).selectRegisterEnabled(anyString());
        assertEquals("t-invite", publishedEvent().getTenantId());
    }

    @Test
    void 普通注册_重复账号或写库失败拒绝() {
        when(configService.selectRegisterEnabled("000000")).thenReturn(true);
        when(userMapper.exists(any())).thenReturn(true);
        try (MockedStatic<TenantHelper> ignored = tenantPassThrough()) {
            assertThrows(RuntimeException.class,
                () -> service.register(body("000000", "newbie", "secret1", null)));
        }
        verify(userService, never()).registerUser(any(), anyString());

        when(userMapper.exists(any())).thenReturn(false);
        when(userService.registerUser(any(), eq("000000"))).thenReturn(false);
        try (MockedStatic<TenantHelper> ignored = tenantPassThrough()) {
            assertThrows(RuntimeException.class,
                () -> service.register(body("000000", "newbie", "secret1", null)));
        }
    }

    @Test
    void 昵称手机邮箱留空时相应字段为null不写空串() {
        when(configService.selectRegisterEnabled("000000")).thenReturn(true);
        when(userMapper.exists(any())).thenReturn(false);
        when(userService.registerUser(any(SysUserBo.class), eq("000000"))).thenReturn(true);
        RegisterBody body = body("000000", "newbie", "secret1", null);
        body.setNickName(" ");
        body.setPhonenumber("");
        body.setEmail(null);
        try (MockedStatic<TenantHelper> ignored = tenantPassThrough()) {
            service.register(body);
        }
        ArgumentCaptor<SysUserBo> cap = ArgumentCaptor.forClass(SysUserBo.class);
        verify(userService).registerUser(cap.capture(), eq("000000"));
        assertEquals("newbie", cap.getValue().getNickName());
        assertNull(cap.getValue().getPhonenumber());
        assertNull(cap.getValue().getEmail());
    }
}
