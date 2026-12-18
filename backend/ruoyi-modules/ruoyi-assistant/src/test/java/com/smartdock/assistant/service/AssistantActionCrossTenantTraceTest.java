package com.smartdock.assistant.service;

import com.smartdock.assistant.controller.AssistantActionController;
import com.smartdock.assistant.domain.model.AssistantAction;
import com.smartdock.assistant.domain.model.AssistantActionLogVo;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.engine.core.AssistantActionLedgerHook;
import com.smartdock.assistant.engine.core.AssistantEventEnricher;
import com.smartdock.assistant.engine.core.ProviderToolRegistry;
import com.smartdock.assistant.mapper.AssistantActionMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.support.ActiveScopeResolver;
import com.smartdock.assistant.support.PlatformAdminResolver;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.strategy.AguiStreamContext;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.event.UserConfirmResultEvent;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.permission.PermissionRule;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.vo.SysUserVo;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q22-1⑤：平台管理员跨租户写操作留痕（助手动作账本 / 写操作审计链路）。
 *
 * <p>写路径必须把 row.tenantId 落目标租户，同时记录真实操作人、登录租户、目标租户和平台管理员标记；
 * 审计查询必须返回前端约定的 operatorName / loginTenantId / loginTenantName / targetTenantId /
 * targetTenantName / platformAdmin 字段。不连数据库，纯行为 + 注解契约测试。</p>
 */
@Tag("local")
class AssistantActionCrossTenantTraceTest {

    private final AssistantActionMapper mapper = mock(AssistantActionMapper.class);
    private final AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
    private final AssistantMemoryService memoryService = mock(AssistantMemoryService.class);
    private final ProviderToolRegistry providerRegistry = mock(ProviderToolRegistry.class);
    private final WorkspaceFileService workspaceFileService = mock(WorkspaceFileService.class);
    private final AssistantActionService service =
        new AssistantActionService(mapper, runMapper, memoryService, providerRegistry, workspaceFileService);

    @Test
    void openExecutionWithCrossTenantTraceStoresRealOperatorLoginAndTargetTenant() {
        AtomicReference<AssistantAction> inserted = new AtomicReference<>();
        when(mapper.insertIgnoreKey(any(AssistantAction.class))).thenAnswer(inv -> {
            inserted.set(inv.getArgument(0));
            return 1;
        });
        when(mapper.selectByKey("key-cross")).thenAnswer(inv -> inserted.get());

        AssistantActionService.Trace trace = AssistantActionService.Trace.of(
            "000000", "t-b", " 平台管理员甲 ", true);
        AssistantActionService.OpenResult result = service.openExecution(
            "t-b", 7L, "run-1", "th-1", "save_memory", "{}", "key-cross", "confirm", trace);

        assertThat(result.created()).isTrue();
        AssistantAction row = inserted.get();
        assertThat(row).isNotNull();
        assertThat(row.getTenantId()).isEqualTo("t-b");
        assertThat(row.getTargetTenantId()).isEqualTo("t-b");
        assertThat(row.getLoginTenantId()).isEqualTo("000000");
        assertThat(row.getOperatorName()).isEqualTo("平台管理员甲");
        assertThat(row.getPlatformAdmin()).isEqualTo("1");
    }

    @Test
    void legacyOpenExecutionDefaultsToCurrentTenantWithoutPlatformAdminFlag() {
        when(mapper.insertIgnoreKey(any(AssistantAction.class))).thenReturn(1);
        when(mapper.selectByKey(anyString())).thenAnswer(inv -> {
            AssistantAction row = new AssistantAction();
            row.setTenantId("t-a");
            row.setUserId(7L);
            return row;
        });
        ArgumentCaptor<AssistantAction> captor = ArgumentCaptor.forClass(AssistantAction.class);
        service.openExecution("t-a", 7L, "run-2", "th-2", "save_memory", "{}", "key-a", "confirm");

        verify(mapper).insertIgnoreKey(captor.capture());
        AssistantAction row = captor.getValue();
        assertThat(row.getTenantId()).isEqualTo("t-a");
        assertThat(row.getTargetTenantId()).isEqualTo("t-a");
        assertThat(row.getLoginTenantId()).isEqualTo("t-a");
        assertThat(row.getPlatformAdmin()).isEqualTo("0");
    }

