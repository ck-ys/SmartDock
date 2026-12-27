package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantFolder;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantFolderService;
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
import org.mockito.InOrder;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 会话列表 folderId 参数（契约 §3.8 / P2）：folderId 非空先校验项目归属（404/400 防探测），
 * 列表与计数都带 folderId；状态回填只走 markRunState 一次（不分别调 markRunning / markLastRunStatus）；
 * folderId 空不查项目表。
 */
@Tag("local")
@SuppressWarnings({"unchecked", "rawtypes"})
class ConversationListFolderTest {

    private static final String TA = "t-a";
    private static final long MEMBER = 1001L;
    private static final Long FOLDER_ID = 88L;

    private final ConversationQueryService query = mock(ConversationQueryService.class);
    private final AssistantFolderService folderService = mock(AssistantFolderService.class);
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
        folderService);
    private MockedStatic<LoginHelper> login;

    @BeforeEach
    void setUp() {
        login = Mockito.mockStatic(LoginHelper.class);
        login.when(LoginHelper::getUserId).thenReturn(MEMBER);
        when(tenantContext.resolveTenantId(null)).thenReturn(TA);
        when(tenantContext.isPlatformAdmin(MEMBER)).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER, "*:*:*")).thenReturn(false);
        when(tenantContext.hasMenuPermission(MEMBER, "smartdock:assistant:config")).thenReturn(false);
        headers("personal", TA);
    }

    private void headers(String scope, String tenant) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-Active-Scope", scope);
        req.addHeader("X-Active-Tenant", tenant);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    @AfterEach
    void tearDown() {
        login.close();
        RequestContextHolder.resetRequestAttributes();
    }

    private static AssistantConversation row(String threadId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(11L);
        c.setTenantId(TA);
        c.setUserId(MEMBER);
        c.setThreadId(threadId);
        c.setStatus("ACTIVE");
        return c;
    }

    @Test
    void 带folderId_先requireOwned再查列表计数_只调markRunState一次() {
        AssistantFolder folder = new AssistantFolder();
        folder.setId(FOLDER_ID);
        folder.setUserId(MEMBER);
        when(folderService.requireOwned(TA, MEMBER, FOLDER_ID)).thenReturn(folder);
        List<AssistantConversation> rows = List.of(row("th-1"), row("th-2"));
        when(query.listConversations(TA, MEMBER, 20, 0, "ACTIVE", FOLDER_ID, null, null)).thenReturn(rows);
        when(query.countConversations(TA, MEMBER, "ACTIVE", FOLDER_ID, null)).thenReturn(7L);

        var data = controller.conversations(1, 20, null, FOLDER_ID, null, null);

        assertThat(data.getRows()).isSameAs(rows);
        assertThat(data.getTotal()).isEqualTo(7L);
        InOrder order = inOrder(folderService, query);
        order.verify(folderService).requireOwned(TA, MEMBER, FOLDER_ID);
        order.verify(query).listConversations(TA, MEMBER, 20, 0, "ACTIVE", FOLDER_ID, null, null);
        verify(query).markRunState(rows, TA, MEMBER);
        verify(query).markUnread(rows, TA, MEMBER);
        verify(query, never()).markRunning(any(), anyString(), anyLong());
        verify(query, never()).markLastRunStatus(any(), anyString(), anyLong());
        verify(query).countConversations(TA, MEMBER, "ACTIVE", FOLDER_ID, null);
        verify(folderService, never()).requireOwned(anyString(), anyLong(), eq(0L));
    }

    @Test
    void folderId为空_不校验项目_列表计数带null_仍只调markRunState() {
        List<AssistantConversation> rows = List.of(row("th-1"));
        when(query.listConversations(TA, MEMBER, 20, 0, "ACTIVE", null, null, null)).thenReturn(rows);
        when(query.countConversations(TA, MEMBER, "ACTIVE", null, null)).thenReturn(1L);

        var data = controller.conversations(1, 20, null, null, null, null);

        assertThat(data.getRows()).isSameAs(rows);
        assertThat(data.getTotal()).isEqualTo(1L);
        verifyNoInteractions(folderService);
        verify(query).markRunState(rows, TA, MEMBER);
        verify(query).markUnread(rows, TA, MEMBER);
        verify(query, never()).markRunning(any(), anyString(), anyLong());
        verify(query, never()).markLastRunStatus(any(), anyString(), anyLong());
    }

    @Test
    void folderId非法400或不存在404_任何查询都不发生() {
        when(folderService.requireOwned(TA, MEMBER, 0L))
            .thenThrow(new ServiceException("项目编号不正确", 400));
        assertThatThrownBy(() -> controller.conversations(1, 20, null, 0L, null, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(400);
                assertThat(e.getMessage()).isEqualTo("项目编号不正确");
            });

        when(folderService.requireOwned(TA, MEMBER, 999L))
            .thenThrow(new ServiceException("项目不存在或无权访问", 404));
        assertThatThrownBy(() -> controller.conversations(1, 20, null, 999L, null, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                assertThat(e.getMessage()).isEqualTo("项目不存在或无权访问");
            });
        verifyNoInteractions(query);
    }

    @Test
    void 极大pageNum夹到上界_列表与消息offset不溢出() {
        when(query.listConversations(TA, MEMBER, 20, 1_999_980, "ACTIVE", null, null, null))
            .thenReturn(List.of());
        when(query.countConversations(TA, MEMBER, "ACTIVE", null, null)).thenReturn(0L);

        var data = controller.conversations(Integer.MAX_VALUE, 20, null, null, null, null);

        assertThat(data.getRows()).isEmpty();
        verify(query).listConversations(TA, MEMBER, 20, 1_999_980, "ACTIVE", null, null, null);

        when(query.listMessages(TA, MEMBER, 55L, 50, 4_999_950)).thenReturn(List.of());
        var msgs = controller.messages(55L, 50, Integer.MAX_VALUE, false, null);

        assertThat(msgs.getData()).isEmpty();
        verify(query).listMessages(TA, MEMBER, 55L, 50, 4_999_950);
    }

    @Test
    void 分页与状态夹紧仍生效_folderId原样下传() {
        AssistantFolder folder = new AssistantFolder();
        when(folderService.requireOwned(TA, MEMBER, FOLDER_ID)).thenReturn(folder);
        List<AssistantConversation> rows = List.of(row("th-archived"));
        when(query.listConversations(TA, MEMBER, 100, 200, "ARCHIVED", FOLDER_ID, null, null)).thenReturn(rows);
        when(query.countConversations(TA, MEMBER, "ARCHIVED", FOLDER_ID, null)).thenReturn(3L);

        var data = controller.conversations(3, 500, "archived", FOLDER_ID, null, null);

        assertThat(data.getRows()).hasSize(1).containsExactly(rows.get(0));
        assertThat(data.getRows().get(0).getThreadId()).isEqualTo("th-archived");
        assertThat(data.getTotal()).isEqualTo(3L);
        verify(query).markRunState(rows, TA, MEMBER);
        verify(query).markUnread(rows, TA, MEMBER);
        verify(query).listConversations(TA, MEMBER, 100, 200, "ARCHIVED", FOLDER_ID, null, null);
        verify(query).countConversations(TA, MEMBER, "ARCHIVED", FOLDER_ID, null);
    }

    @Test
    void keyword与sort原样下传列表与计数_并触发unread回填() {
        List<AssistantConversation> rows = List.of(row("th-kw"));
        when(query.listConversations(TA, MEMBER, 20, 0, "ACTIVE", null, "abc", "createAsc")).thenReturn(rows);
        when(query.countConversations(TA, MEMBER, "ACTIVE", null, "abc")).thenReturn(1L);

        var data = controller.conversations(1, 20, null, null, "abc", "createAsc");

        assertThat(data.getRows()).containsExactly(rows.get(0));
        assertThat(data.getTotal()).isEqualTo(1L);
        verify(query).listConversations(TA, MEMBER, 20, 0, "ACTIVE", null, "abc", "createAsc");
        verify(query).markRunState(rows, TA, MEMBER);
        verify(query).markUnread(rows, TA, MEMBER);
        verify(query).countConversations(TA, MEMBER, "ACTIVE", null, "abc");
        verifyNoMoreInteractions(query);
    }

    @Test
    void 三种作用域带folderId_归属校验与列表查询始终用当前登录成员() {
        when(folderService.requireOwned(TA, MEMBER, FOLDER_ID)).thenReturn(new AssistantFolder());
        List<AssistantConversation> rows = List.of(row("th-scope"));
        when(query.listConversations(TA, MEMBER, 20, 0, "ACTIVE", FOLDER_ID, null, null)).thenReturn(rows);
        when(query.countConversations(TA, MEMBER, "ACTIVE", FOLDER_ID, null)).thenReturn(1L);

        for (String scope : new String[]{"personal", "company", "tenant"}) {
            headers(scope, TA);
            var data = controller.conversations(1, 20, null, FOLDER_ID, null, null);
            assertThat(data.getRows()).as("作用域=" + scope + " 时项目任务列表必须返回当前成员可见的行")
                .hasSize(1).containsExactly(rows.get(0));
            assertThat(data.getTotal()).isEqualTo(1L);
        }
        verify(folderService, times(3)).requireOwned(TA, MEMBER, FOLDER_ID);
        verify(query, times(3)).listConversations(TA, MEMBER, 20, 0, "ACTIVE", FOLDER_ID, null, null);
        verify(query, times(3)).markRunState(rows, TA, MEMBER);
        verify(query, times(3)).markUnread(rows, TA, MEMBER);
        verify(query, times(3)).countConversations(TA, MEMBER, "ACTIVE", FOLDER_ID, null);
        verifyNoMoreInteractions(query);
    }
}
