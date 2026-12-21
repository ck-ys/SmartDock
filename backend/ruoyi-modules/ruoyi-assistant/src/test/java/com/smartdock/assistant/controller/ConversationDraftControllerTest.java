package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.service.ConversationDraftService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import org.dromara.common.core.domain.R;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q13 草稿端点：POST /assistant/conversation/draft，body.threadId 优先，缺省回退 X-Thread-Id。
 */
@Tag("local")
class ConversationDraftControllerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final ConversationDraftService draftService = mock(ConversationDraftService.class);
    private final ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
    private final AssistantConversationDraftController controller =
        new AssistantConversationDraftController(draftService, scopeResolver);

    private static AssistantConversation draft() {
        AssistantConversation c = new AssistantConversation();
        c.setId(11L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId("th-1");
        c.setStatus("ACTIVE");
        c.setIsDraft("1");
        return c;
    }

    private void scope() {
        when(scopeResolver.resolve()).thenReturn(
            new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.PERSONAL, TENANT, USER, false, false));
    }

    @Test
    void body里的threadId优先于请求头() {
        scope();
        AssistantConversation expected = draft();
        when(draftService.ensureDraft(TENANT, USER, "body-th", null)).thenReturn(expected);

        R<AssistantConversation> r = controller.draft(Map.of("threadId", "body-th"), "header-th");

        assertThat(r.getCode()).isEqualTo(200);
        assertThat(r.getData()).isSameAs(expected);
        verify(draftService).ensureDraft(TENANT, USER, "body-th", null);
    }

    @Test
    void body为空或threadId空白_回退X_Thread_Id请求头() {
        scope();
        AssistantConversation expected = draft();
        when(draftService.ensureDraft(TENANT, USER, "header-th", null)).thenReturn(expected);

        assertThat(controller.draft(null, "header-th").getData()).isSameAs(expected);
        assertThat(controller.draft(Map.of(), "header-th").getData()).isSameAs(expected);
        assertThat(controller.draft(Map.of("threadId", "   "), "header-th").getData()).isSameAs(expected);
        verify(draftService, org.mockito.Mockito.times(3)).ensureDraft(TENANT, USER, "header-th", null);
    }

    @Test
    void 两处都缺_交给服务层按400处理() {
        scope();
        when(draftService.ensureDraft(TENANT, USER, null, null))
            .thenThrow(new org.dromara.common.core.exception.ServiceException("缺少会话标识", 400));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.draft(null, null))
            .isInstanceOf(org.dromara.common.core.exception.ServiceException.class)
            .satisfies(e -> {
                org.assertj.core.api.Assertions.assertThat(
                    ((org.dromara.common.core.exception.ServiceException) e).getCode()).isEqualTo(400);
                org.assertj.core.api.Assertions.assertThat(e.getMessage()).isEqualTo("缺少会话标识");
            });
        verify(draftService).ensureDraft(TENANT, USER, null, null);
    }

    @Test
    void 端点契约_路径权限与参数注解() throws Exception {
        RequestMapping rm = AssistantConversationDraftController.class.getAnnotation(RequestMapping.class);
        assertThat(rm.value()).containsExactly("/assistant/conversation");

        Method m = AssistantConversationDraftController.class.getMethod("draft", Map.class, String.class);
        assertThat(m.getAnnotation(PostMapping.class).value()).containsExactly("/draft");
        SaCheckPermission perm = m.getAnnotation(SaCheckPermission.class);
        assertThat(perm).isNotNull();
        assertThat(perm.value()).containsExactly("smartdock:assistant:use");

        var params = m.getParameters();
        RequestBody body = params[0].getAnnotation(RequestBody.class);
        assertThat(body).isNotNull();
        assertThat(body.required()).isFalse();
        RequestHeader header = params[1].getAnnotation(RequestHeader.class);
        assertThat(header).isNotNull();
        assertThat(header.value()).isEqualTo("X-Thread-Id");
        assertThat(header.required()).isFalse();
    }
}
