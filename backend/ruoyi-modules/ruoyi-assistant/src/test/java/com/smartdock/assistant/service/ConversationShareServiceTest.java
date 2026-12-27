package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.ShareCreateBo;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantConversationShare;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.vo.AssistantConversationShareVo;
import com.smartdock.assistant.domain.vo.ShareCreateVo;
import com.smartdock.assistant.domain.vo.ShareTurnOptionVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantConversationShareMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.support.ShareTokenGenerator;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Q8-S 分享创建 / 管理单测：参数校验先于查库、仅本人会话可分享（异主 404）、token 32 位且写唯一索引列、
 * 有效期只允许 1/7/30/90/null、turn_indexes 规范化写 JSON、管理列表 revoked/expired 布尔、撤销/恢复/删除归属与状态判断。
 */
@Tag("local")
class ConversationShareServiceTest {

    private static final String T = "t1";
    private static final Long U = 7L;
    private static final Long OTHER = 8L;
    private static final Long CID = 100L;
    private static final Long SID = 900L;
    private static final String FRONT = "https://front.example.com/";

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantConversationShareMapper shareMapper = mock(AssistantConversationShareMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final ConversationShareService svc =
        new ConversationShareService(conversationMapper, shareMapper, messageMapper);

    private static ShareCreateBo validBo() {
        ShareCreateBo bo = new ShareCreateBo();
        bo.setConversationId(CID);
        bo.setPermission("import");
        bo.setConfirmedNoSensitive(Boolean.TRUE);
        return bo;
    }

    private static AssistantConversation conv(Long owner, String title) {
        AssistantConversation c = new AssistantConversation();
        c.setId(CID);
        c.setTenantId(T);
        c.setUserId(owner);
        c.setTitle(title);
        return c;
    }

    private static AssistantConversationShare share(Long owner, Date expiresAt, Date revokedAt) {
        AssistantConversationShare s = new AssistantConversationShare();
        s.setId(SID);
        s.setTenantId(T);
        s.setOwnerUserId(owner);
        s.setConversationId(CID);
        s.setTitle("原会话");
        s.setToken(ShareTokenGenerator.generate());
        s.setPermission("view");
        s.setTurnIndexes("[0,2]");
        s.setExpiresAt(expiresAt);
        s.setRevokedAt(revokedAt);
        s.setAccessCount(null);
        s.setCreateTime(new Date(1_800_000_000_000L));
        return s;
    }

    private static ServiceException catchServiceException(Runnable r) {
        return org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class, r::run);
    }

    @Test
    void 创建分享_校验通过后写雪花id与32位token和规范turn_indexes与绝对url() {
        when(conversationMapper.selectOwned(T, CID, U)).thenReturn(conv(U, "  原会话标题 "));
        when(shareMapper.insertShare(any())).thenReturn(1);
        ShareCreateBo bo = validBo();
        bo.setTitle("  我的分享  ");
        bo.setExpiresInDays(7);
        bo.setTurnIndexes(Arrays.asList(2, 0, 2));
        long before = System.currentTimeMillis();

        ShareCreateVo vo = svc.createShare(T, U, bo, FRONT);

        long after = System.currentTimeMillis();
        ArgumentCaptor<AssistantConversationShare> cap = ArgumentCaptor.forClass(AssistantConversationShare.class);
        verify(shareMapper).insertShare(cap.capture());
        AssistantConversationShare row = cap.getValue();
        assertThat(row.getId()).isNotNull();
        assertThat(row.getTenantId()).isEqualTo(T);
        assertThat(row.getOwnerUserId()).isEqualTo(U);
        assertThat(row.getConversationId()).isEqualTo(CID);
        assertThat(row.getTitle()).isEqualTo("我的分享");
        assertThat(row.getPermission()).isEqualTo("import");
        assertThat(row.getToken()).hasSize(32).matches("[A-Za-z0-9]{32}");
        assertThat(ShareTokenGenerator.isValidFormat(row.getToken())).isTrue();
        assertThat(row.getTurnIndexes()).isEqualTo("[0,2]");
        assertThat(row.getRevokedAt()).isNull();
        assertThat(row.getAccessCount()).isEqualTo(0);
        long day = 24L * 60 * 60 * 1000;
        assertThat(row.getExpiresAt().getTime())
            .isBetween(before + 7 * day - 2000, after + 7 * day + 2000);
        assertThat(vo.getId()).isEqualTo(row.getId());
        assertThat(vo.getToken()).isEqualTo(row.getToken());
        assertThat(vo.getUrl()).isEqualTo(FRONT + "s/" + row.getToken());
    }

