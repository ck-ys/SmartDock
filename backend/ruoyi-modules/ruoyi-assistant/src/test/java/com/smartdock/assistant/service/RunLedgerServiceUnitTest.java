package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.InstanceIdentityGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.domain.model.AssistantRunIssue;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunIssueMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 批 7 · 7C-1（2026-11-20）：{@link RunLedgerService} 的语义钉子。
 *
 * <p>为什么补：本类是从 legacy 698 行会话服务里整段搬出来的，搬迁最容易出的错不是编译，
 * 是「语义悄悄漂移」——归属校验漏一个谓词、并发门顺序调换、问题行的异常吞并范围变宽，
 * 这些都不会让编译红，只会让线上多一条越权或少一条问题行。故这里只钉三件不改就会出事的事：
 * ① 首绑的三道门（异主 403 / 归档 403 / 同主幂等返回同一 id）；
 * ② run 登记的两条 403 与「同主重放返回 false」；
 * ③ 问题行的三道短路（runId/code 空、run 不存在、非 RUNNING）与 detail 的脱敏顺序。</p>
 *
 * <p>纯 Mockito 不起 Spring：不连库、不连 Redis、不依赖时钟。</p>
 */
@Tag("local")
class RunLedgerServiceUnitTest {

    private static final String TENANT = "000000";
    private static final Long USER = 9100000001L;
    private static final String THREAD = "th-1";

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
    private final AssistantRunIssueMapper issueMapper = mock(AssistantRunIssueMapper.class);
    private final AssistantPiiFilter piiFilter = mock(AssistantPiiFilter.class);
    private final InstanceIdentityGateway instanceIdentity = mock(InstanceIdentityGateway.class);
    private final MessageWriteService messageWriteService = mock(MessageWriteService.class);
    private final com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver scopeResolver =
        mock(com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver.class);
    private final io.agentscope.harness.agent.workspace.WorkspaceManager workspaceManager =
        mock(io.agentscope.harness.agent.workspace.WorkspaceManager.class);

    private RunLedgerService svc() {
        return new RunLedgerService(conversationMapper, messageMapper, runMapper, issueMapper,
            piiFilter, instanceIdentity, messageWriteService, scopeResolver, workspaceManager);
    }

    // ── 钉 ① 首绑三道门 ────────────────────────────────────────────────

    @Test
    void 首绑_会话不存在时插行后回查_返回新会话id() {
        AssistantConversation created = conv(77L, USER, "ACTIVE");
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(null, created);

        assertEquals(77L, svc().ensureConversation(TENANT, USER, THREAD, "标题"));
        verify(conversationMapper).insertIgnoreThread(any(AssistantConversation.class));
    }

