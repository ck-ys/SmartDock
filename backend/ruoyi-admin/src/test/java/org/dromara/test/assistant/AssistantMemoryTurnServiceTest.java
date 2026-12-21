package org.dromara.test.assistant;

import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.engine.core.AssistantMemoryTurnLedger;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.service.AssistantMemoryService;
import com.smartdock.assistant.service.AssistantMemoryTurnService;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 回合账本来源口径（收口回修 P2-4）：自动记后台保存（source=AUTO）不得写回合账本，
 * 显式 AI 保存仍照常记「记忆已更新」小卡。
 */
@Tag("local")
class AssistantMemoryTurnServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th1";
    private static final String NEW_CONTENT = "以后叫我老周";
    private static final String OLD_CONTENT = "以后叫我老王";

    private final AssistantMemoryMapper memoryMapper = mock(AssistantMemoryMapper.class);
    private final AssistantMemoryService memoryService = mock(AssistantMemoryService.class);
    private final AssistantMemoryTurnLedger ledger = new AssistantMemoryTurnLedger();
    private AssistantMemoryTurnService service;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any(TransactionDefinition.class)))
            .thenReturn(new SimpleTransactionStatus());
        AssistantPiiFilter pii = mock(AssistantPiiFilter.class);
        when(pii.mask(anyString(), anyString())).thenAnswer(inv -> inv.getArgument(0, String.class));
        when(memoryService.isUserEnabled(TENANT, USER)).thenReturn(true);
        when(memoryMapper.countByContent(eq(TENANT), eq(USER), anyString())).thenReturn(0);
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(1);
        when(memoryMapper.listActiveByIds(anyString(), anyLong(), anyList())).thenReturn(List.of());

        AssistantMemory old = new AssistantMemory();
        old.setId(800L);
        old.setTenantId(TENANT);
        old.setUserId(USER);
        old.setContent(OLD_CONTENT);
        old.setTopicKey(AssistantMemoryFacts.topicKeyOf(OLD_CONTENT));
        old.setStatus(AssistantMemoryFacts.ST_ACTIVE);
        when(memoryMapper.listActiveByTopic(TENANT, USER, old.getTopicKey())).thenReturn(List.of(old));
        when(memoryMapper.supersedeOwn(eq(TENANT), eq(USER), eq(800L), anyLong(), any(Date.class)))
            .thenReturn(1);
        when(memoryMapper.insert(any(AssistantMemory.class))).thenReturn(1);

        service = new AssistantMemoryTurnService(memoryMapper, mock(AssistantConversationMapper.class),
            pii, ledger, memoryService, tm);
    }

    private static AssistantMemoryCards.Card card(String content) {
        return new AssistantMemoryCards.Card(content, "称呼", null, null, null, List.of());
    }

    @Test
    void autoSaveDoesNotRecordTurnLedgerSuperseded() {
        AssistantMemoryTurnService.SaveOutcome out = service.saveStructured(TENANT, USER,
            card(NEW_CONTENT), THREAD, AssistantMemoryCards.SOURCE_AUTO);
        assertThat(out.memoryId()).isNotNull();
        assertThat(ledger.take(THREAD)).isNull();
    }

    @Test
    void explicitAiSaveStillRecordsTurnLedgerSuperseded() {
        AssistantMemoryTurnService.SaveOutcome out = service.saveStructured(TENANT, USER,
            card(NEW_CONTENT), THREAD, AssistantMemoryCards.SOURCE_AI);
        assertThat(out.memoryId()).isNotNull();
        AssistantMemoryTurnLedger.TurnMemory memory = ledger.take(THREAD);
        assertThat(memory).isNotNull();
        assertThat(memory.superseded())
            .extracting(AssistantMemoryTurnLedger.Superseded::from)
            .containsExactly(OLD_CONTENT);
    }
}
