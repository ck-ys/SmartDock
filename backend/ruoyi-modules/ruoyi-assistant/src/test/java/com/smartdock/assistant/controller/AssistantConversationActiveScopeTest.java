package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.ConversationMetaService;
import com.smartdock.assistant.service.ConversationResumeService;
import com.smartdock.assistant.service.PurgeService;
import com.smartdock.assistant.service.RunLedgerService;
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
import org.springframework.beans.factory.ObjectProvider;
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
@SuppressWarnings({"unchecked", "rawtypes"})
class AssistantConversationActiveScopeTest {
    private static final String TA = "t-a";
    private static final String TB = "t-b";
    private static final long MEMBER = 1001L;

    private final ConversationQueryService query = mock(ConversationQueryService.class);
    private final TenantContext tenantContext = mock(TenantContext.class);
    private final AssistantConversationController controller = new AssistantConversationController(
        mock(io.agentscope.spring.boot.agui.common.ThreadSessionManager.class),
        mock(PurgeService.class),
        mock(RunLedgerService.class),
        mock(AssistantActionService.class),
        mock(ObjectProvider.class),
        mock(com.smartdock.assistant.engine.persist.AssistantRunRecorder.class),
        mock(com.smartdock.assistant.mapper.AssistantRunMapper.class),
        mock(com.smartdock.assistant.engine.core.AssistantAskUserBridge.class),
        mock(com.smartdock.assistant.engine.core.AssistantPlanSignal.class),
        mock(com.smartdock.assistant.engine.core.AssistantInstanceContext.class),
        mock(com.smartdock.assistant.infrastructure.AssistantDailyQuota.class),
        mock(AssistantUserQuotaService.class),
        mock(ConversationResumeService.class),
        query,
        mock(ConversationMetaService.class),
        new ActiveScopeResolver(tenantContext),
        mock(com.smartdock.assistant.service.PersonalDataCleanupService.class),
        mock(com.smartdock.assistant.service.AssistantFolderService.class));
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

    private static AssistantConversation memberRow() {
        AssistantConversation c = new AssistantConversation();
        c.setId(501L);
        c.setTenantId(TA);
        c.setUserId(MEMBER);
        c.setThreadId("th-member-own");
        c.setStatus("ACTIVE");
        return c;
    }

    @Test
    void allScopesKeepMemberOwnConversations() {
        AssistantConversation row = memberRow();
        List<AssistantConversation> rows = List.of(row);
        when(query.listConversations(TA, MEMBER, 20, 0, "ACTIVE", null, null, null)).thenReturn(rows);
        when(query.countConversations(TA, MEMBER, "ACTIVE", null, null)).thenReturn(1L);
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TA);
            var data = controller.conversations(1, 20, null, null, null, null);
            assertThat(data.getRows())
                .as("作用域=" + scope + " 时当前成员自己的会话行必须原样返回（不能因作用域头被过滤成空）")
                .hasSize(1)
                .containsExactly(row);
            assertThat(data.getRows().get(0).getTenantId()).isEqualTo(TA);
            assertThat(data.getRows().get(0).getUserId()).isEqualTo(MEMBER);
            assertThat(data.getTotal()).isEqualTo(1L);
        }
        verify(query, Mockito.times(3)).listConversations(TA, MEMBER, 20, 0, "ACTIVE", null, null, null);
        verify(query, Mockito.times(3)).markRunState(rows, TA, MEMBER);
        verify(query, Mockito.times(3)).markUnread(rows, TA, MEMBER);
        verify(query, Mockito.times(3)).countConversations(TA, MEMBER, "ACTIVE", null, null);
        Mockito.verifyNoMoreInteractions(query);
    }

    @Test
    void 跨租户租户头在三种作用域下均403且不查会话() {
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TB);
            assertThatThrownBy(() -> controller.conversations(1, 20, null, null, null, null))
                .as("作用域=" + scope + " 时 X-Active-Tenant 与生效租户不一致必须 403")
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(403);
                    assertThat(e.getMessage()).contains("生效租户不一致");
                });
        }
        verifyNoInteractions(query);
    }

    @Test
    void illegalScopeAndTenantMismatchRejected() {
        headers("bad", TA);
        assertThatThrownBy(() -> controller.conversations(1, 20, null, null, null, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        headers("tenant", TB);
        assertThatThrownBy(() -> controller.conversations(1, 20, null, null, null, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verifyNoInteractions(query);
    }

    @Test
    void disabledTenantRejectedInEveryScope() {
        when(tenantContext.resolveTenantId(null)).thenThrow(new ServiceException("disabled", 403));
        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TA);
            assertThatThrownBy(() -> controller.conversations(1, 20, null, null, null, null))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        }
        verifyNoInteractions(query);
    }
}
