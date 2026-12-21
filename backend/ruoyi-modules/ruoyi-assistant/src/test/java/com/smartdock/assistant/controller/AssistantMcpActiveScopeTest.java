package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.McpServer;
import com.smartdock.assistant.mapper.McpCallLogMapper;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.McpServerConfigService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.shared.tenant.support.TenantContext;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Tag("local")
class AssistantMcpActiveScopeTest {
    private static final String TA = "t-a";
    private static final String TB = "t-b";
    private static final long MEMBER = 1001L;

    private final McpServerConfigService mcpService = mock(McpServerConfigService.class);
    private final McpCallLogMapper callLogMapper = mock(McpCallLogMapper.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final AssistantMcpController controller = new AssistantMcpController(
        mcpService, callLogMapper, configService, new ActiveScopeResolver(tenantContext));
    private MockedStatic<LoginHelper> login;
    private MockedStatic<TenantHelper> tenantHelper;

    @BeforeEach
    void setUp() {
        login = Mockito.mockStatic(LoginHelper.class);
        login.when(LoginHelper::getUserId).thenReturn(MEMBER);
        tenantHelper = Mockito.mockStatic(TenantHelper.class);
        tenantHelper.when(() -> TenantHelper.ignore(ArgumentMatchers.<Supplier<Object>>any()))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        when(tenantContext.resolveTenantId(null)).thenReturn(TA);
        when(tenantContext.isPlatformAdmin(MEMBER)).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER, "*:*:*")).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER, "smartdock:assistant:config")).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        login.close();
        tenantHelper.close();
        RequestContextHolder.resetRequestAttributes();
    }

    private void headers(String scope, String tenant) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Active-Scope", scope);
        req.addHeader("X-Active-Tenant", tenant);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    private static McpServer server() {
        McpServer s = new McpServer();
        s.setId(1L);
        s.setServerName("srv1");
        s.setDisplayName("Srv");
        s.setTransportType("SSE");
        s.setTenantId(TA);
        s.setEnabled("1");
        return s;
    }

    private static AssistantConfigService.EffectiveConfig cfg(String tier) {
        return new AssistantConfigService.EffectiveConfig(true, true, 100, BigDecimal.ZERO, "1",
            1000, 10, "1", "Assistant", Map.of("mcp:srv1", tier), 100, Map.of());
    }

    private static AssistantConfigService.EffectiveConfig cfgWithGate(Map<String, String> gate) {
        return new AssistantConfigService.EffectiveConfig(true, true, 100, BigDecimal.ZERO, "1",
            1000, 10, "1", "Assistant", gate, 100, Map.of());
    }

    @Test
    void unconfiguredMcpTierIsSkippedOnlyInPersonalAndCompany() {
        when(mcpService.listAll()).thenReturn(List.of(server()));
        when(callLogMapper.selectMaps(any())).thenReturn(List.of());
        when(configService.effective(TA)).thenReturn(cfgWithGate(Map.of()));
        for (String scope : new String[]{"personal", "company"}) {
            headers(scope, TA);
            assertThat(controller.memberList().getData().get(0).status()).isEqualTo("ready");
        }
        headers("tenant", TA);
        assertThat(controller.memberList().getData().get(0).status()).isEqualTo("admin");
    }

    @Test
    void explicitAdminOrOffStaysHardFloorInPersonalAndCompany() {
        when(mcpService.listAll()).thenReturn(List.of(server()));
        when(callLogMapper.selectMaps(any())).thenReturn(List.of());
        when(configService.effective(TA)).thenReturn(cfg("admin"));
        for (String scope : new String[]{"personal", "company"}) {
            headers(scope, TA);
            assertThat(controller.memberList().getData().get(0).status()).isEqualTo("admin");
        }
        when(configService.effective(TA)).thenReturn(cfg("off"));
        for (String scope : new String[]{"personal", "company"}) {
            headers(scope, TA);
            assertThat(controller.memberList().getData().get(0).status()).isEqualTo("off");
        }
    }

    @Test
    void tenantGateAdminAndOffWinInAllScopes() {
        when(mcpService.listAll()).thenReturn(List.of(server()));
        when(callLogMapper.selectMaps(any())).thenReturn(List.of());
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TA);
            when(configService.effective(TA)).thenReturn(cfg("admin"));
            assertThat(controller.memberList().getData().get(0).status()).isEqualTo("admin");
            when(configService.effective(TA)).thenReturn(cfg("off"));
            assertThat(controller.memberList().getData().get(0).status()).isEqualTo("off");
            when(configService.effective(TA)).thenReturn(cfg("member"));
            assertThat(controller.memberList().getData().get(0).status()).isEqualTo("ready");
        }
    }

    @Test
    void ordinaryMemberCannotManageMcpConfigViaTenantScope() {
        headers("tenant", TA);
        assertThatThrownBy(() -> controller.save(new McpServer()))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        assertThatThrownBy(() -> controller.toggle(1L, "0"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        assertThatThrownBy(() -> controller.delete(1L))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verify(mcpService, never()).save(any());
    }

    @Test
    void illegalScopeOrTenantMismatchRejectedBeforeService() {
        headers("bad", TA);
        assertThatThrownBy(() -> controller.memberList())
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        headers("tenant", TB);
        assertThatThrownBy(() -> controller.memberList())
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verifyNoInteractions(mcpService, configService, callLogMapper);
    }

    @Test
    void disabledTenantRejectedInEveryScope() {
        when(tenantContext.resolveTenantId(null)).thenThrow(new ServiceException("disabled", 403));
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TA);
            assertThatThrownBy(() -> controller.memberList())
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verifyNoInteractions(mcpService, configService, callLogMapper);
    }
}
