package com.smartdock.assistant.infrastructure;

import com.smartdock.assistant.domain.model.AssistantRun;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RunStatusGateway 最新 run 状态映射（契约 §3.8 / Q7）：COMPLETED→SUCCESS、FAILED/INTERRUPTED→FAILED、
 * RUNNING→RUNNING、未知 / 无状态不入 map；入参过滤空白并去重；空入参不查库返回可变空 map；
 * runningThreadIds 旧口径保持。
 */
@Tag("local")
class RunStatusGatewayLatestTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
    private final RunStatusGatewayImpl gateway = new RunStatusGatewayImpl(runMapper);

    private static AssistantRun run(String threadId, String status) {
        AssistantRun r = new AssistantRun();
        r.setThreadId(threadId);
        r.setStatus(status);
        return r;
    }

    @Test
    @SuppressWarnings("unchecked")
    void 状态映射表_三态收敛_未知与空状态不入map_空行跳过() {
        List<AssistantRun> rows = new ArrayList<>();
        rows.add(run("t-success", "COMPLETED"));
        rows.add(run("t-failed", "FAILED"));
        rows.add(run("t-interrupted", "INTERRUPTED"));
        rows.add(run("t-running", "RUNNING"));
        // 库里行带首尾空格：回填键也要 trim，和查库时的下发键对称（否则查得到却对不上）
        rows.add(run(" t-pad ", "RUNNING"));
        rows.add(run("t-unknown", "QUEUED"));
        rows.add(run("t-null-status", null));
        rows.add(null);
        AssistantRun nullThread = new AssistantRun();
        nullThread.setStatus("COMPLETED");
        rows.add(nullThread);
        rows.add(run("   ", "RUNNING"));
        when(runMapper.selectLatestByThreads(eq(TENANT), eq(USER), anyList())).thenReturn(rows);

        Map<String, String> out = gateway.latestRunStatusByThreads(TENANT, USER,
            List.of("t-success", "t-failed", "t-interrupted", "t-running", "t-unknown", "t-null-status"));

        assertThat(out).containsEntry("t-success", "SUCCESS")
            .containsEntry("t-failed", "FAILED")
            .containsEntry("t-interrupted", "FAILED")
            .containsEntry("t-running", "RUNNING")
            .containsEntry("t-pad", "RUNNING")
            .doesNotContainKeys("t-unknown", "t-null-status", null, " t-pad ", "", "   ");
        assertThat(out).hasSize(5);
    }

    @Test
    @SuppressWarnings("unchecked")
    void 入参去重且过滤null空白与前后空格() {
        when(runMapper.selectLatestByThreads(eq(TENANT), eq(USER), anyList())).thenReturn(List.of());

        gateway.latestRunStatusByThreads(TENANT, USER,
            Arrays.asList("a", "a", " b ", "b", null, "", "   "));

        ArgumentCaptor<List<String>> cap = (ArgumentCaptor) ArgumentCaptor.forClass(List.class);
        verify(runMapper).selectLatestByThreads(eq(TENANT), eq(USER), cap.capture());
        assertThat(cap.getValue()).containsExactly("a", "b");
    }

    @Test
    void 空与全空白入参_不查库返回可变空map() {
        for (List<String> input : Arrays.<List<String>>asList(null, List.of(), Arrays.asList(null, "", "  "))) {
            Map<String, String> out = gateway.latestRunStatusByThreads(TENANT, USER, input);
            assertThat(out).isEmpty();
            out.put("x", "SUCCESS");
            assertThat(out).containsEntry("x", "SUCCESS");
        }
        verify(runMapper, never()).selectLatestByThreads(any(), any(), anyList());
    }

    @Test
    void mapper返回null_返回可变空map() {
        when(runMapper.selectLatestByThreads(eq(TENANT), eq(USER), anyList())).thenReturn(null);
        Map<String, String> out = gateway.latestRunStatusByThreads(TENANT, USER, List.of("t1"));
        assertThat(out).isEmpty();
        out.put("t1", "FAILED");
        assertThat(out).containsEntry("t1", "FAILED");
    }

    @Test
    void runningThreadIds旧口径保持() {
        when(runMapper.selectRunningThreadIds(TENANT, USER)).thenReturn(List.of("t1", "t2", "t1"));
        assertThat(gateway.runningThreadIds(TENANT, USER)).isEqualTo(Set.of("t1", "t2"));

        when(runMapper.selectRunningThreadIds(TENANT, USER)).thenReturn(null);
        assertThat(gateway.runningThreadIds(TENANT, USER)).isEmpty();

        when(runMapper.selectRunningThreadIds(TENANT, USER)).thenReturn(List.of());
        Set<String> empty = gateway.runningThreadIds(TENANT, USER);
        empty.add("x");
        assertThat(empty).containsExactly("x");
    }
}
