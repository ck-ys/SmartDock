package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.security.AssistantInputGuard;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.WorkspaceScope;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantFullAccessTicketService;
import com.smartdock.assistant.service.AssistantModelSettingService;
import com.smartdock.assistant.service.AssistantSkillUsageService;
import com.smartdock.assistant.service.AssistantTitleService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.service.IAiSearchService;
import com.smartdock.shared.module.domain.ModuleGate;
import io.agentscope.core.agui.model.AguiMessage;
import io.agentscope.core.agui.model.RunAgentInput;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import org.dromara.common.core.domain.model.LoginUser;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 身份桥与运行期 folderId 严格解析（契约 §3.9 / Q8 / P1-1）：forwardedProps.folderId 只认
 * 正 Long 数字串（拒 0 / 负数 / 前导 0 / 小数 / 溢出 / 布尔对象数组）；身份桥 Entry 携带并一次性消费
 * workspaceScope；persistUserSide 返回作用域、带 folderId 的 PG 故障 503 fail-closed、无 folderId
 * 旧降级保留；工厂优先消费桥内 scope 的源码守卫。
 */
@Tag("local")
class AssistantRuntimeFolderParseTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long FOLDER_ID = 88L;

    // ── parseFolderId 严格向量 ────────────────────────────────────────

    @Test
    void parseFolderId_null与空白为null() {
        assertThat(AssistantRuntimeContextResolver.parseFolderId(null)).isNull();
        assertThat(AssistantRuntimeContextResolver.parseFolderId("")).isNull();
        assertThat(AssistantRuntimeContextResolver.parseFolderId("   ")).isNull();
    }

    @Test
    void parseFolderId_合法正数与数字串() {
        assertThat(AssistantRuntimeContextResolver.parseFolderId("123")).isEqualTo(123L);
        assertThat(AssistantRuntimeContextResolver.parseFolderId(" 123 ")).isEqualTo(123L);
        assertThat(AssistantRuntimeContextResolver.parseFolderId(String.valueOf(Long.MAX_VALUE)))
            .isEqualTo(Long.MAX_VALUE);
        assertThat(AssistantRuntimeContextResolver.parseFolderId(Integer.valueOf(7))).isEqualTo(7L);
        assertThat(AssistantRuntimeContextResolver.parseFolderId(Long.valueOf(8L))).isEqualTo(8L);
        assertThat(AssistantRuntimeContextResolver.parseFolderId((byte) 3)).isEqualTo(3L);
        assertThat(AssistantRuntimeContextResolver.parseFolderId((short) 4)).isEqualTo(4L);
        assertThat(AssistantRuntimeContextResolver.parseFolderId(new java.math.BigDecimal("12.0"))).isEqualTo(12L);
    }

    @Test
    void parseFolderId_非法值一律400项目编号格式不正确() {
        List<Object> bad = List.of(
            "0", "-1", "01", "1.5", "+1", "1e3", "abc", "9223372036854775808",
            0, -1, 0L, -5L, 1.5d, 1.5f,
            new java.math.BigDecimal("1.5"), new java.math.BigDecimal("0"),
            true, List.of(1L), Map.of("id", 1L), new Object());
        for (Object raw : bad) {
            Throwable t = catchThrowable(() -> AssistantRuntimeContextResolver.parseFolderId(raw));
            assertThat(t).as("输入=" + raw).isInstanceOf(ServiceException.class);
            ServiceException e = (ServiceException) t;
            assertThat(e.getCode()).isEqualTo(400);
            assertThat(e.getMessage()).isEqualTo("项目编号格式不正确");
        }
    }

    // ── 身份桥 Entry.workspaceScope ──────────────────────────────────

    @Test
    void identityHolder_携带scope一次消费即清_无scope时为null() {
        LoginUser user = mock(LoginUser.class);
        WorkspaceScope scope = new WorkspaceScope("wk-proj", "th-1", FOLDER_ID, false, null);

        AssistantIdentityHolder.set(user, "th-1", "run-1", scope);
        AssistantIdentityHolder.Entry entry = AssistantIdentityHolder.consumeEntry();
        assertThat(entry.user()).isSameAs(user);
        assertThat(entry.aguiThreadId()).isEqualTo("th-1");
        assertThat(entry.runId()).isEqualTo("run-1");
        assertThat(entry.workspaceScope()).isSameAs(scope);
        AssistantIdentityHolder.Entry second = AssistantIdentityHolder.consumeEntry();
        assertThat(second.user()).isNull();
        assertThat(second.workspaceScope()).isNull();

        AssistantIdentityHolder.set(user, "th-1", "run-1");
        AssistantIdentityHolder.Entry noScope = AssistantIdentityHolder.consumeEntry();
        assertThat(noScope.user()).isSameAs(user);
        assertThat(noScope.workspaceScope()).isNull();
        assertThat(AssistantIdentityHolder.consumeEntry().user()).isNull();
    }

    @Test
    void identityHolder_消费后清除_跨线程残留按无身份处理() throws Exception {
        LoginUser user = mock(LoginUser.class);
        WorkspaceScope scope = new WorkspaceScope("wk-proj", "th-1", FOLDER_ID, false, null);
        AssistantIdentityHolder.set(user, "th-1", "run-1", scope);

        AtomicReference<AssistantIdentityHolder.Entry> other = new AtomicReference<>();
        Thread t = new Thread(() -> other.set(AssistantIdentityHolder.consumeEntry()));
        t.start();
        t.join();
        assertThat(other.get().user()).isNull();
        assertThat(other.get().workspaceScope()).isNull();
        // 其它线程消费不影响本线程自己的桥
        assertThat(AssistantIdentityHolder.consumeEntry().workspaceScope()).isSameAs(scope);
        assertThat(AssistantIdentityHolder.consumeEntry().user()).isNull();
    }

    @Test
    void identityHolder_残留超过30秒按无身份处理并清除() throws Exception {
        LoginUser user = mock(LoginUser.class);
        WorkspaceScope scope = new WorkspaceScope("wk-expired", "th-expired", FOLDER_ID, false, null);
        java.lang.reflect.Field holderField = AssistantIdentityHolder.class.getDeclaredField("HOLDER");
        holderField.setAccessible(true);
        @SuppressWarnings("unchecked")
        ThreadLocal<AssistantIdentityHolder.Entry> holder =
            (ThreadLocal<AssistantIdentityHolder.Entry>) holderField.get(null);
        holder.set(new AssistantIdentityHolder.Entry(user, "th-expired", "run-expired", scope,
            Thread.currentThread().getId(), System.nanoTime() - 31_000_000_000L));
        try {
            AssistantIdentityHolder.Entry entry = AssistantIdentityHolder.consumeEntry();
            assertThat(entry.user()).isNull();
            assertThat(entry.workspaceScope()).isNull();
            assertThat(holder.get()).isNull();
        } finally {
            holder.remove();
        }
    }

    // ── persistUserSide ──────────────────────────────────────────────

    private final RunLedgerService ledger = mock(RunLedgerService.class);
    private final ConversationQueryService query = mock(ConversationQueryService.class);
    private final AssistantTitleService titleService = mock(AssistantTitleService.class);

    private AssistantRuntimeContextResolver resolver() {
        return new AssistantRuntimeContextResolver(
            mock(AssistantAdmissionGate.class),
            mock(AssistantConfigService.class),
            mock(AssistantInputGuard.class),
            mock(AssistantDailyQuota.class),
            ledger,
            query,
            mock(AssistantUserQuotaService.class),
            titleService,
            mock(ThreadSessionManager.class),
            mock(AssistantModelSettingService.class),
            mock(AssistantConfigService.class),
            mock(AssistantModelFactory.class),
            mock(ConfigService.class),
            mock(IAiSearchService.class),
            mock(AssistantPlanSignal.class),
            mock(AssistantSkillUsageService.class),
            mock(ModuleGate.class),
            mock(AssistantFullAccessTicketService.class));
    }

    private static RunAgentInput input(String threadId, String runId, Map<String, Object> props,
                                       List<AguiMessage> messages) {
        return RunAgentInput.builder().threadId(threadId).runId(runId).messages(messages)
            .forwardedProps(props).build();
    }

    private static Object callPersist(AssistantRuntimeContextResolver resolver, String tenantId, Long userId,
                                      RunAgentInput input) {
        try {
            Method m = AssistantRuntimeContextResolver.class.getDeclaredMethod("persistUserSide",
                String.class, Long.class, RunAgentInput.class);
            m.setAccessible(true);
            return m.invoke(resolver, tenantId, userId, input);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void persistUserSide_成功返回scope并异步起标题() {
        RunAgentInput input = input("th-1", "run-1", Map.of(),
            List.of(AguiMessage.userMessage("m1", "你好")));
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(null);
        WorkspaceScope scope = new WorkspaceScope("th-1", "th-1", null, false, null);
        when(ledger.persistUserRound(TENANT, USER, "th-1", "run-1", "你好", "你好", null)).thenReturn(scope);

        Object out = callPersist(resolver(), TENANT, USER, input);

        assertThat(out).isSameAs(scope);
        verify(ledger).persistUserRound(TENANT, USER, "th-1", "run-1", "你好", "你好", null);
        verify(titleService).tryStart(TENANT, USER, "th-1", "你好", "你好");
    }

    @Test
    void persistUserSide_带数字串folderId传给账本_首轮后截断30码点() {
        String longTitle = "字".repeat(35);
        RunAgentInput input = input("th-1", "run-1", Map.of("folderId", " 88 "),
            List.of(AguiMessage.userMessage("m1", longTitle)));
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(null);
        WorkspaceScope scope = new WorkspaceScope("wk-proj", "th-1", FOLDER_ID, false, null);
        String initial = "字".repeat(30);
        when(ledger.persistUserRound(TENANT, USER, "th-1", "run-1", initial, longTitle, FOLDER_ID))
            .thenReturn(scope);

        Object out = callPersist(resolver(), TENANT, USER, input);

        assertThat(out).isSameAs(scope);
        verify(ledger).persistUserRound(TENANT, USER, "th-1", "run-1", initial, longTitle, FOLDER_ID);
        verify(titleService).tryStart(TENANT, USER, "th-1", longTitle, initial);
    }

    @Test
    void persistUserSide_resumeRound轮不重复落user消息_且非首轮不起标题() {
        RunAgentInput input = input("th-1", "run-1", Map.of("folderId", FOLDER_ID, "resumeRound", true),
            List.of(AguiMessage.userMessage("m1", "你好")));
        AssistantConversation existing = new AssistantConversation();
        existing.setId(1L);
        existing.setUserId(USER);
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(existing);
        WorkspaceScope scope = new WorkspaceScope("wk-proj", "th-1", FOLDER_ID, false, null);
        when(ledger.persistUserRound(eq(TENANT), eq(USER), eq("th-1"), eq("run-1"), eq("你好"), isNull(),
            eq(FOLDER_ID))).thenReturn(scope);

        Object out = callPersist(resolver(), TENANT, USER, input);

        assertThat(out).isSameAs(scope);
        verify(ledger).persistUserRound(TENANT, USER, "th-1", "run-1", "你好", null, FOLDER_ID);
        verify(titleService, never()).tryStart(anyString(), anyLong(), anyString(), anyString(), anyString());
    }

    @Test
    void persistUserSide_非法folderId400且不调账本() {
        RunAgentInput input = input("th-1", "run-1", Map.of("folderId", "abc"),
            List.of(AguiMessage.userMessage("m1", "你好")));

        Throwable t = catchThrowable(() -> callPersist(resolver(), TENANT, USER, input));

        assertThat(t).isInstanceOf(ServiceException.class);
        ServiceException e = (ServiceException) t;
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).isEqualTo("项目编号格式不正确");
        verifyNoInteractions(ledger);
        verifyNoInteractions(titleService);
        verifyNoInteractions(query);
    }

    @Test
    void persistUserSide_带folderId遇PG故障_503failClosed() {
        RunAgentInput input = input("th-1", "run-1", Map.of("folderId", FOLDER_ID),
            List.of(AguiMessage.userMessage("m1", "你好")));
        when(query.conversationByThread(TENANT, "th-1"))
            .thenThrow(new DataAccessResourceFailureException("pg down"));

        Throwable t = catchThrowable(() -> callPersist(resolver(), TENANT, USER, input));

        assertThat(t).isInstanceOf(ServiceException.class);
        ServiceException e = (ServiceException) t;
        assertThat(e.getCode()).isEqualTo(503);
        assertThat(e.getMessage()).isEqualTo("项目工作区暂不可用，请稍后重试");
        verifyNoInteractions(ledger);
        verifyNoInteractions(titleService);
    }

    @Test
    void persistUserSide_无folderId或空白folderId遇PG故障_保留旧降级返回null() {
        for (Map<String, Object> props : List.<Map<String, Object>>of(Map.of(), Map.of("folderId", "   "))) {
            ConversationQueryService q = mock(ConversationQueryService.class);
            when(q.conversationByThread(TENANT, "th-1"))
                .thenThrow(new DataAccessResourceFailureException("pg down"));
            RunLedgerService l = mock(RunLedgerService.class);
            AssistantTitleService ts = mock(AssistantTitleService.class);
            AssistantRuntimeContextResolver r = new AssistantRuntimeContextResolver(
                mock(AssistantAdmissionGate.class), mock(AssistantConfigService.class),
                mock(AssistantInputGuard.class), mock(AssistantDailyQuota.class), l, q,
                mock(AssistantUserQuotaService.class), ts, mock(ThreadSessionManager.class),
                mock(AssistantModelSettingService.class), mock(AssistantConfigService.class),
                mock(AssistantModelFactory.class), mock(ConfigService.class), mock(IAiSearchService.class),
                mock(AssistantPlanSignal.class), mock(AssistantSkillUsageService.class), mock(ModuleGate.class),
                mock(AssistantFullAccessTicketService.class));
            RunAgentInput input = input("th-1", "run-1", props,
                List.of(AguiMessage.userMessage("m1", "你好")));

            Object out = callPersist(r, TENANT, USER, input);

            assertThat(out).as("props=" + props).isNull();
            verifyNoInteractions(l);
            verifyNoInteractions(ts);
        }
    }

    @Test
    void persistUserSide_账本业务异常原样上抛_不起标题() {
        RunAgentInput input = input("th-1", "run-1", Map.of("folderId", FOLDER_ID),
            List.of(AguiMessage.userMessage("m1", "你好")));
        when(query.conversationByThread(TENANT, "th-1")).thenReturn(null);
        when(ledger.persistUserRound(eq(TENANT), eq(USER), eq("th-1"), eq("run-1"), eq("你好"), any(), eq(FOLDER_ID)))
            .thenThrow(new ServiceException("该会话已归属其他项目，不能改挂，请新建任务", 409));

        Throwable t = catchThrowable(() -> callPersist(resolver(), TENANT, USER, input));

        assertThat(t).isInstanceOf(ServiceException.class);
        assertThat(((ServiceException) t).getCode()).isEqualTo(409);
        assertThat(t.getMessage()).isEqualTo("该会话已归属其他项目，不能改挂，请新建任务");
        verifyNoInteractions(titleService);
    }

    @Test
    void persistUserSide_空输入或空thread直接返回null() {
        AssistantRuntimeContextResolver r = resolver();
        assertThat(callPersist(r, TENANT, USER, null)).isNull();
        RunAgentInput noThread = mock(RunAgentInput.class);
        when(noThread.getThreadId()).thenReturn(null);
        when(noThread.getForwardedProp("folderId")).thenReturn("bad");
        assertThat(callPersist(r, TENANT, USER, noThread)).isNull();
        verifyNoInteractions(ledger);
        verifyNoInteractions(query);
        verifyNoInteractions(titleService);
    }

    // ── 源码守卫：泵与工厂接线 ────────────────────────────────────────

    @Test
    void resolver与工厂把scope经身份桥传给工厂_桥优先工厂兜底() throws Exception {
        String resolverSrc = compactExecutableSource(
            "backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/"
                + "AssistantRuntimeContextResolver.java");
        assertThat(resolverSrc).contains("workspaceScope=persistUserSide(tenantId,userId,input);");
        assertThat(resolverSrc).contains(
            "AssistantIdentityHolder.set(user,input==null?null:input.getThreadId(),"
                + "input==null?null:input.getRunId(),workspaceScope);");

        String factorySrc = compactExecutableSource(
            "backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/"
                + "AssistantAgentFactory.java");
        assertThat(factorySrc).contains("AssistantIdentityHolder.Entryentry=AssistantIdentityHolder.consumeEntry();");
        assertThat(factorySrc).contains(
            "create(entry.user(),entry.aguiThreadId(),false,null,null,entry.runId(),entry.workspaceScope());");
        assertThat(factorySrc).contains(
            "WorkspaceScopeworkspaceScope=bridgedScope!=null?bridgedScope:"
                + "resolveRuntimeScope(fileTenantId,user.getUserId(),aguiThreadId);");
        assertThat(factorySrc).contains(
            "returnscopeResolver.resolveForRuntime(fileTenantId,userId,aguiThreadId);");
        assertThat(factorySrc).contains("thrownewServiceException(e.getMessage(),e.status());");
    }

    @Test
    void 源码接线守卫探针_注释里的同形文本不算接线() {
        String onlyComments = "// workspaceScope=persistUserSide(tenantId,userId,input);\n"
            + "/* AssistantIdentityHolder.Entry entry = AssistantIdentityHolder.consumeEntry(); */\n"
            + "/* WorkspaceScope workspaceScope=bridgedScope!=null?bridgedScope:"
            + "resolveRuntimeScope(fileTenantId,user.getUserId(),aguiThreadId); */\n";
        String compacted = stripComments(onlyComments).replaceAll("\\s+", "");
        assertThat(compacted)
            .doesNotContain("workspaceScope=persistUserSide(tenantId,userId,input);")
            .doesNotContain("AssistantIdentityHolder.Entryentry=AssistantIdentityHolder.consumeEntry();")
            .doesNotContain("WorkspaceScopeworkspaceScope=bridgedScope!=null?bridgedScope:resolveRuntimeScope(");

        // 阳性对照：真实代码保留、字符串字面量里的 // 不被误当注释
        String real = stripComments("String s = \"http://x\"; // fake\n"
            + "WorkspaceScope workspaceScope = bridgedScope != null ? bridgedScope : resolve();\n")
            .replaceAll("\\s+", "");
        assertThat(real).contains("WorkspaceScopeworkspaceScope=bridgedScope!=null?bridgedScope:resolve();");
        assertThat(real).contains("\"http://x\"");
    }

    /** 剥掉 Java 行/块注释（保留字符串与字符字面量），防止注释里的同形文本让源码守卫假绿 */
    private static String stripComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        boolean lineComment = false;
        boolean blockComment = false;
        boolean string = false;
        boolean chr = false;
        boolean escape = false;
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            char next = i + 1 < src.length() ? src.charAt(i + 1) : '\0';
            if (lineComment) {
                if (c == '\n' || c == '\r') {
                    lineComment = false;
                    out.append(c);
                }
                continue;
            }
            if (blockComment) {
                if (c == '*' && next == '/') {
                    blockComment = false;
                    out.append(' ');
                    i++;
                }
                continue;
            }
            if (string) {
                out.append(c);
                if (escape) {
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (c == '"') {
                    string = false;
                }
                continue;
            }
            if (chr) {
                out.append(c);
                if (escape) {
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (c == '\'') {
                    chr = false;
                }
                continue;
            }
            if (c == '/' && next == '/') {
                lineComment = true;
                i++;
                continue;
            }
            if (c == '/' && next == '*') {
                blockComment = true;
                i++;
                continue;
            }
            if (c == '"') {
                string = true;
                out.append(c);
                continue;
            }
            if (c == '\'') {
                chr = true;
                out.append(c);
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String compactExecutableSource(String rel) throws Exception {
        return stripComments(readRepoFile(rel)).replaceAll("\\s+", "");
    }

    private static String readRepoFile(String rel) throws Exception {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve(rel);
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate, StandardCharsets.UTF_8);
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到文件：" + rel);
    }
}
