package com.smartdock.assistant.controller;

import com.smartdock.assistant.service.AssistantAutomationService;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("local")
class AssistantAutomationTenantContextTest {
    private static final long MEMBER = 1001L;
    private static final String TB = "t-b";

    private final AssistantAutomationService service = mock(AssistantAutomationService.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final AssistantAutomationController controller =
        new AssistantAutomationController(service, tenantContext);

    @Test
    void selectedTenantIsUsedByAutomationEndpoint() {
        when(tenantContext.resolveTenantId()).thenReturn(TB);
        when(service.list(eq(TB), eq(MEMBER), isNull(), eq(false))).thenReturn(List.of());
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);
            controller.list(null);
        }
        verify(service).list(eq(TB), eq(MEMBER), isNull(), eq(false));
    }

    @Test
    void ordinaryMemberCrossTenantIsRejected() {
        when(tenantContext.resolveTenantId()).thenThrow(new ServiceException("无权访问其它租户", 403));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getUserId).thenReturn(MEMBER);
            assertThatThrownBy(() -> controller.list(null))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verifyNoInteractions(service);
    }
}
