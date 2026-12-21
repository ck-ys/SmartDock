package com.smartdock.assistant.query;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.gateway.RunStatusGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.mapper.AssistantCompactionMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 列表 run 状态回填（契约 §3.8 / Q7 / P2）：markRunState 一次网关调用同写 running 与
 * lastRunStatus（running=true ⇒ lastRunStatus=RUNNING）；markRunning / markLastRunStatus 各自语义保持；
 * listConversations / countConversations 的 folderId 过滤与旧重载一致。
 */
@Tag("local")
@SuppressWarnings({"unchecked", "rawtypes"})
class ConversationQueryServiceMarkRunStateTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long FOLDER_ID = 88L;

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final RunStatusGateway gateway = mock(RunStatusGateway.class);
    private final ConversationQueryService svc = new ConversationQueryService(conversationMapper,
        mock(AssistantMessageMapper.class), mock(AssistantCompactionMapper.class), gateway);

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
            AssistantConversation.class);
    }

    private static AssistantConversation row(String threadId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(11L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId(threadId);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setIsDraft("0");
        return c;
    }

    @Test
    void markRunState_一次批量查询同写两字段_running真必为RUNNING() {
        AssistantConversation running = row("t-run");
        AssistantConversation success = row("t-ok");
        AssistantConversation failed = row("t-fail");
        AssistantConversation none = row("t-none");
        AssistantConversation blankThread = row("  ");
        // 行内 threadId 带首尾空格：网关按 trim 后的键回结果，这里也按 trim 后的键取（两侧对称）
        AssistantConversation paddedThread = row(" t-ok ");
        List<AssistantConversation> rows = new ArrayList<>(Arrays.asList(running, success, failed, null, none,
            blankThread, paddedThread, running)); // 含重复 thread、带空格 thread 与 null 行
        Map<String, String> latest = new HashMap<>();
        latest.put("t-run", "RUNNING");
        latest.put("t-ok", "SUCCESS");
        latest.put("t-fail", "FAILED");
        when(gateway.latestRunStatusByThreads(eq(TENANT), eq(USER), anyCollection())).thenReturn(latest);

        svc.markRunState(rows, TENANT, USER);

        ArgumentCaptor<java.util.Collection<String>> cap = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(gateway).latestRunStatusByThreads(eq(TENANT), eq(USER), cap.capture());
        assertThat(cap.getValue()).containsExactly("t-run", "t-ok", "t-fail", "t-none");

        assertThat(running.getRunning()).isTrue();
        assertThat(running.getLastRunStatus()).isEqualTo("RUNNING");
        assertThat(success.getRunning()).isFalse();
        assertThat(success.getLastRunStatus()).isEqualTo("SUCCESS");
        assertThat(paddedThread.getRunning()).isFalse();
        assertThat(paddedThread.getLastRunStatus()).as("带空格的 thread 也要按 trim 后的键对上").isEqualTo("SUCCESS");
        assertThat(failed.getRunning()).isFalse();
        assertThat(failed.getLastRunStatus()).isEqualTo("FAILED");
        assertThat(none.getRunning()).isFalse();
        assertThat(none.getLastRunStatus()).isNull();
        for (AssistantConversation r : rows) {
            if (r != null && Boolean.TRUE.equals(r.getRunning())) {
                assertThat(r.getLastRunStatus()).as("running=true 必须同源为 RUNNING").isEqualTo("RUNNING");
            }
        }
    }

    @Test
    void markRunState_map里null值按无状态处理() {
        AssistantConversation r = row("t-null");
        Map<String, String> latest = new HashMap<>();
        latest.put("t-null", null);
        when(gateway.latestRunStatusByThreads(eq(TENANT), eq(USER), anyCollection())).thenReturn(latest);

        svc.markRunState(List.of(r), TENANT, USER);

        assertThat(r.getRunning()).isFalse();
        assertThat(r.getLastRunStatus()).isNull();
    }

    @Test
    void markRunState_空行集或全空白thread_不触碰网关() {
        svc.markRunState(null, TENANT, USER);
        svc.markRunState(List.of(), TENANT, USER);
        svc.markRunState(Arrays.asList(null, row("  "), row("")), TENANT, USER);
        verifyNoInteractions(gateway);
    }

    @Test
    void markRunning_只改running不动lastRunStatus() {
        AssistantConversation running = row("t-run");
        running.setLastRunStatus("SUCCESS");
        AssistantConversation other = row("t-other");
        other.setLastRunStatus("FAILED");
        when(gateway.latestRunStatusByThreads(eq(TENANT), eq(USER), anyCollection()))
            .thenReturn(Map.of("t-run", "RUNNING", "t-other", "SUCCESS"));

        svc.markRunning(List.of(running, other), TENANT, USER);

        assertThat(running.getRunning()).isTrue();
        assertThat(other.getRunning()).isFalse();
        assertThat(running.getLastRunStatus()).isEqualTo("SUCCESS");
        assertThat(other.getLastRunStatus()).isEqualTo("FAILED");
    }

    @Test
    void markLastRunStatus_只改lastRunStatus不动running() {
        AssistantConversation running = row("t-run");
        running.setRunning(true);
        AssistantConversation other = row("t-other");
        other.setRunning(true);
        when(gateway.latestRunStatusByThreads(eq(TENANT), eq(USER), anyCollection()))
            .thenReturn(Map.of("t-run", "SUCCESS", "t-other", "FAILED"));

        svc.markLastRunStatus(List.of(running, other), TENANT, USER);

        assertThat(running.getLastRunStatus()).isEqualTo("SUCCESS");
        assertThat(other.getLastRunStatus()).isEqualTo("FAILED");
        assertThat(running.getRunning()).isTrue();
        assertThat(other.getRunning()).isTrue();
    }

    @Test
    void 列表按folderId过滤且不改其他条件() {
        when(conversationMapper.selectList(any())).thenReturn(List.of());

        svc.listConversations(TENANT, USER, 20, 0, "ACTIVE", FOLDER_ID);

        ArgumentCaptor<LambdaQueryWrapper> cap = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper).selectList(cap.capture());
        String sql = cap.getValue().getSqlSegment();
        assertThat(sql).contains("folder_id").contains("is_draft").contains("del_flag").contains("status");
        assertThat(cap.getValue().getParamNameValuePairs().values()).contains(FOLDER_ID);
        assertThat(cap.getValue().getSqlSegment()).contains("LIMIT 20 OFFSET 0");
    }

    @Test
    void 列表不带folderId_不生成folder谓词_与旧重载一致() {
        when(conversationMapper.selectList(any())).thenReturn(List.of());

        svc.listConversations(TENANT, USER, 20, 0, "ALL");

        ArgumentCaptor<LambdaQueryWrapper> cap = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper).selectList(cap.capture());
        assertThat(cap.getValue().getSqlSegment()).doesNotContain("folder_id");
        assertThat(cap.getValue().getSqlSegment()).doesNotContain("status");
        assertThat(cap.getValue().getParamNameValuePairs().values()).doesNotContain(FOLDER_ID);
    }

    @Test
    void 计数按folderId过滤_null返回0_无folderId不生成谓词() {
        when(conversationMapper.selectCount(any())).thenReturn(3L);
        assertThat(svc.countConversations(TENANT, USER, "ACTIVE", FOLDER_ID)).isEqualTo(3L);
        ArgumentCaptor<LambdaQueryWrapper> cap = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper).selectCount(cap.capture());
        assertThat(cap.getValue().getSqlSegment()).contains("folder_id");
        assertThat(cap.getValue().getParamNameValuePairs().values()).contains(FOLDER_ID);

        when(conversationMapper.selectCount(any())).thenReturn(null);
        assertThat(svc.countConversations(TENANT, USER, "ACTIVE")).isZero();

        when(conversationMapper.selectCount(any())).thenReturn(5L);
        assertThat(svc.countConversations(TENANT, USER, "ARCHIVED", null)).isEqualTo(5L);
        ArgumentCaptor<LambdaQueryWrapper> cap2 = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper, org.mockito.Mockito.times(3)).selectCount(cap2.capture());
        assertThat(cap2.getAllValues().get(2).getSqlSegment()).doesNotContain("folder_id");
        assertThat(cap2.getAllValues().get(1).getSqlSegment()).doesNotContain("folder_id");
    }
}
