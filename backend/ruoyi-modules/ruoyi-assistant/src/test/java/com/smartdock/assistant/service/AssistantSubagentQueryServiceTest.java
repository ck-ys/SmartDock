package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.AssistantSubagentEvent;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.domain.vo.AssistantSubagentDirectoryVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentEventVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentEventsVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentRunVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 子智能体运行查询纯单测（WP-A，2026-12-19）：目录分页（默认 20 / 封顶 100）、
 * 归属与租户校验（一律 404 防探测）、事件增量（afterSeq/limit/nextSeq/done）、
 * 事件组装（待办 / 已编辑文件 diff）与坏 payload 容错。
 */
@Tag("local")
class AssistantSubagentQueryServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th-1";

    private final AssistantSubagentRunMapper runMapper = mock(AssistantSubagentRunMapper.class);
    private final AssistantSubagentEventMapper eventMapper = mock(AssistantSubagentEventMapper.class);
    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);

    private AssistantSubagentQueryService svc() {
        return new AssistantSubagentQueryService(runMapper, eventMapper, defMapper, conversationMapper);
    }

    private void ownedThread() {
        AssistantConversation conv = new AssistantConversation();
        conv.setThreadId(THREAD);
        conv.setUserId(USER);
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv);
    }

    private static AssistantSubagentRun run(String runId, String thread, Long user, String status) {
        AssistantSubagentRun r = new AssistantSubagentRun();
        r.setId(100L);
        r.setTenantId(TENANT);
        r.setUserId(user);
        r.setParentThreadId(thread);
        r.setParentRunId("parent-run");
        r.setSubagentRunId(runId);
        r.setDefId(10L);
        r.setDefSlug("weekly");
        r.setDefName("周报助手");
        r.setStatus(status);
        r.setTaskText("写周报");
        r.setLatestAction("正在读文件");
        r.setResultSummary("completed".equals(status) ? "完成" : null);
        r.setErrorMessage(null);
        r.setStartedAt(LocalDateTime.of(2026, 12, 19, 10, 0));
        r.setEndedAt("completed".equals(status) ? LocalDateTime.of(2026, 12, 19, 10, 1) : null);
        r.setElapsedMs("completed".equals(status) ? 60000L : null);
        r.setUpdateTime(LocalDateTime.of(2026, 12, 19, 10, 1));
        return r;
    }

    private static AssistantSubagentDef def(Long id, String color) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(id);
        d.setColor(color);
        return d;
    }

    private static AssistantSubagentEvent event(String runId, int seq, String type, String payload) {
        AssistantSubagentEvent e = new AssistantSubagentEvent();
        e.setId((long) seq);
        e.setTenantId(TENANT);
        e.setUserId(USER);
        e.setParentThreadId(THREAD);
        e.setSubagentRunId(runId);
        e.setSeq(seq);
        e.setType(type);
        e.setPayloadJson(payload);
        e.setCreateTime(LocalDateTime.of(2026, 12, 19, 10, 0, seq));
        return e;
    }

    private static AssistantSubagentEventMapper.FileEditTotal editTotal(String runId, String path,
                                                                        Long added, Long removed) {
        AssistantSubagentEventMapper.FileEditTotal total = new AssistantSubagentEventMapper.FileEditTotal();
        total.setSubagentRunId(runId);
        total.setPath(path);
        total.setAdded(added);
        total.setRemoved(removed);
        return total;
    }

    // ------------------------------------------------------------------

    @Test
    void 目录_默认20分页_running按活跃_ended分页hasMore按总数() {
        ownedThread();
        AssistantSubagentRun active1 = run("r-active1", THREAD, USER, "running");
        AssistantSubagentRun active2 = run("r-active2", THREAD, USER, "waiting");
        AssistantSubagentRun ended1 = run("r-ended1", THREAD, USER, "completed");
        when(runMapper.selectActiveByThread(TENANT, THREAD, 20)).thenReturn(List.of(active1, active2));
        when(runMapper.countEndedByThread(TENANT, THREAD)).thenReturn(25L);
        when(runMapper.selectEndedByThread(TENANT, THREAD, 20, 0L)).thenReturn(List.of(ended1));
        when(defMapper.selectByTenantAndIds(eq(TENANT), anyCollection())).thenReturn(List.of(def(10L, "#123456")));
        when(eventMapper.selectAssemblyEvents(eq(TENANT), eq(THREAD), anyList())).thenReturn(List.of());

        AssistantSubagentDirectoryVo vo = svc().directory(TENANT, USER, THREAD, null, 1, 20, null);

        assertThat(vo.running()).extracting(AssistantSubagentRunVo::runId)
            .containsExactly("r-active1", "r-active2");
        assertThat(vo.ended()).extracting(AssistantSubagentRunVo::runId).containsExactly("r-ended1");
        assertThat(vo.endedTotal()).isEqualTo(25);
        assertThat(vo.hasMoreEnded()).isTrue();
        assertThat(vo.page()).isEqualTo(1);
        assertThat(vo.pageSize()).isEqualTo(20);
        assertThat(vo.detail()).isNull();
        assertThat(vo.running().get(0).status()).isEqualTo("running");
        assertThat(vo.running().get(0).color()).isEqualTo("#123456");
        assertThat(vo.running().get(0).slug()).isEqualTo("weekly");
        assertThat(vo.running().get(0).name()).isEqualTo("周报助手");
        assertThat(vo.running().get(1).status()).isEqualTo("waiting");
        assertThat(vo.ended().get(0).resultSummary()).isEqualTo("完成");
        assertThat(vo.ended().get(0).elapsedMs()).isEqualTo(60000L);
        verify(runMapper).selectActiveByThread(TENANT, THREAD, 20);
        verify(runMapper).selectEndedByThread(TENANT, THREAD, 20, 0L);
    }

    @Test
    void 目录_封顶100_翻页offset_与分组边界() {
        ownedThread();
        when(runMapper.selectActiveByThread(eq(TENANT), eq(THREAD), anyInt())).thenReturn(List.of());
        when(runMapper.countEndedByThread(TENANT, THREAD)).thenReturn(250L);
        when(runMapper.selectEndedByThread(eq(TENANT), eq(THREAD), anyInt(), anyLong())).thenReturn(List.of());
        when(defMapper.selectByTenantAndIds(eq(TENANT), anyCollection())).thenReturn(List.of());
        when(eventMapper.selectAssemblyEvents(eq(TENANT), eq(THREAD), anyList())).thenReturn(List.of());

        // pageSize 超上限 → 封顶 100；page=2 → offset=(2-1)*100
        AssistantSubagentDirectoryVo capped = svc().directory(TENANT, USER, THREAD, "all", 2, 500, null);
        assertThat(capped.pageSize()).isEqualTo(100);
        assertThat(capped.page()).isEqualTo(2);
        assertThat(capped.hasMoreEnded()).isTrue();
        verify(runMapper).selectActiveByThread(TENANT, THREAD, 100);
        verify(runMapper).selectEndedByThread(TENANT, THREAD, 100, 100L);

        // pageSize<=0 → 默认 20；page<1 → 1
        reset(runMapper, defMapper, eventMapper);
        ownedThread();
        when(runMapper.selectActiveByThread(TENANT, THREAD, 20)).thenReturn(List.of());
        when(runMapper.countEndedByThread(TENANT, THREAD)).thenReturn(3L);
        when(runMapper.selectEndedByThread(TENANT, THREAD, 20, 0L)).thenReturn(List.of(
            run("r-e1", THREAD, USER, "completed"), run("r-e2", THREAD, USER, "failed"),
            run("r-e3", THREAD, USER, "cancelled")));
        when(defMapper.selectByTenantAndIds(eq(TENANT), anyCollection())).thenReturn(List.of());
        when(eventMapper.selectAssemblyEvents(eq(TENANT), eq(THREAD), anyList())).thenReturn(List.of());
        AssistantSubagentDirectoryVo defaults = svc().directory(TENANT, USER, THREAD, null, -2, 0, null);
        assertThat(defaults.page()).isEqualTo(1);
        assertThat(defaults.pageSize()).isEqualTo(20);
        assertThat(defaults.endedTotal()).isEqualTo(3L);
        assertThat(defaults.hasMoreEnded()).isFalse();

        // group=running：不分页（取前 100 活跃），不查 ended
        reset(runMapper, defMapper, eventMapper);
        ownedThread();
        when(runMapper.selectActiveByThread(TENANT, THREAD, 100)).thenReturn(List.of());
        AssistantSubagentDirectoryVo onlyRunning = svc().directory(TENANT, USER, THREAD, "running", 1, 20, null);
        assertThat(onlyRunning.running()).isEmpty();
        assertThat(onlyRunning.ended()).isEmpty();
        assertThat(onlyRunning.endedTotal()).isZero();
        assertThat(onlyRunning.hasMoreEnded()).isFalse();
        verify(runMapper, never()).countEndedByThread(TENANT, THREAD);
        verify(runMapper, never()).selectEndedByThread(eq(TENANT), eq(THREAD), anyInt(), anyLong());
    }

    @Test
    void 目录_非法group400_缺threadId400_会话不存在或非本人404() {
        assertThatThrownBy(() -> svc().directory(TENANT, USER, null, "all", 1, 20, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> svc().directory(TENANT, USER, THREAD, "all", 1, 20, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                assertThat(((ServiceException) e).getMessage()).isEqualTo("会话不存在或无权访问");
            });

        ownedThread();
        assertThatThrownBy(() -> svc().directory(TENANT, USER, THREAD, "bogus", 1, 20, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> svc().directory(TENANT, 999L, THREAD, "all", 1, 20, null))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                assertThat(((ServiceException) e).getMessage()).isEqualTo("会话不存在或无权访问");
            });
        verifyNoInteractions(runMapper, eventMapper, defMapper);
    }

    @Test
    void 目录_runId单查_非本人或错会话一律404_返回detail不查列表() {
        ownedThread();
        AssistantSubagentRun mine = run("r1", THREAD, USER, "running");
        when(runMapper.selectByRunId(TENANT, "r1")).thenReturn(mine);
        when(defMapper.selectByTenantAndIds(eq(TENANT), anyCollection())).thenReturn(List.of(def(10L, "#fff")));
        when(eventMapper.selectAssemblyEvents(eq(TENANT), eq(THREAD), anyList())).thenReturn(List.of());

        AssistantSubagentDirectoryVo vo = svc().directory(TENANT, USER, THREAD, null, 1, 20, "r1");
        assertThat(vo.running()).isEmpty();
        assertThat(vo.ended()).isEmpty();
        assertThat(vo.detail()).isNotNull();
        assertThat(vo.detail().runId()).isEqualTo("r1");
        assertThat(vo.detail().color()).isEqualTo("#fff");
        verify(runMapper, never()).selectActiveByThread(eq(TENANT), eq(THREAD), anyInt());
        verify(runMapper, never()).selectEndedByThread(eq(TENANT), eq(THREAD), anyInt(), anyLong());

        // 别的用户的 run / 别的会话的 run / 不存在 → 404
        when(runMapper.selectByRunId(TENANT, "other-user")).thenReturn(run("other-user", THREAD, 999L, "running"));
        when(runMapper.selectByRunId(TENANT, "other-thread")).thenReturn(run("other-thread", "th-2", USER, "running"));
        when(runMapper.selectByRunId(TENANT, "missing")).thenReturn(null);
        for (String rid : List.of("other-user", "other-thread", "missing")) {
            assertThatThrownBy(() -> svc().directory(TENANT, USER, THREAD, null, 1, 20, rid))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> {
                    assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                    assertThat(((ServiceException) e).getMessage()).isEqualTo("子智能体运行不存在或无权访问");
                });
        }
        // 租户谓词必须带当前租户
        verify(runMapper).selectByRunId(TENANT, "other-user");
    }

    @Test
    void 目录_定义颜色失效回默认色() {
        ownedThread();
        AssistantSubagentRun active = run("r1", THREAD, USER, "running");
        when(runMapper.selectActiveByThread(TENANT, THREAD, 20)).thenReturn(List.of(active));
        when(runMapper.countEndedByThread(TENANT, THREAD)).thenReturn(0L);
        when(runMapper.selectEndedByThread(TENANT, THREAD, 20, 0L)).thenReturn(List.of());
        when(defMapper.selectByTenantAndIds(eq(TENANT), anyCollection())).thenReturn(List.of());
        when(eventMapper.selectAssemblyEvents(eq(TENANT), eq(THREAD), anyList())).thenReturn(List.of());

        AssistantSubagentDirectoryVo vo = svc().directory(TENANT, USER, THREAD, "all", 1, 20, null);
        assertThat(vo.running()).hasSize(1);
        assertThat(vo.running().get(0).color()).isEqualTo("#2f5fd0");
    }

    @Test
    void 事件增量_limit封顶500_afterSeq负数归一_nextSeq与done() {
        ownedThread();
        AssistantSubagentRun running = run("r1", THREAD, USER, "running");
        when(runMapper.selectByRunId(TENANT, "r1")).thenReturn(running);
        AssistantSubagentEvent e1 = event("r1", 1, "tool_call",
            "{\"tool\":\"read_file\",\"args\":{\"path\":\"a.md\"},\"callId\":\"c1\"}");
        AssistantSubagentEvent e2 = event("r1", 2, "text", "{\"delta\":\"hi\"}");
        when(eventMapper.selectAfterSeq(TENANT, THREAD, "r1", 0, 500)).thenReturn(List.of(e1, e2));

        AssistantSubagentEventsVo vo = svc().events(TENANT, USER, THREAD, "r1", -3L, 9999);
        assertThat(vo.events()).hasSize(2);
        assertThat(vo.events().get(0).seq()).isEqualTo(1);
        assertThat(vo.events().get(0).type()).isEqualTo("tool_call");
        assertThat(vo.events().get(0).payload()).containsEntry("tool", "read_file");
        assertThat(vo.events().get(0).createdAt()).isEqualTo(e1.getCreateTime());
        assertThat(vo.events().get(1).payload()).containsEntry("delta", "hi");
        assertThat(vo.nextSeq()).isEqualTo(2);
        assertThat(vo.status()).isEqualTo("running");
        assertThat(vo.done()).isFalse();
        verify(eventMapper).selectAfterSeq(TENANT, THREAD, "r1", 0, 500);

        // 终态 + 无新事件：events=[]，nextSeq 保持 afterSeq，done=true
        reset(runMapper, eventMapper);
        ownedThread();
        AssistantSubagentRun completed = run("r1", THREAD, USER, "completed");
        when(runMapper.selectByRunId(TENANT, "r1")).thenReturn(completed);
        when(eventMapper.selectAfterSeq(TENANT, THREAD, "r1", 5, 500)).thenReturn(List.of());
        AssistantSubagentEventsVo empty = svc().events(TENANT, USER, THREAD, "r1", 5L, 0);
        assertThat(empty.events()).isEmpty();
        assertThat(empty.nextSeq()).isEqualTo(5);
        assertThat(empty.status()).isEqualTo("completed");
        assertThat(empty.done()).isTrue();
    }

    @Test
    void 事件增量_非父会话或错run404_缺runId400() {
        ownedThread();
        assertThatThrownBy(() -> svc().events(TENANT, USER, THREAD, " ", 0, 10))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        when(runMapper.selectByRunId(TENANT, "r-x")).thenReturn(run("r-x", "th-other", USER, "running"));
        assertThatThrownBy(() -> svc().events(TENANT, USER, THREAD, "r-x", 0, 10))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> {
                assertThat(((ServiceException) e).getCode()).isEqualTo(404);
                assertThat(((ServiceException) e).getMessage()).isEqualTo("子智能体运行不存在或无权访问");
            });
        assertThatThrownBy(() -> svc().detail(TENANT, 999L, THREAD, "r-x"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(404));
    }

    @Test
    void 组装_待办取最后todo事件_缺失回退run字段_空清单覆盖回退() {
        AssistantSubagentRun r = run("r1", THREAD, USER, "running");
        r.setTodoItems("[{\"content\":\"回退项\",\"status\":\"pending\",\"priority\":\"high\"}]");

        List<AssistantSubagentEvent> twoTodos = List.of(
            event("r1", 1, "todo",
                "{\"items\":[{\"content\":\"旧1\",\"status\":\"pending\",\"priority\":\"high\"}]}"),
            event("r1", 2, "todo",
                "{\"items\":[{\"content\":\"新1\",\"status\":\"done\",\"priority\":\"low\"},"
                    + "{\"content\":\"新2\",\"status\":\"pending\",\"priority\":\"mid\"}]}"));
        AssistantSubagentRunVo vo = AssistantSubagentQueryService.assembleRun(r, "#000", twoTodos);
        assertThat(vo.todoItems()).hasSize(2);
        assertThat(vo.todoItems().get(0).content()).isEqualTo("新1");
        assertThat(vo.todoItems().get(0).status()).isEqualTo("done");
        assertThat(vo.todoItems().get(0).priority()).isEqualTo("low");
        assertThat(vo.todoItems().get(1).content()).isEqualTo("新2");

        AssistantSubagentRunVo fallback = AssistantSubagentQueryService.assembleRun(r, null, List.of());
        assertThat(fallback.todoItems()).hasSize(1);
        assertThat(fallback.todoItems().get(0).content()).isEqualTo("回退项");
        assertThat(fallback.color()).isEqualTo("#2f5fd0");

        AssistantSubagentRunVo cleared = AssistantSubagentQueryService.assembleRun(r, "#000",
            List.of(event("r1", 3, "todo", "{\"items\":[]}")));
        assertThat(cleared.todoItems()).isEmpty();

        r.setTodoItems("{\"items\":[{\"content\":\"对象包数组\",\"status\":\"pending\",\"priority\":\"high\"}]}");
        AssistantSubagentRunVo wrapped = AssistantSubagentQueryService.assembleRun(r, "#000", List.of());
        assertThat(wrapped.todoItems()).extracting(t -> t.content()).containsExactly("对象包数组");
    }

    @Test
    void 组装_已编辑文件同path取最新diff_最多12行_坏payload忽略() {
        AssistantSubagentRun r = run("r1", THREAD, USER, "running");
        StringBuilder many = new StringBuilder("[");
        for (int i = 0; i < 15; i++) {
            if (i > 0) {
                many.append(',');
            }
            many.append("{\"type\":\"add\",\"text\":\"line").append(i).append("\"}");
        }
        many.append(']');
        String payloadV1 = "{\"path\":\"notes/a.md\",\"added\":1,\"removed\":0,\"version\":1,"
            + "\"diff\":[{\"type\":\"add\",\"text\":\"v1\"}],\"lines\":1}";
        String payloadV2 = "{\"path\":\"notes/a.md\",\"added\":2,\"removed\":1,\"version\":2,"
            + "\"diff\":" + many + ",\"lines\":3}";
        String payloadOther = "{\"path\":\"notes/b.md\",\"added\":1,\"removed\":0,\"version\":1,"
            + "\"diff\":[{\"type\":\"weird\",\"text\":\"x\"}],\"lines\":1}";
        List<AssistantSubagentEvent> events = List.of(
            event("r1", 1, "file_edit", payloadV1),
            event("r1", 2, "file_edit", "not-json"),
            event("r1", 3, "file_edit", payloadV2),
            event("r1", 4, "file_edit", payloadOther));

        AssistantSubagentRunVo vo = AssistantSubagentQueryService.assembleRun(r, "#000", events);

        assertThat(vo.editedFiles()).hasSize(2);
        assertThat(vo.editedFiles().get(0).path()).isEqualTo("notes/a.md");
        assertThat(vo.editedFiles().get(0).version()).isEqualTo(2);
        // 同一路径多次 file_edit：行差跨事件累加（与前端 runEditedFiles 同口径；diff 预览/版本仍取最新）
        assertThat(vo.editedFiles().get(0).added()).isEqualTo(3);
        assertThat(vo.editedFiles().get(0).removed()).isEqualTo(1);
        assertThat(vo.editedFiles().get(0).diff()).hasSize(12);
        assertThat(vo.editedFiles().get(0).diff().get(0).type()).isEqualTo("add");
        assertThat(vo.editedFiles().get(0).diff().get(0).text()).isEqualTo("line0");
        assertThat(vo.editedFiles().get(1).path()).isEqualTo("notes/b.md");
        assertThat(vo.editedFiles().get(1).diff().get(0).type()).isEqualTo("same");
    }

    @Test
    void 目录组装_每run有界事件窗口下最新todo与各path最新file_edit仍正确() {
        ownedThread();
        AssistantSubagentRun active = run("r-bound", THREAD, USER, "running");
        when(runMapper.selectActiveByThread(TENANT, THREAD, 20)).thenReturn(List.of(active));
        when(runMapper.countEndedByThread(TENANT, THREAD)).thenReturn(0L);
        when(runMapper.selectEndedByThread(TENANT, THREAD, 20, 0L)).thenReturn(List.of());
        when(defMapper.selectByTenantAndIds(eq(TENANT), anyCollection())).thenReturn(List.of(def(10L, "#000")));
        List<AssistantSubagentEvent> window = List.of(
            event("r-bound", 10, "todo",
                "{\"items\":[{\"content\":\"旧待办\",\"status\":\"pending\",\"priority\":\"high\"}]}"),
            event("r-bound", 20, "todo",
                "{\"items\":[{\"content\":\"新待办\",\"status\":\"in_progress\",\"priority\":\"high\"},"
                    + "{\"content\":\"收尾\",\"status\":\"pending\",\"priority\":\"low\"}]}"),
            event("r-bound", 30, "file_edit",
                "{\"path\":\"notes/a.md\",\"added\":1,\"removed\":0,\"version\":1,"
                    + "\"diff\":[{\"type\":\"add\",\"text\":\"v1\"}],\"lines\":1}"),
            event("r-bound", 31, "file_edit",
                "{\"path\":\"notes/a.md\",\"added\":2,\"removed\":1,\"version\":2,"
                    + "\"diff\":[{\"type\":\"add\",\"text\":\"v2\"}],\"lines\":3}"),
            event("r-bound", 32, "file_edit",
                "{\"path\":\"notes/b.md\",\"added\":1,\"removed\":0,\"version\":1,"
                    + "\"diff\":[{\"type\":\"add\",\"text\":\"b1\"}],\"lines\":1}"));
        when(eventMapper.selectAssemblyEvents(TENANT, THREAD, List.of("r-bound"))).thenReturn(window);
        // 全部 file_edit 事件的真实聚合（含窗口外 97 条编辑）：added/removed 必须以全量聚合为准
        when(eventMapper.selectFileEditTotals(TENANT, THREAD, List.of("r-bound"))).thenReturn(List.of(
            editTotal("r-bound", "notes/a.md", 103L, 41L),
            editTotal("r-bound", "notes/b.md", 1L, 0L)));
        AssistantSubagentDirectoryVo vo = svc().directory(TENANT, USER, THREAD, "all", 1, 20, null);

        AssistantSubagentRunVo one = vo.running().get(0);
        assertThat(one.todoItems()).extracting(t -> t.content()).containsExactly("新待办", "收尾");
        assertThat(one.editedFiles()).extracting(f -> f.path()).containsExactly("notes/a.md", "notes/b.md");
        assertThat(one.editedFiles().get(0).version()).isEqualTo(2);
        assertThat(one.editedFiles().get(0).added()).isEqualTo(103);
        assertThat(one.editedFiles().get(0).removed()).isEqualTo(41);
        assertThat(one.editedFiles().get(0).diff().get(0).text()).isEqualTo("v2");
        assertThat(one.editedFiles().get(1).diff().get(0).text()).isEqualTo("b1");
        verify(eventMapper).selectAssemblyEvents(TENANT, THREAD, List.of("r-bound"));
        verify(eventMapper).selectFileEditTotals(TENANT, THREAD, List.of("r-bound"));
    }

    @Test
    void 组装_全量行差聚合覆盖窗口外累加_缺失负数按0() {
        AssistantSubagentRun r = run("r1", THREAD, USER, "running");
        List<AssistantSubagentEvent> events = List.of(event("r1", 1, "file_edit",
            "{\"path\":\"notes/a.md\",\"added\":1,\"removed\":0,\"version\":1,"
                + "\"diff\":[{\"type\":\"add\",\"text\":\"v1\"}],\"lines\":1}"));
        Map<String, int[]> totals = Map.of("notes/a.md", new int[] {99, 7});
        AssistantSubagentRunVo vo = AssistantSubagentQueryService.assembleRun(r, "#000", events, totals);
        assertThat(vo.editedFiles()).hasSize(1);
        assertThat(vo.editedFiles().get(0).added()).isEqualTo(99);
        assertThat(vo.editedFiles().get(0).removed()).isEqualTo(7);
        assertThat(vo.editedFiles().get(0).version()).isEqualTo(1);

        AssistantSubagentEventMapper.FileEditTotal bad = editTotal("r1", "notes/a.md", -3L, null);
        assertThat(AssistantSubagentQueryService.clampNonNegative(bad.getAdded())).isZero();
        assertThat(AssistantSubagentQueryService.clampNonNegative(bad.getRemoved())).isZero();
    }

    @Test
    void 事件payload_解析失败返回空Map_不抛异常() {
        AssistantSubagentEvent bad = event("r1", 9, "error", "{bad-json");
        AssistantSubagentEventVo vo = AssistantSubagentQueryService.toEventVo(bad);
        assertThat(vo.seq()).isEqualTo(9);
        assertThat(vo.type()).isEqualTo("error");
        assertThat(vo.payload()).isEqualTo(Map.of());
        assertThat(AssistantSubagentQueryService.parsePayloadMap(null)).isEmpty();
        assertThat(AssistantSubagentQueryService.parsePayloadMap("{\"a\":1}")).containsEntry("a", 1);
    }
}
