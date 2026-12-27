package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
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
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Q6 / Q10 会话元数据管理单测：软删只作用本人（SQL 自带 tenant_id+user_id+id）、批量恢复/删除、全部归档删除、
 * 置顶异主 404、已读标记；archive 写 archived_at，restore 清 archived_at。
 */
@Tag("local")
@SuppressWarnings({"unchecked", "rawtypes"})
class ConversationMetaServiceManageTest {

    private static final String T = "t1";
    private static final Long U = 7L;
    private static final Long OTHER = 8L;
    private static final Long CID = 100L;

    static {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""),
            AssistantConversation.class);
    }

    private final AssistantConversationMapper mapper = mock(AssistantConversationMapper.class);
    private final ConversationMetaService svc = new ConversationMetaService(mapper);

    private static AssistantConversation conv(Long owner) {
        AssistantConversation c = new AssistantConversation();
        c.setId(CID);
        c.setTenantId(T);
        c.setUserId(owner);
        c.setStatus("ACTIVE");
        c.setIsDraft("0");
        return c;
    }

    private LambdaUpdateWrapper<AssistantConversation> captureUpdate() {
        ArgumentCaptor<Wrapper<AssistantConversation>> cap = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(isNull(), cap.capture());
        return (LambdaUpdateWrapper<AssistantConversation>) cap.getValue();
    }

    private static ServiceException catchServiceException(Runnable r) {
        return org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class, r::run);
    }

    @Test
    void 软删只作用本人_成功与异主404与空id400() {
        when(mapper.update(isNull(), any())).thenReturn(1);
        svc.deleteConversation(T, U, CID);

        LambdaUpdateWrapper<AssistantConversation> w = captureUpdate();
        assertThat(w.getSqlSet()).contains("del_flag=");
        assertThat(w.getParamNameValuePairs().values()).contains("2");
        assertThat(w.getSqlSegment()).contains("tenant_id").contains("user_id").containsPattern("\\bid\\b")
            .contains("del_flag");
        assertThat(w.getSqlSegment()).doesNotContain("status");

        when(mapper.update(isNull(), any())).thenReturn(0);
        ServiceException notFound = catchServiceException(() -> svc.deleteConversation(T, OTHER, CID));
        assertThat(notFound.getCode()).isEqualTo(404);
        assertThat(notFound.getMessage()).isEqualTo("会话不存在或无权访问");

        ServiceException badId = catchServiceException(() -> new ConversationMetaService(null).deleteConversation(T, U, null));
        assertThat(badId.getCode()).isEqualTo(400);
    }

    @Test
    void 批量恢复_仅本人已归档行_去重排序校验上限() {
        when(mapper.update(isNull(), any())).thenReturn(2);
        int restored = svc.batchRestoreConversations(T, U, Arrays.asList(20L, 10L, 20L, null));

        assertThat(restored).isEqualTo(2);
        LambdaUpdateWrapper<AssistantConversation> w = captureUpdate();
        assertThat(w.getSqlSet()).contains("status=").contains("archived_at=");
        assertThat(w.getParamNameValuePairs().values()).contains("ACTIVE");
        assertThat(w.getSqlSegment()).contains("tenant_id").contains("user_id").contains("status")
            .contains("del_flag").contains("IN");
        assertThat(w.getSqlSegment()).doesNotContain("tenant_id=null");
        assertThat(w.getParamNameValuePairs().values()).contains(10L, 20L).doesNotContain((Long) null);

        ConversationMetaService noMapper = new ConversationMetaService(null);
        for (List<Long> bad : Arrays.<List<Long>>asList(null, List.of(), Arrays.asList((Long) null))) {
            assertThat(catchServiceException(() -> noMapper.batchRestoreConversations(T, U, bad)).getCode())
                .isEqualTo(400);
        }
        List<Long> tooMany = new ArrayList<>();
        for (long i = 0; i < 201; i++) {
            tooMany.add(i + 1);
        }
        assertThat(catchServiceException(() -> noMapper.batchRestoreConversations(T, U, tooMany)).getCode())
            .isEqualTo(400);
    }

    @Test
    void 批量软删_只作用本人_返回命中条数并校验入参() {
        when(mapper.update(isNull(), any())).thenReturn(3);
        int deleted = svc.batchDeleteConversations(T, U, List.of(1L, 2L, 3L));

        assertThat(deleted).isEqualTo(3);
        LambdaUpdateWrapper<AssistantConversation> w = captureUpdate();
        assertThat(w.getSqlSet()).contains("del_flag=");
        assertThat(w.getParamNameValuePairs().values()).contains("2");
        assertThat(w.getSqlSegment()).contains("tenant_id").contains("user_id").contains("del_flag")
            .contains("IN");

        ConversationMetaService noMapper = new ConversationMetaService(null);
        assertThat(catchServiceException(() -> noMapper.batchDeleteConversations(T, U, List.of())).getCode())
            .isEqualTo(400);
        assertThat(catchServiceException(() -> noMapper.batchDeleteConversations(T, U, null)).getCode())
            .isEqualTo(400);
    }

    @Test
    void 删除全部已归档_只删本人已归档非草稿行() {
        when(mapper.update(isNull(), any())).thenReturn(5);
        int deleted = svc.deleteAllArchivedConversations(T, U);

        assertThat(deleted).isEqualTo(5);
        LambdaUpdateWrapper<AssistantConversation> w = captureUpdate();
        assertThat(w.getSqlSet()).contains("del_flag=");
        assertThat(w.getSqlSegment()).contains("tenant_id").contains("user_id").contains("status")
            .contains("del_flag").contains("is_draft");
        assertThat(w.getParamNameValuePairs().values()).contains("2", "ARCHIVED");
    }

    @Test
    void 归档写archived_at_恢复清archived_at() {
        when(mapper.selectOwned(T, CID, U)).thenReturn(conv(U));
        when(mapper.update(isNull(), any())).thenReturn(1);

        svc.archiveConversation(T, U, CID);
        LambdaUpdateWrapper<AssistantConversation> archive = captureUpdate();
        assertThat(archive.getSqlSet()).startsWith("status=").contains("archived_at=");
        assertThat(archive.getSqlSegment()).contains("tenant_id").contains("user_id")
            .containsPattern("\\bid\\b").contains("del_flag");
        assertThat(archive.getParamNameValuePairs().values()).contains("ARCHIVED")
            .anyMatch(Date.class::isInstance);
        org.mockito.Mockito.clearInvocations(mapper);

        svc.restoreConversation(T, U, CID);
        LambdaUpdateWrapper<AssistantConversation> restore = captureUpdate();
        assertThat(restore.getSqlSet()).startsWith("status=").contains("archived_at=");
        assertThat(restore.getSqlSegment()).contains("tenant_id").contains("user_id")
            .containsPattern("\\bid\\b").contains("del_flag");
        assertThat(restore.getParamNameValuePairs().values()).contains("ACTIVE")
            .anyMatch(v -> v == null);
    }

    @Test
    void 归档与恢复更新0行分别404与410_不返回虚假成功() {
        when(mapper.selectOwned(T, CID, U)).thenReturn(conv(U));
        when(mapper.update(isNull(), any())).thenReturn(0);

        ServiceException archiveMiss = catchServiceException(() -> svc.archiveConversation(T, U, CID));
        assertThat(archiveMiss.getCode()).isEqualTo(404);
        assertThat(archiveMiss.getMessage()).isEqualTo("会话不存在或无权访问");

        ServiceException restoreMiss = catchServiceException(() -> svc.restoreConversation(T, U, CID));
        assertThat(restoreMiss.getCode()).isEqualTo(410);
        assertThat(restoreMiss.getMessage()).isEqualTo("会话已按保留策略清理，恢复已跳过");
    }

    @Test
    void 置顶异主404_草稿400_更新失败404_成功写1或0() {
        Long owned = U;
        when(mapper.selectOwned(T, CID, OTHER)).thenReturn(null);
        ServiceException notFound = catchServiceException(() -> svc.pinConversation(T, OTHER, CID, true));
        assertThat(notFound.getCode()).isEqualTo(404);
        assertThat(notFound.getMessage()).isEqualTo("会话不存在或无权访问");

        AssistantConversation draft = conv(owned);
        draft.setIsDraft("1");
        when(mapper.selectOwned(T, CID, owned)).thenReturn(draft);
        assertThat(catchServiceException(() -> svc.pinConversation(T, owned, CID, true)).getCode())
            .isEqualTo(400);

        AssistantConversation normal = conv(owned);
        when(mapper.selectOwned(T, CID, owned)).thenReturn(normal);
        when(mapper.updatePinned(T, CID, owned, "1")).thenReturn(0);
        assertThat(catchServiceException(() -> svc.pinConversation(T, owned, CID, true)).getCode())
            .isEqualTo(404);

        org.mockito.Mockito.clearInvocations(mapper);
        when(mapper.updatePinned(T, CID, owned, "1")).thenReturn(1);
        when(mapper.updatePinned(T, CID, owned, "0")).thenReturn(1);
        svc.pinConversation(T, owned, CID, true);
        svc.pinConversation(T, owned, CID, false);
        verify(mapper).updatePinned(T, CID, owned, "1");
        verify(mapper).updatePinned(T, CID, owned, "0");
    }

    @Test
    void 已读标记只更新本人会话_异主404_空id400() {
        when(mapper.update(isNull(), any())).thenReturn(1);
        svc.markConversationRead(T, U, CID);

        LambdaUpdateWrapper<AssistantConversation> w = captureUpdate();
        assertThat(w.getSqlSet()).startsWith("last_read_at=");
        assertThat(w.getParamNameValuePairs().values()).anyMatch(Date.class::isInstance);
        assertThat(w.getSqlSegment()).contains("tenant_id").contains("user_id").containsPattern("\\bid\\b")
            .contains("del_flag");

        when(mapper.update(isNull(), any())).thenReturn(0);
        ServiceException notFound = catchServiceException(() -> svc.markConversationRead(T, OTHER, CID));
        assertThat(notFound.getCode()).isEqualTo(404);
        assertThat(notFound.getMessage()).isEqualTo("会话不存在或无权访问");
        verify(mapper, never()).selectOwned(any(), any(), any());

        assertThat(catchServiceException(() -> new ConversationMetaService(null).markConversationRead(T, U, null))
            .getCode()).isEqualTo(400);
    }
}