    @Test
    void traceNormalizesBlankTargetAndOperatorName() {
        AssistantActionService.Trace blankTarget =
            AssistantActionService.Trace.of("000000", " ", "  ", true);
        assertThat(blankTarget.loginTenantId()).isEqualTo("000000");
        assertThat(blankTarget.targetTenantId()).isEqualTo("000000");
        assertThat(blankTarget.operatorName()).isNull();
        assertThat(blankTarget.platformAdmin()).isTrue();

        AssistantActionService.Trace same = AssistantActionService.Trace.sameTenant("t-a", "成员甲");
        assertThat(same.loginTenantId()).isEqualTo("t-a");
        assertThat(same.targetTenantId()).isEqualTo("t-a");
        assertThat(same.platformAdmin()).isFalse();
    }

    @Test
    void recordRejectedStoresTargetTenantAndTraceWhenProvided() {
        when(mapper.insertRejected(any(AssistantAction.class))).thenReturn(1);
        service.recordRejected("t-b", 7L, "run-3", "th-3", "act_remind", "call-1", "用户拒绝",
            AssistantActionService.Trace.of("000000", "t-b", "平台管理员甲", true));
        ArgumentCaptor<AssistantAction> captor = ArgumentCaptor.forClass(AssistantAction.class);
        verify(mapper).insertRejected(captor.capture());
        AssistantAction row = captor.getValue();
        assertThat(row.getTenantId()).isEqualTo("t-b");
        assertThat(row.getTargetTenantId()).isEqualTo("t-b");
        assertThat(row.getLoginTenantId()).isEqualTo("000000");
        assertThat(row.getOperatorName()).isEqualTo("平台管理员甲");
        assertThat(row.getPlatformAdmin()).isEqualTo("1");
        assertThat(row.getIdempotencyKey()).startsWith("assistant:t-b:run-3:rej:");
    }

    @Test
    void mapperInsertAndAuditSelectPersistAndReturnTraceColumns() throws Exception {
        String insert = Arrays.toString(AssistantActionMapper.class
            .getMethod("insertIgnoreKey", AssistantAction.class).getAnnotation(Insert.class).value());
        assertThat(insert).contains("operator_name", "login_tenant_id", "target_tenant_id", "platform_admin");

        String audit = Arrays.toString(AssistantActionMapper.class
            .getMethod("selectAuditPage", String.class, int.class, int.class, String.class, String.class,
                String.class, String.class, String.class).getAnnotation(Select.class).value());
        assertThat(audit).contains(
            "operator_name", "login_tenant_id", "login_tenant_name", "target_tenant_id",
            "target_tenant_name", "platform_admin", "sys_tenant");
        assertThat(audit).contains("a.tenant_id = #{tenantId}");
    }

    @Test
    void auditVoCarriesFrontendCrossTenantFields() throws Exception {
        String[] names = {"operatorName", "loginTenantId", "loginTenantName",
            "targetTenantId", "targetTenantName", "platformAdmin"};
        for (String name : names) {
            Field f = AssistantActionLogVo.class.getDeclaredField(name);
            assertThat(f.getType()).isIn(String.class, Boolean.class);
        }
    }

    @Test
    void ledgerHookPassesTargetTenantAndTraceIntoActionService() {
        AssistantActionService mockService = mock(AssistantActionService.class);
        AssistantAction row = new AssistantAction();
        row.setId(101L);
        when(mockService.openExecution(eq("t-b"), eq(7L), anyString(), eq("th-1"), eq("save_memory"),
            eq("{}"), anyString(), anyString(), any(AssistantActionService.Trace.class)))
            .thenReturn(new AssistantActionService.OpenResult(row, true));
        AssistantActionLedgerHook hook = new AssistantActionLedgerHook(
            mockService, "t-b", 7L, "th-1",
            new ProviderToolRegistry.AuditScope(Set.of(), Set.of()),
            AssistantActionService.Trace.of("000000", "t-b", "平台管理员甲", true));

        assertThat(hook.open("save_memory", "{}")).isEqualTo(101L);

        ArgumentCaptor<AssistantActionService.Trace> traceCaptor =
            ArgumentCaptor.forClass(AssistantActionService.Trace.class);
        verify(mockService).openExecution(eq("t-b"), eq(7L), anyString(), eq("th-1"), eq("save_memory"),
            eq("{}"), anyString(), anyString(), traceCaptor.capture());
        assertThat(traceCaptor.getValue().loginTenantId()).isEqualTo("000000");
        assertThat(traceCaptor.getValue().targetTenantId()).isEqualTo("t-b");
        assertThat(traceCaptor.getValue().operatorName()).isEqualTo("平台管理员甲");
        assertThat(traceCaptor.getValue().platformAdmin()).isTrue();
    }