    @Test
    void 首绑_异主会话一律403且不区分不存在与无权() {
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv(77L, 999L, "ACTIVE"));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> svc().ensureConversation(TENANT, USER, THREAD, "标题"));
        assertEquals(Integer.valueOf(403), ex.getCode(), "异主必须 403（防探测：文案与不存在同款）");
    }

    @Test
    void 首绑_归档会话403且提示可恢复() {
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv(77L, USER, "ARCHIVED"));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> svc().ensureConversation(TENANT, USER, THREAD, "标题"));
        assertEquals(Integer.valueOf(403), ex.getCode());
        assertTrue(ex.getMessage().contains("归档"), "文案要指明归档只读，否则用户不知道怎么继续");
    }

    // ── 钉 ② run 登记 ─────────────────────────────────────────────────

    @Test
    void 登记_runId为空视为新轮不落库() {
        assertTrue(svc().registerRun(TENANT, USER, THREAD, null));
        assertTrue(svc().registerRun(TENANT, USER, THREAD, "   "));
        verifyNoInteractions(runMapper);
    }

    @Test
    void 登记_首现写入本实例归属并返回true() {
        when(instanceIdentity.currentInstanceId()).thenReturn("host:1:abc");
        when(runMapper.insertIgnoreRun(any(AssistantRun.class))).thenReturn(1);
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "RUNNING"));

        assertTrue(svc().registerRun(TENANT, USER, THREAD, "r-1"));

        ArgumentCaptor<AssistantRun> cap = ArgumentCaptor.forClass(AssistantRun.class);
        verify(runMapper).insertIgnoreRun(cap.capture());
        assertEquals("host:1:abc", cap.getValue().getOwnerInstance(),
            "归属实例必须来自 gateway（写错=收割器把本机活 run 当别人的死 run 收掉）");
    }

    @Test
    void 登记_同主重放返回false() {
        when(runMapper.insertIgnoreRun(any(AssistantRun.class))).thenReturn(0);
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "RUNNING"));

        assertFalse(svc().registerRun(TENANT, USER, THREAD, "r-1"), "同主重放=已有行，交给上层 409");
    }

    @Test
    void 登记_异主或异租户一律403() {
        when(runMapper.insertIgnoreRun(any(AssistantRun.class))).thenReturn(0);
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", 999L, TENANT, "RUNNING"));
        assertEquals(Integer.valueOf(403), assertThrows(ServiceException.class,
            () -> svc().registerRun(TENANT, USER, THREAD, "r-1")).getCode());

        when(runMapper.selectByRunId("r-2")).thenReturn(run("r-2", USER, "other", "RUNNING"));
        assertEquals(Integer.valueOf(403), assertThrows(ServiceException.class,
            () -> svc().registerRun(TENANT, USER, THREAD, "r-2")).getCode(),
            "异租户同样必须拒（runId 全局唯一不豁免租户隔离）");
    }

    // ── 钉 ④（批 9，7C-1 登记 P2-1）双 RUNNING 守卫的空 runId 语义 ──────────────

    /**
     * runId 为空时 {@code run_id<>NULL} 恒为 NULL → 计数恒 0 → 并发门被绕过
     * （批主已在 PG 实测坐实，档位①）。修正后的谓词必须 fail-safe：
     * 空 runId 时不排除任何行（数全部在途）。SQL 在注解里，mock 测不到，钉注解原文。
     */
    @Test
    void 双RUNNING守卫_空runId不许绕过() throws Exception {
        String sql = String.join(" ", org.apache.ibatis.annotations.Select.class.cast(
                AssistantRunMapper.class
                    .getMethod("countOtherRunning", String.class, String.class, Long.class, String.class)
                    .getAnnotation(org.apache.ibatis.annotations.Select.class)).value());
        assertTrue(sql.contains("(#{runId,jdbcType=VARCHAR} IS NULL OR run_id<>#{runId,jdbcType=VARCHAR})"),
            "countOtherRunning 必须对空 runId fail-safe（数全部在途而非恒 0），当前 SQL：" + sql);
    }

    // ── 空会话号门（项目工作区阶段 3 回修：审查席指出空白 threadId 会建出空壳会话） ──

    @Test
    void 首句落库_空白threadId一律400_不占发送锁不查库不落库() {
        for (String bad : new String[]{null, "", "   "}) {
            ServiceException ex = assertThrows(ServiceException.class,
                () -> svc().persistUserRound(TENANT, USER, bad, "r-1", "标题", "内容"));
            assertEquals(Integer.valueOf(400), ex.getCode(), "threadId=" + bad);
            assertTrue(ex.getMessage().contains("会话标识"), "文案要说清缺的是会话标识");
        }
        verifyNoInteractions(runMapper, conversationMapper, messageWriteService);
    }

    @Test
    void 首绑_空白threadId同样400不落库() {
        for (String bad : new String[]{null, "", "   "}) {
            ServiceException ex = assertThrows(ServiceException.class,
                () -> svc().ensureConversation(TENANT, USER, bad, "标题"));
            assertEquals(Integer.valueOf(400), ex.getCode(), "threadId=" + bad);
        }
        verifyNoInteractions(conversationMapper);
    }

    // ── 会话号格式门（复核 P2-2：首句 / 上传入口与草稿、建任务入口同口径，契约 §3.8 空/超长一律 400） ──

    @Test
    void 首句落库_threadId带首尾空格或超128_一律400不占发送锁不查库不落库() {
        String tooLong = "t".repeat(129);
        for (String bad : new String[]{" t-1", "t-1 ", " t-1 ", "\tt-1\n", tooLong}) {
            ServiceException ex = assertThrows(ServiceException.class,
                () -> svc().persistUserRound(TENANT, USER, bad, "r-1", "标题", "内容"));
            assertEquals(Integer.valueOf(400), ex.getCode(), "threadId=" + bad);
            assertEquals("会话标识不合法", ex.getMessage(), "threadId=" + bad);
            ServiceException ex2 = assertThrows(ServiceException.class,
                () -> svc().ensureConversation(TENANT, USER, bad, "标题"));
            assertEquals("会话标识不合法", ex2.getMessage(), "ensure threadId=" + bad);
        }
        verifyNoInteractions(runMapper, conversationMapper, messageWriteService);
        // 阳性对照：正好 128 位放行（往后走到查库，因 mock 无数据而被 403 挡住，而不是 400 会话号不合法）
        ServiceException ok = assertThrows(ServiceException.class,
            () -> svc().ensureConversation(TENANT, USER, "t".repeat(128), "标题"));
        assertNotEquals("会话标识不合法", ok.getMessage());
        assertNotEquals("缺少会话标识", ok.getMessage());
    }

    // ── 钉 ③ 一轮三表写的门序与短路 ────────────────────────────────────

    @Test
    void 一轮落库_重放时409且不落user消息() {
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv(77L, USER, "ACTIVE"));
        when(runMapper.insertIgnoreRun(any(AssistantRun.class))).thenReturn(0);
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "RUNNING"));

        ServiceException ex = assertThrows(ServiceException.class,
            () -> svc().persistUserRound(TENANT, USER, THREAD, "r-1", "标题", "内容"));
        assertEquals(Integer.valueOf(409), ex.getCode());
        verify(messageWriteService, never()).appendUserMessage(anyString(), anyLong(), anyLong(), anyString());
    }

    @Test
    void 一轮落库_存在其它在途run时409() {
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv(77L, USER, "ACTIVE"));
        when(runMapper.insertIgnoreRun(any(AssistantRun.class))).thenReturn(1);
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "RUNNING"));
        when(runMapper.countOtherRunning(TENANT, THREAD, USER, "r-1")).thenReturn(1);

        ServiceException ex = assertThrows(ServiceException.class,
            () -> svc().persistUserRound(TENANT, USER, THREAD, "r-1", "标题", "内容"));
        assertEquals(Integer.valueOf(409), ex.getCode());
        assertTrue(ex.getMessage().contains("还在生成中"));
        verify(messageWriteService, never()).appendUserMessage(anyString(), anyLong(), anyLong(), anyString());
    }

    @Test
    void 一轮落库_先取线程锁再插行再查在途() {
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv(77L, USER, "ACTIVE"));
        when(runMapper.insertIgnoreRun(any(AssistantRun.class))).thenReturn(1);
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "RUNNING"));

        svc().persistUserRound(TENANT, USER, THREAD, "r-1", "标题", "内容");

        var order = org.mockito.Mockito.inOrder(runMapper, conversationMapper, messageWriteService);
        order.verify(runMapper).acquireThreadSendLock(TENANT, USER, THREAD);
        order.verify(conversationMapper).selectByThread(TENANT, THREAD);
        order.verify(runMapper).insertIgnoreRun(any(AssistantRun.class));
        order.verify(runMapper).countOtherRunning(TENANT, THREAD, USER, "r-1");
        order.verify(messageWriteService).appendUserMessage(eq(TENANT), eq(77L), eq(USER), eq("内容"));
    }

    @Test
    void 一轮落库_空白内容不落user消息() {
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv(77L, USER, "ACTIVE"));
        when(runMapper.insertIgnoreRun(any(AssistantRun.class))).thenReturn(1);
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "RUNNING"));

        svc().persistUserRound(TENANT, USER, THREAD, "r-1", "标题", "  ");
        verify(messageWriteService, never()).appendUserMessage(anyString(), anyLong(), anyLong(), anyString());
    }

    // ── 钉 ④ 问题行 ───────────────────────────────────────────────────

    @Test
    void 问题行_code空或runId空直接跳过() {
        RunLedgerService s = svc();
        s.recordRunIssue(null, "empty", "x");
        s.recordRunIssue("r-1", null, "x");
        s.recordRunIssue("r-1", "  ", "x");
        verifyNoInteractions(runMapper, issueMapper);
    }

    @Test
    void 问题行_run不存在不落行() {
        when(runMapper.selectByRunId("r-1")).thenReturn(null);
        svc().recordRunIssue("r-1", "empty", "x");
        verifyNoInteractions(issueMapper);
    }

    @Test
    void 问题行_只挂仍在跑的run() {
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "COMPLETED"));
        svc().recordRunIssueForRunningRun("r-1", "rate", "429 too many");
        verifyNoInteractions(issueMapper);

        when(runMapper.selectByRunId("r-2")).thenReturn(run("r-2", USER, TENANT, "RUNNING"));
        svc().recordRunIssueForRunningRun("r-2", "rate", "429 too many");
        verify(issueMapper).insertIssue(any(AssistantRunIssue.class));
    }

    @Test
    void 问题行_先纯函数脱敏再按租户掩码() {
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "FAILED"));
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv(77L, USER, "ACTIVE"));
        when(messageMapper.selectLatestUserMessageId(TENANT, 77L, USER)).thenReturn(555L);
        when(piiFilter.mask(anyString(), eq(TENANT))).thenAnswer(inv -> "MASKED(" + inv.getArgument(0) + ")");

        svc().recordRunIssue("r-1", "auth", "401 sk-abcdefgh12345678");

        // 顺序判据必须落在「掩码器收到了什么」上：只看落库结果的话，先掩码后脱敏也能过
        // （两序都能把 sk- 抹掉），断言就分不出顺序——多审口径「测试变绿≠问题解决」。
        ArgumentCaptor<String> maskIn = ArgumentCaptor.forClass(String.class);
        verify(piiFilter).mask(maskIn.capture(), eq(TENANT));
        assertFalse(maskIn.getValue().contains("sk-abcdefgh12345678"),
            "掩码器拿到的入参必须已被纯函数脱敏（否则明文密钥进过掩码器=多一处暴露面）");

        ArgumentCaptor<AssistantRunIssue> cap = ArgumentCaptor.forClass(AssistantRunIssue.class);
        verify(issueMapper).insertIssue(cap.capture());
        AssistantRunIssue row = cap.getValue();
        assertFalse(row.getDetail().contains("sk-abcdefgh"), "密钥必须先被纯函数抹掉");
        assertTrue(row.getDetail().startsWith("MASKED("), "然后才过租户 PII 掩码（顺序反了=掩码看不到明文密钥）");
        assertEquals(77L, row.getConversationId());
        assertEquals(555L, row.getMessageId());
    }

    @Test
    void 问题行_落库异常自吞不影响终态链() {
        when(runMapper.selectByRunId("r-1")).thenReturn(run("r-1", USER, TENANT, "FAILED"));
        when(issueMapper.insertIssue(any(AssistantRunIssue.class))).thenThrow(new RuntimeException("db down"));

        // 不抛=锦上添花不连坐；抛了就会把终态链一起带崩
        svc().recordRunIssue("r-1", "other", "boom");
    }

    // ── 钉 ⑤ 问题行读口 ───────────────────────────────────────────────

    @Test
    void 按runId取问题行_异租户或异主一律null() {
        AssistantRunIssue row = issue("r-1", USER, TENANT);
        when(issueMapper.selectLatestByRunId("r-1")).thenReturn(row);

        assertEquals(row, svc().latestRunIssue(TENANT, USER, "r-1"));
        assertNull(svc().latestRunIssue("other", USER, "r-1"), "异租户不得回行");
        assertNull(svc().latestRunIssue(TENANT, 999L, "r-1"), "异主不得回行");
        assertNull(svc().latestRunIssue(TENANT, USER, "r-404"), "无行返回 null");
    }

    @Test
    void 同thread在途runId_非RUNNING返回null() {
        when(runMapper.selectByThread(TENANT, THREAD, USER, 1)).thenReturn(List.of());
        assertNull(svc().latestRunningRunIdOfThread(TENANT, USER, THREAD), "无行=null");

        when(runMapper.selectByThread(TENANT, THREAD, USER, 1))
            .thenReturn(List.of(run("r-1", USER, TENANT, "COMPLETED")));
        assertNull(svc().latestRunningRunIdOfThread(TENANT, USER, THREAD), "非 RUNNING=null（不叠问题行）");

        when(runMapper.selectByThread(TENANT, THREAD, USER, 1))
            .thenReturn(List.of(run("r-9", USER, TENANT, "RUNNING")));
        assertEquals("r-9", svc().latestRunningRunIdOfThread(TENANT, USER, THREAD));
    }

    // ── 夹具 ─────────────────────────────────────────────────────────

    private static AssistantConversation conv(Long id, Long userId, String status) {
        AssistantConversation c = new AssistantConversation();
        c.setId(id);
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(THREAD);
        c.setStatus(status);
        return c;
    }

    private static AssistantRun run(String runId, Long userId, String tenantId, String status) {
        AssistantRun r = new AssistantRun();
        r.setRunId(runId);
        r.setUserId(userId);
        r.setTenantId(tenantId);
        r.setThreadId(THREAD);
        r.setStatus(status);
        return r;
    }

    private static AssistantRunIssue issue(String runId, Long userId, String tenantId) {
        AssistantRunIssue i = new AssistantRunIssue();
        i.setRunId(runId);
        i.setUserId(userId);
        i.setTenantId(tenantId);
        i.setCode("rate");
        return i;
    }
}
