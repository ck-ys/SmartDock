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
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q6 列表扩展（keyword / sort / 置顶优先）与 Q10 unread 回填行为单测（纯 mock，不连库）。
 */
@Tag("local")
@SuppressWarnings({"unchecked", "rawtypes"})
class ConversationQueryServiceManageTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final long BASE = 1_800_000_000_000L;

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final RunStatusGateway gateway = mock(RunStatusGateway.class);
    private final ConversationQueryService svc = new ConversationQueryService(conversationMapper,
        mock(AssistantMessageMapper.class), mock(AssistantCompactionMapper.class), gateway);

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
            AssistantConversation.class);
    }

    private static AssistantConversation row(long id, String threadId, Date lastMessage, Date lastRead) {
        AssistantConversation c = new AssistantConversation();
        c.setId(id);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId(threadId);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setIsDraft("0");
        c.setLastMessageTime(lastMessage);
        c.setLastReadAt(lastRead);
        return c;
    }

    private LambdaQueryWrapper<AssistantConversation> captureList(String keyword, String sort) {
        org.mockito.Mockito.clearInvocations(conversationMapper);
        when(conversationMapper.selectList(any())).thenReturn(List.of());
        svc.listConversations(TENANT, USER, 20, 40, "ALL", null, keyword, sort);
        ArgumentCaptor<LambdaQueryWrapper<AssistantConversation>> cap =
            ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper).selectList(cap.capture());
        return cap.getValue();
    }

    @Test
    void keyword按标题ilike参数化匹配_前后空白被trim_空白忽略() {
        LambdaQueryWrapper<AssistantConversation> q = captureList("  关键字  ", "lastMsgDesc");
        assertThat(q.getSqlSegment()).contains("title ILIKE");
        assertThat(q.getSqlSegment()).contains("tenant_id").contains("user_id").contains("del_flag")
            .contains("is_draft").contains("LIMIT 20 OFFSET 40");
        assertThat(q.getParamNameValuePairs().values()).contains("%关键字%");

        LambdaQueryWrapper<AssistantConversation> blank = captureList("   ", null);
        assertThat(blank.getSqlSegment()).doesNotContain("ILIKE");
    }

    @Test
    void count带keyword同口径() {
        when(conversationMapper.selectCount(any())).thenReturn(3L);
        long total = svc.countConversations(TENANT, USER, "ARCHIVED", null, "  标题 ");
        assertThat(total).isEqualTo(3L);
        ArgumentCaptor<LambdaQueryWrapper<AssistantConversation>> cap =
            ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper).selectCount(cap.capture());
        assertThat(cap.getValue().getSqlSegment()).contains("title ILIKE").contains("status")
            .contains("tenant_id").contains("user_id");
        assertThat(cap.getValue().getParamNameValuePairs().values()).contains("%标题%")
            .doesNotContain("%  标题  %");
    }

    @Test
    void 六种排序SQL_置顶始终在前且均带分页() {
        LambdaQueryWrapper<AssistantConversation> lastDesc = captureList(null, null);
        assertThat(lastDesc.getSqlSegment()).contains("is_pinned DESC")
            .contains("last_message_time DESC").contains("id DESC").contains("LIMIT 20 OFFSET 40");
        assertThat(lastDesc.getSqlSegment().indexOf("is_pinned DESC"))
            .isLessThan(lastDesc.getSqlSegment().indexOf("last_message_time DESC"));

        LambdaQueryWrapper<AssistantConversation> lastAsc = captureList(null, "lastMsgAsc");
        assertThat(lastAsc.getSqlSegment()).contains("is_pinned DESC")
            .contains("last_message_time ASC").contains("id ASC").contains("LIMIT 20 OFFSET 40");

        LambdaQueryWrapper<AssistantConversation> createDesc = captureList(null, "createDesc");
        assertThat(createDesc.getSqlSegment()).contains("is_pinned DESC")
            .contains("create_time DESC").contains("id DESC").contains("LIMIT 20 OFFSET 40");

        LambdaQueryWrapper<AssistantConversation> createAsc = captureList(null, "createAsc");
        assertThat(createAsc.getSqlSegment()).contains("is_pinned DESC")
            .contains("create_time ASC").contains("id ASC").contains("LIMIT 20 OFFSET 40");

        LambdaQueryWrapper<AssistantConversation> archivedDesc = captureList(null, "archivedDesc");
        assertThat(archivedDesc.getSqlSegment()).contains("is_pinned DESC")
            .contains("archived_at DESC NULLS LAST").contains("id DESC").contains("LIMIT 20 OFFSET 40");
        assertThat(archivedDesc.getSqlSegment().indexOf("is_pinned DESC"))
            .isLessThan(archivedDesc.getSqlSegment().indexOf("archived_at DESC"));

        LambdaQueryWrapper<AssistantConversation> archivedAsc = captureList(null, "archivedAsc");
        assertThat(archivedAsc.getSqlSegment()).contains("is_pinned DESC")
            .contains("archived_at ASC").contains("id ASC").contains("LIMIT 20 OFFSET 40");
    }

    @Test
    void 未知排序回落lastMsgDesc_旧重载仍可用() {
        LambdaQueryWrapper<AssistantConversation> unknown = captureList(null, "bogus");
        assertThat(unknown.getSqlSegment()).contains("is_pinned DESC")
            .contains("last_message_time DESC").contains("id DESC");

        when(conversationMapper.selectList(any())).thenReturn(List.of());
        svc.listConversations(TENANT, USER, 10, 0, "ACTIVE", 88L);
        ArgumentCaptor<LambdaQueryWrapper<AssistantConversation>> cap =
            ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper, org.mockito.Mockito.times(2)).selectList(cap.capture());
        LambdaQueryWrapper<AssistantConversation> oldOverload = cap.getAllValues().get(1);
        assertThat(oldOverload.getSqlSegment()).contains("folder_id").contains("status")
            .contains("is_pinned DESC").contains("last_message_time DESC").contains("LIMIT 10 OFFSET 0");
        assertThat(oldOverload.getParamNameValuePairs().values()).contains(88L);
    }

    @Test
    void unread只对时间候选批量查最新runId_后台轮次且晚于已读才置真() {
        Date read = new Date(BASE);
        AssistantConversation bgUnread = row(1, "auto-th", new Date(BASE + 5000), read);
        AssistantConversation userTurn = row(2, "user-th", new Date(BASE + 5000), read);
        AssistantConversation fresh = row(3, "auto-fresh", new Date(BASE - 5000), read);
        AssistantConversation neverRead = row(4, "auto-never", new Date(BASE + 5000), null);
        AssistantConversation paddedBg = row(5, " auto-padded ", new Date(BASE + 5000), read);
        List<AssistantConversation> rows = new ArrayList<>(Arrays.asList(bgUnread, null, userTurn, fresh,
            neverRead, paddedBg));

        Map<String, String> runIds = new HashMap<>();
        runIds.put("auto-th", "auto-run-1");
        runIds.put("user-th", "uuid-run-2");
        runIds.put("auto-padded", "auto-run-5");
        when(gateway.latestRunIdsByThreads(eq(TENANT), eq(USER), anyCollection())).thenReturn(runIds);

        svc.markUnread(rows, TENANT, USER);

        ArgumentCaptor<Collection<String>> cap = ArgumentCaptor.forClass(Collection.class);
        verify(gateway).latestRunIdsByThreads(eq(TENANT), eq(USER), cap.capture());
        assertThat(cap.getValue()).containsExactly("auto-th", "user-th", "auto-padded");

        assertThat(bgUnread.getUnread()).isTrue();
        assertThat(userTurn.getUnread()).isFalse();
        assertThat(fresh.getUnread()).as("最后消息早于已读时间不查 run 也不置未读").isFalse();
        assertThat(neverRead.getUnread()).as("从未已读不算未读").isFalse();
        assertThat(paddedBg.getUnread()).as("threadId 首尾空白按 trim 匹配").isTrue();
    }

    @Test
    void unread_无run记录时按auto前缀兜底_空行集或非候选不碰网关() {
        Date read = new Date(BASE);
        AssistantConversation padded = row(1, " auto-legacy ", new Date(BASE + 5000), read);
        when(gateway.latestRunIdsByThreads(eq(TENANT), eq(USER), anyCollection()))
            .thenReturn(Map.of());

        svc.markUnread(List.of(padded), TENANT, USER);
        assertThat(padded.getUnread()).isTrue();

        svc.markUnread(null, TENANT, USER);
        svc.markUnread(List.of(), TENANT, USER);
        svc.markUnread(List.of(row(2, "auto-x", new Date(BASE), read)), TENANT, USER);
        verify(gateway, org.mockito.Mockito.times(1)).latestRunIdsByThreads(eq(TENANT), eq(USER), anyCollection());
    }

    @Test
    void unread_网关返回null时安全回落且不NPE() {
        Date read = new Date(BASE);
        AssistantConversation background = row(1, " auto-thread ", new Date(BASE + 5000), read);
        AssistantConversation normal = row(2, "normal", new Date(BASE + 5000), read);
        when(gateway.latestRunIdsByThreads(eq(TENANT), eq(USER), anyCollection())).thenReturn(null);

        svc.markUnread(List.of(background, normal), TENANT, USER);

        assertThat(background.getUnread()).isTrue();
        assertThat(normal.getUnread()).isFalse();
    }

    @Test
    void unread_空行集不触碰网关() {
        svc.markUnread(null, TENANT, USER);
        svc.markUnread(List.of(), TENANT, USER);
        verify(gateway, never()).latestRunIdsByThreads(eq(TENANT), eq(USER), anyCollection());
        verifyNoInteractions(conversationMapper);
    }
}
