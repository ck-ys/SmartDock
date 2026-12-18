package com.smartdock.assistant.controller;

import com.smartdock.assistant.service.AssistantAttachmentService;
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
class AssistantAttachmentActiveScopeTest {
    private static final String TA = "t-a";
    private static final String TB = "t-b";
    private static final long MEMBER = 1001L;

    private final AssistantAttachmentService service = mock(AssistantAttachmentService.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final AssistantAttachmentController controller =
        new AssistantAttachmentController(service, new ActiveScopeResolver(tenantContext));
    private MockedStatic<LoginHelper> login;

    @BeforeEach
    void setUp() {
        login = Mockito.mockStatic(LoginHelper.class);
        login.when(LoginHelper::getUserId).thenReturn(MEMBER);
        when(tenantContext.resolveTenantId(null)).thenReturn(TA);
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
        req.addHeader("X-Active-Scope", scope);
        req.addHeader("X-Active-Tenant", tenant);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    @Test
    void allScopesKeepMemberOwnAttachments() {
        when(service.listOwned(TA, MEMBER, "th-1")).thenReturn(List.of());
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TA);
            assertThat(controller.list("th-1").getData()).isEmpty();
        }
        verify(service, Mockito.times(3)).listOwned(TA, MEMBER, "th-1");
    }

    @Test
    void illegalScopeAndTenantMismatchRejected() {
        headers("bad", TA);
        assertThatThrownBy(() -> controller.list("th-1"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        headers("tenant", TB);
        assertThatThrownBy(() -> controller.list("th-1"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verifyNoInteractions(service);
    }

    @Test
    void disabledTenantRejectedInEveryScope() {
        when(tenantContext.resolveTenantId(null)).thenThrow(new ServiceException("disabled", 403));
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TA);
            assertThatThrownBy(() -> controller.list("th-1"))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verifyNoInteractions(service);
    }
}
