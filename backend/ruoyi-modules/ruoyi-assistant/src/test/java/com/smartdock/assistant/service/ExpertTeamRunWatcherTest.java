package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.ExpertTeamSummaryGateway;
import com.smartdock.assistant.domain.model.AssistantExpertTeamRun;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.mapper.AssistantExpertTeamRunMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 团队终态收割 + 汇总触发（计划 §7.3 / §7.8 / §9.1-2、10）：
 * 全完成→completed、有完成有失败→partial、全失败→failed；0 成员超 60 秒→failed + 成员未能启动；
 * 超 15 分钟把在跑成员置 failed（团队运行超时）再算终态；CAS 失败不触发汇总；终态行不处理。
 */
@Tag("local")
class ExpertTeamRunWatcherTest {

    private static final String TENANT = "t1";
    private static final long RUN_ID = 55L;
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 12, 24, 10, 0);

    private AssistantExpertTeamRunMapper teamRunMapper;
    private AssistantSubagentRunMapper subagentRunMapper;
    private ExpertTeamSummaryGateway gateway;
    private LocalDateTime now;

    @BeforeEach
    void setUp() {
        teamRunMapper = mock(AssistantExpertTeamRunMapper.class);
        subagentRunMapper = mock(AssistantSubagentRunMapper.class);
        gateway = mock(ExpertTeamSummaryGateway.class);
        now = T0;
    }

    private ExpertTeamRunWatcher watcher(Executor summaryExecutor) {
        Supplier<LocalDateTime> clock = () -> now;
        return new ExpertTeamRunWatcher(teamRunMapper, subagentRunMapper, gateway, clock, summaryExecutor);
    }

    private static AssistantExpertTeamRun run(LocalDateTime startedAt) {
        return run(RUN_ID, startedAt, null);
    }

    private static AssistantExpertTeamRun run(LocalDateTime startedAt, String planJson) {
        return run(RUN_ID, startedAt, planJson);
    }

    private static AssistantExpertTeamRun run(long id, LocalDateTime startedAt) {
        return run(id, startedAt, null);
    }

    private static AssistantExpertTeamRun run(long id, LocalDateTime startedAt, String planJson) {
        AssistantExpertTeamRun r = new AssistantExpertTeamRun();
        r.setId(id);
        r.setTenantId(TENANT);
        r.setUserId(7L);
        r.setStatus("running");
        r.setLockVersion(1);
        r.setParentThreadId("th-team");
        r.setStartedAt(startedAt);
        r.setPlanJson(planJson);
        return r;
    }

    private static AssistantSubagentRun member(String status) {
        return member(status, null);
    }

    private static AssistantSubagentRun member(String status, Long defId) {
        AssistantSubagentRun m = new AssistantSubagentRun();
        m.setSubagentRunId("r-" + status + "-" + defId);
        m.setTenantId(TENANT);
        m.setTeamRunId(RUN_ID);
        m.setDefId(defId);
        m.setStatus(status);
        return m;
    }

    @Test
    void 全部完成_团队completed并触发汇总() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(10))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(member("completed"), member("completed")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull()))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
    }

    @Test
    void 有完成有失败_团队partial并触发汇总_不重试不新增成员() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(10))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(member("completed"), member("failed")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull()))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
        verify(subagentRunMapper, never()).failActiveByTeamRun(anyString(), any(), anyString());
        verify(subagentRunMapper, never()).insertRun(any());
    }

    @Test
    void 全部失败_团队failed并触发汇总() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(10))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(member("failed"), member("lost")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("failed"), eq(1), any(), isNull()))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("failed"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
    }

    @Test
    void 零成员启动超过60秒_置failed与成员未能启动_不汇总() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(61))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of());
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("failed"), eq(1), any(), eq("成员未能启动")))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("failed"), eq(1), any(), eq("成员未能启动"));
        verify(gateway, never()).summarize(anyString(), any());
    }

    @Test
    void 零成员但未满60秒_继续等待不处理() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(10))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of());

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper, never()).finishRunning(anyString(), any(), anyString(), anyInt(), any(), any());
    }

    @Test
    void 超过15分钟_在跑成员置团队运行超时后再算终态() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusMinutes(16))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(member("completed"), member("running")),
                List.of(member("completed"), member("failed")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull()))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(subagentRunMapper).failActiveByTeamRun(TENANT, RUN_ID, "团队运行超时");
        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
    }

    @Test
    void CAS失败不触发汇总() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(10))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("completed")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull()))
            .thenReturn(0);

        watcher(Runnable::run).tickOnce();

        verify(gateway, never()).summarize(anyString(), any());
        verify(gateway, never()).fallback(anyString(), any(), anyString());
    }

    @Test
    void 汇总线程拒绝_记系统繁忙并走兜底() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(10))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("completed")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull()))
            .thenReturn(1);
        Executor rejecting = cmd -> {
            throw new RejectedExecutionException("busy");
        };

        watcher(rejecting).tickOnce();

        verify(gateway).fallback(TENANT, RUN_ID, "系统繁忙");
    }

    @Test
    void 超过15分钟_先级联停止成员再置超时_再算终态() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusMinutes(16))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID))
            .thenReturn(List.of(member("completed"), member("running")),
                List.of(member("completed"), member("failed")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull()))
            .thenReturn(1);
        com.smartdock.assistant.engine.subagent.SubagentRunnerService runnerService =
            mock(com.smartdock.assistant.engine.subagent.SubagentRunnerService.class);
        ExpertTeamRunWatcher w = watcher(Runnable::run);
        w.setRunnerService(runnerService);

        w.tickOnce();

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(runnerService, subagentRunMapper);
        order.verify(runnerService).stopChildrenByTeamRun(TENANT, 7L, RUN_ID);
        order.verify(subagentRunMapper).failActiveByTeamRun(TENANT, RUN_ID, "团队运行超时");
        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
    }

    @Test
    void 超过一批_下一轮从上次游标继续扫描不饿死后面的行() {
        when(teamRunMapper.listRunningAfter(0L, 20))
            .thenReturn(List.of(run(RUN_ID, T0.minusSeconds(10)), run(56L, T0.minusSeconds(10))));
        when(teamRunMapper.listRunningAfter(56L, 20)).thenReturn(List.of(run(57L, T0.minusSeconds(10))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("running")));
        when(subagentRunMapper.selectByTeamRunId(TENANT, 56L)).thenReturn(List.of(member("running")));
        when(subagentRunMapper.selectByTeamRunId(TENANT, 57L)).thenReturn(List.of(member("completed")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(57L), eq("completed"), eq(1), any(), isNull()))
            .thenReturn(1);
        ExpertTeamRunWatcher w = watcher(Runnable::run);

        w.tickOnce();
        w.tickOnce();

        verify(teamRunMapper).listRunningAfter(56L, 20);
        verify(gateway).summarize(TENANT, 57L);
    }

    @Test
    void 汇总执行包动态租户上下文() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(10))));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("completed")));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull()))
            .thenReturn(1);
        java.util.List<String> scoped = new java.util.ArrayList<>();
        ExpertTeamRunWatcher w = watcher(Runnable::run);
        w.setTenantScope((tenantId, action) -> {
            scoped.add(tenantId);
            action.run();
        });

        w.tickOnce();

        org.assertj.core.api.Assertions.assertThat(scoped).containsExactly(TENANT);
        verify(gateway).summarize(TENANT, RUN_ID);
    }

    @Test
    void 没有running行_不做任何事() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of());
        watcher(Runnable::run).tickOnce();
        verify(subagentRunMapper, never()).selectByTeamRunId(anyString(), any());
        verify(gateway, never()).summarize(anyString(), any());
    }

    // ---- Issue #1：计划成员没写出运行行时，watcher 必须按 plan_json 对账 ----

    private static final String PLAN_AB =
        "{\"members\":[{\"expertId\":\"1\",\"name\":\"A\"},{\"expertId\":\"2\",\"name\":\"B\"}]}";

    @Test
    void 计划成员缺行_超过60秒宽限_缺的按failed计入_终态partial并汇总() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusMinutes(2), PLAN_AB)));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("completed", 1L)));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull()))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
    }

    @Test
    void 计划成员缺行_未满60秒宽限_继续等待不收尾() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(30), PLAN_AB)));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("completed", 1L)));

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper, never()).finishRunning(anyString(), any(), anyString(), anyInt(), any(), any());
        verify(gateway, never()).summarize(anyString(), any());
    }

    @Test
    void 计划成员全部缺行_超过60秒_团队failed不汇总() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusSeconds(61), PLAN_AB)));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of());
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("failed"), eq(1), any(), eq("成员未能启动")))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("failed"), eq(1), any(), eq("成员未能启动"));
        verify(gateway, never()).summarize(anyString(), any());
    }

    @Test
    void 计划成员缺行_超过15分钟_无在跑成员_仍按partial收尾并汇总() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusMinutes(16), PLAN_AB)));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("completed", 1L)));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull()))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(subagentRunMapper, never()).failActiveByTeamRun(anyString(), any(), anyString());
        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("partial"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
    }

    @Test
    void plan_json为空_沿用旧行为不按计划对账() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(T0.minusMinutes(2), "")));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("completed", 1L)));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull()))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
    }

    @Test
    void 计划成员缺行_started_at为空_无法判宽限_沿用旧行为不按计划对账() {
        when(teamRunMapper.listRunningAfter(0L, 20)).thenReturn(List.of(run(null, PLAN_AB)));
        when(subagentRunMapper.selectByTeamRunId(TENANT, RUN_ID)).thenReturn(List.of(member("completed", 1L)));
        when(teamRunMapper.finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull()))
            .thenReturn(1);

        watcher(Runnable::run).tickOnce();

        verify(teamRunMapper).finishRunning(eq(TENANT), eq(RUN_ID), eq("completed"), eq(1), any(), isNull());
        verify(gateway).summarize(TENANT, RUN_ID);
    }
}
