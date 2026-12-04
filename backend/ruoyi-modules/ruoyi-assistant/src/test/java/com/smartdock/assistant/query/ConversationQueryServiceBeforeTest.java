package com.smartdock.assistant.query;

import com.smartdock.assistant.domain.gateway.RunStatusGateway;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.mapper.AssistantCompactionMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * G11（2026-12-01 查漏板）：{@link ConversationQueryService#listMessagesBefore} 的两条硬口径。
 *
 * <p>2026-12-02 多审（glm54 P2）：翻页是这批唯一的新后端读路径，此前零测试覆盖。
 * 它守着两个错不起的地方：
 * <ol>
 *   <li>归属校验必须与其它读路径同口径——不是本人会话一律 403，物理上不提供「翻别家消息」的入口；</li>
 *   <li>SQL 按 id 倒序取最近的一页，返回给前端必须是时间正序（与 listMessages/listMessagesTail
 *       一致）——顺序反了会让前端把整段历史倒着重放。</li>
 * </ol>
 */
@Tag("local")
class ConversationQueryServiceBeforeTest {

    private static final String TENANT = "000000";
    private static final long USER = 1L;
    private static final long CONV = 77L;
    private static final long BEFORE_ID = 9000000000000000151L;

    private final AssistantConversationMapper conversationMapper = mock(AssistantConversationMapper.class);
    private final AssistantMessageMapper messageMapper = mock(AssistantMessageMapper.class);
    private final ConversationQueryService svc = new ConversationQueryService(
        conversationMapper, messageMapper,
        mock(AssistantCompactionMapper.class), mock(RunStatusGateway.class));

    private static AssistantConversation owned() {
        AssistantConversation c = new AssistantConversation();
        c.setId(CONV);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        return c;
    }

    private static AssistantMessage msg(long id) {
        AssistantMessage m = new AssistantMessage();
        m.setId(id);
        return m;
    }

    @Test
    void 非本人会话一律403_不给翻别家消息的入口() {
        when(conversationMapper.selectOwned(TENANT, CONV, USER)).thenReturn(null);
        ServiceException e = assertThrows(ServiceException.class,
            () -> svc.listMessagesBefore(TENANT, USER, CONV, 100, BEFORE_ID));
        assertEquals(403, e.getCode(), "越权必须报 403，不能退化成 500 或空列表");
        verify(messageMapper, org.mockito.Mockito.never())
            .selectBeforeOwned(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void 倒序取回后反转成时间正序_且游标与条数原样下传() {
        when(conversationMapper.selectOwned(TENANT, CONV, USER)).thenReturn(owned());
        // SQL 口径：id < beforeId 取最近 N 条=倒序
        List<AssistantMessage> desc = new ArrayList<>(List.of(msg(30L), msg(20L), msg(10L)));
        when(messageMapper.selectBeforeOwned(TENANT, CONV, USER, BEFORE_ID, 3)).thenReturn(desc);

        List<AssistantMessage> rows = svc.listMessagesBefore(TENANT, USER, CONV, 3, BEFORE_ID);

        assertEquals(List.of(10L, 20L, 30L),
            rows.stream().map(AssistantMessage::getId).toList(),
            "返回必须时间正序（倒序会让前端整段历史倒着重放）");
        verify(messageMapper).selectBeforeOwned(TENANT, CONV, USER, BEFORE_ID, 3);
    }

    @Test
    void 翻到最早时返回空列表而不是抛错() {
        when(conversationMapper.selectOwned(TENANT, CONV, USER)).thenReturn(owned());
        when(messageMapper.selectBeforeOwned(TENANT, CONV, USER, BEFORE_ID, 100)).thenReturn(List.of());
        assertEquals(List.of(), svc.listMessagesBefore(TENANT, USER, CONV, 100, BEFORE_ID));
    }
}
