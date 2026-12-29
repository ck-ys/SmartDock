package com.smartdock.monitor;

import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import jakarta.servlet.http.HttpServletRequest;
import org.dromara.common.core.constant.CacheConstants;
import org.dromara.common.core.domain.dto.UserOnlineDTO;
import org.dromara.common.core.utils.ServletUtils;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.log.event.LogininforEvent;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.web.listener.UserActionListener;
import org.dromara.web.service.SysLoginService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.redisson.api.RedissonClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.MessageSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q4.28（2026-12-29 缺陷审计）：在线用户红缓存里的登录地点与操作系统必须是可读人话。
 */
@Tag("local")
class UserActionListenerDisplayTest {

    private static final String WIN10_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
        + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    @Test
    void 在线用户记录局域网地址与可读系统名() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("User-Agent")).thenReturn(WIN10_UA);
        SysLoginService loginService = mock(SysLoginService.class);
        ApplicationContext ctx = mock(ApplicationContext.class);
        MessageSource messageSource = mock(MessageSource.class);
        when(messageSource.getMessage(eq("user.login.success"), any(), any())).thenReturn("登录成功");
        when(ctx.getBean(MessageSource.class)).thenReturn(messageSource);
        when(ctx.getBean(RedissonClient.class)).thenReturn(mock(RedissonClient.class));
        new SpringUtils().setApplicationContext(ctx);

        SaLoginParameter param = mock(SaLoginParameter.class);
        when(param.getDeviceType()).thenReturn("PC");
        when(param.getTimeout()).thenReturn(-1L);
        when(param.getExtra(anyString())).thenReturn(null);
        when(param.getExtra(LoginHelper.TENANT_KEY)).thenReturn("000000");
        when(param.getExtra(LoginHelper.USER_NAME_KEY)).thenReturn("tester");
        when(param.getExtra(LoginHelper.USER_KEY)).thenReturn(1L);

        try (MockedStatic<ServletUtils> servlet = mockStatic(ServletUtils.class);
             MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class);
             MockedStatic<RedisUtils> redis = mockStatic(RedisUtils.class)) {
            servlet.when(ServletUtils::getRequest).thenReturn(request);
            servlet.when(ServletUtils::getClientIP).thenReturn("192.168.1.20");
            tenant.when(() -> TenantHelper.dynamic(anyString(), any(Runnable.class)))
                .thenAnswer(inv -> {
                    ((Runnable) inv.getArgument(1)).run();
                    return null;
                });

            UserActionListener listener = new UserActionListener(loginService);
            listener.doLogin("login", 1L, "tok-123", param);

            ArgumentCaptor<UserOnlineDTO> cap = ArgumentCaptor.forClass(UserOnlineDTO.class);
            redis.verify(() -> RedisUtils.setCacheObject(
                eq(CacheConstants.ONLINE_TOKEN_KEY + "tok-123"), cap.capture()));
            UserOnlineDTO dto = cap.getValue();
            assertThat(dto.getIpaddr()).isEqualTo("192.168.1.20");
            assertThat(dto.getLoginLocation()).isEqualTo("局域网地址");
            assertThat(dto.getOs()).isEqualTo("Windows 10 / Server 2016");
            assertThat(dto.getBrowser()).isNotBlank();
            verify(ctx).publishEvent(any(LogininforEvent.class));
            verify(loginService).recordLoginInfo(1L, "192.168.1.20");
        }
    }
}
