package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.vo.AssistantFullAccessTicketVo;
import com.smartdock.assistant.service.AssistantFullAccessTicketService;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 业务走向板 Q7 D3（2026-12-16）：完全访问风险确认接口。
 *
 * <p>这是普通登录用户确认本人风险的接口：复用 {@code smartdock:assistant:use} 权限、
 * 不挂 @OwnerOnly；只给当前登录用户本人签发绑定当前生效租户的回执，不接受客户端指定
 * userId/tenantId；审计日志不落回执明文。</p>
 */
@Tag("local")
class AssistantAutonomyControllerUnitTest {

    @Test
    void endpointContractIsAssistantAutonomyFullConfirmWithUsePermission() throws Exception {
        RequestMapping classMapping = AssistantAutonomyController.class.getAnnotation(RequestMapping.class);
        assertNotNull(classMapping, "Controller 需声明路由前缀");
        assertArrayEquals(new String[]{"/assistant/autonomy"}, classMapping.value());

        Method method = Arrays.stream(AssistantAutonomyController.class.getDeclaredMethods())
            .filter(m -> m.getName().equals("fullConfirm"))
            .findFirst().orElseThrow(() -> new AssertionError("缺少 fullConfirm handler"));

        PostMapping post = method.getAnnotation(PostMapping.class);
        assertNotNull(post, "fullConfirm 必须是 POST");
        assertArrayEquals(new String[]{"/full-confirm"}, post.value());

        SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
        assertNotNull(permission, "必须挂 @SaCheckPermission");
        assertArrayEquals(new String[]{"smartdock:assistant:use"}, permission.value(),
            "普通登录用户可确认本人风险：复用助手使用权限");

        assertNull(AnnotatedElementUtils.findMergedAnnotation(method, OwnerOnly.class),
            "普通用户确认本人风险不应 @OwnerOnly");
        assertNull(AnnotatedElementUtils.findMergedAnnotation(
            AssistantAutonomyController.class, OwnerOnly.class));

        Log log = method.getAnnotation(Log.class);
        assertNotNull(log, "风险确认动作要留审计");
        assertFalse(log.isSaveRequestData());
        assertFalse(log.isSaveResponseData(), "审计日志不能把回执明文落库");
    }

    @Test
    void fullConfirmIssuesTicketForCurrentUserAndEffectiveTenant() {
        AssistantFullAccessTicketService service = mock(AssistantFullAccessTicketService.class);
        AssistantFullAccessTicketVo vo = new AssistantFullAccessTicketVo();
        vo.setTicket("ticket-1");
        vo.setExpiresAt(123L);
        vo.setTtlSeconds(1800L);
        when(service.issue("tenant-b", 7L)).thenReturn(vo);
        AssistantAutonomyController controller = new AssistantAutonomyController(service);

        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(7L);
            login.when(LoginHelper::getTenantId).thenReturn("tenant-a");
            tenant.when(TenantHelper::getTenantId).thenReturn("tenant-b");

            R<AssistantFullAccessTicketVo> result = controller.fullConfirm();

            assertEquals(R.SUCCESS, result.getCode());
            assertSame(vo, result.getData());
            verify(service).issue("tenant-b", 7L);
        }
    }

    @Test
    void fullConfirmFallsBackToLoginTenantWhenDynamicTenantMissing() {
        AssistantFullAccessTicketService service = mock(AssistantFullAccessTicketService.class);
        AssistantFullAccessTicketVo vo = new AssistantFullAccessTicketVo();
        when(service.issue("tenant-a", 7L)).thenReturn(vo);
        AssistantAutonomyController controller = new AssistantAutonomyController(service);

        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(7L);
            login.when(LoginHelper::getTenantId).thenReturn("tenant-a");
            tenant.when(TenantHelper::getTenantId).thenReturn(null);

            R<AssistantFullAccessTicketVo> result = controller.fullConfirm();

            assertSame(vo, result.getData());
            verify(service).issue("tenant-a", 7L);
        }
    }

    @Test
    void fullConfirmRejectsMissingLoginOrTenantWithoutIssuingTicket() {
        AssistantFullAccessTicketService service = mock(AssistantFullAccessTicketService.class);
        AssistantAutonomyController controller = new AssistantAutonomyController(service);

        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(null);
            ServiceException notLogged = assertThrows(ServiceException.class, controller::fullConfirm);
            assertEquals(401, notLogged.getCode(), "无登录身份回 401");
            verifyNoInteractions(service);

            login.when(LoginHelper::getUserId).thenReturn(7L);
            tenant.when(TenantHelper::getTenantId).thenReturn("  ");
            login.when(LoginHelper::getTenantId).thenReturn(null);
            ServiceException noTenant = assertThrows(ServiceException.class, controller::fullConfirm);
            assertEquals(403, noTenant.getCode(), "无有效租户回 403");
            verifyNoInteractions(service);
        }
    }
}
