package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.domain.vo.AssistantSubagentStopVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentTodoItemVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 子智能体停止/待办写服务纯单测（WP-A，2026-12-19）：归属 404、终态幂等、waiting 直取消 +
 * done 事件、本实例运行器取消、跨实例 409、竞态回读与待办 jsonb 落库。
 */
@Tag("local")
class AssistantSubagentRunServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th-1";
    private static final String RUN = "r1";

    private final AssistantSubagentRunMapper runMapper = mock(AssistantSubagentRunMapper.class);
    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SubagentRunControl> provider = mock(ObjectProvider.class);
    private final SubagentRunControl control = mock(SubagentRunControl.class);

    private AssistantSubagentRunService svc() {
        return new AssistantSubagentRunService(runMapper, conversationMapper, provider);
    }

    @BeforeEach
    void owned() {
        AssistantConversation conv = new AssistantConversation();
        conv.setThreadId(THREAD);
        conv.setUserId(USER);
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv);
    }

    private static AssistantSubagentRun run(String status) {
        AssistantSubagentRun r = new AssistantSubagentRun();
        r.setId(100L);
        r.setTenantId(TENANT);
        r.setUserId(USER);
        r.setParentThreadId(THREAD);
        r.setSubagentRunId(RUN);
        r.setDefId(10L);
        r.setDefSlug("weekly");
        r.setDefName("周报助手");
        r.setStatus(status);
        r.setTaskText("写周报");
        r.setOwnerInstance("instance-a");
        return r;
    }

    @Test
    void 停止_缺threadId或runId400() {
        assertThatThrownBy(() -> svc().stop(TENANT, USER, null, RUN))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> svc().stop(TENANT, USER, THREAD, " "))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        verifyNoInteractions(runMapper, provider);
    }

    @Test
    void 停止_会话不存在或非本人404_run归属不符也404() {
        when(conversationMapper.selectByThread(TENANT, "th-none")).thenReturn(null);
        assertThatThrownBy(() -> svc().stop(TENANT, USER, "th-none", RUN))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                assertThat(((ServiceException) e).getMessage()).isEqualTo("会话不存在或无权访问");
            });

        assertThatThrownBy(() -> svc().stop(TENANT, 999L, THREAD, RUN))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
        verifyNoInteractions(runMapper, provider);

        // run 不存在 / 别的父会话 / 别的 user → 一律 404，不泄露归属
        when(runMapper.selectByRunId(TENANT, "missing")).thenReturn(null);
        when(runMapper.selectByRunId(TENANT, "other-thread")).thenAnswer(inv -> {
            AssistantSubagentRun r = run("running");
            r.setParentThreadId("th-other");
            return r;
        });
        when(runMapper.selectByRunId(TENANT, "other-user")).thenAnswer(inv -> {
            AssistantSubagentRun r = run("running");
            r.setUserId(999L);
            return r;
        });
        for (String rid : List.of("missing", "other-thread", "other-user")) {
            assertThatThrownBy(() -> svc().stop(TENANT, USER, THREAD, rid))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                    assertThat(((ServiceException) e).getMessage()).isEqualTo("子智能体运行不存在或无权访问");
                });
        }
        verify(runMapper, never()).requestCancel(eq(TENANT), any());
        verify(runMapper, never()).cancelWaitingWithDoneEvent(eq(TENANT), any(), anyLong(), any());
        verifyNoInteractions(provider);
    }

    @Test
    void 停止_终态幂等返回200当前状态_不写库不通知运行器() {
        for (String terminal : List.of("completed", "failed", "cancelled", "lost")) {
            when(runMapper.selectByRunId(TENANT, RUN)).thenReturn(run(terminal));
            AssistantSubagentStopVo vo = svc().stop(TENANT, USER, THREAD, RUN);
            assertThat(vo.runId()).isEqualTo(RUN);
            assertThat(vo.status()).isEqualTo(terminal);
            assertThat(vo.message()).contains("已结束");
        }
        verify(runMapper, never()).requestCancel(eq(TENANT), any());
        verify(runMapper, never()).cancelWaitingWithDoneEvent(eq(TENANT), any(), anyLong(), any());
        verifyNoInteractions(control);
    }

    @Test
    void 停止_本实例running或blocked_置cancelRequested并通知运行器() {
        when(provider.getIfAvailable()).thenReturn(control);
        when(control.owns(RUN)).thenReturn(true);
        when(runMapper.requestCancel(TENANT, RUN)).thenReturn(1);
        for (String active : List.of("running", "blocked")) {
            when(runMapper.selectByRunId(TENANT, RUN)).thenReturn(run(active));
            AssistantSubagentStopVo vo = svc().stop(TENANT, USER, THREAD, RUN);
            assertThat(vo.status()).isEqualTo(active);
            assertThat(vo.message()).contains("已请求停止");
        }
        verify(runMapper, org.mockito.Mockito.times(2)).requestCancel(TENANT, RUN);
        verify(control, org.mockito.Mockito.times(2)).requestStop(RUN);
        verify(runMapper, never()).cancelWaitingWithDoneEvent(eq(TENANT), any(), anyLong(), any());
    }

    @Test
    void 停止_跨实例或无运行器_running返回409不写取消标记() {
        when(runMapper.selectByRunId(TENANT, RUN)).thenReturn(run("running"));
        when(provider.getIfAvailable()).thenReturn(null).thenReturn(control);
        when(control.owns(RUN)).thenReturn(false);

        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> svc().stop(TENANT, USER, THREAD, RUN))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(409);
                    assertThat(((ServiceException) e).getMessage())
                        .isEqualTo("子智能体在另一个实例上运行，请稍后重试");
                });
        }
        verify(runMapper, never()).requestCancel(eq(TENANT), any());
        verify(runMapper, never()).cancelWaitingWithDoneEvent(eq(TENANT), any(), anyLong(), any());
        verify(control, never()).requestStop(any());
    }

    @Test
    void 停止_waiting非本实例_单条原子SQL取消并补done事件() {
        when(provider.getIfAvailable()).thenReturn(null);
        when(runMapper.selectByRunId(TENANT, RUN)).thenReturn(run("waiting"));
        when(runMapper.cancelWaitingWithDoneEvent(eq(TENANT), eq(RUN), anyLong(), any())).thenReturn(1);

        AssistantSubagentStopVo vo = svc().stop(TENANT, USER, THREAD, RUN);

        assertThat(vo.runId()).isEqualTo(RUN);
        assertThat(vo.status()).isEqualTo("cancelled");
        assertThat(vo.message()).isEqualTo("已取消排队中的子智能体");
        ArgumentCaptor<Long> eventId = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(runMapper).cancelWaitingWithDoneEvent(eq(TENANT), eq(RUN), eventId.capture(), payload.capture());
        assertThat(eventId.getValue()).isNotNull();
        assertThat(payload.getValue()).contains("\"status\":\"cancelled\"")
            .contains("\"elapsedMs\":0").contains("\"usage\":null");
        verify(runMapper, never()).requestCancel(eq(TENANT), any());
        verify(runMapper, never()).updateSeq(eq(TENANT), any(), anyLong());
        verifyNoInteractions(control);
    }

    @Test
    void 停止_waiting非本实例_原子SQL失败返回500不得伪报成功() {
        when(provider.getIfAvailable()).thenReturn(null);
        when(runMapper.selectByRunId(TENANT, RUN)).thenReturn(run("waiting"));
        when(runMapper.cancelWaitingWithDoneEvent(eq(TENANT), eq(RUN), anyLong(), any()))
            .thenThrow(new RuntimeException("db down"));

        assertThatThrownBy(() -> svc().stop(TENANT, USER, THREAD, RUN))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(500);
                assertThat(((ServiceException) e).getMessage()).contains("取消排队中的子智能体失败");
            });
        verifyNoInteractions(control);
    }

    @Test
    void 停止_waiting本实例持有_置标记并通知运行器() {
        when(provider.getIfAvailable()).thenReturn(control);
        when(control.owns(RUN)).thenReturn(true);
        when(runMapper.selectByRunId(TENANT, RUN)).thenReturn(run("waiting"));
        when(runMapper.requestCancel(TENANT, RUN)).thenReturn(1);

        AssistantSubagentStopVo vo = svc().stop(TENANT, USER, THREAD, RUN);

        assertThat(vo.status()).isEqualTo("waiting");
        assertThat(vo.message()).contains("已请求停止");
        verify(runMapper).requestCancel(TENANT, RUN);
        verify(control).requestStop(RUN);
        verify(runMapper, never()).cancelWaitingWithDoneEvent(eq(TENANT), any(), anyLong(), any());
    }

    @Test
    void 停止_竞态回读终态返回幂等_否则409() {
        when(provider.getIfAvailable()).thenReturn(control);
        when(control.owns(RUN)).thenReturn(true);
        when(runMapper.requestCancel(TENANT, RUN)).thenReturn(0);
        // 第一次读 running，requestCancel=0 后回读 completed
        when(runMapper.selectByRunId(TENANT, RUN))
            .thenReturn(run("running"))
            .thenReturn(run("completed"));
        AssistantSubagentStopVo vo = svc().stop(TENANT, USER, THREAD, RUN);
        assertThat(vo.status()).isEqualTo("completed");
        assertThat(vo.message()).contains("已结束");
        verify(control, never()).requestStop(any());

        // 回读仍非终态 → 409
        reset(runMapper);
        when(runMapper.selectByRunId(TENANT, RUN)).thenReturn(run("running"));
        when(runMapper.requestCancel(TENANT, RUN)).thenReturn(0);
        assertThatThrownBy(() -> svc().stop(TENANT, USER, THREAD, RUN))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
    }

    @Test
    void 停止_waiting直取消竞态_已终态返回幂等_仍等待则409() {
        when(provider.getIfAvailable()).thenReturn(null);
        when(runMapper.selectByRunId(TENANT, RUN))
            .thenReturn(run("waiting"))
            .thenReturn(run("cancelled"));
        when(runMapper.cancelWaitingWithDoneEvent(eq(TENANT), eq(RUN), anyLong(), any())).thenReturn(0);
        AssistantSubagentStopVo vo = svc().stop(TENANT, USER, THREAD, RUN);
        assertThat(vo.status()).isEqualTo("cancelled");
        assertThat(vo.message()).contains("已结束");

        reset(runMapper);
        when(runMapper.selectByRunId(TENANT, RUN))
            .thenReturn(run("waiting"))
            .thenReturn(run("waiting"));
        when(runMapper.cancelWaitingWithDoneEvent(eq(TENANT), eq(RUN), anyLong(), any())).thenReturn(0);
        assertThatThrownBy(() -> svc().stop(TENANT, USER, THREAD, RUN))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
    }

    @Test
    void 待办落库_序列化jsonb_缺失run404_终态409_缺runId400() {
        when(runMapper.updateTodo(eq(TENANT), eq(RUN), any())).thenReturn(1);
        List<AssistantSubagentTodoItemVo> items = List.of(
            new AssistantSubagentTodoItemVo("写提纲", "pending", "high"),
            new AssistantSubagentTodoItemVo("发周报", "done", "low"));
        svc().saveTodo(TENANT, " " + RUN, items);
        verify(runMapper).updateTodo(TENANT, RUN,
            "[{\"content\":\"写提纲\",\"status\":\"pending\",\"priority\":\"high\"},"
                + "{\"content\":\"发周报\",\"status\":\"done\",\"priority\":\"low\"}]");

        when(runMapper.updateTodo(eq(TENANT), eq("missing"), any())).thenReturn(0);
        assertThatThrownBy(() -> svc().saveTodo(TENANT, "missing", items))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
        assertThatThrownBy(() -> svc().saveTodo(TENANT, " ", items))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        // updateTodo 带终态谓词后返回 0：回读区分「不存在(404)」与「已终态(409)」
        when(runMapper.updateTodo(eq(TENANT), eq("ended"), any())).thenReturn(0);
        when(runMapper.selectByRunId(TENANT, "ended")).thenReturn(run("cancelled"));
        assertThatThrownBy(() -> svc().saveTodo(TENANT, "ended", items))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(409);
                assertThat(((ServiceException) e).getMessage()).contains("已结束");
            });
    }

    @Test
    void 生产注册只读守卫兜底_裸runId按租户与存在性拒绝() {
        when(runMapper.countRun(TENANT, RUN)).thenReturn(1);
        when(runMapper.countRun("t2", RUN)).thenReturn(0);
        when(runMapper.countRun(TENANT, "th-normal")).thenReturn(0);
        svc().registerReadOnlyGuardLookup();
        try {
            assertThatThrownBy(() -> SubagentReadOnlyGuard.assertNotSubagentThread(TENANT, RUN))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
            assertThatCode(() -> SubagentReadOnlyGuard.assertNotSubagentThread(TENANT, "th-normal"))
                .doesNotThrowAnyException();
            assertThatCode(() -> SubagentReadOnlyGuard.assertNotSubagentThread("t2", RUN))
                .doesNotThrowAnyException();
        } finally {
            SubagentReadOnlyGuard.configureRunIdLookup(null);
        }
    }
}
