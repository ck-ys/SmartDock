package com.smartdock.assistant.controller;

import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("local")
class AssistantMemoryActiveScopeTest {

    private static final String TENANT_A = "t-a";
    private static final String TENANT_B = "t-b";
    private static final long MEMBER = 1001L;

    private final AssistantMemoryService memoryService = mock(AssistantMemoryService.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final AssistantMemoryController controller =
        new AssistantMemoryController(memoryService, new ActiveScopeResolver(tenantContext));
    private MockedStatic<LoginHelper> login;

    @BeforeEach
    void setUp() {
        login = Mockito.mockStatic(LoginHelper.class);
        login.when(LoginHelper::getUserId).thenReturn(MEMBER);
        when(tenantContext.resolveTenantId(null)).thenReturn(TENANT_A);
        when(tenantContext.isPlatformAdmin(MEMBER)).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER, "*:*:*")).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER, "smartdock:assistant:config")).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        login.close();
        RequestContextHolder.resetRequestAttributes();
    }

    private void headers(String scope, String tenant) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        if (scope != null) req.addHeader("X-Active-Scope", scope);
        if (tenant != null) req.addHeader("X-Active-Tenant", tenant);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    @Test
    void personalCompanyTenantAllKeepMemberOwnData() {
        when(memoryService.listForUser(TENANT_A, MEMBER)).thenReturn(List.of());
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TENANT_A);
            assertThat(controller.list().getData()).isEmpty();
        }
        verify(memoryService, Mockito.times(3)).listForUser(TENANT_A, MEMBER);
    }

    @Test
    void illegalScopeIsRejected400() {
        headers("team", TENANT_A);
        assertThatThrownBy(() -> controller.list())
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(memoryService);
    }

    @Test
    void tenantHeaderMismatchIsRejected403() {
        headers("tenant", TENANT_B);
        assertThatThrownBy(() -> controller.list())
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verifyNoInteractions(memoryService);
    }

    @Test
    void disabledTenantIsRejectedInEveryScope() {
        when(tenantContext.resolveTenantId(null))
            .thenThrow(new ServiceException("租户已停用", 403));
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TENANT_A);
            assertThatThrownBy(() -> controller.list())
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verifyNoInteractions(memoryService);
    }
}