    @Test
    void 创建分享_标题空回落会话标题_永久有效无turnIndexes写null_权限大写与空白归一() {
        when(conversationMapper.selectOwned(T, CID, U)).thenReturn(conv(U, "  原会话标题 "));
        when(shareMapper.insertShare(any())).thenReturn(1);
        ShareCreateBo bo = validBo();
        bo.setTitle("   ");
        bo.setPermission("  VIEW ");
        bo.setExpiresInDays(null);
        bo.setTurnIndexes(null);

        svc.createShare(T, U, bo, "");

        ArgumentCaptor<AssistantConversationShare> cap = ArgumentCaptor.forClass(AssistantConversationShare.class);
        verify(shareMapper).insertShare(cap.capture());
        assertThat(cap.getValue().getTitle()).isEqualTo("原会话标题");
        assertThat(cap.getValue().getPermission()).isEqualTo("view");
        assertThat(cap.getValue().getExpiresAt()).isNull();
        assertThat(cap.getValue().getTurnIndexes()).isNull();
    }

    @Test
    void 创建分享_参数校验先于查库且错误400() {
        for (ShareCreateBo bad : new ShareCreateBo[]{null, new ShareCreateBo()}) {
            assertThat(catchServiceException(() -> svc.createShare(T, U, bad, FRONT)).getCode()).isEqualTo(400);
        }
        // 未确认不含敏感信息
        ShareCreateBo notConfirmed = validBo();
        notConfirmed.setConfirmedNoSensitive(Boolean.FALSE);
        assertThat(catchServiceException(() -> svc.createShare(T, U, notConfirmed, FRONT)).getCode()).isEqualTo(400);
        notConfirmed.setConfirmedNoSensitive(null);
        assertThat(catchServiceException(() -> svc.createShare(T, U, notConfirmed, FRONT)).getCode()).isEqualTo(400);

        // 权限非法
        for (String p : new String[]{null, "", "edit", "all"}) {
            ShareCreateBo bp = validBo();
            bp.setPermission(p);
            assertThat(catchServiceException(() -> svc.createShare(T, U, bp, FRONT)).getCode()).isEqualTo(400);
        }
        // 有效期不合法
        for (Integer days : new Integer[]{0, -1, 2, 14, 31, 100}) {
            ShareCreateBo bd = validBo();
            bd.setExpiresInDays(days);
            assertThat(catchServiceException(() -> svc.createShare(T, U, bd, FRONT)).getCode()).isEqualTo(400);
        }
        // 回合编号非法
        ShareCreateBo bt = validBo();
        bt.setTurnIndexes(Arrays.asList(0, -1));
        assertThat(catchServiceException(() -> svc.createShare(T, U, bt, FRONT)).getCode()).isEqualTo(400);
        ShareCreateBo bt2 = validBo();
        bt2.setTurnIndexes(Arrays.asList((Integer) null));
        assertThat(catchServiceException(() -> svc.createShare(T, U, bt2, FRONT)).getCode()).isEqualTo(400);

        verifyNoInteractions(conversationMapper, shareMapper);
    }

    @Test
    void 创建分享_异主或不存在404且不写库() {
        when(conversationMapper.selectOwned(T, CID, OTHER)).thenReturn(null);

        ServiceException e = catchServiceException(() -> svc.createShare(T, OTHER, validBo(), FRONT));

        assertThat(e.getCode()).isEqualTo(404);
        assertThat(e.getMessage()).isEqualTo("会话不存在或无权访问");
        verifyNoInteractions(shareMapper);
    }

