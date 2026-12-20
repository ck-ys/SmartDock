package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.gateway.InstanceIdentityGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantConfigMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantFolderMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunIssueMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.support.AssistantPiiFilter;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q13 全链路：首条消息转正、列表/统计排除草稿、7 天草稿清扫与 mapper SQL 契约。
 */
@Tag("local")
@SuppressWarnings({"unchecked", "rawtypes"})
class ConversationDraftFlowTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OTHER = 8L;

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final AssistantRunMapper runMapper = mock(AssistantRunMapper.class);
    private final AssistantRunIssueMapper issueMapper = mock(AssistantRunIssueMapper.class);
    private final AssistantPiiFilter piiFilter = mock(AssistantPiiFilter.class);
    private final InstanceIdentityGateway instanceIdentity = mock(InstanceIdentityGateway.class);
    private final MessageWriteService messageWriteService = mock(MessageWriteService.class);
    private final WorkspaceTrashLedger trashLedger = mock(WorkspaceTrashLedger.class);
    private final AssistantFolderMapper folderMapper = mock(AssistantFolderMapper.class);
    private final AssistantWorkspaceScopeResolver scopeResolver = mock(AssistantWorkspaceScopeResolver.class);
    private final WorkspaceManager workspaceManager = mock(WorkspaceManager.class);
    private final RunLedgerService runLedger = new RunLedgerService(conversationMapper, messageMapper,
        runMapper, issueMapper, piiFilter, instanceIdentity, messageWriteService,
        scopeResolver, workspaceManager);

    private static AssistantConversation conversation(Long userId, String threadId, String draft) {
        AssistantConversation c = new AssistantConversation();
        c.setId(11L);
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(threadId);
        c.setTitle(null);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setIsDraft(draft);
        c.setIsPinned("0");
        return c;
    }

    @Test
    void 首条消息发送_草稿会话同事务转正补标题() {
        AssistantConversation draft = conversation(USER, "th-1", "1");
        when(conversationMapper.selectByThread(TENANT, "th-1")).thenReturn(draft);
        when(conversationMapper.promoteDraft(TENANT, USER, "th-1", "首条标题")).thenReturn(1);

        Long id = runLedger.ensureConversation(TENANT, USER, "th-1", "首条标题");

        assertThat(id).isEqualTo(11L);
        verify(conversationMapper).promoteDraft(TENANT, USER, "th-1", "首条标题");
        assertThat(draft.getIsDraft()).isEqualTo("0");
    }

    @Test
    void 草稿转正影响0行且回查已不存在_403不伪装成功() {
        AssistantConversation draft = conversation(USER, "th-1", "1");
        when(conversationMapper.selectByThread(TENANT, "th-1"))
            .thenReturn(draft, (AssistantConversation) null);
        when(conversationMapper.promoteDraft(TENANT, USER, "th-1", "标题")).thenReturn(0);

        assertThatThrownBy(() -> runLedger.ensureConversation(TENANT, USER, "th-1", "标题"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
    }

    @Test
    void 草稿转正影响0行但回查仍为草稿_409不无条件改内存态() {
        AssistantConversation draft = conversation(USER, "th-1", "1");
        when(conversationMapper.selectByThread(TENANT, "th-1")).thenReturn(draft, draft);
        when(conversationMapper.promoteDraft(TENANT, USER, "th-1", "标题")).thenReturn(0);

        assertThatThrownBy(() -> runLedger.ensureConversation(TENANT, USER, "th-1", "标题"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        assertThat(draft.getIsDraft()).isEqualTo("1");
    }

    @Test
    void 草稿转正影响0行但并发已转正_返回回查后的同一id() {
        AssistantConversation draft = conversation(USER, "th-1", "1");
        AssistantConversation formal = conversation(USER, "th-1", "0");
        formal.setId(12L);
        when(conversationMapper.selectByThread(TENANT, "th-1")).thenReturn(draft, formal);
        when(conversationMapper.promoteDraft(TENANT, USER, "th-1", "标题")).thenReturn(0);

        assertThat(runLedger.ensureConversation(TENANT, USER, "th-1", "标题")).isEqualTo(12L);
        verify(conversationMapper, org.mockito.Mockito.times(2)).selectByThread(TENANT, "th-1");
        verify(conversationMapper).promoteDraft(TENANT, USER, "th-1", "标题");
    }

    @Test
    void 正式会话再次发送_不调用转正() {
        AssistantConversation formal = conversation(USER, "th-1", "0");
        when(conversationMapper.selectByThread(TENANT, "th-1")).thenReturn(formal);

        assertThat(runLedger.ensureConversation(TENANT, USER, "th-1", "标题")).isEqualTo(11L);
        verify(conversationMapper, never()).promoteDraft(any(), any(), any(), any());
    }

    @Test
    void 草稿异主发送_403且不转正() {
        when(conversationMapper.selectByThread(TENANT, "th-1"))
            .thenReturn(conversation(OTHER, "th-1", "1"));

        assertThatThrownBy(() -> runLedger.ensureConversation(TENANT, USER, "th-1", "标题"))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(403));
        verify(conversationMapper, never()).promoteDraft(any(), any(), any(), any());
    }

    @Test
    void 首轮落库方法保持事务与rollbackFor() throws Exception {
        Method m = RunLedgerService.class.getMethod("persistUserRound", String.class, Long.class,
            String.class, String.class, String.class, String.class);
        Transactional tx = m.getAnnotation(Transactional.class);
        assertThat(tx).isNotNull();
        assertThat(Arrays.asList(tx.rollbackFor())).contains(Exception.class);
    }

    @Test
    void 会话列表与计数wrapper都带is_draft0排除草稿() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
            AssistantConversation.class);
        ConversationQueryService query = new ConversationQueryService(conversationMapper, messageMapper,
            mock(com.smartdock.assistant.mapper.AssistantCompactionMapper.class),
            mock(com.smartdock.assistant.domain.gateway.RunStatusGateway.class));
        when(conversationMapper.selectCount(any())).thenReturn(4L);
        when(conversationMapper.selectList(any())).thenReturn(List.of());

        assertThat(query.countConversations(TENANT, USER, "ACTIVE")).isEqualTo(4L);
        query.listConversations(TENANT, USER, 20, 0, "ALL");

        ArgumentCaptor<LambdaQueryWrapper> countCap = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper).selectCount(countCap.capture());
        String countSql = countCap.getValue().getSqlSegment();
        assertThat(countSql).contains("is_draft").contains("del_flag").contains("status");
        assertThat(countSql).containsPattern("is_draft\\s*=\\s*#\\{[^}]+\\}");
        assertThat(countCap.getValue().getParamNameValuePairs().values()).contains("0");

        ArgumentCaptor<LambdaQueryWrapper> listCap = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(conversationMapper).selectList(listCap.capture());
        String listSql = listCap.getValue().getSqlSegment();
        assertThat(listSql).contains("is_draft").contains("del_flag");
        assertThat(listSql).containsPattern("is_draft\\s*=\\s*#\\{[^}]+\\}");
        assertThat(listCap.getValue().getParamNameValuePairs().values()).contains("0");
    }

    @Test
    void 管理后台统计SQL排除草稿会话() throws Exception {
        Method m = AssistantConfigMapper.class.getMethod("selectAdminStats", String.class);
        String sql = String.join("", m.getAnnotation(Select.class).value());
        assertThat(sql).contains("assistant_conversation").contains("is_draft='0'");
    }

    @Test
    void 草稿Mapper的SQL契约包含标志位与幂等约束() throws Exception {
        String insert = join(AssistantConversationMapper.class.getMethod("insertDraftIgnore",
            AssistantConversation.class).getAnnotation(Insert.class).value());
        assertThat(insert).contains("is_draft", "is_pinned", "'1'", "'0'", "ON CONFLICT");

        String promote = join(AssistantConversationMapper.class.getMethod("promoteDraft",
            String.class, Long.class, String.class, String.class).getAnnotation(Update.class).value());
        assertThat(promote).contains("is_draft='0'", "is_draft='1'", "title");

        String stale = join(AssistantConversationMapper.class.getMethod("selectStaleDrafts",
            int.class, int.class, long.class).getAnnotation(Select.class).value());
        assertThat(stale).contains("is_draft='1'", "is_pinned='0'", "assistant_message", "assistant_attachment",
            "make_interval", "c.id > #{afterId}", "ORDER BY c.id");

        String deleteDraft = join(AssistantConversationMapper.class.getMethod("deleteDraft", Long.class)
            .getAnnotation(Delete.class).value());
        assertThat(deleteDraft).contains("is_draft='1'");

        String expired = join(AssistantConversationMapper.class.getMethod("deleteExpired", int.class)
            .getAnnotation(Delete.class).value());
        assertThat(expired).contains("is_pinned='0'", "is_draft='0'");

        String expiring = join(AssistantConversationMapper.class.getMethod("selectExpiringSoon",
            int.class, int.class, int.class, String.class, Long.class).getAnnotation(Select.class).value());
        assertThat(expiring).contains("is_draft='0'", "is_pinned='0'", "ORDER BY tenant_id ASC, user_id ASC",
            "#{beforeDays}", "#{retentionDays}", "#{afterTenantId}", "#{afterUserId}");

        String pin = join(AssistantConversationMapper.class.getMethod("updatePinned",
            String.class, Long.class, Long.class, String.class).getAnnotation(Update.class).value());
        assertThat(pin).contains("is_pinned=#{pinned}");
    }

    private static String join(String[] parts) {
        return Arrays.stream(parts).collect(Collectors.joining());
    }

    // ---------------------------------------------------------------- 7 天草稿清理

    @Test
    void 草稿清理_无消息无附件且盘上无文件删行_有文件保守跳过(@TempDir Path tmp) throws IOException {
        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(tmp);
        DraftCleanupService cleanup = new DraftCleanupService(conversationMapper, wm, trashLedger, folderMapper);

        AssistantConversation empty = conversation(USER, "draft-empty", "1");
        empty.setId(1L);
        AssistantConversation withFile = conversation(USER, "draft-with-file", "1");
        withFile.setId(2L);
        Path sessionDir = WorkspacePaths.sessionDir(tmp, TENANT, USER, "draft-with-file");
        Files.createDirectories(sessionDir);
        Files.writeString(sessionDir.resolve("upload.txt"), "content");

        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(List.of(empty, withFile));
        when(conversationMapper.deleteDraft(1L)).thenReturn(1);
        when(conversationMapper.deleteDraft(2L)).thenReturn(1);

        int deleted = cleanup.sweep();

        assertThat(deleted).isEqualTo(1);
        verify(conversationMapper).deleteDraft(1L);
        verify(conversationMapper, never()).deleteDraft(2L);
        assertThat(sessionDir.resolve("upload.txt")).exists();
    }

    @Test
    void 草稿清理_该会话回收站目录与台账一并清理(@TempDir Path tmp) throws IOException {
        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(tmp);
        DraftCleanupService cleanup = new DraftCleanupService(conversationMapper, wm, trashLedger, folderMapper);
        AssistantConversation c = conversation(USER, "draft-trash", "1");
        c.setId(44L);
        Path trashDir = WorkspacePaths.trashDir(tmp, TENANT, USER, "draft-trash");
        Files.createDirectories(trashDir.resolve("k"));
        Files.writeString(trashDir.resolve("k/a.txt"), "a");
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(List.of(c));
        when(conversationMapper.deleteDraft(44L)).thenReturn(1);

        assertThat(cleanup.sweep()).isEqualTo(1);

        assertThat(Files.exists(trashDir)).isFalse();
        verify(trashLedger).deleteBySession(TENANT, USER, "draft-trash");
    }

    @Test
    void 草稿清理_全部有文件则一条不删(@TempDir Path tmp) throws IOException {
        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(tmp);
        DraftCleanupService cleanup = new DraftCleanupService(conversationMapper, wm, trashLedger, folderMapper);
        AssistantConversation c = conversation(USER, "draft-1", "1");
        c.setId(3L);
        Path sessionDir = WorkspacePaths.sessionDir(tmp, TENANT, USER, "draft-1");
        Files.createDirectories(sessionDir);
        Files.writeString(sessionDir.resolve("a.txt"), "x");
        when(conversationMapper.selectStaleDrafts(anyInt(), anyInt(), anyLong())).thenReturn(List.of(c));

        assertThat(cleanup.sweep()).isZero();
        verify(conversationMapper, never()).deleteDraft(any());
    }

    @Test
    void 草稿清理_首屏整批有文件仍走游标翻页到可删草稿(@TempDir Path tmp) throws IOException {
        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(tmp);
        DraftCleanupService cleanup = new DraftCleanupService(conversationMapper, wm, trashLedger, folderMapper);
        Path blockedDir = WorkspacePaths.sessionDir(tmp, TENANT, USER, "draft-blocked");
        Files.createDirectories(blockedDir);
        Files.writeString(blockedDir.resolve("keep.txt"), "keep");
        java.util.ArrayList<AssistantConversation> blocked = new java.util.ArrayList<>();
        for (long i = 1; i <= 200; i++) {
            AssistantConversation c = conversation(USER, "draft-blocked", "1");
            c.setId(i);
            blocked.add(c);
        }
        AssistantConversation deletable = conversation(USER, "draft-free", "1");
        deletable.setId(201L);
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 0L))
            .thenReturn(blocked);
        when(conversationMapper.selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 200L))
            .thenReturn(List.of(deletable));
        when(conversationMapper.deleteDraft(201L)).thenReturn(1);

        assertThat(cleanup.sweep()).isEqualTo(1);
        verify(conversationMapper).deleteDraft(201L);
        verify(conversationMapper, org.mockito.Mockito.times(1)).deleteDraft(anyLong());
        verify(conversationMapper, never()).deleteDraft(1L);
    }

    @Test
    void 草稿清理异常_不外抛且返回0(@TempDir Path tmp) {
        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(tmp);
        DraftCleanupService cleanup = new DraftCleanupService(conversationMapper, wm, trashLedger, folderMapper);
        when(conversationMapper.selectStaleDrafts(anyInt(), anyInt(), anyLong())).thenThrow(new RuntimeException("db down"));

        assertThat(cleanup.sweep()).isZero();
    }

    @Test
    void 草稿清理超过单轮上限后下轮从断点续扫_不被前段阻塞项饿死(@TempDir Path tmp) {
        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(tmp);
        DraftCleanupService cleanup = new DraftCleanupService(conversationMapper, wm, trashLedger, folderMapper);
        java.util.ArrayList<AssistantConversation> fullBatch = new java.util.ArrayList<>();
        for (long i = 1; i <= 200; i++) {
            AssistantConversation c = conversation(USER, null, "1");
            c.setId(i);
            fullBatch.add(c);
        }
        when(conversationMapper.selectStaleDrafts(anyInt(), anyInt(), anyLong()))
            .thenReturn(fullBatch);

        cleanup.sweep();
        when(conversationMapper.selectStaleDrafts(anyInt(), anyInt(), anyLong()))
            .thenReturn(List.of());
        org.mockito.Mockito.clearInvocations(conversationMapper);
        cleanup.sweep();

        verify(conversationMapper, times(1))
            .selectStaleDrafts(RetentionPolicyService.DRAFT_RETENTION_DAYS, 200, 200L);
    }

    @Test
    void 草稿清理遇空批次立即停止(@TempDir Path tmp) {
        WorkspaceManager wm = mock(WorkspaceManager.class);
        when(wm.getWorkspace()).thenReturn(tmp);
        DraftCleanupService cleanup = new DraftCleanupService(conversationMapper, wm, trashLedger, folderMapper);
        when(conversationMapper.selectStaleDrafts(anyInt(), anyInt(), anyLong())).thenReturn(List.of());

        assertThat(cleanup.sweep()).isZero();
        verify(conversationMapper, times(1)).selectStaleDrafts(anyInt(), anyInt(), anyLong());
    }
}
