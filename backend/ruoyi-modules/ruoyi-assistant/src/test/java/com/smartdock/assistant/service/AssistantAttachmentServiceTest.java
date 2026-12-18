package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantAttachment;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.core.AssistantInstanceContext;
import com.smartdock.assistant.mapper.AssistantAttachmentMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.support.OssTextExtractor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.domain.vo.SysOssVo;
import org.dromara.system.service.ISysOssService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 附件登记：threadId 入口规范化（Q20 附件登记缺陷 L2）。
 */
@Tag("local")
class AssistantAttachmentServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long OSS_ID = 100L;
    private static final String THREAD = "thread-1";

    private final AssistantAttachmentMapper attachmentMapper = mock(AssistantAttachmentMapper.class);
    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final ISysOssService sysOssService = mock(ISysOssService.class);
    private final OssTextExtractor textExtractor = mock(OssTextExtractor.class);
    private final AssistantInstanceContext instanceContext = mock(AssistantInstanceContext.class);

    private final AssistantAttachmentService service = new AssistantAttachmentService(
        attachmentMapper, conversationMapper, sysOssService, textExtractor, instanceContext);

    private static SysOssVo oss() {
        SysOssVo oss = new SysOssVo();
        oss.setOssId(OSS_ID);
        oss.setOriginalName("说明.txt");
        oss.setFileSuffix("txt");
        oss.setCreateBy(USER);
        return oss;
    }

    private static AssistantConversation conversation(Long userId, String threadId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(21L);
        c.setTenantId(TENANT);
        c.setUserId(userId);
        c.setThreadId(threadId);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        return c;
    }

    private void parseNeverStarts() {
        when(instanceContext.current()).thenReturn("inst-1");
        when(attachmentMapper.claimForParse(any(), anyString())).thenReturn(0);
    }

    @Test
    void 带前后空白threadId正常登记_草稿与附件均按去空白值落库且不孤儿() {
        when(conversationMapper.selectByThread(TENANT, THREAD))
            .thenReturn(null, conversation(USER, THREAD));
        when(conversationMapper.selectByThread(TENANT, "  " + THREAD + "  ")).thenReturn(null);
        when(sysOssService.getById(OSS_ID)).thenReturn(oss());
        when(attachmentMapper.listByThread(TENANT, THREAD, USER)).thenReturn(List.of());
        when(attachmentMapper.selectByOssAny(anyString(), anyString(), any())).thenReturn(null);
        parseNeverStarts();

        AssistantAttachment out = service.register(TENANT, USER, "  " + THREAD + "  ", OSS_ID);

        assertThat(out.getThreadId()).isEqualTo(THREAD);
        ArgumentCaptor<AssistantConversation> draftCap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(conversationMapper).insertDraftIgnore(draftCap.capture());
        assertThat(draftCap.getValue().getThreadId()).isEqualTo(THREAD);
        verify(conversationMapper, times(2)).selectByThread(TENANT, THREAD);
        verify(conversationMapper, never()).selectByThread(TENANT, "  " + THREAD + "  ");
        ArgumentCaptor<AssistantAttachment> rowCap = ArgumentCaptor.forClass(AssistantAttachment.class);
        verify(attachmentMapper).insert(rowCap.capture());
        assertThat(rowCap.getValue().getThreadId()).isEqualTo(THREAD);
        verify(attachmentMapper).selectByOssAny(TENANT, THREAD, OSS_ID);
        verify(attachmentMapper).listByThread(TENANT, THREAD, USER);
    }

    @Test
    void 带空白threadId幂等查询与后续列表一致() {
        AssistantAttachment existing = new AssistantAttachment();
        existing.setId(31L);
        existing.setTenantId(TENANT);
        existing.setThreadId(THREAD);
        existing.setUserId(USER);
        existing.setOssId(OSS_ID);
        existing.setDelFlag("0");
        when(attachmentMapper.selectByOssAny(TENANT, THREAD, OSS_ID)).thenReturn(existing);

        AssistantAttachment idem = service.register(TENANT, USER, "  " + THREAD + "  ", OSS_ID);
        assertThat(idem).isSameAs(existing);

        when(attachmentMapper.listByThread(TENANT, THREAD, USER)).thenReturn(List.of(existing));
        List<AssistantAttachment> listed = service.listOwned(TENANT, USER, "  " + THREAD + "  ");
        assertThat(listed).containsExactly(existing);
        verify(attachmentMapper, times(1)).listByThread(TENANT, THREAD, USER);
        verify(attachmentMapper, never()).listByThread(TENANT, "  " + THREAD + "  ", USER);
    }

    @Test
    void 并发撞唯一键后回查也按规范化threadId返回赢家() {
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conversation(USER, THREAD));
        when(sysOssService.getById(OSS_ID)).thenReturn(oss());
        when(attachmentMapper.listByThread(TENANT, THREAD, USER)).thenReturn(List.of());
        AssistantAttachment winner = new AssistantAttachment();
        winner.setId(41L);
        winner.setTenantId(TENANT);
        winner.setThreadId(THREAD);
        winner.setUserId(USER);
        winner.setOssId(OSS_ID);
        winner.setDelFlag("0");
        when(attachmentMapper.selectByOssAny(TENANT, THREAD, OSS_ID)).thenReturn(null, winner);
        when(attachmentMapper.insert(any(AssistantAttachment.class))).thenThrow(new DuplicateKeyException("dup"));
        parseNeverStarts();

        AssistantAttachment out = service.register(TENANT, USER, "  " + THREAD + "  ", OSS_ID);
        assertThat(out).isSameAs(winner);
        verify(attachmentMapper, times(2)).selectByOssAny(TENANT, THREAD, OSS_ID);
    }

    @Test
    void 空值threadId登记被拒且不触达任何下游() {
        assertThatThrownBy(() -> service.register(TENANT, USER, "   ", OSS_ID))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> service.register(TENANT, USER, null, OSS_ID))
            .isInstanceOf(ServiceException.class);
        verifyNoInteractions(attachmentMapper, conversationMapper, sysOssService);
    }
}