    @Test
    void 分享可选回合_服务端权威序号_缺id400_异主404() {
        assertThat(catchServiceException(() -> svc.listShareTurns(T, U, null)).getCode()).isEqualTo(400);

        when(conversationMapper.selectOwned(T, CID, OTHER)).thenReturn(null);
        ServiceException nf = catchServiceException(() -> svc.listShareTurns(T, OTHER, CID));
        assertThat(nf.getCode()).isEqualTo(404);
        assertThat(nf.getMessage()).isEqualTo("会话不存在或无权访问");
        verifyNoInteractions(messageMapper);

        when(conversationMapper.selectOwned(T, CID, U)).thenReturn(conv(U, "会话"));
        AssistantMessage u1 = new AssistantMessage();
        u1.setId(11L);
        u1.setRole("user");
        u1.setContent("q1");
        AssistantMessage a1 = new AssistantMessage();
        a1.setId(12L);
        a1.setRole("assistant");
        a1.setContent("a1");
        a1.setEndReason("normal");
        AssistantMessage u2 = new AssistantMessage();
        u2.setId(13L);
        u2.setRole("user");
        u2.setContent("q2");
        when(messageMapper.selectActiveByConversation(T, CID, U)).thenReturn(List.of(u1, a1, u2));

        List<ShareTurnOptionVo> turns = svc.listShareTurns(T, U, CID);

        assertThat(turns).hasSize(2);
        assertThat(turns.get(0).getIndex()).isEqualTo(0);
        assertThat(turns.get(0).getMessageId()).isEqualTo(11L);
        assertThat(turns.get(0).getPrompt()).isEqualTo("q1");
        assertThat(turns.get(0).getSummary()).isEqualTo("a1");
        assertThat(turns.get(0).getCompleted()).isTrue();
        assertThat(turns.get(1).getIndex()).isEqualTo(1);
        assertThat(turns.get(1).getMessageId()).isEqualTo(13L);
        assertThat(turns.get(1).getCompleted()).isFalse();
        assertThat(turns.get(1).getSummary()).isEmpty();
        verify(messageMapper).selectActiveByConversation(T, CID, U);
    }

    @Test
    void 管理列表映射revoked与expired布尔并透传分页与keyword() {
        Date future = new Date(System.currentTimeMillis() + 60_000);
        Date past = new Date(System.currentTimeMillis() - 60_000);
        AssistantConversationShare active = share(U, future, null);
        AssistantConversationShare revokedExpired = share(U, past, past);
        when(shareMapper.selectMine(T, U, "abc", 20, 40)).thenReturn(List.of(active, revokedExpired));
        when(shareMapper.countMine(T, U, "abc")).thenReturn(2L);

        List<AssistantConversationShareVo> rows = svc.listMine(T, U, "  abc  ", 20, 40);
        long total = svc.countMine(T, U, "  abc  ");

        assertThat(total).isEqualTo(2L);
        assertThat(rows).hasSize(2);
        AssistantConversationShareVo a = rows.get(0);
        assertThat(a.getId()).isEqualTo(SID);
        assertThat(a.getConversationId()).isEqualTo(CID);
        assertThat(a.getTitle()).isEqualTo("原会话");
        assertThat(a.getToken()).isEqualTo(active.getToken());
        assertThat(a.getPermission()).isEqualTo("view");
        assertThat(a.getTurnIndexes()).containsExactly(0, 2);
        assertThat(a.getExpiresAt()).isEqualTo(future);
        assertThat(a.getCreateTime()).isEqualTo(active.getCreateTime());
        assertThat(a.isRevoked()).isFalse();
        assertThat(a.isExpired()).isFalse();
        assertThat(a.getAccessCount()).as("null 计数归一为 0").isEqualTo(0);
        AssistantConversationShareVo b = rows.get(1);
        assertThat(b.isRevoked()).isTrue();
        assertThat(b.isExpired()).isTrue();
        verify(shareMapper).selectMine(T, U, "abc", 20, 40);

        // 空白关键词归一为 null
        when(shareMapper.selectMine(T, U, null, 10, 0)).thenReturn(List.of());
        assertThat(svc.listMine(T, U, "   ", 10, 0)).isEmpty();
        verify(shareMapper).selectMine(T, U, null, 10, 0);
    }

