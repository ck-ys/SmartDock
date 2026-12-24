package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.ReadOnlyAgentGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantExpertTeam;
import com.smartdock.assistant.domain.model.AssistantExpertTeamRun;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunMemberVo;
import com.smartdock.assistant.domain.vo.AssistantExpertTeamRunVo;
import com.smartdock.assistant.engine.core.AssistantTeamPlanSignal;
import com.smartdock.assistant.engine.core.SubagentParentSnapshotRegistry;
import com.smartdock.assistant.engine.subagent.SubagentDefSnapshot;
import com.smartdock.assistant.engine.subagent.SubagentDispatcher;
import com.smartdock.assistant.engine.subagent.SubagentParentSnapshot;
import com.smartdock.assistant.engine.subagent.SubagentRunnerService;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMemberMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamRunMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.support.ExpertSnapshot;
import com.smartdock.assistant.support.ExpertSnapshotCodec;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.service.ISysPermissionService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 开团服务（计划 §7.3 / §9.1-8、10）：确认幂等、确认前不派工、确认后按成员数派工并透传 teamRunId、
 * 团队不可用拒确认、父快照兜底失败回滚、取消/停止语义、byThread 越权 404、VO 组装。
 */
@Tag("local")
class ExpertTeamRunServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;
    private static final String THREAD = "th-team-0001";
    private static final long RUN_ID = 55L;
    private static final long TEAM_ID = 10L;

    private AssistantExpertTeamRunMapper teamRunMapper;
    private AssistantExpertTeamMapper teamMapper;
    private AssistantExpertTeamMemberMapper memberMapper;
    private AssistantSubagentDefMapper defMapper;
    private AssistantConversationMapper conversationMapper;
    private AssistantSubagentRunMapper subagentRunMapper;
    private AssistantMessageMapper messageMapper;
    private AssistantExpertService expertService;
    private AssistantExpertTeamService teamService;
    private SubagentRunnerService runnerService;
    private SubagentParentSnapshotRegistry registry;
    private ReadOnlyAgentGateway agentGateway;
    private ISysUserService userService;
    private ISysPermissionService permissionService;
    private AssistantExpertTeamRunService service;

    private static final String PLAN_JSON = "{\"members\":["
        + "{\"expertId\":\"2\",\"name\":\"合同专家\",\"color\":\"#222222\",\"icon\":\"i2\",\"task\":\"审合同\",\"version\":3},"
        + "{\"expertId\":\"3\",\"name\":\"制度专家\",\"color\":\"#333333\",\"icon\":\"i3\",\"task\":\"查制度\",\"version\":4}]}";

    @BeforeEach
    void setUp() {
        teamRunMapper = mock(AssistantExpertTeamRunMapper.class);
        teamMapper = mock(AssistantExpertTeamMapper.class);
        memberMapper = mock(AssistantExpertTeamMemberMapper.class);
        defMapper = mock(AssistantSubagentDefMapper.class);
        conversationMapper = mock(AssistantConversationMapper.class);
        subagentRunMapper = mock(AssistantSubagentRunMapper.class);
        messageMapper = mock(AssistantMessageMapper.class);
        expertService = mock(AssistantExpertService.class);
        teamService = mock(AssistantExpertTeamService.class);
        runnerService = mock(SubagentRunnerService.class);
        registry = new SubagentParentSnapshotRegistry();
        agentGateway = mock(ReadOnlyAgentGateway.class);
        userService = mock(ISysUserService.class);
        permissionService = mock(ISysPermissionService.class);
        service = new AssistantExpertTeamRunService(teamRunMapper, teamMapper, memberMapper, defMapper,
            conversationMapper, subagentRunMapper, messageMapper, expertService, teamService, runnerService,
            registry, agentGateway, new AssistantTeamPlanSignal(), userService, permissionService);

        AssistantConversation conv = new AssistantConversation();
        conv.setId(77L);
        conv.setTenantId(TENANT);
        conv.setUserId(USER);
        conv.setThreadId(THREAD);
        conv.setTeamId(TEAM_ID);
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv);

        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(pendingRow());
        AssistantExpertTeam team = new AssistantExpertTeam();
        team.setId(TEAM_ID);
        team.setTenantId(TENANT);
        team.setName("评审团");
        team.setLeadExpertId(1L);
        team.setDelFlag("0");
        when(teamMapper.selectByIdTenant(TENANT, TEAM_ID)).thenReturn(team);
        when(teamService.availabilityProblem(TENANT, TEAM_ID)).thenReturn(null);

        for (long id : new long[]{1L, 2L, 3L}) {
            when(expertService.verifySnapshot(TENANT, id)).thenReturn(snapshot(id, "专家" + id));
            when(defMapper.selectByIdTenant(TENANT, id)).thenReturn(def(id, "专家" + id, (int) id + 1));
        }
        when(teamRunMapper.markRunning(eq(TENANT), eq(RUN_ID), eq(0), any(LocalDateTime.class), anyString()))
            .thenReturn(1);
        when(runnerService.dispatch(any(SubagentParentSnapshot.class), any(SubagentDefSnapshot.class),
            anyString(), eq(false), eq(RUN_ID)))
            .thenReturn(new SubagentDispatcher.DispatchOutcome("RUNNING", "sub-run", "合同专家", "已派出", null));
    }

    private static AssistantExpertTeamRun pendingRow() {
        AssistantExpertTeamRun row = new AssistantExpertTeamRun();
        row.setId(RUN_ID);
        row.setTenantId(TENANT);
        row.setUserId(USER);
        row.setTeamId(TEAM_ID);
        row.setTeamName("评审团");
        row.setParentThreadId(THREAD);
        row.setParentRunId("run-parent");
        row.setQuestion("这份合同能签吗");
        row.setPlanJson(PLAN_JSON);
        row.setStatus("pending_confirm");
        row.setLockVersion(0);
        row.setCreateTime(LocalDateTime.of(2026, 12, 24, 10, 0));
        return row;
    }

    private static AssistantExpertTeamRun runningRow() {
        AssistantExpertTeamRun row = pendingRow();
        row.setStatus("running");
        row.setLockVersion(1);
        row.setConfirmedAt(LocalDateTime.of(2026, 12, 24, 10, 1));
        row.setStartedAt(LocalDateTime.of(2026, 12, 24, 10, 1));
        row.setMemberSnapshotJson("{\"lead\":{\"expertId\":1,\"name\":\"主理人\",\"version\":2,\"snapshotHash\":\"h1\"},"
            + "\"members\":[{\"expertId\":2,\"name\":\"合同专家\",\"version\":3,\"snapshotHash\":\"h2\",\"task\":\"审合同\"},"
            + "{\"expertId\":3,\"name\":\"制度专家\",\"version\":4,\"snapshotHash\":\"h3\",\"task\":\"查制度\"}]}");
        return row;
    }

    private static ExpertSnapshot snapshot(long id, String name) {
        return new ExpertSnapshot("slug-" + id, name, "#111111", "简介", "分类", List.of(), List.of(),
            null, "balanced", "all", List.of(), "prompt", null, null);
    }

    private static AssistantSubagentDef def(long id, String name, int version) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(id);
        d.setTenantId(TENANT);
        d.setSlug("slug-" + id);
        d.setName(name);
        d.setColor("#222222");
        d.setIcon("i" + id);
        d.setVersion(version);
        d.setPublishStatus("shared");
        d.setEnabled("1");
        d.setDelFlag("0");
        d.setPublishedSnapshot("{}");
        d.setSnapshotSha256("h" + id);
        return d;
    }

    private static AssistantSubagentRun runRow(String runId, long expertId, String name, String status) {
        AssistantSubagentRun r = new AssistantSubagentRun();
        r.setSubagentRunId(runId);
        r.setDefId(expertId);
        r.setDefSlug("slug-" + expertId);
        r.setDefName(name);
        r.setStatus(status);
        r.setTaskText("任务" + expertId);
        r.setResultSummary("completed".equals(status) ? "结果" + expertId : null);
        r.setErrorMessage("failed".equals(status) ? "模型超时" : null);
        r.setUsageJson("{\"inputTokens\":10,\"outputTokens\":5,\"totalTokens\":15,\"modelCalls\":1}");
        r.setElapsedMs(1234L);
        r.setTeamRunId(RUN_ID);
        r.setCreateTime(LocalDateTime.of(2026, 12, 24, 10, 2));
        return r;
    }

    private void registerParentSnapshot() {
        registry.put(TENANT, USER, THREAD, new SubagentParentSnapshot(TENANT, USER, TENANT, THREAD,
            "run-old", 2, Set.of("tenant"), Map.of(), Set.of("read_file"), "balanced", true, null,
            "balanced", false, null, null, new ToolIdentity(USER, TENANT, 2, null)));
    }

    // ------------------------------------------------------------------ confirm

    @Test
    void 确认前不派工_确认后派工次数等于成员数并透传teamRunId与parentRunId() {
        registerParentSnapshot();
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(runRow("r2", 2L, "合同专家", "running"), runRow("r3", 3L, "制度专家", "waiting")));

        AssistantExpertTeamRunVo vo = service.confirm(TENANT, USER, RUN_ID);

        ArgumentCaptor<SubagentParentSnapshot> snap = ArgumentCaptor.forClass(SubagentParentSnapshot.class);
        ArgumentCaptor<SubagentDefSnapshot> defs = ArgumentCaptor.forClass(SubagentDefSnapshot.class);
        ArgumentCaptor<String> tasks = ArgumentCaptor.forClass(String.class);
        verify(runnerService, times(2)).dispatch(snap.capture(), defs.capture(), tasks.capture(), eq(false), eq(RUN_ID));
        assertThat(defs.getAllValues()).extracting(SubagentDefSnapshot::id).containsExactly(2L, 3L);
        assertThat(tasks.getAllValues()).containsExactly("审合同", "查制度");
        assertThat(snap.getAllValues()).allSatisfy(s -> assertThat(s.parentRunId()).isEqualTo("run-parent"));
        verify(teamRunMapper).markRunning(eq(TENANT), eq(RUN_ID), eq(0), any(LocalDateTime.class), anyString());
        assertThat(vo.status()).isEqualTo("running");
        assertThat(vo.teamId()).isEqualTo(String.valueOf(TEAM_ID));
        assertThat(vo.teamName()).isEqualTo("评审团");
        assertThat(vo.canConfirm()).isFalse();
        assertThat(vo.canStop()).isTrue();
        assertThat(vo.canCancel()).isFalse();
        // 冻结快照写入 member_snapshot_json
        ArgumentCaptor<String> snapshotJson = ArgumentCaptor.forClass(String.class);
        verify(teamRunMapper).markRunning(eq(TENANT), eq(RUN_ID), eq(0), any(LocalDateTime.class), snapshotJson.capture());
        assertThat(snapshotJson.getValue()).contains("\"lead\"").contains("\"version\":3")
            .contains("\"task\":\"审合同\"");
    }

    @Test
    void 重复确认幂等_返回running的VO不重复派工() {
        AssistantExpertTeamRun running = runningRow();
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(running);
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(runRow("r2", 2L, "合同专家", "running"), runRow("r3", 3L, "制度专家", "completed")));

        AssistantExpertTeamRunVo vo = service.confirm(TENANT, USER, RUN_ID);
        AssistantExpertTeamRunVo again = service.confirm(TENANT, USER, RUN_ID);

        assertThat(vo.status()).isEqualTo("running");
        assertThat(again.id()).isEqualTo(vo.id());
        verify(teamRunMapper, never()).markRunning(anyString(), anyLong(), org.mockito.ArgumentMatchers.anyInt(),
            any(), anyString());
        verify(runnerService, never()).dispatch(any(), any(), anyString(), anyBoolean(), any());
    }

    @Test
    void CAS失败且行已running_走幂等返回不派工() {
        registerParentSnapshot();
        when(teamRunMapper.markRunning(eq(TENANT), eq(RUN_ID), eq(0), any(LocalDateTime.class), anyString()))
            .thenReturn(0);
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(pendingRow(), runningRow());
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(
            runRow("r2", 2L, "合同专家", "running"), runRow("r3", 3L, "制度专家", "waiting")));

        AssistantExpertTeamRunVo vo = service.confirm(TENANT, USER, RUN_ID);
        assertThat(vo.status()).isEqualTo("running");
        verify(runnerService, never()).dispatch(any(), any(), anyString(), anyBoolean(), any());
    }

    @Test
    void 团队不可用拒确认409含原因与联系管理员修团() {
        when(teamService.availabilityProblem(TENANT, TEAM_ID)).thenReturn("成员「制度专家」已停用");
        assertThatThrownBy(() -> service.confirm(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("专家团暂不可用：成员「制度专家」已停用")
            .hasMessageContaining("请联系管理员修团");
        verify(runnerService, never()).dispatch(any(), any(), anyString(), anyBoolean(), any());
    }

    @Test
    void 父快照缺失且兜底重建失败_回滚CAS并409() {
        // registry 为空；userService 未配置 → 重建返回 null
        assertThatThrownBy(() -> service.confirm(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("会话上下文已失效，请重新发送问题后再确认计划");
        verify(teamRunMapper).revertConfirm(TENANT, RUN_ID, 1);
        verify(runnerService, never()).dispatch(any(), any(), anyString(), anyBoolean(), any());
    }

    @Test
    void 父快照缺失且兜底重建成功_走正常装配注册快照后派工() {
        // 账号/权限校验通过 → 网关非只读装配把快照写进 registry → 确认继续派工
        org.dromara.system.domain.vo.SysUserVo u = new org.dromara.system.domain.vo.SysUserVo();
        u.setUserId(USER);
        u.setTenantId(TENANT);
        u.setStatus("0");
        when(userService.selectUserById(USER)).thenReturn(u);
        when(permissionService.getMenuPermission(USER)).thenReturn(Set.of("*:*:*"));
        when(permissionService.getRolePermission(USER)).thenReturn(Set.of());
        org.mockito.Mockito.doAnswer(inv -> {
            registerParentSnapshot();
            return null;
        }).when(agentGateway).rebuildParentSnapshot(any(), eq(THREAD));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(runRow("r2", 2L, "合同专家", "running"), runRow("r3", 3L, "制度专家", "waiting")));

        AssistantExpertTeamRunVo vo = service.confirm(TENANT, USER, RUN_ID);

        assertThat(vo.status()).isEqualTo("running");
        verify(agentGateway).rebuildParentSnapshot(any(), eq(THREAD));
        verify(agentGateway, never()).createReadOnly(any(), anyString(), anySet(), anySet());
        verify(runnerService, times(2)).dispatch(any(SubagentParentSnapshot.class),
            any(SubagentDefSnapshot.class), anyString(), eq(false), eq(RUN_ID));
    }

    @Test
    void 非发起人确认取消停止均404_已取消确认409() {
        assertThatThrownBy(() -> service.confirm(TENANT, OTHER, RUN_ID))
            .isInstanceOf(ServiceException.class).hasMessageContaining("开团记录不存在");
        assertThatThrownBy(() -> service.cancel(TENANT, OTHER, RUN_ID))
            .isInstanceOf(ServiceException.class).hasMessageContaining("开团记录不存在");
        assertThatThrownBy(() -> service.stop(TENANT, OTHER, RUN_ID))
            .isInstanceOf(ServiceException.class).hasMessageContaining("开团记录不存在");
        AssistantExpertTeamRun cancelled = pendingRow();
        cancelled.setStatus("cancelled");
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(cancelled);
        assertThatThrownBy(() -> service.confirm(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class).hasMessageContaining("计划已取消或已失效");
    }

    @Test
    void 同会话已有运行中团队_确认409不派工() {
        registerParentSnapshot();
        when(teamRunMapper.countRunningByThread(TENANT, THREAD, RUN_ID)).thenReturn(1);

        assertThatThrownBy(() -> service.confirm(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("当前会话还有专家团在执行");
        verify(teamRunMapper, never()).markRunning(anyString(), anyLong(), org.mockito.ArgumentMatchers.anyInt(),
            any(), anyString());
        verify(runnerService, never()).dispatch(any(), any(), anyString(), anyBoolean(), any());
    }

    @Test
    void 并发确认撞部分唯一索引_返回409不派工() {
        registerParentSnapshot();
        when(teamRunMapper.markRunning(eq(TENANT), eq(RUN_ID), eq(0), any(LocalDateTime.class), anyString()))
            .thenThrow(new DuplicateKeyException("uk_asst_expert_team_run_running"));

        assertThatThrownBy(() -> service.confirm(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("当前会话还有专家团在执行")
            .hasFieldOrPropertyWithValue("code", 409);
        verify(runnerService, never()).dispatch(any(), any(), anyString(), anyBoolean(), any());
    }

    @Test
    void 确认派工中途被停止_跳出循环并补扫停止成员() {
        registerParentSnapshot();
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(runRow("r2", 2L, "合同专家", "running"), runRow("r3", 3L, "制度专家", "waiting")));
        // 第 1 位派工前 running，第 2 位前已被停止为 cancelled，循环后补扫一次
        when(teamRunMapper.selectStatus(TENANT, RUN_ID)).thenReturn("running", "cancelled", "cancelled");

        AssistantExpertTeamRunVo vo = service.confirm(TENANT, USER, RUN_ID);

        verify(runnerService, times(1)).dispatch(any(SubagentParentSnapshot.class), any(SubagentDefSnapshot.class),
            anyString(), eq(false), eq(RUN_ID));
        verify(runnerService).stopChildrenByTeamRun(TENANT, USER, RUN_ID);
        assertThat(vo.status()).isEqualTo("cancelled");
        assertThat(vo.canStop()).isFalse();
    }

    @Test
    void 合成成员状态随团队运行状态变化_已取消为cancelled_待确认waiting_运行中未启动为failed() {
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(runRow("r2", 2L, "合同专家", "completed")));

        AssistantExpertTeamRun cancelled = pendingRow();
        cancelled.setStatus("cancelled");
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(cancelled);
        AssistantExpertTeamRunMemberVo c = service.detail(TENANT, USER, RUN_ID).members().get(1);
        assertThat(c.status()).isEqualTo("cancelled");
        assertThat(c.errorMessage()).isEqualTo("已取消");

        AssistantExpertTeamRun pending = pendingRow();
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(pending);
        AssistantExpertTeamRunMemberVo p = service.detail(TENANT, USER, RUN_ID).members().get(1);
        assertThat(p.status()).isEqualTo("waiting");
        assertThat(p.errorMessage()).isNull();

        AssistantExpertTeamRun running = runningRow();
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(running);
        AssistantExpertTeamRunMemberVo r = service.detail(TENANT, USER, RUN_ID).members().get(1);
        assertThat(r.status()).isEqualTo("failed");
        assertThat(r.errorMessage()).isEqualTo("未启动");
    }

    @Test
    void leadTokens按真实用量台账汇总_窗口取本轮提问到首条回复() {
        AssistantExpertTeamRun row = pendingRow();
        row.setStatus("partial");
        row.setConfirmedAt(LocalDateTime.of(2026, 12, 24, 10, 5));
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(row);
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of());
        LocalDateTime userAt = LocalDateTime.of(2026, 12, 24, 9, 59);
        LocalDateTime replyAt = LocalDateTime.of(2026, 12, 24, 10, 2);
        when(messageMapper.selectLatestUserTimeBefore(TENANT, 77L, USER, row.getCreateTime())).thenReturn(userAt);
        when(messageMapper.selectFirstAssistantTimeAfter(TENANT, 77L, USER, row.getCreateTime())).thenReturn(replyAt);
        String suffix = ":th" + THREAD.substring(THREAD.length() - 8);
        when(teamRunMapper.sumLeadTurnTokens(TENANT, USER, suffix, userAt, replyAt)).thenReturn(120L);

        AssistantExpertTeamRunVo vo = service.detail(TENANT, USER, RUN_ID);

        assertThat(vo.leadTokens()).isEqualTo(120L);
        verify(teamRunMapper).sumLeadTurnTokens(TENANT, USER, suffix, userAt, replyAt);
    }

    @Test
    void leadTokens本轮无收尾回复时截到确认时刻_不把之后汇总当主理人() {
        AssistantExpertTeamRun row = pendingRow();
        row.setStatus("partial");
        row.setConfirmedAt(LocalDateTime.of(2026, 12, 24, 10, 5));
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(row);
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of());
        LocalDateTime userAt = LocalDateTime.of(2026, 12, 24, 9, 59);
        LocalDateTime summaryAt = LocalDateTime.of(2026, 12, 24, 10, 8);
        when(messageMapper.selectLatestUserTimeBefore(TENANT, 77L, USER, row.getCreateTime())).thenReturn(userAt);
        when(messageMapper.selectFirstAssistantTimeAfter(TENANT, 77L, USER, row.getCreateTime())).thenReturn(summaryAt);
        String suffix = ":th" + THREAD.substring(THREAD.length() - 8);
        when(teamRunMapper.sumLeadTurnTokens(TENANT, USER, suffix, userAt, row.getConfirmedAt())).thenReturn(50L);

        AssistantExpertTeamRunVo vo = service.detail(TENANT, USER, RUN_ID);

        assertThat(vo.leadTokens()).isEqualTo(50L);
        verify(teamRunMapper).sumLeadTurnTokens(TENANT, USER, suffix, userAt, row.getConfirmedAt());
    }

    // ------------------------------------------------------------------ cancel / stop

    @Test
    void 取消_pending置cancelled用户取消_running拒绝409_终态幂等() {
        when(teamRunMapper.cancelPending(eq(TENANT), eq(RUN_ID), eq("用户取消"), eq(0))).thenReturn(1);
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(pendingRow());

        AssistantExpertTeamRunVo vo = service.cancel(TENANT, USER, RUN_ID);
        assertThat(vo.status()).isEqualTo("cancelled");
        assertThat(vo.cancelReason()).isEqualTo("用户取消");
        assertThat(vo.canConfirm()).isFalse();
        assertThat(vo.canCancel()).isFalse();
        assertThat(vo.canStop()).isFalse();
        verify(teamRunMapper).cancelPending(TENANT, RUN_ID, "用户取消", 0);

        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(runningRow());
        assertThatThrownBy(() -> service.cancel(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class).hasMessageContaining("已开始执行，请使用停止");

        AssistantExpertTeamRun done = pendingRow();
        done.setStatus("completed");
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(done);
        assertThat(service.cancel(TENANT, USER, RUN_ID).status()).isEqualTo("completed");
        verify(teamRunMapper, times(1)).cancelPending(anyString(), anyLong(), anyString(),
            org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void 停止_pending置cancelled用户停止_running级联停止成员_终态幂等() {
        when(teamRunMapper.cancelPending(eq(TENANT), eq(RUN_ID), eq("用户停止"), eq(0))).thenReturn(1);
        AssistantExpertTeamRunVo pendingVo = service.stop(TENANT, USER, RUN_ID);
        assertThat(pendingVo.status()).isEqualTo("cancelled");
        assertThat(pendingVo.cancelReason()).isEqualTo("用户停止");
        verify(runnerService, never()).stopChildrenByTeamRun(anyString(), anyLong(), anyLong());

        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(runningRow());
        when(teamRunMapper.cancelRunning(eq(TENANT), eq(RUN_ID), eq("用户停止"), eq(1))).thenReturn(1);
        AssistantExpertTeamRunVo runningVo = service.stop(TENANT, USER, RUN_ID);
        assertThat(runningVo.status()).isEqualTo("cancelled");
        verify(runnerService).stopChildrenByTeamRun(TENANT, USER, RUN_ID);

        AssistantExpertTeamRun done = pendingRow();
        done.setStatus("partial");
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(done);
        assertThat(service.stop(TENANT, USER, RUN_ID).status()).isEqualTo("partial");
    }

    @Test
    void 确认时父会话已删除或已换主则拒绝且不派工() {
        registerParentSnapshot();
        when(teamRunMapper.markRunning(eq(TENANT), eq(RUN_ID), eq(0), any(LocalDateTime.class), anyString())).thenReturn(1);
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(null);
        assertThatThrownBy(() -> service.confirm(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class);
        verify(runnerService, never()).dispatch(any(), any(), anyString(), anyBoolean(), any());

        AssistantConversation moved = new AssistantConversation();
        moved.setId(77L);
        moved.setTenantId(TENANT);
        moved.setUserId(OTHER);
        moved.setThreadId(THREAD);
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(moved);
        assertThatThrownBy(() -> service.confirm(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class);
        verify(runnerService, never()).dispatch(any(), any(), anyString(), anyBoolean(), any());
    }

    @Test
    void 停止级联抛异常时兜底把活跃成员置失败() {
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(runningRow());
        when(teamRunMapper.cancelRunning(eq(TENANT), eq(RUN_ID), eq("用户停止"), eq(1))).thenReturn(1);
        org.mockito.Mockito.doThrow(new RuntimeException("cascade down"))
            .when(runnerService).stopChildrenByTeamRun(TENANT, USER, RUN_ID);
        AssistantExpertTeamRunVo vo = service.stop(TENANT, USER, RUN_ID);
        assertThat(vo.status()).isEqualTo("cancelled");
        verify(subagentRunMapper).failActiveByTeamRun(eq(TENANT), eq(RUN_ID), anyString());
    }

    @Test
    void 已取消团再次停止时补偿级联停止残留成员() {
        AssistantExpertTeamRun cancelled = pendingRow();
        cancelled.setStatus("cancelled");
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(cancelled);
        assertThat(service.stop(TENANT, USER, RUN_ID).status()).isEqualTo("cancelled");
        verify(runnerService).stopChildrenByTeamRun(TENANT, USER, RUN_ID);
    }

    // ------------------------------------------------------------------ 查询与 VO 组装

    @Test
    void 详情VO组装_成员用量解析_leadTokens汇总_计划版本取冻结快照() {
        AssistantExpertTeamRun row = pendingRow();
        row.setSummaryMessageId(900L);
        row.setStatus("partial");
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(row);
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(runRow("r2", 2L, "合同专家", "completed"))); // 第 3 位未启动 → 合成行
        LocalDateTime userAt = LocalDateTime.of(2026, 12, 24, 9, 59);
        LocalDateTime replyAt = LocalDateTime.of(2026, 12, 24, 10, 2);
        when(messageMapper.selectLatestUserTimeBefore(eq(TENANT), eq(77L), eq(USER), any(LocalDateTime.class)))
            .thenReturn(userAt);
        when(messageMapper.selectFirstAssistantTimeAfter(eq(TENANT), eq(77L), eq(USER), any(LocalDateTime.class)))
            .thenReturn(replyAt);
        when(teamRunMapper.sumLeadTurnTokens(eq(TENANT), eq(USER), eq(":th" + THREAD.substring(THREAD.length() - 8)),
            eq(userAt), eq(replyAt))).thenReturn(120L);
        AssistantMessage summaryMsg = new AssistantMessage();
        summaryMsg.setTotalTokens(30L);
        when(messageMapper.selectByIdOwned(TENANT, USER, 900L)).thenReturn(summaryMsg);

        AssistantExpertTeamRunVo vo = service.detail(TENANT, USER, RUN_ID);
        assertThat(vo.leadTokens()).isEqualTo(150L);
        assertThat(vo.summaryMessageId()).isEqualTo("900");
        assertThat(vo.plan().members()).hasSize(2);
        assertThat(vo.plan().members().get(0).expertId()).isEqualTo("2");
        assertThat(vo.plan().members().get(0).name()).isEqualTo("合同专家");
        assertThat(vo.plan().members().get(0).task()).isEqualTo("审合同");
        assertThat(vo.plan().members().get(1).expertId()).isEqualTo("3");

        assertThat(vo.members()).hasSize(2);
        AssistantExpertTeamRunMemberVo m2 = vo.members().get(0);
        assertThat(m2.runId()).isEqualTo("r2");
        assertThat(m2.expertId()).isEqualTo("2");
        assertThat(m2.status()).isEqualTo("completed");
        assertThat(m2.usage().totalTokens()).isEqualTo(15L);
        assertThat(m2.usage().inputTokens()).isEqualTo(10L);
        assertThat(m2.elapsedMs()).isEqualTo(1234L);
        AssistantExpertTeamRunMemberVo m3 = vo.members().get(1);
        assertThat(m3.expertId()).isEqualTo("3");
        assertThat(m3.name()).isEqualTo("制度专家");
        assertThat(m3.errorMessage()).isEqualTo("未启动");
        assertThat(m3.usage()).isNull();
    }

    @Test
    void byThread校验归属_越权404_本人按顺序列出() {
        when(teamRunMapper.listByThread(TENANT, THREAD, USER, 10)).thenReturn(List.of(pendingRow()));
        when(subagentRunMapper.selectByTeamRuns(eq(TENANT), any())).thenReturn(List.of());

        AssistantExpertTeamRunListVo list = service.byThread(TENANT, USER, THREAD);
        assertThat(list.items()).hasSize(1);
        assertThat(list.items().get(0).id()).isEqualTo(String.valueOf(RUN_ID));

        assertThatThrownBy(() -> service.byThread(TENANT, OTHER, THREAD))
            .isInstanceOf(ServiceException.class).hasMessageContaining("会话不存在或无权访问");

        AssistantExpertTeamRun otherRow = pendingRow();
        otherRow.setUserId(OTHER);
        when(teamRunMapper.selectByIdTenant(TENANT, RUN_ID)).thenReturn(otherRow);
        assertThatThrownBy(() -> service.detail(TENANT, USER, RUN_ID))
            .isInstanceOf(ServiceException.class).hasMessageContaining("开团记录不存在");
    }
}
