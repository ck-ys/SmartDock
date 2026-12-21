package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.engine.core.AssistantMemoryTurnLedger;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 清单常驻（P2，2026-12-20）：{@link AssistantMemoryService#catalog} 的拼装、预算、
 * 缓存与失效口径。纯内存单测（mapper 全 mock），不连库不起 Spring。
 */
@Tag("local")
class AssistantMemoryCatalogTest {

    private static final String TENANT = "000000";
    private static final Long USER_ID = 1L;

    private static AssistantMemoryService svc(AssistantMemoryMapper mapper) {
        return new AssistantMemoryService(mapper, mock(AssistantMemoryPrefMapper.class),
            new AssistantPiiFilter(null), null);
    }

    private static AssistantMemory row(long id, String title, String summary, String content) {
        AssistantMemory m = new AssistantMemory();
        m.setId(id);
        m.setTenantId(TENANT);
        m.setUserId(USER_ID);
        m.setTitle(title);
        m.setSummary(summary);
        m.setContent(content);
        m.setStatus(AssistantMemoryFacts.ST_ACTIVE);
        return m;
    }

    private static List<AssistantMemory> fiveRows() {
        List<AssistantMemory> rows = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            long id = 7202612200000000000L + i;
            rows.add(row(id, "标题" + i, "摘要" + i, "正文" + i));
        }
        return rows;
    }

    private static List<AssistantMemory> fiftyRows() {
        List<AssistantMemory> rows = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            long id = 7202612200000000000L + i;
            rows.add(row(id, "标题" + "长".repeat(8) + i,
                "摘要" + "长".repeat(30) + i, "正文" + i));
        }
        return rows;
    }

    private static PlatformTransactionManager testTxManager() {
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        Mockito.when(tm.getTransaction(any(TransactionDefinition.class)))
            .thenReturn(new SimpleTransactionStatus());
        return tm;
    }

    @Test
    void catalogForFiveMemoriesListsAllWithHeaderAndCaches() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.listByUserStatus(TENANT, USER_ID, AssistantMemoryFacts.ST_ACTIVE))
            .thenReturn(fiveRows());
        AssistantMemoryService svc = svc(mapper);

        AssistantMemoryCards.Catalog catalog = svc.catalog(TENANT, USER_ID);
        assertThat(catalog.count()).isEqualTo(5);
        assertThat(catalog.text()).startsWith(AssistantMemoryCards.CATALOG_HEADER);
        for (int i = 1; i <= 5; i++) {
            long id = 7202612200000000000L + i;
            assertThat(catalog.text()).contains("#" + id + " 标题" + i + "｜摘要" + i);
        }
        assertThat(catalog.chars()).isEqualTo(catalog.text().length());
        assertThat(catalog.text().length()).isLessThanOrEqualTo(AssistantMemoryCards.CATALOG_MAX_CHARS);

        AssistantMemoryCards.Catalog again = svc.catalog(TENANT, USER_ID);
        assertThat(again.count()).isEqualTo(5);
        verify(mapper, times(1)).listByUserStatus(TENANT, USER_ID, AssistantMemoryFacts.ST_ACTIVE);
    }

    @Test
    void catalogForFiftyMemoriesStaysWithinBudgetAndKeepsEveryId() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.listByUserStatus(TENANT, USER_ID, AssistantMemoryFacts.ST_ACTIVE))
            .thenReturn(fiftyRows());
        AssistantMemoryCards.Catalog catalog = svc(mapper).catalog(TENANT, USER_ID);

        assertThat(catalog.count()).isEqualTo(50);
        assertThat(catalog.text().length()).isLessThanOrEqualTo(AssistantMemoryCards.CATALOG_MAX_CHARS);
        assertThat(catalog.chars()).isEqualTo(catalog.text().length());
        for (int i = 1; i <= 50; i++) {
            long id = 7202612200000000000L + i;
            assertThat(catalog.text()).contains("#" + id + " ");
        }
        assertThat(catalog.text().split("\n", -1)).hasSize(51);
    }

    @Test
    void longTitleAndSummaryTruncateSummaryFirstThenTitleButNeverId() {
        long special = 7202612200000000001L;
        List<AssistantMemoryCards.CatalogEntry> entries = new ArrayList<>();
        entries.add(new AssistantMemoryCards.CatalogEntry(special, "标".repeat(40), "摘".repeat(80)));
        for (int i = 1; i < 50; i++) {
            entries.add(new AssistantMemoryCards.CatalogEntry(7202612200000001000L + i, "标题" + i, "摘要" + i));
        }
        AssistantMemoryCards.Catalog catalog = AssistantMemoryCards.buildCatalog(entries);
        String line = catalog.text().lines()
            .filter(l -> l.startsWith("#" + special + " ")).findFirst().orElseThrow();
        // 预算被 50 条摊薄后：摘要先被整段截掉，再截标题；编号 19 位完整保留
        assertThat(line).startsWith("#" + special + " ");
        assertThat(line).doesNotContain("摘").doesNotContain("｜");
        String titlePart = line.substring(("#" + special + " ").length());
        assertThat(titlePart.length()).isGreaterThan(0).isLessThan(40);
        assertThat(line).matches("#\\d{19} .*");
    }

    @Test
    void shortTitleStaysWholeWhileLongSummaryIsTruncated() {
        long special = 7202612200000000002L;
        List<AssistantMemoryCards.CatalogEntry> entries = new ArrayList<>();
        entries.add(new AssistantMemoryCards.CatalogEntry(special, "短标题", "摘".repeat(80)));
        for (int i = 1; i < 50; i++) {
            entries.add(new AssistantMemoryCards.CatalogEntry(7202612200000001000L + i, "标题" + i, "摘要" + i));
        }
        AssistantMemoryCards.Catalog catalog = AssistantMemoryCards.buildCatalog(entries);
        String line = catalog.text().lines()
            .filter(l -> l.startsWith("#" + special + " ")).findFirst().orElseThrow();
        assertThat(line).startsWith("#" + special + " 短标题｜");
        String summaryPart = line.substring(line.indexOf('｜') + 1);
        assertThat(summaryPart.length()).isGreaterThan(0).isLessThan(80);
    }

    @Test
    void overflowEntriesAreDroppedFromEndWithOmittedNote() {
        List<AssistantMemoryCards.CatalogEntry> entries = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            entries.add(new AssistantMemoryCards.CatalogEntry(7202612200000000000L + i,
                "标题" + i, "这是一条比较长的摘要用于撑满三百字的行预算" + i));
        }
        AssistantMemoryCards.Catalog catalog = AssistantMemoryCards.buildCatalog(entries);
        assertThat(catalog.count()).isGreaterThan(0).isLessThan(200);
        assertThat(catalog.text().length()).isLessThanOrEqualTo(AssistantMemoryCards.CATALOG_MAX_CHARS);
        int omitted = 200 - catalog.count();
        assertThat(catalog.text()).endsWith("（还有 " + omitted + " 条未列出，记忆较多时系统会自动整理）");
        // 从后往前略去：最早的一条在，最末的一条不在
        assertThat(catalog.text()).contains("#7202612200000000001 ");
        assertThat(catalog.text()).doesNotContain("#7202612200000000200 ");
    }

    @Test
    void deletedMemoryDisappearsOnNextCatalogCall() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        List<AssistantMemory> rows = new ArrayList<>(List.of(row(11L, "称呼", "叫我小林", "称呼我为小林")));
        when(mapper.listByUserStatus(TENANT, USER_ID, AssistantMemoryFacts.ST_ACTIVE)).thenReturn(rows);
        when(mapper.deleteOwn(TENANT, USER_ID, 11L)).thenReturn(1);
        AssistantMemoryService svc = svc(mapper);

        assertThat(svc.catalog(TENANT, USER_ID).count()).isEqualTo(1);
        rows.clear();
        assertThat(svc.remove(TENANT, USER_ID, 11L)).isTrue();
        AssistantMemoryCards.Catalog after = svc.catalog(TENANT, USER_ID);
        assertThat(after.count()).isZero();
        assertThat(after.text()).isEmpty();
        verify(mapper, times(2)).listByUserStatus(TENANT, USER_ID, AssistantMemoryFacts.ST_ACTIVE);
    }

    @Test
    void saveThroughTurnServiceInvalidatesCatalogCacheImmediately() {
        AssistantMemoryMapper mapper = mock(AssistantMemoryMapper.class);
        when(mapper.countByContent(anyString(), anyLong(), anyString())).thenReturn(0);
        when(mapper.countByUser(anyString(), anyLong())).thenReturn(0);
        List<AssistantMemory> rows = new ArrayList<>();
        when(mapper.listByUserStatus(anyString(), anyLong(), anyString())).thenReturn(rows);
        List<AssistantMemory> stored = new ArrayList<>();
        when(mapper.insert(any(AssistantMemory.class))).thenAnswer(inv -> {
            stored.add(inv.getArgument(0));
            return 1;
        });
        AssistantMemoryService svc = svc(mapper);
        AssistantMemoryTurnService turn = new AssistantMemoryTurnService(mapper,
            mock(AssistantConversationMapper.class), new AssistantPiiFilter(null),
            new AssistantMemoryTurnLedger(), svc, testTxManager());

        assertThat(svc.catalog(TENANT, USER_ID).count()).isZero();
        assertThat(svc.cacheSize()).isPositive();
        assertThat(turn.save(TENANT, USER_ID, "称呼我为小林")).startsWith("已记住");
        assertThat(svc.cacheSize()).isZero();
        rows.add(stored.get(0));
        AssistantMemoryCards.Catalog after = svc.catalog(TENANT, USER_ID);
        assertThat(after.count()).isEqualTo(1);
        assertThat(after.text()).contains("称呼我为小林");
    }
}