    @Test
    void 管理列表_永久有效expired为false() {
        when(shareMapper.selectMine(T, U, null, 20, 0))
            .thenReturn(List.of(share(U, null, null)));
        AssistantConversationShareVo vo = svc.listMine(T, U, null, 20, 0).get(0);
        assertThat(vo.isExpired()).as("expires_at 为空=永久有效").isFalse();
        assertThat(vo.isRevoked()).isFalse();
    }

    @Test
    void 撤销_异主404_已撤销幂等不重复写_未撤销写revoked_at() {
        when(shareMapper.selectOwned(T, SID, OTHER)).thenReturn(null);
        ServiceException nf = catchServiceException(() -> svc.revoke(T, OTHER, SID));
        assertThat(nf.getCode()).isEqualTo(404);
        // 仅产生 selectOwned 查询，不应调用 revoke
        verify(shareMapper, never()).revoke(anyString(), anyLong(), anyLong());

        AssistantConversationShare active = share(U, null, null);
        when(shareMapper.selectOwned(T, SID, U)).thenReturn(active);
        svc.revoke(T, U, SID);
        verify(shareMapper).revoke(T, SID, U);

        org.mockito.Mockito.clearInvocations(shareMapper);
        AssistantConversationShare already = share(U, null, new Date());
        when(shareMapper.selectOwned(T, SID, U)).thenReturn(already);
        svc.revoke(T, U, SID);
        verify(shareMapper, never()).revoke(anyString(), anyLong(), anyLong());
    }

    @Test
    void 恢复_异主404_已过期400且不写_已撤销未过期恢复() {
        when(shareMapper.selectOwned(T, SID, OTHER)).thenReturn(null);
        assertThat(catchServiceException(() -> svc.restore(T, OTHER, SID)).getCode()).isEqualTo(404);

        Date past = new Date(System.currentTimeMillis() - 60_000);
        when(shareMapper.selectOwned(T, SID, U)).thenReturn(share(U, past, past));
        ServiceException expired = catchServiceException(() -> svc.restore(T, U, SID));
        assertThat(expired.getCode()).isEqualTo(400);
        assertThat(expired.getMessage()).contains("过期");
        verify(shareMapper, never()).restore(anyString(), anyLong(), anyLong());

        Date future = new Date(System.currentTimeMillis() + 60_000);
        when(shareMapper.selectOwned(T, SID, U)).thenReturn(share(U, future, past));
        svc.restore(T, U, SID);
        verify(shareMapper).restore(T, SID, U);

        org.mockito.Mockito.clearInvocations(shareMapper);
        when(shareMapper.selectOwned(T, SID, U)).thenReturn(share(U, future, null));
        svc.restore(T, U, SID);
        verify(shareMapper, never()).restore(anyString(), anyLong(), anyLong());
    }

    @Test
    void 删除_异主或不存在404_本人物理删() {
        when(shareMapper.deleteOwned(T, SID, OTHER)).thenReturn(0);
        ServiceException nf = catchServiceException(() -> svc.delete(T, OTHER, SID));
        assertThat(nf.getCode()).isEqualTo(404);

        when(shareMapper.deleteOwned(T, SID, U)).thenReturn(1);
        svc.delete(T, U, SID);
        verify(shareMapper).deleteOwned(T, SID, U);

        assertThat(catchServiceException(() -> svc.delete(T, U, null)).getCode()).isEqualTo(404);
    }
}
