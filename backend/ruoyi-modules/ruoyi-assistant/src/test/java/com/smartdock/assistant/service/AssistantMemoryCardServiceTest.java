package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.AssistantMemoryEditBo;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryPref;
import com.smartdock.assistant.domain.vo.AssistantMemoryOverviewVo;
import com.smartdock.assistant.engine.core.AssistantMemoryTurnLedger;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 结构化记忆卡的服务层行为（P0-2）：编辑「不传=不动 / 空串=清空」、自动标题跟着正文走、
 * 关联编号只留本人且排除自己、编辑后来源标 MANUAL；保存口结构化字段落库与关联过滤；
 * 概览接口的数据口径。全部用假表访问层，不起 Spring。
 */
@Tag("local")
class AssistantMemoryCardServiceTest {

    private static final String TENANT = "t1";
    private static final String OTHER_TENANT = "t2";
    private static final Long USER = 7L;
    private static final Long OTHER_USER = 8L;

    private final AssistantMemoryMapper memoryMapper = mock(AssistantMemoryMapper.class);
    private final AssistantMemoryPrefMapper prefMapper = mock(AssistantMemoryPrefMapper.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final AssistantMemoryService service = new AssistantMemoryService(
        memoryMapper, prefMapper, fakePii(), configService);

    private static AssistantPiiFilter fakePii() {
        AssistantPiiFilter f = mock(AssistantPiiFilter.class);
        when(f.mask(anyString(), anyString())).thenAnswer(
            inv -> String.valueOf(inv.getArgument(0, String.class)).replaceAll("1\\d{10}", "1****"));
        return f;
    }

    private static AssistantMemory row(long id, String content) {
        AssistantMemory r = new AssistantMemory();
        r.setId(id);
        r.setTenantId(TENANT);
        r.setUserId(USER);
        r.setContent(content);
        r.setSource(AssistantMemoryCards.SOURCE_AI);
        r.setStatus(AssistantMemoryFacts.ST_ACTIVE);
        return r;
    }

    private static AssistantMemoryEditBo editBo(String content) {
        AssistantMemoryEditBo bo = new AssistantMemoryEditBo();
        bo.setContent(content);
        return bo;
    }

    private void stubUpdateReturns(int rows, AssistantMemory row) {
        when(memoryMapper.selectById(row.getId())).thenReturn(row);
        when(memoryMapper.updateOwnCard(any(), any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(), any())).thenReturn(rows);
    }

    // ---------- 编辑：不传=不动 / 空串=清空 ----------

    @Test
    void editKeepsStructuredFieldsWhenNotPassed() {
        AssistantMemory row = row(10L, "旧正文");
        row.setTitle("旧标题");
        row.setSummary("旧摘要");
        row.setWhy("旧原因");
        row.setAppliesWhen("旧时机");
        row.setRelatedIds("[11]");
        row.setSource(AssistantMemoryCards.SOURCE_MANUAL);
        stubUpdateReturns(1, row);
        when(memoryMapper.countByContent(TENANT, USER, "新正文")).thenReturn(0);

        AssistantMemoryEditBo bo = editBo("新正文");
        assertThat(service.edit(TENANT, USER, 10L, bo)).isTrue();

        verify(memoryMapper).updateOwnCard(
            eq(TENANT), eq(USER), eq(10L), eq("新正文"),
            eq(AssistantMemoryFacts.detectType("新正文")), isNull(),
            eq("旧标题"), eq("旧摘要"), eq("旧原因"), eq("旧时机"), eq("[11]"),
            eq("MANUAL"), any(Date.class));
        verify(memoryMapper, never()).listActiveByIds(any(), any(), anyList());
    }

    @Test
    void editClearsFieldsWhenEmptyStringsPassed() {
        AssistantMemory row = row(10L, "旧正文");
        row.setTitle("旧标题");
        row.setSummary("旧摘要");
        row.setWhy("旧原因");
        row.setAppliesWhen("旧时机");
        row.setRelatedIds("[11]");
        row.setSource(AssistantMemoryCards.SOURCE_MANUAL);
        stubUpdateReturns(1, row);

        AssistantMemoryEditBo bo = editBo("旧正文");
        bo.setTitle("  ");
        bo.setSummary("");
        bo.setWhy("");
        bo.setAppliesWhen("\t");
        bo.setRelatedIds(List.of());
        assertThat(service.edit(TENANT, USER, 10L, bo)).isTrue();

        verify(memoryMapper).updateOwnCard(
            eq(TENANT), eq(USER), eq(10L), eq("旧正文"),
            eq(AssistantMemoryFacts.detectType("旧正文")), isNull(),
            isNull(), isNull(), isNull(), isNull(), isNull(),
            eq("MANUAL"), any(Date.class));
        // 正文没变不应进重复校验
        verify(memoryMapper, never()).countByContent(any(), any(), any());
        verify(memoryMapper, never()).listActiveByIds(any(), any(), anyList());
    }

    @Test
    void editMasksAndTruncatesPassedStructuredFields() {
        AssistantMemory row = row(10L, "旧正文");
        stubUpdateReturns(1, row);
        when(memoryMapper.countByContent(TENANT, USER, "新正文")).thenReturn(0);

        AssistantMemoryEditBo bo = editBo("新正文");
        bo.setTitle("标".repeat(45));
        bo.setSummary("联系 13800138000");
        bo.setWhy("因".repeat(305));
        bo.setAppliesWhen("用".repeat(305));
        assertThat(service.edit(TENANT, USER, 10L, bo)).isTrue();

        verify(memoryMapper).updateOwnCard(
            eq(TENANT), eq(USER), eq(10L), eq("新正文"),
            eq(AssistantMemoryFacts.detectType("新正文")), isNull(),
            eq("标".repeat(40)), eq("联系 1****"), eq("因".repeat(300)), eq("用".repeat(300)),
            isNull(), eq("MANUAL"), any(Date.class));
    }

    @Test
    void editAutoGeneratedTitleFollowsContent() {
        String oldContent = "这是一段非常非常长的旧正文内容超过二十个字符用来测试自动标题";
        String oldTitle = AssistantMemoryCards.titleFallback(oldContent);
        AssistantMemory row = row(10L, oldContent);
        row.setTitle(oldTitle);
        stubUpdateReturns(1, row);
        when(memoryMapper.countByContent(TENANT, USER, "新的正文")).thenReturn(0);

        AssistantMemoryEditBo bo = editBo("新的正文");
        assertThat(service.edit(TENANT, USER, 10L, bo)).isTrue();

        verify(memoryMapper).updateOwnCard(
            eq(TENANT), eq(USER), eq(10L), eq("新的正文"),
            eq(AssistantMemoryFacts.detectType("新的正文")), isNull(),
            eq("新的正文"), isNull(), isNull(), isNull(), isNull(),
            eq("MANUAL"), any(Date.class));
    }

    @Test
    void editManualTitleDoesNotFollowContent() {
        String oldContent = "这是一段非常非常长的旧正文内容超过二十个字符用来测试自动标题";
        AssistantMemory row = row(10L, oldContent);
        row.setTitle("用户自己填的标题");
        stubUpdateReturns(1, row);
        when(memoryMapper.countByContent(TENANT, USER, "新的正文")).thenReturn(0);

        AssistantMemoryEditBo bo = editBo("新的正文");
        assertThat(service.edit(TENANT, USER, 10L, bo)).isTrue();

        verify(memoryMapper).updateOwnCard(
            eq(TENANT), eq(USER), eq(10L), eq("新的正文"),
            eq(AssistantMemoryFacts.detectType("新的正文")), isNull(),
            eq("用户自己填的标题"), isNull(), isNull(), isNull(), isNull(),
            eq("MANUAL"), any(Date.class));
    }

    @Test
    void editRelatedIdsKeepsOnlyOwnActiveAndExcludesSelf() {
        AssistantMemory row = row(10L, "正文");
        stubUpdateReturns(1, row);
        when(memoryMapper.listActiveByIds(TENANT, USER, List.of(11L, 12L, 10L, 13L)))
            .thenReturn(List.of(rowWithId(10L), rowWithId(11L), rowWithId(13L)));

        AssistantMemoryEditBo bo = editBo("正文");
        bo.setRelatedIds(Arrays.asList("11", "12", "10", "x", "11", "13"));
        assertThat(service.edit(TENANT, USER, 10L, bo)).isTrue();

        // 先去重丢非数字 → [11,12,10,13]；库里查到 10/11/13 → 排除自己 10、丢掉 12 → [11,13]
        verify(memoryMapper).listActiveByIds(TENANT, USER, List.of(11L, 12L, 10L, 13L));
        verify(memoryMapper).updateOwnCard(
            eq(TENANT), eq(USER), eq(10L), eq("正文"),
            eq(AssistantMemoryFacts.detectType("正文")), isNull(),
            isNull(), isNull(), isNull(), isNull(), eq("[11,13]"),
            eq("MANUAL"), any(Date.class));
    }

    @Test
    void editRelatedIdsTurnsNullWhenNothingOwned() {
        AssistantMemory row = row(10L, "正文");
        row.setRelatedIds("[12]");
        stubUpdateReturns(1, row);
        when(memoryMapper.listActiveByIds(TENANT, USER, List.of(12L)))
            .thenReturn(List.of());

        AssistantMemoryEditBo bo = editBo("正文");
        bo.setRelatedIds(Arrays.asList("12", "abc"));
        assertThat(service.edit(TENANT, USER, 10L, bo)).isTrue();

        verify(memoryMapper).updateOwnCard(
            eq(TENANT), eq(USER), eq(10L), eq("正文"),
            eq(AssistantMemoryFacts.detectType("正文")), isNull(),
            isNull(), isNull(), isNull(), isNull(), isNull(),
            eq("MANUAL"), any(Date.class));
    }

    @Test
    void editMarksSourceManualOnlyWhenItWasAiOrAuto() {
        String[] sources = {"AI", "AUTO", "MANUAL", "USER"};
        String[] expected = {"MANUAL", "MANUAL", "MANUAL", "USER"};
        for (int i = 0; i < sources.length; i++) {
            AssistantMemory row = row(20L + i, "正文");
            row.setTitle("旧标题");
            row.setSource(sources[i]);
            when(memoryMapper.selectById(20L + i)).thenReturn(row);
        }
        when(memoryMapper.updateOwnCard(any(), any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(), any())).thenReturn(1);

        for (int i = 0; i < sources.length; i++) {
            AssistantMemoryEditBo bo = editBo("正文");
            bo.setTitle("");
            assertThat(service.edit(TENANT, USER, 20L + i, bo)).isTrue();
        }

        ArgumentCaptor<String> sourceCaptor = ArgumentCaptor.forClass(String.class);
        verify(memoryMapper, org.mockito.Mockito.times(4)).updateOwnCard(
            any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
            sourceCaptor.capture(), any());
        assertThat(sourceCaptor.getAllValues()).containsExactly(expected);
    }

    @Test
    void editRejectsBlankContentWithoutTouchingMapper() {
        AssistantMemoryEditBo bo = editBo("   ");
        assertThat(service.edit(TENANT, USER, 10L, bo)).isFalse();
        verifyNoInteractions(memoryMapper);
    }

    @Test
    void editRejectsForeignRowOrDuplicateContent() {
        // 别人的条：不改
        AssistantMemory foreign = row(10L, "旧正文");
        foreign.setUserId(OTHER_USER);
        when(memoryMapper.selectById(10L)).thenReturn(foreign);
        assertThat(service.edit(TENANT, USER, 10L, editBo("新正文"))).isFalse();
        verify(memoryMapper, never()).updateOwnCard(any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(), any(), any(), any());

        // 跨租户条：不改
        AssistantMemory otherTenant = row(11L, "旧正文");
        otherTenant.setTenantId(OTHER_TENANT);
        when(memoryMapper.selectById(11L)).thenReturn(otherTenant);
        assertThat(service.edit(TENANT, USER, 11L, editBo("新正文"))).isFalse();

        // 内容重复：不改
        AssistantMemory own = row(12L, "旧正文");
        when(memoryMapper.selectById(12L)).thenReturn(own);
        when(memoryMapper.countByContent(TENANT, USER, "新正文")).thenReturn(1);
        assertThat(service.edit(TENANT, USER, 12L, editBo("新正文"))).isFalse();
        verify(memoryMapper, never()).updateOwnCard(any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void editTopicConflictReturnsFalseNot500() {
        AssistantMemory row = row(10L, "旧正文");
        when(memoryMapper.selectById(10L)).thenReturn(row);
        when(memoryMapper.countByContent(TENANT, USER, "新正文")).thenReturn(0);
        when(memoryMapper.updateOwnCard(any(), any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(), any())).thenThrow(new DuplicateKeyException("uk_asst_memory_active_topic"));

        assertThat(service.edit(TENANT, USER, 10L, editBo("新正文"))).isFalse();
    }

    @Test
    void editInvalidatesDigestCache() {
        AssistantMemory row = row(10L, "旧正文");
        when(memoryMapper.listByUserStatus(TENANT, USER, AssistantMemoryFacts.ST_ACTIVE))
            .thenReturn(List.of(row));
        when(prefMapper.selectOwn(TENANT, USER)).thenReturn(null);
        assertThat(service.digest(TENANT, USER, null)).isNotNull();
        assertThat(service.cacheSize()).isPositive();

        stubUpdateReturns(1, row);
        when(memoryMapper.countByContent(TENANT, USER, "新正文")).thenReturn(0);
        assertThat(service.edit(TENANT, USER, 10L, editBo("新正文"))).isTrue();
        assertThat(service.cacheSize()).isZero();
    }

    private static AssistantMemory rowWithId(long id) {
        AssistantMemory r = new AssistantMemory();
        r.setId(id);
        return r;
    }

    // ---------- 概览 ----------

    private static AssistantConfigService.EffectiveConfig cfg(String memoryEnabled) {
        return new AssistantConfigService.EffectiveConfig(true, true, 50, BigDecimal.ZERO,
            memoryEnabled, 60000, 20, "0", "小助手", Map.of(), null, Map.of());
    }

    private static AssistantMemoryPref pref(String enabled) {
        AssistantMemoryPref p = new AssistantMemoryPref();
        p.setTenantId(TENANT);
        p.setUserId(USER);
        p.setEnabled(enabled);
        return p;
    }

    @Test
    void overviewComputesCatalogAndLeavesFutureFieldsEmpty() {
        when(configService.effective(TENANT)).thenReturn(cfg("1"));
        when(prefMapper.selectOwn(TENANT, USER)).thenReturn(pref("1"));
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(3);

        AssistantMemory newer = row(30L, "正文三十");
        newer.setTitle("标题三十");
        newer.setSummary("摘要三十");
        AssistantMemory older = row(20L, "正文二十");
        older.setTitle("标题二十");
        AssistantMemory noTitle = row(10L, "没有标题的旧条");
        noTitle.setSummary("只有摘要");
        when(memoryMapper.listByUserStatus(TENANT, USER, AssistantMemoryFacts.ST_ACTIVE))
            .thenReturn(List.of(newer, older, noTitle));

        AssistantMemoryOverviewVo vo = service.overview(TENANT, USER);

        assertThat(vo.getTenantEnabled()).isTrue();
        assertThat(vo.getUserEnabled()).isTrue();
        assertThat(vo.getActiveCount()).isEqualTo(3);
        assertThat(vo.getMaxCount()).isEqualTo(50);
        // 概览的清单规模与实际注入清单同一算法/同一结果：三行都放得下，chars 含开头说明与换行
        AssistantMemoryCards.Catalog catalog = service.catalog(TENANT, USER);
        assertThat(vo.getCatalogCount()).isEqualTo(catalog.count()).isEqualTo(3);
        assertThat(vo.getCatalogChars()).isEqualTo(catalog.chars());
        assertThat(vo.getTenantAutoEnabled()).isNull();
        assertThat(vo.getAutoCallsToday()).isNull();
        assertThat(vo.getAutoCallLimit()).isNull();
        assertThat(vo.getRecentAuto()).isNotNull().isEmpty();
        assertThat(vo.getConsolidation()).isNotNull();
        assertThat(vo.getConsolidation().getLastAt()).isNull();
        assertThat(vo.getConsolidation().getPendingPreviewCount()).isZero();
        verify(configService).effective(TENANT);
    }

    @Test
    void overviewReflectsDisabledTenantAndUserSwitches() {
        when(configService.effective(TENANT)).thenReturn(cfg("0"));
        when(prefMapper.selectOwn(TENANT, USER)).thenReturn(pref("0"));
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(0);
        when(memoryMapper.listByUserStatus(TENANT, USER, AssistantMemoryFacts.ST_ACTIVE))
            .thenReturn(List.of());

        AssistantMemoryOverviewVo vo = service.overview(TENANT, USER);

        assertThat(vo.getTenantEnabled()).isFalse();
        assertThat(vo.getUserEnabled()).isFalse();
        assertThat(vo.getActiveCount()).isZero();
        assertThat(vo.getMaxCount()).isEqualTo(50);
        assertThat(vo.getCatalogCount()).isZero();
        assertThat(vo.getCatalogChars()).isZero();
        assertThat(vo.getRecentAuto()).isEmpty();
    }

    @Test
    void overviewCatalogCountAndCharsMatchActualInjectedCatalogForManyLongMemories() {
        when(configService.effective(TENANT)).thenReturn(cfg("1"));
        when(prefMapper.selectOwn(TENANT, USER)).thenReturn(pref("1"));
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(50);
        List<AssistantMemory> rows = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            AssistantMemory m = row(7202612200000000000L + i, "正文" + i);
            m.setTitle("标题" + "长".repeat(18));
            m.setSummary("摘要" + "长".repeat(58));
            rows.add(m);
        }
        when(memoryMapper.listByUserStatus(TENANT, USER, AssistantMemoryFacts.ST_ACTIVE))
            .thenReturn(rows);
        AssistantMemoryService svc = new AssistantMemoryService(
            memoryMapper, prefMapper, fakePii(), configService);

        AssistantMemoryOverviewVo vo = svc.overview(TENANT, USER);
        AssistantMemoryCards.Catalog catalog = svc.catalog(TENANT, USER);

        assertThat(catalog.count()).isEqualTo(50);
        assertThat(vo.getCatalogCount()).isEqualTo(catalog.count());
        assertThat(vo.getCatalogChars()).isEqualTo(catalog.chars());
    }

    // ---------- 读路径：个人开关 ----------

    @Test
    void readCardsReturnsEmptyAndSkipsUsageTouchWhenUserSwitchOff() {
        when(prefMapper.selectOwn(TENANT, USER)).thenReturn(pref("0"));

        assertThat(service.readCards(TENANT, USER, List.of(10L))).isEmpty();

        verify(memoryMapper, never()).listActiveByIds(any(), any(), anyList());
        verify(memoryMapper, never()).touchUsed(any(), any(), anyList(), any());
    }

    @Test
    void readCardsReturnsOwnCardsAndTouchesUsageWhenUserSwitchOn() {
        when(prefMapper.selectOwn(TENANT, USER)).thenReturn(pref("1"));
        AssistantMemory row = row(10L, "正文");
        when(memoryMapper.listActiveByIds(TENANT, USER, List.of(10L))).thenReturn(List.of(row));

        assertThat(service.readCards(TENANT, USER, List.of(10L))).containsExactly(row);

        verify(memoryMapper).touchUsed(eq(TENANT), eq(USER), eq(List.of(10L)), any(Date.class));
    }

    // ---------- 保存口 saveStructured ----------

    private AssistantMemoryService enabledMemoryService() {
        AssistantMemoryService mem = mock(AssistantMemoryService.class);
        when(mem.isUserEnabled(TENANT, USER)).thenReturn(true);
        return mem;
    }

    private AssistantMemoryTurnService turnService(AssistantMemoryService mem) {
        PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
        when(tm.getTransaction(any(TransactionDefinition.class)))
            .thenReturn(new SimpleTransactionStatus());
        return new AssistantMemoryTurnService(memoryMapper, mock(AssistantConversationMapper.class),
            fakePii(), new AssistantMemoryTurnLedger(), mem, tm);
    }

    @Test
    void saveStructuredPersistsCleanedCardAndFiltersRelatedIds() {
        AssistantMemoryService mem = enabledMemoryService();
        String content = "项目周报格式固定为三段";
        when(memoryMapper.countByContent(TENANT, USER, content)).thenReturn(0);
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(1);
        when(memoryMapper.listActiveByIds(eq(TENANT), eq(USER), anyList()))
            .thenReturn(List.of(rowWithId(2L), rowWithId(1L)));
        List<AssistantMemory> inserted = new ArrayList<>();
        when(memoryMapper.insert(any(AssistantMemory.class))).thenAnswer(inv -> {
            inserted.add(inv.getArgument(0));
            return 1;
        });

        AssistantMemoryCards.Card card = new AssistantMemoryCards.Card(
            "  " + content + "  ",
            "标题 13800138000",
            "摘".repeat(90),
            "因".repeat(310),
            "用".repeat(310),
            Arrays.asList(2L, 1L, 2L, 999L));

        AssistantMemoryTurnService.SaveOutcome out =
            turnService(mem).saveStructured(TENANT, USER, card, null, AssistantMemoryCards.SOURCE_AUTO);

        assertThat(out.message()).isEqualTo("已记住：" + content);
        assertThat(out.memoryId()).isNotNull();
        verify(memoryMapper).listActiveByIds(TENANT, USER, List.of(2L, 1L, 999L));
        assertThat(inserted).hasSize(1);
        AssistantMemory saved = inserted.get(0);
        assertThat(saved.getTenantId()).isEqualTo(TENANT);
        assertThat(saved.getUserId()).isEqualTo(USER);
        assertThat(saved.getContent()).isEqualTo(content);
        assertThat(saved.getTitle()).isEqualTo("标题 1****");
        assertThat(saved.getSummary()).isEqualTo("摘".repeat(80));
        assertThat(saved.getWhy()).isEqualTo("因".repeat(300));
        assertThat(saved.getAppliesWhen()).isEqualTo("用".repeat(300));
        // 重复的 2 只留一次、不属于本人的 999 被过滤、保留传入顺序
        assertThat(saved.getRelatedIds()).isEqualTo("[2,1]");
        assertThat(saved.getSource()).isEqualTo(AssistantMemoryCards.SOURCE_AUTO);
        assertThat(saved.getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(saved.getMemoryType()).isEqualTo(AssistantMemoryFacts.detectType(content));
        assertThat(saved.getTopicKey()).isEqualTo(AssistantMemoryFacts.topicKeyOf(content));
        assertThat(saved.getCreateBy()).isEqualTo(USER);
        assertThat(saved.getCreateTime()).isNotNull();
        verify(mem).invalidateDigestCache(TENANT, USER);
    }

    @Test
    void saveStructuredStoresNullRelatedWhenNoneOwned() {
        AssistantMemoryService mem = enabledMemoryService();
        String content = "另一条普通正文";
        when(memoryMapper.countByContent(TENANT, USER, content)).thenReturn(0);
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(0);
        when(memoryMapper.listActiveByIds(TENANT, USER, List.of(999L))).thenReturn(List.of());
        ArgumentCaptor<AssistantMemory> captor = ArgumentCaptor.forClass(AssistantMemory.class);
        when(memoryMapper.insert(captor.capture())).thenReturn(1);

        AssistantMemoryCards.Card card = new AssistantMemoryCards.Card(
            content, null, null, null, null, List.of(999L));
        AssistantMemoryTurnService.SaveOutcome out =
            turnService(mem).saveStructured(TENANT, USER, card, null, AssistantMemoryCards.SOURCE_AI);

        assertThat(out.message()).isEqualTo("已记住：" + content);
        assertThat(captor.getValue().getRelatedIds()).isNull();
        // 没给标题 → 正文前 20 字兜底（与迁移回填同一口径），其余结构化字段保持 null
        assertThat(captor.getValue().getTitle()).isEqualTo("另一条普通正文");
        assertThat(captor.getValue().getSummary()).isNull();
        assertThat(captor.getValue().getWhy()).isNull();
        assertThat(captor.getValue().getAppliesWhen()).isNull();
        assertThat(captor.getValue().getSource()).isEqualTo(AssistantMemoryCards.SOURCE_AI);
    }

    @Test
    void saveReturningIdDelegatesAsContentOnlyAiCard() {
        AssistantMemoryService mem = enabledMemoryService();
        String content = "记住我喜欢简洁回复";
        when(memoryMapper.countByContent(TENANT, USER, content)).thenReturn(0);
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(0);
        ArgumentCaptor<AssistantMemory> captor = ArgumentCaptor.forClass(AssistantMemory.class);
        when(memoryMapper.insert(captor.capture())).thenReturn(1);

        AssistantMemoryTurnService.SaveOutcome out = turnService(mem)
            .saveReturningId(TENANT, USER, "  " + content + "  ", null);

        assertThat(out.message()).isEqualTo("已记住：" + content);
        AssistantMemory saved = captor.getValue();
        assertThat(saved.getContent()).isEqualTo(content);
        assertThat(saved.getTitle()).isEqualTo("记住我喜欢简洁回复");
        assertThat(saved.getSummary()).isNull();
        assertThat(saved.getWhy()).isNull();
        assertThat(saved.getAppliesWhen()).isNull();
        assertThat(saved.getRelatedIds()).isNull();
        assertThat(saved.getSource()).isEqualTo(AssistantMemoryCards.SOURCE_AI);
        verify(memoryMapper, never()).listActiveByIds(any(), any(), anyList());
    }

    @Test
    void saveStructuredKeepsGuardMessagesWhenDisabledEmptyDuplicateOrFull() {
        AssistantMemoryService mem = mock(AssistantMemoryService.class);
        AssistantMemoryCards.Card card = new AssistantMemoryCards.Card(
            "一条正文", null, null, null, null, List.of());

        // 空正文：不碰任何表
        AssistantMemoryTurnService.SaveOutcome empty = turnService(mem)
            .saveStructured(TENANT, USER, new AssistantMemoryCards.Card("   ", null, null, null, null, List.of()),
                null, AssistantMemoryCards.SOURCE_AI);
        assertThat(empty.message()).isEqualTo("内容是空的，没有保存");
        assertThat(empty.memoryId()).isNull();
        verifyNoInteractions(memoryMapper);

        // 本人开关关着
        when(mem.isUserEnabled(TENANT, USER)).thenReturn(false);
        AssistantMemoryTurnService.SaveOutcome off = turnService(mem)
            .saveStructured(TENANT, USER, card, null, AssistantMemoryCards.SOURCE_AI);
        assertThat(off.message()).contains("你已关闭长期记忆");
        assertThat(off.memoryId()).isNull();
        verifyNoInteractions(memoryMapper);

        // 重复 / 满 50 条
        when(mem.isUserEnabled(TENANT, USER)).thenReturn(true);
        when(memoryMapper.countByContent(TENANT, USER, "一条正文")).thenReturn(1);
        AssistantMemoryTurnService.SaveOutcome dup = turnService(mem)
            .saveStructured(TENANT, USER, card, null, AssistantMemoryCards.SOURCE_AI);
        assertThat(dup.message()).isEqualTo("这条已经记过了，不重复保存");

        when(memoryMapper.countByContent(TENANT, USER, "一条正文")).thenReturn(0);
        when(memoryMapper.countByUser(TENANT, USER)).thenReturn(AssistantMemoryFacts.MAX_PER_USER);
        AssistantMemoryTurnService.SaveOutcome full = turnService(mem)
            .saveStructured(TENANT, USER, card, null, AssistantMemoryCards.SOURCE_AI);
        assertThat(full.message()).contains("记忆最多存 50 条");
        verify(memoryMapper, never()).insert(any(AssistantMemory.class));
    }
}
