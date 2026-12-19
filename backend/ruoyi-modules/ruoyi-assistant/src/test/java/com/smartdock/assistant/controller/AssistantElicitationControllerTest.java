package com.smartdock.assistant.controller;

import com.smartdock.assistant.engine.core.AssistantElicitationBridge;
import com.smartdock.assistant.service.SubagentReadOnlyGuard;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * MCP elicitation 反问端点纯单测（数据面审查 P2-1 回修）：守卫的运行表查询用动态生效
 * 租户（超管切单位后 run 行按动态租户落库）；桥的挂起快照仍取登录快照租户（LoginHelper），
 * 两侧各与自己的数据存储同源。
 */
@Tag("local")
class AssistantElicitationControllerTest {

    private static final String LOGIN_TENANT = "t-login-a";
    private static final String DYNAMIC_TENANT = "t-dynamic-b";
    private static final Long USER = 7L;
    private static final String PARENT = "thread-parent";
    private static final String SUB = PARENT + "#sub:run-1";
    private static final String BARE_RUN = "run-bare-1";

    @AfterEach
    void clearLookup() {
        SubagentReadOnlyGuard.configureRunIdLookup(null);
    }

    private static AssistantElicitationController.ElicitAnswerBody body(String threadId) {
        AssistantElicitationController.ElicitAnswerBody body =
            new AssistantElicitationController.ElicitAnswerBody();
        body.setId("el-1");
        body.setAction("accept");
        body.setThreadId(threadId);
        return body;
    }

    private static void assertForbidden(String what, Runnable call) {
        assertThatThrownBy(call::run)
            .as(what + " 对子会话 thread 必须 403")
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).isEqualTo(403);
                assertThat(se.getMessage()).isEqualTo("子会话只读，请在父会话操作");
            });
    }

    @Test
    void 超管切换动态租户_守卫按动态租户查子体运行表并拒裸runId() {
        AssistantElicitationBridge bridge = mock(AssistantElicitationBridge.class);
        AssistantElicitationController controller = new AssistantElicitationController(bridge);
        List<String> lookups = new ArrayList<>();
        SubagentReadOnlyGuard.configureRunIdLookup((tenantId, runId) -> {
            lookups.add(tenantId + ":" + runId);
            return DYNAMIC_TENANT.equals(tenantId) && BARE_RUN.equals(runId);
        });
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn(LOGIN_TENANT);
            login.when(LoginHelper::getUserId).thenReturn(USER);
            tenant.when(TenantHelper::getTenantId).thenReturn(DYNAMIC_TENANT);

            assertForbidden("elicitation/answer", () -> controller.answer(body(BARE_RUN)));
        }
        assertThat(lookups).containsExactly(DYNAMIC_TENANT + ":" + BARE_RUN);
        verifyNoInteractions(bridge);
    }

    @Test
    void 子会话thread标记不依赖租户一律403() {
        AssistantElicitationBridge bridge = mock(AssistantElicitationBridge.class);
        AssistantElicitationController controller = new AssistantElicitationController(bridge);
        List<String> lookups = new ArrayList<>();
        SubagentReadOnlyGuard.configureRunIdLookup((tenantId, runId) -> {
            lookups.add(tenantId + ":" + runId);
            return false;
        });
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn(LOGIN_TENANT);
            login.when(LoginHelper::getUserId).thenReturn(USER);
            tenant.when(TenantHelper::getTenantId).thenReturn(DYNAMIC_TENANT);

            assertForbidden("elicitation/answer", () -> controller.answer(body(SUB)));
        }
        assertThat(lookups).isEmpty();
        verifyNoInteractions(bridge);
    }

    @Test
    void 父会话作答_守卫用动态租户而桥用登录快照租户() {
        AssistantElicitationBridge bridge = mock(AssistantElicitationBridge.class);
        AssistantElicitationController controller = new AssistantElicitationController(bridge);
        List<String> lookups = new ArrayList<>();
        SubagentReadOnlyGuard.configureRunIdLookup((tenantId, runId) -> {
            lookups.add(tenantId + ":" + runId);
            return false;
        });
        when(bridge.answer(eq(LOGIN_TENANT), eq(USER), eq(PARENT), eq("el-1"), eq("accept"), isNull()))
            .thenReturn(null);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn(LOGIN_TENANT);
            login.when(LoginHelper::getUserId).thenReturn(USER);
            tenant.when(TenantHelper::getTenantId).thenReturn(DYNAMIC_TENANT);

            R<Void> res = controller.answer(body(PARENT));
            assertThat(res.getCode()).isEqualTo(200);
        }
        verify(bridge).answer(LOGIN_TENANT, USER, PARENT, "el-1", "accept", null);
        assertThat(lookups).containsExactly(DYNAMIC_TENANT + ":" + PARENT);
    }

    @Test
    void 父会话作答带内容_桥收到登录租户与序列化内容() {
        AssistantElicitationBridge bridge = mock(AssistantElicitationBridge.class);
        AssistantElicitationController controller = new AssistantElicitationController(bridge);
        when(bridge.answer(eq(LOGIN_TENANT), eq(USER), eq(PARENT), eq("el-1"), eq("accept"), any()))
            .thenReturn(null);
        AssistantElicitationController.ElicitAnswerBody body = body(PARENT);
        body.setContent(Map.<String, Object>of("answer", "yes"));
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn(LOGIN_TENANT);
            login.when(LoginHelper::getUserId).thenReturn(USER);
            tenant.when(TenantHelper::getTenantId).thenReturn(DYNAMIC_TENANT);

            assertThat(controller.answer(body).getCode()).isEqualTo(200);
        }
        verify(bridge).answer(eq(LOGIN_TENANT), eq(USER), eq(PARENT), eq("el-1"), eq("accept"),
            eq(Map.<String, Object>of("answer", "yes")));
    }
}
