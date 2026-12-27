package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantConversationShare;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.vo.PublicShareTurnVo;
import com.smartdock.assistant.domain.vo.PublicShareVo;
import com.smartdock.assistant.domain.vo.ShareImportVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantConversationShareMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.support.PublicShareRateLimiter;
import com.smartdock.assistant.support.ShareTokenGenerator;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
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
 * Q8-S 公开分享读取与导入单测：撤销/过期/不存在/原会话已清理一律同一 404 文案且不返回任何数据；
 * 成功响应严格只含 title/permission/expiresAt/ownerNickname/turns（无 tenant/user/conversation/token）；
 * import 仅 permission=import 可用，复制选中已完成回合到导入者新会话（标题加「（来自分享）」），view 403。
 */
@Tag("local")
class PublicShareServiceTest {

    private static final String T = "t1";
    private static final String TB = "t2";
    private static final Long OWNER = 7L;
    private static final Long IMPORTER = 8L;
    private static final Long CID = 100L;
    private static final Long SID = 900L;
    private static final String TOKEN = "A".repeat(32);
    private static final String IP = "203.0.113.9";
    private static final String NOT_FOUND = "分享链接不存在或已失效";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssistantConversationShareMapper shareMapper = mock(AssistantConversationShareMapper.class);
    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final RunLedgerService runLedgerService = mock(RunLedgerService.class);
    private final MessageWriteService messageWriteService = mock(MessageWriteService.class);
    private final PublicShareRateLimiter rateLimiter = mock(PublicShareRateLimiter.class);
    private final PublicShareAccessRecorder accessRecorder = new PublicShareAccessRecorder(shareMapper);
    private final PublicShareService svc = new PublicShareService(shareMapper, conversationMapper,
        messageMapper, runLedgerService, messageWriteService, rateLimiter, accessRecorder);

    private static AssistantConversationShare share(String permission, Date expiresAt, Date revokedAt,
                                                     String turnIndexes) {
        AssistantConversationShare s = new AssistantConversationShare();
        s.setId(SID);
        s.setTenantId(T);
        s.setOwnerUserId(OWNER);
        s.setConversationId(CID);
        s.setTitle("原会话");
        s.setToken(TOKEN);
        s.setPermission(permission);
        s.setTurnIndexes(turnIndexes);
        s.setExpiresAt(expiresAt);
        s.setRevokedAt(revokedAt);
        s.setAccessCount(3);
        s.setCreateTime(new Date(1_800_000_000_000L));
        return s;
    }

    private static AssistantConversation conv() {
        AssistantConversation c = new AssistantConversation();
        c.setId(CID);
        c.setTenantId(T);
        c.setUserId(OWNER);
        c.setThreadId("th-original");
        return c;
    }

    private static AssistantMessage msg(long id, String role, String content, String endReason) {
        AssistantMessage m = new AssistantMessage();
        m.setId(id);
        m.setRole(role);
        m.setContent(content);
        m.setEndReason(endReason);
        m.setCreateTime(new Date(1_800_000_000_000L + id));
        return m;
    }

    private static List<AssistantMessage> twoTurns() {
        return List.of(
            msg(1, "user", "问题一", null),
            msg(2, "assistant", "回答一", "normal"),
            msg(3, "user", "问题二", null),
            msg(4, "assistant", "回答二", "normal"));
    }

