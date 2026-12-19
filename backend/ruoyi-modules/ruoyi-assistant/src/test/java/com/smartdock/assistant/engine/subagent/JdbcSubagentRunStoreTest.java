package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.domain.model.AssistantSubagentEvent;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import com.smartdock.assistant.domain.model.AssistantTodoItem;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.support.SubagentRunStatus;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * JdbcSubagentRunStore 终态保护单测：saveUsage SQL 终态谓词与返回值、saveTodoItems 经 Mapper
 * 终态谓词后的 false 语义、finishRun 终态 CAS 携带最终 usage（证明终态后 saveUsage 被拒不会丢 usage）。
 */
@Tag("local")
class JdbcSubagentRunStoreTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th-1";
    private static final String RUN = "r1";

    private final AssistantSubagentRunMapper runMapper = mock(AssistantSubagentRunMapper.class);
    private final AssistantSubagentEventMapper eventMapper = mock(AssistantSubagentEventMapper.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RecordingTransactionManager tx = new RecordingTransactionManager();

    private JdbcSubagentRunStore store() {
        return new JdbcSubagentRunStore(runMapper, eventMapper, jdbc, tx);
    }

    private static AssistantSubagentRun runEntity() {
        AssistantSubagentRun run = new AssistantSubagentRun();
        run.setId(11L);
        run.setTenantId(TENANT);
        run.setUserId(USER);
        run.setParentThreadId(THREAD);
        run.setSubagentRunId(RUN);
        run.setStatus(SubagentRunStatus.RUNNING);
        return run;
    }

    @Test
    void saveUsage_SQL带终态谓词_更新0行返回false_正常更新返回true() {
        when(jdbc.update(anyString(), any(), any(), any())).thenReturn(1);
        assertTrue(store().saveUsage(TENANT, RUN, "{\"inputTokens\":3}", Instant.now()));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq("{\"inputTokens\":3}"), eq(TENANT), eq(RUN));
        assertThat(sql.getValue())
            .contains("UPDATE assistant_subagent_run SET usage_json = ?::jsonb")
            .contains("WHERE tenant_id = ? AND subagent_run_id = ?")
            .contains("AND status NOT IN ('completed','failed','cancelled','lost')");

        reset(jdbc);
        when(jdbc.update(anyString(), any(), any(), any())).thenReturn(0);
        assertFalse(store().saveUsage(TENANT, RUN, "{\"inputTokens\":3}", Instant.now()),
            "run 已终态时更新 0 行，返回 false 且不得改 usage_json");
    }

    @Test
    void saveTodoItems_终态后Mapper返回0则false_非终态返回true() {
        List<AssistantTodoItem> items = List.of(new AssistantTodoItem("核对文件", "pending", "high"));
        when(runMapper.updateTodo(eq(TENANT), eq(RUN), anyString())).thenReturn(0);
        assertFalse(store().saveTodoItems(TENANT, RUN, items, Instant.now()));
        when(runMapper.updateTodo(eq(TENANT), eq(RUN), anyString())).thenReturn(1);
        assertTrue(store().saveTodoItems(TENANT, RUN, items, Instant.now()));
        verify(runMapper, times(2)).updateTodo(eq(TENANT), eq(RUN), anyString());
    }

    @Test
    void finishRun_终态CAS携带最终usage_返回值尊重CAS结果() {
        when(runMapper.finishRun(eq(TENANT), eq(RUN), eq("completed"), eq("完成"),
            eq("{\"inputTokens\":9}"), isNull(), eq(123L), isNull())).thenReturn(0);
        assertFalse(store().finishRun(TENANT, RUN, "completed", "完成", null,
            "{\"inputTokens\":9}", Instant.now(), 123L));
        when(runMapper.finishRun(eq(TENANT), eq(RUN), eq("completed"), eq("完成"),
            eq("{\"inputTokens\":9}"), isNull(), eq(123L), isNull())).thenReturn(1);
        assertTrue(store().finishRun(TENANT, RUN, "completed", "完成", null,
            "{\"inputTokens\":9}", Instant.now(), 123L));
        verify(runMapper, times(2)).finishRun(eq(TENANT), eq(RUN), eq("completed"), eq("完成"),
            eq("{\"inputTokens\":9}"), isNull(), eq(123L), isNull());
    }

    @Test
    void finishRunWithEvents_成功时终态CAS与全部事件同一事务提交且seq连续() {
        when(runMapper.selectByRunId(eq(TENANT), eq(RUN))).thenAnswer(inv -> {
            tx.record("selectByRunId");
            return runEntity();
        });
        when(runMapper.finishRun(eq(TENANT), eq(RUN), eq("completed"), eq("完成"),
            eq("{\"inputTokens\":9}"), isNull(), eq(123L), isNull())).thenAnswer(inv -> {
            tx.record("finishRun");
            return 1;
        });
        when(eventMapper.maxSeq(eq(TENANT), eq(RUN))).thenAnswer(inv -> {
            tx.record("maxSeq");
            return 7;
        });
        when(eventMapper.insertEvent(any(AssistantSubagentEvent.class))).thenAnswer(inv -> {
            tx.record("insertEvent");
            return 1;
        });
        when(runMapper.updateSeq(eq(TENANT), eq(RUN), anyLong())).thenAnswer(inv -> {
            tx.record("updateSeq");
            return 0;
        });

        boolean ok = store().finishRunWithEvents(TENANT, RUN, "completed", "完成", null,
            "{\"inputTokens\":9}", Instant.ofEpochSecond(1_700_000_000L), 123L,
            List.of(new SubagentRunStore.TerminalEvent("result", "{\"summary\":\"完成\"}"),
                new SubagentRunStore.TerminalEvent("done", "{\"status\":\"completed\"}")));

        assertTrue(ok);
        ArgumentCaptor<AssistantSubagentEvent> captor = ArgumentCaptor.forClass(AssistantSubagentEvent.class);
        verify(eventMapper, times(2)).insertEvent(captor.capture());
        List<AssistantSubagentEvent> inserted = captor.getAllValues();
        assertThat(inserted).extracting(AssistantSubagentEvent::getSeq).containsExactly(8, 9);
        assertThat(inserted).extracting(AssistantSubagentEvent::getType).containsExactly("result", "done");
        for (AssistantSubagentEvent event : inserted) {
            assertThat(event.getId()).isNotNull();
            assertThat(event.getTenantId()).isEqualTo(TENANT);
            assertThat(event.getUserId()).isEqualTo(USER);
            assertThat(event.getParentThreadId()).isEqualTo(THREAD);
            assertThat(event.getSubagentRunId()).isEqualTo(RUN);
        }
        verify(runMapper).updateSeq(TENANT, RUN, 8L);
        verify(runMapper).updateSeq(TENANT, RUN, 9L);
        assertThat(tx.begins).isEqualTo(1);
        assertThat(tx.commits).isEqualTo(1);
        assertThat(tx.rollbacks).isZero();
        assertThat(tx.ops).containsExactly("begin", "finishRun", "selectByRunId", "maxSeq",
            "insertEvent", "updateSeq", "insertEvent", "updateSeq", "commit");
    }

    @Test
    void finishRunWithEvents_failed_落终态与error和done事件_空payload归一且seq连续() {
        when(runMapper.selectByRunId(eq(TENANT), eq(RUN))).thenReturn(runEntity());
        when(runMapper.finishRun(eq(TENANT), eq(RUN), eq("failed"), isNull(), isNull(), isNull(),
            eq(88L), eq("超时"))).thenReturn(1);
        when(eventMapper.maxSeq(eq(TENANT), eq(RUN))).thenReturn(2);
        when(eventMapper.insertEvent(any(AssistantSubagentEvent.class))).thenReturn(1);

        boolean ok = store().finishRunWithEvents(TENANT, RUN, "failed", null, "超时", null,
            Instant.ofEpochSecond(1_700_000_000L), 88L,
            List.of(new SubagentRunStore.TerminalEvent("error", "{\"message\":\"超时\"}"),
                new SubagentRunStore.TerminalEvent("done", "")));

        assertTrue(ok);
        ArgumentCaptor<AssistantSubagentEvent> captor = ArgumentCaptor.forClass(AssistantSubagentEvent.class);
        verify(eventMapper, times(2)).insertEvent(captor.capture());
        List<AssistantSubagentEvent> inserted = captor.getAllValues();
        assertThat(inserted).extracting(AssistantSubagentEvent::getSeq).containsExactly(3, 4);
        assertThat(inserted).extracting(AssistantSubagentEvent::getType).containsExactly("error", "done");
        assertThat(inserted).extracting(AssistantSubagentEvent::getPayloadJson)
            .containsExactly("{\"message\":\"超时\"}", "{}");
        verify(runMapper).updateSeq(TENANT, RUN, 3L);
        verify(runMapper).updateSeq(TENANT, RUN, 4L);
        assertThat(tx.begins).isEqualTo(1);
        assertThat(tx.commits).isEqualTo(1);
        assertThat(tx.rollbacks).isZero();
    }

    @Test
    void finishRunWithEvents_第二条事件写失败_异常上抛且回滚事务_不继续写后续事件() {
        when(runMapper.selectByRunId(eq(TENANT), eq(RUN))).thenAnswer(inv -> {
            tx.record("selectByRunId");
            return runEntity();
        });
        when(runMapper.finishRun(eq(TENANT), eq(RUN), eq("failed"), isNull(), isNull(), isNull(),
            eq(88L), eq("超时"))).thenAnswer(inv -> {
            tx.record("finishRun");
            return 1;
        });
        when(eventMapper.maxSeq(eq(TENANT), eq(RUN))).thenAnswer(inv -> {
            tx.record("maxSeq");
            return 4;
        });
        AtomicInteger insertCalls = new AtomicInteger();
        when(eventMapper.insertEvent(any(AssistantSubagentEvent.class))).thenAnswer(inv -> {
            int call = insertCalls.incrementAndGet();
            tx.record("insertEvent#" + call);
            if (call == 1) {
                return 1;
            }
            throw new DuplicateKeyException("simulated duplicate key on terminal event");
        });
        when(runMapper.updateSeq(eq(TENANT), eq(RUN), anyLong())).thenAnswer(inv -> {
            tx.record("updateSeq");
            return 0;
        });

        assertThrows(DuplicateKeyException.class, () -> store().finishRunWithEvents(TENANT, RUN,
            "failed", null, "超时", null, Instant.ofEpochSecond(1_700_000_000L), 88L,
            List.of(new SubagentRunStore.TerminalEvent("error", "{\"message\":\"超时\"}"),
                new SubagentRunStore.TerminalEvent("done", "{\"status\":\"failed\"}"))),
            "第 2 条终态事件写失败必须原样抛出并回滚整个事务，不能原地吞掉重试");

        verify(eventMapper, times(2)).insertEvent(any(AssistantSubagentEvent.class));
        verify(runMapper).finishRun(eq(TENANT), eq(RUN), eq("failed"), isNull(), isNull(), isNull(),
            eq(88L), eq("超时"));
        verify(runMapper, times(1)).updateSeq(TENANT, RUN, 5L);
        assertThat(tx.begins).isEqualTo(1);
        assertThat(tx.commits).isZero();
        assertThat(tx.rollbacks).isEqualTo(1);
        assertThat(tx.ops).containsExactly("begin", "finishRun", "selectByRunId", "maxSeq",
            "insertEvent#1", "updateSeq", "insertEvent#2", "rollback");
    }

    @Test
    void finishRunWithEvents_CAS未命中_返回false且不写任何事件() {
        when(runMapper.finishRun(eq(TENANT), eq(RUN), eq("completed"), eq("完成"),
            isNull(), isNull(), eq(123L), isNull())).thenReturn(0);

        boolean ok = store().finishRunWithEvents(TENANT, RUN, "completed", "完成", null, null,
            Instant.ofEpochSecond(1_700_000_000L), 123L,
            List.of(new SubagentRunStore.TerminalEvent("result", "{\"summary\":\"完成\"}"),
                new SubagentRunStore.TerminalEvent("done", "{\"status\":\"completed\"}")));

        assertFalse(ok);
        verify(runMapper, never()).selectByRunId(anyString(), anyString());
        verify(eventMapper, never()).maxSeq(anyString(), anyString());
        verify(eventMapper, never()).insertEvent(any(AssistantSubagentEvent.class));
        verify(runMapper, never()).updateSeq(anyString(), anyString(), anyLong());
    }

    @Test
    void finishRunWithEvents_空事件列表_只做终态CAS不查事件表() {
        when(runMapper.finishRun(eq(TENANT), eq(RUN), eq("completed"), eq("完成"),
            isNull(), isNull(), eq(123L), isNull())).thenReturn(1);

        boolean ok = store().finishRunWithEvents(TENANT, RUN, "completed", "完成", null, null,
            Instant.ofEpochSecond(1_700_000_000L), 123L, List.of());

        assertTrue(ok);
        verify(runMapper).finishRun(eq(TENANT), eq(RUN), eq("completed"), eq("完成"),
            isNull(), isNull(), eq(123L), isNull());
        verify(runMapper, never()).selectByRunId(anyString(), anyString());
        verify(eventMapper, never()).maxSeq(anyString(), anyString());
        verify(eventMapper, never()).insertEvent(any(AssistantSubagentEvent.class));
    }

    @Test
    void finishRunWithEvents_终态CAS条件仍由MapperSQL保证_非终态谓词不退化() throws Exception {
        Method finishRun = AssistantSubagentRunMapper.class.getMethod("finishRun",
            String.class, String.class, String.class, String.class, String.class, String.class,
            Long.class, String.class);
        Update update = finishRun.getAnnotation(Update.class);
        assertNotNull(update, "finishRun 必须有 @Update");
        String sql = String.join(" ", update.value()).replaceAll("\\s+", " ");
        assertThat(sql)
            .contains("WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}")
            .contains("AND status NOT IN ('completed','failed','cancelled','lost')");
    }

    @Test
    void appendEvent_终态后updateSeq返回0不阻断done等终态事件返回_序号仍按event表推进() {
        when(eventMapper.maxSeq(TENANT, RUN)).thenReturn(4);
        when(eventMapper.insertEvent(any())).thenReturn(1);
        when(runMapper.updateSeq(TENANT, RUN, 5L)).thenReturn(0);

        SubagentEventRow row = store().appendEvent(TENANT, USER, THREAD, RUN, "done",
            "{\"status\":\"cancelled\",\"elapsedMs\":0,\"usage\":null}");

        assertThat(row.seq()).isEqualTo(5);
        verify(eventMapper).insertEvent(any(AssistantSubagentEvent.class));
        verify(runMapper).updateSeq(TENANT, RUN, 5L);
    }

    private static String norm(String sql) {
        return sql.replaceAll("\\s+", " ");
    }

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }

    @Test
    void 运行行查询把userId下推到MapperSQL_删谓词会变红() throws Exception {
        Method active = AssistantSubagentRunMapper.class.getMethod("selectActiveByThreadAndUser",
            String.class, Long.class, String.class, int.class);
        Select activeSelect = active.getAnnotation(Select.class);
        assertNotNull(activeSelect, "selectActiveByThreadAndUser 必须有 @Select");
        String activeSql = norm(String.join(" ", activeSelect.value()));
        assertThat(activeSql)
            .contains("tenant_id = #{tenantId}")
            .contains("user_id = #{userId}")
            .contains("parent_thread_id = #{parentThreadId}")
            .contains("status IN ('running','waiting','blocked')")
            .contains("LIMIT #{limit}");

        Method byIds = AssistantSubagentRunMapper.class.getMethod("selectByRunIdsAndUser",
            String.class, Long.class, String.class, List.class);
        Select byIdsSelect = byIds.getAnnotation(Select.class);
        assertNotNull(byIdsSelect, "selectByRunIdsAndUser 必须有 @Select");
        String byIdsSql = norm(String.join(" ", byIdsSelect.value()));
        assertThat(byIdsSql)
            .contains("tenant_id = #{tenantId}")
            .contains("user_id = #{userId}")
            .contains("parent_thread_id = #{parentThreadId}")
            .contains("subagent_run_id IN")
            .contains("<foreach collection='runIds'");

        Path storeSource = backendRoot().resolve(
            "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/subagent/JdbcSubagentRunStore.java");
        String storeSrc = Files.readString(storeSource, StandardCharsets.UTF_8);
        assertThat(storeSrc)
            .contains("selectActiveByThreadAndUser(tenantId, userId, parentThreadId, 1000)")
            .contains("selectByRunIdsAndUser(tenantId, userId, parentThreadId, ids)")
            .doesNotContain("runMapper.selectActiveByThread(tenantId, parentThreadId, 1000)")
            .doesNotContain("runMapper.selectByRunIds(tenantId, parentThreadId, ids)");
    }

    @Test
    void listWaitingStale_SQL只扫过期waiting且限批_带tenant谓词() throws Exception {
        Instant cutoff = Instant.ofEpochSecond(1_700_000_000L);
        Method listWaiting = JdbcSubagentRunStore.class.getMethod("listWaitingStale", Instant.class);
        Object result = listWaiting.invoke(store(), cutoff);
        assertEquals(List.of(), result);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> arg1 = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> arg2 = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).query(sql.capture(), org.mockito.ArgumentMatchers.<RowMapper<AssistantSubagentRun>>
            any(), arg1.capture(), arg2.capture());
        String text = norm(sql.getValue());
        assertThat(text)
            .contains("FROM assistant_subagent_run")
            .contains("tenant_id IS NOT NULL")
            .contains("status = 'waiting'")
            .contains("last_heartbeat_at IS NULL")
            .contains("COALESCE(update_time, create_time) < ?")
            .contains("last_heartbeat_at < ?")
            .contains("ORDER BY id ASC LIMIT 500");
        LocalDateTime expected = LocalDateTime.ofInstant(cutoff, ZoneOffset.ofHours(8));
        assertEquals(expected, arg1.getValue());
        assertEquals(expected, arg2.getValue());
    }

    @Test
    void cancelWaitingWithDone_复用原子CTE并带取消done载荷() throws Exception {
        when(runMapper.cancelWaitingWithDoneEvent(eq(TENANT), eq(RUN), anyLong(), anyString())).thenReturn(1);
        Instant now = Instant.ofEpochSecond(1_700_000_100L);
        Method cancel = JdbcSubagentRunStore.class.getMethod("cancelWaitingWithDone",
            String.class, String.class, Instant.class);
        Object result = cancel.invoke(store(), TENANT, RUN, now);
        assertEquals(Boolean.TRUE, result);
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(runMapper).cancelWaitingWithDoneEvent(eq(TENANT), eq(RUN), anyLong(), payload.capture());
        assertThat(payload.getValue())
            .contains("\"status\":\"cancelled\"")
            .contains("\"elapsedMs\":0");
        reset(runMapper);
        when(runMapper.cancelWaitingWithDoneEvent(eq(TENANT), eq(RUN), anyLong(), anyString())).thenReturn(0);
        assertEquals(Boolean.FALSE, cancel.invoke(store(), TENANT, RUN, now), "行已不在 waiting 时返回 false");
    }

    @Test
    void InMemoryStore按userId过滤活跃与按ids查询() {
        InMemorySubagentRunStore mem = new InMemorySubagentRunStore();
        mem.insertRun(memRow("r-own", USER));
        mem.insertRun(memRow("r-other", 99L));
        assertEquals(1, mem.listActiveByParent(TENANT, USER, THREAD).size());
        assertEquals("r-own", mem.listActiveByParent(TENANT, USER, THREAD).get(0).subagentRunId());
        assertEquals(0, mem.listByParentAndIds(TENANT, 99L, THREAD, List.of("r-own")).size());
        assertEquals(1, mem.listByParentAndIds(TENANT, USER, THREAD, List.of("r-own", "r-other")).size());
    }

    private static SubagentRunRow memRow(String runId, Long userId) {
        return SubagentRunRow.builder()
            .tenantId(TENANT).userId(userId).parentThreadId(THREAD).subagentRunId(runId)
            .defSlug("explore").defName("探索者").status("running").taskText("task")
            .latestAction("执行中").cancelRequested(false).ownerInstance("inst")
            .lastHeartbeatAt(Instant.now()).startedAt(Instant.now()).seq(0L).build();
    }

    /** 事务契约测试用：记录 begin/commit/rollback 与事务内 mapper 操作顺序，不连真库。 */
    private static final class RecordingTransactionManager implements PlatformTransactionManager {
        private final List<String> ops = new ArrayList<>();
        int begins;
        int commits;
        int rollbacks;

        void record(String op) {
            ops.add(op);
        }

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            begins++;
            ops.add("begin");
            return new SimpleTransactionStatus(true);
        }

        @Override
        public void commit(TransactionStatus status) {
            commits++;
            ops.add("commit");
        }

        @Override
        public void rollback(TransactionStatus status) {
            rollbacks++;
            ops.add("rollback");
        }
    }
}