    @Test
    void exportCsvMarksPlatformAdminWithRealOperatorName() {
        AssistantActionLogVo row = new AssistantActionLogVo();
        row.setToolName("save_memory");
        row.setStatus("DONE");
        row.setOperatorName("管理员甲");
        row.setUserName("管理员甲");
        row.setPlatformAdmin(true);
        row.setReleaseMode("confirm");
        when(mapper.selectAuditPage(anyString(), anyInt(), anyInt(), any(), any(),
            any(), any(), any())).thenReturn(java.util.List.of(row));

        String csv = new String(service.exportAuditCsv("t-b", null, null, null, null, null),
            StandardCharsets.UTF_8);
        assertThat(csv).contains("平台管理员（管理员甲）");
        assertThat(csv).contains("时间,成员,工具,放行方式,状态,结果摘要");
    }

    @Test
    void controllerUsesActiveScopeTenantAndUserForAllActionEndpoints() throws Exception {
        AssistantActionService actionService = mock(AssistantActionService.class);
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenReturn(new ActiveScopeResolver.Context(
            ActiveScopeResolver.Scope.TENANT, "t-b", 7L, true, true));
        when(actionService.listLogForTenant(anyString(), anyInt(), anyInt(), any(), any(), any(), any()))
            .thenReturn(java.util.List.of());
        when(actionService.countLogForTenant(anyString(), any(), any(), any(), any())).thenReturn(0L);
        when(actionService.listAuditForTenant(anyString(), anyInt(), anyInt(), any(), any(),
            any(), any(), any())).thenReturn(java.util.List.of());
        when(actionService.countAuditForTenant(anyString(), any(), any(), any(), any(), any())).thenReturn(0L);
        when(actionService.exportAuditCsv(anyString(), any(), any(), any(), any(), any()))
            .thenReturn(new byte[]{1});
        when(actionService.revoke("t-b", 7L, 101L)).thenReturn("已撤回");

        AssistantActionController controller = new AssistantActionController(actionService, scopeResolver);
        LoginUser loginUser = mock(LoginUser.class);
        when(loginUser.getTenantId()).thenReturn("t-a");
        try (MockedStatic<LoginHelper> login = Mockito.mockStatic(LoginHelper.class);
             MockedStatic<TenantHelper> tenant = Mockito.mockStatic(TenantHelper.class)) {
            login.when(LoginHelper::getTenantId).thenReturn("t-a");
            login.when(LoginHelper::getUserId).thenReturn(7L);
            login.when(LoginHelper::getLoginUser).thenReturn(loginUser);
            tenant.when(TenantHelper::getTenantId).thenReturn("t-a");

            controller.list(1, 20, null, null, null, null);
            controller.auditPage(1, 20, null, null, null, null, null);
            HttpServletResponse response = mock(HttpServletResponse.class);
            ServletOutputStream out = mock(ServletOutputStream.class);
            when(response.getOutputStream()).thenReturn(out);
            controller.exportAudit(null, null, null, null, null, response);
            AssistantActionController.RevokeBody body = new AssistantActionController.RevokeBody();
            body.setId("101");
            org.dromara.common.core.domain.R<String> revoked = controller.revoke(body);
            assertThat(revoked.getCode()).isEqualTo(200);
            assertThat(revoked.getMsg()).isEqualTo("已撤回");
        }

        verify(actionService).listLogForTenant("t-b", 20, 0, null, null, null, null);
        verify(actionService).countLogForTenant("t-b", null, null, null, null);
        verify(actionService).listAuditForTenant("t-b", 20, 0, null, null, null, null, null);
        verify(actionService).countAuditForTenant("t-b", null, null, null, null, null);
        verify(actionService).exportAuditCsv("t-b", null, null, null, null, null);
        verify(actionService).revoke("t-b", 7L, 101L);
        verify(scopeResolver, times(4)).resolve();
    }