    private static ServiceException catchServiceException(Runnable r) {
        return org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class, r::run);
    }

    private static void assertNotFound(ServiceException e) {
        assertThat(e.getCode()).isEqualTo(404);
        assertThat(e.getMessage()).isEqualTo(NOT_FOUND);
    }

    @Test
    void 非法token格式_先限流再统一404_不查库() {
        for (String bad : new String[]{null, "", "short", "A".repeat(31), "A".repeat(32) + "-", "B".repeat(31) + "_"}) {
            ServiceException e = catchServiceException(() -> svc.getPublic(bad, IP));
            assertNotFound(e);
        }
        verify(rateLimiter, org.mockito.Mockito.times(6)).checkGet(IP);
        verifyNoInteractions(shareMapper, conversationMapper, messageMapper);
    }

    @Test
    void 撤销过期不存在原会话缺失一律同一404文案_不读消息不泄漏原因() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        Date past = new Date(System.currentTimeMillis() - 60_000);

        // 不存在
        when(shareMapper.selectByToken(TOKEN)).thenReturn(null);
        assertNotFound(catchServiceException(() -> svc.getPublic(TOKEN, IP)));
        verifyNoInteractions(conversationMapper, messageMapper);

        // 已撤销
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("view", future, past, null));
        assertNotFound(catchServiceException(() -> svc.getPublic(TOKEN, IP)));
        verify(conversationMapper, never()).selectOwned(anyString(), anyLong(), anyLong());
        verifyNoInteractions(messageMapper);

        // 已过期
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("view", past, null, null));
        assertNotFound(catchServiceException(() -> svc.getPublic(TOKEN, IP)));
        verifyNoInteractions(messageMapper);

        // 原会话已软删/不存在
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("view", future, null, null));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(null);
        assertNotFound(catchServiceException(() -> svc.getPublic(TOKEN, IP)));
        verifyNoInteractions(messageMapper);

        verify(rateLimiter, org.mockito.Mockito.times(4)).checkGet(IP);
        verify(shareMapper, never()).recordAccess(anyLong(), anyString());
    }

    @Test
    void 有效分享只返回契约字段_回合由已完成active消息组成_记录访问计数() throws Exception {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        AssistantConversationShare s = share("view", future, null, null);
        when(shareMapper.selectByToken(TOKEN)).thenReturn(s);
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());
        List<AssistantMessage> messages = new ArrayList<>(twoTurns());
        messages.add(msg(5, "user", "未完成问题", null));
        when(messageMapper.selectActiveByConversation(T, CID, OWNER)).thenReturn(messages);
        when(shareMapper.selectNickname(T, OWNER)).thenReturn("小明");
        when(shareMapper.recordAccess(SID, T)).thenReturn(1);

        PublicShareVo vo = svc.getPublic(TOKEN, IP);

        assertThat(vo.getTitle()).isEqualTo("原会话");
        assertThat(vo.getPermission()).isEqualTo("view");
        assertThat(vo.getExpiresAt()).isEqualTo(future);
        assertThat(vo.getOwnerNickname()).isEqualTo("小明");
        assertThat(vo.getTurns()).hasSize(4);
        assertThat(vo.getTurns()).extracting(PublicShareTurnVo::getIndex).containsExactly(0, 0, 1, 1);
        assertThat(vo.getTurns()).extracting(PublicShareTurnVo::getRole).containsExactly("user", "assistant", "user", "assistant");
        assertThat(vo.getTurns()).extracting(PublicShareTurnVo::getContent).containsExactly("问题一", "回答一", "问题二", "回答二");
        assertThat(vo.getTurns().get(0).getCreateTime()).isEqualTo(messages.get(0).getCreateTime());

        verify(rateLimiter).checkGet(IP);
        verify(messageMapper).selectActiveByConversation(T, CID, OWNER);
        verify(shareMapper).recordAccess(SID, T);

        JsonNode root = JSON.valueToTree(vo);
        Set<String> rootFields = toSet(root.fieldNames());
        assertThat(rootFields).containsExactlyInAnyOrder("title", "permission", "expiresAt", "ownerNickname", "turns");
        assertThat(rootFields).doesNotContain("id", "tenantId", "userId", "conversationId", "token", "ownerUserId",
            "revokedAt", "accessCount", "turnIndexes");
        Set<String> turnFields = toSet(root.get("turns").get(0).fieldNames());
        assertThat(turnFields).containsExactlyInAnyOrder("index", "role", "content", "createTime");
        String body = JSON.writeValueAsString(vo);
        assertThat(body).doesNotContain(T).doesNotContain(TOKEN);
    }

    @Test
    void 选中的turnIndexes生效_只返回对应已完成回合() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("view", future, null, "[1]"));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());
        when(messageMapper.selectActiveByConversation(T, CID, OWNER)).thenReturn(twoTurns());
        when(shareMapper.selectNickname(T, OWNER)).thenReturn("小明");

        PublicShareVo vo = svc.getPublic(TOKEN, IP);

        assertThat(vo.getTurns()).extracting(PublicShareTurnVo::getContent).containsExactly("问题二", "回答二");
        assertThat(vo.getTurns()).extracting(PublicShareTurnVo::getIndex).containsExactly(1, 1);
    }

    @Test
    void 昵称缺失回落用户_访问计数异常不影响读取() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("view", future, null, null));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());
        when(messageMapper.selectActiveByConversation(T, CID, OWNER)).thenReturn(twoTurns());
        when(shareMapper.selectNickname(T, OWNER)).thenReturn("   ");
        when(shareMapper.recordAccess(SID, T)).thenThrow(new IllegalStateException("audit db down"));

        PublicShareVo vo = svc.getPublic(TOKEN, IP);

        assertThat(vo.getOwnerNickname()).isEqualTo("用户");
        assertThat(vo.getTurns()).hasSize(4);
        verify(shareMapper).recordAccess(SID, T);
    }

    @Test
    void 导入_view权限403且不建会话不写消息_先限流() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("view", future, null, null));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());

        ServiceException e = catchServiceException(() -> svc.importShare(TOKEN, TB, IMPORTER, IP));

        assertThat(e.getCode()).isEqualTo(403);
        assertThat(e.getMessage()).contains("仅允许查看");
        verify(rateLimiter).checkImport(IP);
        verifyNoInteractions(runLedgerService, messageWriteService);
        verify(shareMapper, never()).recordAccess(anyLong(), anyString());
    }

    @Test
    void 导入_撤销过期不存在原会话缺失均为同一404_不建会话不写消息() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        Date past = new Date(System.currentTimeMillis() - 60_000);

        when(shareMapper.selectByToken(TOKEN)).thenReturn(null);
        assertNotFound(catchServiceException(() -> svc.importShare(TOKEN, TB, IMPORTER, IP)));

        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("import", future, past, null));
        assertNotFound(catchServiceException(() -> svc.importShare(TOKEN, TB, IMPORTER, IP)));

        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("import", past, null, null));
        assertNotFound(catchServiceException(() -> svc.importShare(TOKEN, TB, IMPORTER, IP)));

        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("import", future, null, null));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(null);
        assertNotFound(catchServiceException(() -> svc.importShare(TOKEN, TB, IMPORTER, IP)));

        assertNotFound(catchServiceException(() -> svc.importShare("bad-token", TB, IMPORTER, IP)));

        verify(rateLimiter, org.mockito.Mockito.times(5)).checkImport(IP);
        verifyNoInteractions(runLedgerService, messageWriteService);
        verify(shareMapper, never()).recordAccess(anyLong(), anyString());
    }

    @Test
    void 导入_import权限复制选中回合到导入者新会话_标题带来自分享后缀() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        AssistantConversationShare s = share("import", future, null, "[0]");
        when(shareMapper.selectByToken(TOKEN)).thenReturn(s);
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());
        when(messageMapper.selectActiveByConversation(T, CID, OWNER)).thenReturn(twoTurns());
        when(runLedgerService.ensureConversation(eq(TB), eq(IMPORTER), anyString(), eq("原会话（来自分享）")))
            .thenReturn(9001L);
        when(shareMapper.recordAccess(SID, T)).thenReturn(1);

        ShareImportVo vo = svc.importShare(TOKEN, TB, IMPORTER, IP);

        assertThat(vo.getConversationId()).isEqualTo(9001L);
        ArgumentCaptor<String> threadCap = ArgumentCaptor.forClass(String.class);
        verify(runLedgerService).ensureConversation(eq(TB), eq(IMPORTER), threadCap.capture(), eq("原会话（来自分享）"));
        assertThat(threadCap.getValue()).startsWith("share-");
        // 导入结果带回新会话的 threadId：公开页导入后要按 ?thread= 深链直接打开这段对话
        assertThat(vo.getThreadId()).isEqualTo(threadCap.getValue());
        verify(messageWriteService).appendUserMessage(TB, 9001L, IMPORTER, "问题一");
        verify(messageWriteService).appendAssistantMessage(TB, 9001L, IMPORTER, "回答一", null, null);
        verify(messageWriteService, never()).appendUserMessage(TB, 9001L, IMPORTER, "问题二");
        verify(messageWriteService, never()).appendAssistantMessage(TB, 9001L, IMPORTER, "回答二", null, null);
        verify(rateLimiter).checkImport(IP);
        verify(shareMapper).recordAccess(SID, T);
    }

    @Test
    void 导入_无已完成回合400_不建会话() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("import", future, null, null));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());
        when(messageMapper.selectActiveByConversation(T, CID, OWNER))
            .thenReturn(List.of(msg(1, "user", "孤零零的问题", null)));

        ServiceException e = catchServiceException(() -> svc.importShare(TOKEN, TB, IMPORTER, IP));

        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).contains("分享内容为空");
        verifyNoInteractions(runLedgerService, messageWriteService);
    }

    @Test
    void 导入_访问计数异常不影响导入结果() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("import", future, null, "[0]"));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());
        when(messageMapper.selectActiveByConversation(T, CID, OWNER)).thenReturn(twoTurns());
        when(runLedgerService.ensureConversation(eq(TB), eq(IMPORTER), anyString(), eq("原会话（来自分享）")))
            .thenReturn(9001L);
        when(shareMapper.recordAccess(SID, T)).thenThrow(new IllegalStateException("audit db down"));

        ShareImportVo vo = svc.importShare(TOKEN, TB, IMPORTER, IP);

        assertThat(vo.getConversationId()).isEqualTo(9001L);
    }

    @Test
    void 导入_有事务同步时访问计数延后到afterCommit执行() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("import", future, null, "[0]"));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());
        when(messageMapper.selectActiveByConversation(T, CID, OWNER)).thenReturn(twoTurns());
        when(runLedgerService.ensureConversation(eq(TB), eq(IMPORTER), anyString(), eq("原会话（来自分享）")))
            .thenReturn(9001L);
        TransactionSynchronizationManager.initSynchronization();
        try {
            ShareImportVo vo = svc.importShare(TOKEN, TB, IMPORTER, IP);

            assertThat(vo.getConversationId()).isEqualTo(9001L);
            verify(shareMapper, never()).recordAccess(anyLong(), anyString());
            List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).hasSize(1);
            syncs.forEach(TransactionSynchronization::afterCommit);
            verify(shareMapper).recordAccess(SID, T);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 导入_afterCommit访问计数异常不向外抛() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        when(shareMapper.selectByToken(TOKEN)).thenReturn(share("import", future, null, "[0]"));
        when(conversationMapper.selectOwned(T, CID, OWNER)).thenReturn(conv());
        when(messageMapper.selectActiveByConversation(T, CID, OWNER)).thenReturn(twoTurns());
        when(runLedgerService.ensureConversation(eq(TB), eq(IMPORTER), anyString(), eq("原会话（来自分享）")))
            .thenReturn(9001L);
        when(shareMapper.recordAccess(SID, T)).thenThrow(new IllegalStateException("audit db down"));
        TransactionSynchronizationManager.initSynchronization();
        try {
            svc.importShare(TOKEN, TB, IMPORTER, IP);

            assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit)).doesNotThrowAnyException();
            verify(shareMapper).recordAccess(SID, T);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static Set<String> toSet(Iterator<String> it) {
        Set<String> out = new java.util.LinkedHashSet<>();
        while (it.hasNext()) {
            out.add(it.next());
        }
        return out;
    }
}
