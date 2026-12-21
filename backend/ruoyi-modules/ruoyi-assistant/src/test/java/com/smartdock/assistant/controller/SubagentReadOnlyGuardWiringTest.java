package com.smartdock.assistant.controller;

import com.smartdock.assistant.domain.bo.FolderCreateBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileDeleteBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileMkdirBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileMoveBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileRenameBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileRestoreBo;
import com.smartdock.assistant.domain.bo.WorkspaceFileTrashRestoreBo;
import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.engine.core.AssistantAskUserBridge;
import com.smartdock.assistant.engine.core.AssistantElicitationBridge;
import com.smartdock.assistant.engine.core.AssistantInstanceContext;
import com.smartdock.assistant.engine.core.AssistantPlanSignal;
import com.smartdock.assistant.engine.persist.AssistantRunRecorder;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantActionService;
import com.smartdock.assistant.service.AssistantAttachmentService;
import com.smartdock.assistant.service.AssistantConversionService;
import com.smartdock.assistant.service.AssistantFolderService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.ConversationDraftService;
import com.smartdock.assistant.service.ConversationFolderTaskService;
import com.smartdock.assistant.service.ConversationMetaService;
import com.smartdock.assistant.service.ConversationResumeService;
import com.smartdock.assistant.service.PersonalDataCleanupService;
import com.smartdock.assistant.service.PurgeService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.service.WorkspaceFileService;
import com.smartdock.assistant.support.ActiveScopeResolver;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 子会话只读守卫接线（20261218 子智能体 + 联网搜索，WP-G）。
 *
 * <p>现有写/停止/确认/执行入口被传入子会话 threadId（{@code <parent>#sub:<runId>}）必须 403，
 * 且拒绝发生在任何业务写入/查询之前；父 thread 照常放行。另用源码断言逐端点钉住守卫调用，
 * 防止以后新增或重构端点时漏加。读端点不得调用守卫。</p>
 */
@Tag("local")
class SubagentReadOnlyGuardWiringTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String PARENT = "thread-parent";
    private static final String SUB = PARENT + "#sub:run-1";

    private static ActiveScopeResolver.Context ctx() {
        return new ActiveScopeResolver.Context(ActiveScopeResolver.Scope.TENANT, TENANT, USER, false, false);
    }

    private static void assertForbidden(String what, Runnable call) {
        assertThatThrownBy(call::run)
            .as(what + " 对子会话 thread 必须 403，不能静默成功")
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                ServiceException se = (ServiceException) e;
                assertThat(se.getCode()).as(what + " 错误码").isEqualTo(403);
                assertThat(se.getMessage()).isEqualTo("子会话只读，请在父会话操作");
            });
    }

    private static AssistantConversationController conversationController(
        ActiveScopeResolver scopeResolver, ThreadSessionManager tsm, AssistantRunMapper runMapper,
        AssistantAskUserBridge askBridge, RunLedgerService ledger, ConversationResumeService resume,
        ConversationQueryService query, AssistantPlanSignal planSignal) {
        return new AssistantConversationController(
            tsm,
            mock(PurgeService.class),
            ledger,
            mock(AssistantActionService.class),
            mock(ObjectProvider.class),
            mock(AssistantRunRecorder.class),
            runMapper,
            askBridge,
            planSignal,
            mock(AssistantInstanceContext.class),
            mock(AssistantDailyQuota.class),
            mock(AssistantUserQuotaService.class),
            resume,
            query,
            mock(ConversationMetaService.class),
            scopeResolver,
            mock(PersonalDataCleanupService.class),
            mock(AssistantFolderService.class));
    }

    // ===== conversation 写 / 停止 / 计划 =====

    @Test
    void stopOnSubagentThreadIs403NotSilentOk() {
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(ctx());
        ThreadSessionManager tsm = mock(ThreadSessionManager.class);
        AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
        AssistantAskUserBridge askBridge = mock(AssistantAskUserBridge.class);
        RunLedgerService ledger = mock(RunLedgerService.class);
        AssistantConversationController c = conversationController(scopeResolver, tsm, runMapper,
            askBridge, ledger, mock(ConversationResumeService.class),
            mock(ConversationQueryService.class), mock(AssistantPlanSignal.class));

        assertForbidden("conversation/stop", () -> c.stop(SUB, null));

        verifyNoInteractions(runMapper, tsm, askBridge, ledger);
    }

    @Test
    void attachOnSubagentThreadIs403BeforeResumePreparation() {
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(ctx());
        ConversationResumeService resume = mock(ConversationResumeService.class);
        AssistantConversationController c = conversationController(scopeResolver,
            mock(ThreadSessionManager.class), mock(AssistantRunMapper.class), mock(AssistantAskUserBridge.class),
            mock(RunLedgerService.class), resume, mock(ConversationQueryService.class),
            mock(AssistantPlanSignal.class));

        assertForbidden("conversation/attach", () -> c.attach(SUB));

        verifyNoInteractions(resume);
    }

    @Test
    void cancelPlanOnSubagentThreadIs403BeforeConversationLookup() {
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(ctx());
        ConversationQueryService query = mock(ConversationQueryService.class);
        AssistantPlanSignal planSignal = mock(AssistantPlanSignal.class);
        AssistantConversationController c = conversationController(scopeResolver,
            mock(ThreadSessionManager.class), mock(AssistantRunMapper.class), mock(AssistantAskUserBridge.class),
            mock(RunLedgerService.class), mock(ConversationResumeService.class), query, planSignal);

        assertForbidden("plan/cancel", () -> c.cancelPlan(SUB, "plan-1"));

        verifyNoInteractions(query, planSignal);
    }

    // ===== ask_user / elicitation =====

    @Test
    void askUserEndpointsRejectSubagentThread() {
        AssistantAskUserBridge bridge = mock(AssistantAskUserBridge.class);
        AssistantAskUserController controller = new AssistantAskUserController(bridge);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn(TENANT);
            login.when(LoginHelper::getUserId).thenReturn(USER);

            AssistantAskUserController.AskAnswerBody answer = new AssistantAskUserController.AskAnswerBody();
            answer.setId("card-1");
            answer.setThreadId(SUB);
            assertForbidden("ask/answer", () -> controller.answer(answer));

            AssistantAskUserController.AskSnoozeBody snooze = new AssistantAskUserController.AskSnoozeBody();
            snooze.setId("card-1");
            snooze.setThreadId(SUB);
            assertForbidden("ask/snooze", () -> controller.snooze(snooze));

            assertForbidden("ask/pending", () -> controller.pending(SUB));
        }
        verifyNoInteractions(bridge);
    }

    @Test
    void elicitationAnswerRejectsSubagentThread() {
        AssistantElicitationBridge bridge = mock(AssistantElicitationBridge.class);
        AssistantElicitationController controller = new AssistantElicitationController(bridge);
        AssistantElicitationController.ElicitAnswerBody body = new AssistantElicitationController.ElicitAnswerBody();
        body.setId("el-1");
        body.setAction("accept");
        body.setThreadId(SUB);
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn(TENANT);
            login.when(LoginHelper::getUserId).thenReturn(USER);

            assertForbidden("elicitation/answer", () -> controller.answer(body));
        }
        verifyNoInteractions(bridge);
    }

    // ===== workspace 文件写端点 =====

    private static AssistantWorkspaceFileController workspaceController(WorkspaceFileService service) {
        return new AssistantWorkspaceFileController(service) {
            @Override
            protected String tenantId() {
                return TENANT;
            }

            @Override
            protected Long userId() {
                return USER;
            }
        };
    }

    @Test
    void workspaceWriteEndpointsRejectSubagentThread() throws Exception {
        WorkspaceFileService service = mock(WorkspaceFileService.class);
        AssistantWorkspaceFileController c = workspaceController(service);

        WorkspaceFileRestoreBo restore = new WorkspaceFileRestoreBo();
        restore.setThreadId(SUB);
        restore.setPath("a.md");
        restore.setVersion("1");
        assertForbidden("workspace/restore", () -> c.restore(restore));

        MockMultipartFile file = new MockMultipartFile("file", "a.txt", "text/plain", new byte[]{1});
        assertThatThrownBy(() -> c.upload(SUB, file))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));

        WorkspaceFileMkdirBo mkdir = new WorkspaceFileMkdirBo();
        mkdir.setThreadId(SUB);
        mkdir.setPath("dir");
        assertForbidden("workspace/mkdir", () -> c.mkdir(mkdir));

        WorkspaceFileRenameBo rename = new WorkspaceFileRenameBo();
        rename.setThreadId(SUB);
        rename.setPath("a.md");
        rename.setNewName("b.md");
        assertForbidden("workspace/rename", () -> c.rename(rename));

        WorkspaceFileMoveBo move = new WorkspaceFileMoveBo();
        move.setThreadId(SUB);
        move.setPath("a.md");
        move.setTargetDir("");
        assertForbidden("workspace/move", () -> c.move(move));

        WorkspaceFileDeleteBo delete = new WorkspaceFileDeleteBo();
        delete.setThreadId(SUB);
        delete.setPath("a.md");
        assertForbidden("workspace/delete", () -> c.delete(delete));

        WorkspaceFileTrashRestoreBo restoreTrash = new WorkspaceFileTrashRestoreBo();
        restoreTrash.setThreadId(SUB);
        restoreTrash.setTrashId("trash-1");
        assertForbidden("workspace/trash/restore", () -> c.restoreTrash(restoreTrash));

        verifyNoInteractions(service);
    }

    // ===== action revoke =====

    @Test
    void actionRevokeRejectsSubagentAction() {
        AssistantActionService actionService = mock(AssistantActionService.class);
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(ctx());
        AssistantActionController c = new AssistantActionController(actionService, scopeResolver);
        AssistantAction row = new AssistantAction();
        row.setId(101L);
        row.setThreadId(SUB);
        when(actionService.findOwnedAction(TENANT, USER, 101L)).thenReturn(row);
        AssistantActionController.RevokeBody body = new AssistantActionController.RevokeBody();
        body.setId("101");

        assertForbidden("action/revoke", () -> c.revoke(body));

        verify(actionService, never()).revoke(anyString(), anyLong(), anyLong());
    }

    @Test
    void actionRevokeStillAllowsParentThreadAction() {
        AssistantActionService actionService = mock(AssistantActionService.class);
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(ctx());
        AssistantActionController c = new AssistantActionController(actionService, scopeResolver);
        AssistantAction row = new AssistantAction();
        row.setId(102L);
        row.setThreadId(PARENT);
        when(actionService.findOwnedAction(TENANT, USER, 102L)).thenReturn(row);
        when(actionService.revoke(TENANT, USER, 102L)).thenReturn("已撤回");
        AssistantActionController.RevokeBody body = new AssistantActionController.RevokeBody();
        body.setId("102");

        var result = c.revoke(body);

        assertThat(result.getCode()).isEqualTo(200);
        assertThat(result.getMsg()).isEqualTo("已撤回");
        verify(actionService).revoke(TENANT, USER, 102L);
    }

    // ===== 会话草稿 / 文件夹任务 / 附件登记 =====

    @Test
    void draftAndFolderTaskRejectSubagentThread() {
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(ctx());
        ConversationDraftService draftService = mock(ConversationDraftService.class);
        AssistantConversationDraftController draft = new AssistantConversationDraftController(draftService, scopeResolver);
        Map<String, Object> body = new HashMap<>();
        body.put("threadId", SUB);

        assertForbidden("conversation/draft", () -> draft.draft(body, null));
        verifyNoInteractions(draftService);

        ConversationFolderTaskService folderService = mock(ConversationFolderTaskService.class);
        AssistantConversationFolderTaskController folder =
            new AssistantConversationFolderTaskController(folderService, scopeResolver);
        FolderCreateBo folderBody = new FolderCreateBo();
        folderBody.setThreadId(SUB);
        folderBody.setName("folder-task");
        assertForbidden("conversation/folder-task", () -> folder.create(folderBody, null));
        verifyNoInteractions(folderService);
    }

    @Test
    void attachmentRegisterRejectsSubagentThread() {
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(ctx());
        AssistantAttachmentService attachmentService = mock(AssistantAttachmentService.class);
        AssistantAttachmentController c = new AssistantAttachmentController(attachmentService, scopeResolver);
        AssistantAttachmentController.RegisterBo bo = new AssistantAttachmentController.RegisterBo();
        bo.setOssId(1L);
        bo.setThreadId(SUB);

        assertForbidden("attachment/register", () -> c.register(bo));

        verifyNoInteractions(attachmentService);
    }

    // ===== 文档转换下单 =====

    @Test
    void conversionSubmitRejectsSubagentThread() {
        AssistantConversionService service = mock(AssistantConversionService.class);
        AssistantConversionController c = new AssistantConversionController(service);
        AssistantConversionController.SubmitBo bo =
            new AssistantConversionController.SubmitBo(SUB, "report.docx", "pdf");
        try (MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class);
             MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class)) {
            tenant.when(TenantHelper::getTenantId).thenReturn(TENANT);
            login.when(LoginHelper::getUserId).thenReturn(USER);

            assertForbidden("conversion/submit", () -> c.submit(bo));
        }
        verifyNoInteractions(service);
    }

    // ===== 源码断言：逐端点钉住守卫调用 / 读端点不误伤 =====

    @Test
    void keyWriteEndpointsCallGuardInSource() throws Exception {
        Map<String, List<String>> endpoints = Map.of(
            "AssistantConversationController", List.of("attach", "stop", "cancelPlan"),
            "AssistantAskUserController", List.of("answer", "pending", "snooze"),
            "AssistantElicitationController", List.of("answer"),
            "AssistantWorkspaceFileController",
            List.of("restore", "upload", "mkdir", "rename", "move", "delete", "restoreTrash"),
            "AssistantActionController", List.of("revoke"),
            "AssistantConversationDraftController", List.of("draft"),
            "AssistantConversationFolderTaskController", List.of("create"),
            "AssistantAttachmentController", List.of("register"),
            "AssistantConversionController", List.of("submit"));
        for (Map.Entry<String, List<String>> entry : endpoints.entrySet()) {
            String src = controllerSource(entry.getKey());
            for (String method : entry.getValue()) {
                assertThat(methodBody(src, method))
                    .as(entry.getKey() + "." + method + " 必须调用子会话只读守卫")
                    .contains("SubagentReadOnlyGuard.");
            }
        }
    }

    @Test
    void readEndpointsDoNotCallGuardInSource() throws Exception {
        Map<String, List<String>> reads = Map.of(
            "AssistantWorkspaceFileController", List.of("list", "content", "versions", "download", "docInfo", "trash"),
            "AssistantConversationController",
            List.of("conversations", "byThread", "messages", "todo", "followups", "planState", "actions"));
        for (Map.Entry<String, List<String>> entry : reads.entrySet()) {
            String src = controllerSource(entry.getKey());
            for (String method : entry.getValue()) {
                assertThat(methodBody(src, method))
                    .as(entry.getKey() + "." + method + " 是读端点，不应调用只读守卫")
                    .doesNotContain("SubagentReadOnlyGuard.");
            }
        }
    }

    private static String controllerSource(String simpleName) throws Exception {
        String rel = "src/main/java/com/smartdock/assistant/controller/" + simpleName + ".java";
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            for (Path base : List.of(p.resolve(rel),
                p.resolve("ruoyi-modules/ruoyi-assistant").resolve(rel),
                p.resolve("backend/ruoyi-modules/ruoyi-assistant").resolve(rel))) {
                if (Files.isRegularFile(base)) {
                    return Files.readString(base, StandardCharsets.UTF_8);
                }
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到控制器源码：" + simpleName);
    }

    private static String methodBody(String src, String methodName) {
        Matcher m = Pattern.compile("(?:public|protected)\\s+[^;{=()]*?\\b" + methodName + "\\s*\\(")
            .matcher(src);
        if (!m.find()) {
            throw new AssertionError("找不到方法：" + methodName);
        }
        int brace = src.indexOf('{', m.end());
        if (brace < 0) {
            throw new AssertionError("找不到方法体：" + methodName);
        }
        int depth = 0;
        for (int i = brace; i < src.length(); i++) {
            char ch = src.charAt(i);
            if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) {
                    return src.substring(brace, i + 1);
                }
            }
        }
        throw new AssertionError("方法体未闭合：" + methodName);
    }
}