    @Test
    void controllerRejectsBeforeServiceWhenActiveScopeInvalid() {
        AssistantActionService actionService = mock(AssistantActionService.class);
        ActiveScopeResolver scopeResolver = mock(ActiveScopeResolver.class);
        when(scopeResolver.resolve()).thenThrow(new ServiceException("scope invalid", 403));
        AssistantActionController controller = new AssistantActionController(actionService, scopeResolver);

        assertThatThrownBy(() -> controller.auditPage(1, 20, null, null, null, null, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verifyNoInteractions(actionService);
    }

    @Test
    void enricherRejectedToolCallCarriesCrossTenantTraceIntoAuditRow() {
        AssistantActionService actionService = mock(AssistantActionService.class);
        AssistantRun run = new AssistantRun();
        run.setTenantId("t-b");
        run.setUserId(7L);
        run.setRunId("run-rej");
        run.setThreadId("th-rej");
        when(actionService.findRun("run-rej")).thenReturn(run);

        SysUserVo operator = new SysUserVo();
        operator.setTenantId("000000");
        operator.setNickName("平台管理员甲");
        operator.setUserName("platform-admin");
        ISysUserService userLookup = mock(ISysUserService.class);
        when(userLookup.selectUserById(7L)).thenReturn(operator);
        PlatformAdminResolver platformAdmin = mock(PlatformAdminResolver.class);
        when(platformAdmin.isPlatformAdmin(7L)).thenReturn(true);

        AssistantEventEnricher enricher = new AssistantEventEnricher(
            null, null, null, null, null, actionService, null, null, null, null, null,
            userLookup, platformAdmin);
        ToolUseBlock toolCall = new ToolUseBlock("call-rej", "act_remind", Map.of());
        UserConfirmResultEvent event = new UserConfirmResultEvent("reply-1",
            List.of(new ConfirmResult(false, toolCall, List.<PermissionRule>of(), "用户拒绝")));
        AguiStreamContext context = new AguiStreamContext("th-rej", "run-rej",
            AguiAdapterConfig.builder().build());

        enricher.enrich(event, new ArrayList<>(), context);

        ArgumentCaptor<AssistantActionService.Trace> traceCaptor =
            ArgumentCaptor.forClass(AssistantActionService.Trace.class);
        verify(actionService).recordRejected(
            eq("t-b"), eq(7L), eq("run-rej"), eq("th-rej"),
            eq("act_remind"), eq("call-rej"), eq("用户拒绝"), traceCaptor.capture());
        AssistantActionService.Trace trace = traceCaptor.getValue();
        assertThat(trace).isNotNull();
        assertThat(trace.loginTenantId()).isEqualTo("000000");
        assertThat(trace.targetTenantId()).isEqualTo("t-b");
        assertThat(trace.operatorName()).isEqualTo("平台管理员甲");
        assertThat(trace.platformAdmin()).isTrue();
    }

    @Test
    void enricherRejectedToolCallStillRecordsLegacyRowWhenOperatorLookupFails() {
        AssistantActionService actionService = mock(AssistantActionService.class);
        AssistantRun run = new AssistantRun();
        run.setTenantId("t-b");
        run.setUserId(7L);
        run.setRunId("run-rej-miss");
        run.setThreadId("th-rej");
        when(actionService.findRun("run-rej-miss")).thenReturn(run);

        ISysUserService userLookup = mock(ISysUserService.class);
        when(userLookup.selectUserById(7L)).thenThrow(new RuntimeException("db down"));
        AssistantEventEnricher enricher = new AssistantEventEnricher(
            null, null, null, null, null, actionService, null, null, null, null, null,
            userLookup, mock(PlatformAdminResolver.class));
        ToolUseBlock toolCall = new ToolUseBlock("call-miss", "act_remind", Map.of());
        UserConfirmResultEvent event = new UserConfirmResultEvent("reply-2",
            List.of(new ConfirmResult(false, toolCall, List.<PermissionRule>of(), "用户拒绝")));
        AguiStreamContext context = new AguiStreamContext("th-rej", "run-rej-miss",
            AguiAdapterConfig.builder().build());

        enricher.enrich(event, new ArrayList<>(), context);

        verify(actionService).recordRejected(
            eq("t-b"), eq(7L), eq("run-rej-miss"), eq("th-rej"),
            eq("act_remind"), eq("call-miss"), eq("用户拒绝"), isNull());
    }

    @Test
    void agentFactoryWiresTargetTenantAndTraceIntoActionLedgerHook() throws Exception {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(
                "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java");
            if (Files.isRegularFile(candidate)) {
                String src = Files.readString(candidate, StandardCharsets.UTF_8);
                assertThat(src).contains("fileTenantId, user.getUserId(), aguiThreadId, auditScope, actionTrace");
                assertThat(src).contains("Trace.of(user.getTenantId(), fileTenantId");
                assertThat(src).contains("isPlatformAdminUser(user)");
                return;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("AssistantAgentFactory source not found");
    }
}
