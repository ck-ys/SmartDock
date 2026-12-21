package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.assistant.domain.bo.FolderCreateBo;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.service.ConversationFolderTaskService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import org.dromara.common.core.domain.R;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 图标接线板 Q1补-1 文件夹任务端点：POST /assistant/conversation/folder-task，
 * 权限串 smartdock:assistant:use；body.threadId 优先、缺省回退 X-Thread-Id；name 透传。
 */
@Tag("local")
class ConversationFolderTaskControllerTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final ConversationFolderTaskService service = mock(ConversationFolderTaskService.class);
    private final ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
    private final AssistantConversationFolderTaskController controller =
        new AssistantConversationFolderTaskController(service, scopeResolver);

    private static AssistantConversation task() {
        AssistantConversation c = new AssistantConversation();
        c.setId(21L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId("th-f");
        c.setTitle("2026Q4 资料");
        c.setStatus("ACTIVE");
        c.setIsDraft("0");
        c.setFolderTask("1");
        return c;
    }

    private void scope() {
        when(scopeResolver.resolve()).thenReturn(
            new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.PERSONAL, TENANT, USER, false, false));
    }

    @Test
    void 路由与权限串符合约定() throws Exception {
        Method m = AssistantConversationFolderTaskController.class.getMethod("create",
            FolderCreateBo.class, String.class);
        assertThat(m.getAnnotation(PostMapping.class).value()).containsExactly("/folder-task");
        assertThat(m.getAnnotation(SaCheckPermission.class).value()).containsExactly("smartdock:assistant:use");
        assertThat(AssistantConversationFolderTaskController.class.getAnnotation(RequestMapping.class).value())
            .containsExactly("/assistant/conversation");
    }

    @Test
    void body里的threadId与name透传给服务() {
        scope();
        AssistantConversation expected = task();
        when(service.create(TENANT, USER, "body-th", "资料")).thenReturn(expected);

        FolderCreateBo body = new FolderCreateBo();
        body.setThreadId("body-th");
        body.setName("资料");
        R<AssistantConversation> r = controller.create(body, "header-th");

        assertThat(r.getCode()).isEqualTo(200);
        assertThat(r.getData()).isSameAs(expected);
        verify(service).create(TENANT, USER, "body-th", "资料");
    }

    @Test
    void body缺threadId_回退请求头_threadId() {
        scope();
        AssistantConversation expected = task();
        when(service.create(TENANT, USER, "header-th", "资料")).thenReturn(expected);
        when(service.create(TENANT, USER, "header-th", null)).thenReturn(expected);

        FolderCreateBo nameOnly = new FolderCreateBo();
        nameOnly.setName("资料");
        assertThat(controller.create(nameOnly, "header-th").getData()).isSameAs(expected);
        assertThat(controller.create(null, "header-th").getData()).isSameAs(expected);
        verify(service).create(TENANT, USER, "header-th", "资料");
        verify(service).create(TENANT, USER, "header-th", null);
    }
}
