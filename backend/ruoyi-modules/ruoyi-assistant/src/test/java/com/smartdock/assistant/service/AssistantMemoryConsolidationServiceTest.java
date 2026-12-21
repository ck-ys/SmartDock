package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryConsolidationBatch;
import com.smartdock.assistant.domain.vo.AssistantMemoryConsolidationVo;
import com.smartdock.assistant.engine.core.AssistantMemoryAutoLimits;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantMemoryAutoQuota;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 记忆自动整理服务层行为（P3-2）：用内存假表访问层（所有 SQL 语义在 {@link #answerMapper} 里
 * 按真 SQL 的 WHERE 条件模拟）+ 假模型执行器。覆盖：只出不改零写入、自动应用与还原逐字段、
 * 快照后改动跳过、同主题冲突跳过与部分还原、额度记账、模型/解析失败不留 PLANNED、
 * 三个写操作只认本人与状态、列表出参形状。
 */
@Tag("local")
class AssistantMemoryConsolidationServiceTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String OTHER_TENANT = "t2";
    private static final Long OTHER_USER = 8L;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<Long, AssistantMemory> memoryRows = new LinkedHashMap<>();
    private final Map<Long, AssistantMemoryConsolidationBatch> batchRows = new LinkedHashMap<>();
    private final Map<String, Integer> writeCalls = new LinkedHashMap<>();

    private final AssistantMemoryService memoryService = mock(AssistantMemoryService.class);
    private final AssistantConfigService configService = mock(AssistantConfigService.class);
    private final AssistantMemoryAutoQuota quota = mock(AssistantMemoryAutoQuota.class);
    private final ConfigService sysConfigService = mock(ConfigService.class);
    private final AssistantDailyQuota dailyQuota = mock(AssistantDailyQuota.class);
    private final AssistantUserQuotaService quotaService = mock(AssistantUserQuotaService.class);
    private final PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
    private final AssistantPiiFilter piiFilter = new AssistantPiiFilter(null);

    private AssistantMemoryConsolidationBatchMapper batchMapper;
    private AssistantMemoryConsolidationService service;

    private final Deque<String> modelReplies = new ArrayDeque<>();
    private final List<String> capturedPrompts = new ArrayList<>();
    private final AtomicInteger modelCalls = new AtomicInteger();
    private RuntimeException modelFailure;
    private long usedToday = 0L;
    private boolean acquireResult = true;
    private Long supersedeMissId;
    private final Map<TransactionStatus, TxSnapshot> txSnapshots = new IdentityHashMap<>();

    private record TxSnapshot(Map<Long, AssistantMemory> memories,
                              Map<Long, AssistantMemoryConsolidationBatch> batches) {
    }

    @BeforeEach
    void setUp() {
        batchMapper = mock(AssistantMemoryConsolidationBatchMapper.class, this::answerMapper);
        service = new AssistantMemoryConsolidationService(batchMapper, memoryService, configService,
            null, piiFilter, null, null, null, null, null, quota, sysConfigService, dailyQuota,
            quotaService, tm, 60);
        service.setModelCallerForTest((tenant, user, sys, userPrompt) -> {
            capturedPrompts.add(userPrompt);
            modelCalls.incrementAndGet();
            if (modelFailure != null) {
                throw modelFailure;
            }
            String reply = modelReplies.poll();
            return reply == null ? "{\"merges\":[],\"archived_ids\":[]}" : reply;
        });
        when(memoryService.isUserEnabled(TENANT, USER)).thenReturn(true);
        when(memoryService.isUserEnabled(OTHER_TENANT, OTHER_USER)).thenReturn(true);
        when(memoryService.listForUser(eq(TENANT), eq(USER))).thenAnswer(inv -> activeRows(TENANT, USER));
        when(memoryService.listForUser(eq(OTHER_TENANT), eq(OTHER_USER))).thenAnswer(inv -> List.of());
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of()));
        when(tm.getTransaction(any(TransactionDefinition.class))).thenAnswer(inv -> {
            Map<Long, AssistantMemory> mc = new LinkedHashMap<>();
            memoryRows.forEach((k, v) -> mc.put(k, copyMemory(v)));
            Map<Long, AssistantMemoryConsolidationBatch> bc = new LinkedHashMap<>();
            batchRows.forEach((k, v) -> bc.put(k, copyBatch(v)));
            SimpleTransactionStatus status = new SimpleTransactionStatus();
            txSnapshots.put(status, new TxSnapshot(mc, bc));
            return status;
        });
        doAnswer(inv -> {
            TxSnapshot snap = txSnapshots.remove(inv.getArgument(0));
            if (snap != null) {
                memoryRows.clear();
                memoryRows.putAll(snap.memories());
                batchRows.clear();
                batchRows.putAll(snap.batches());
            }
            return null;
        }).when(tm).rollback(any(TransactionStatus.class));
        doAnswer(inv -> {
            txSnapshots.remove(inv.getArgument(0));
            return null;
        }).when(tm).commit(any(TransactionStatus.class));
        when(quota.usedToday(eq(TENANT), anyLong())).thenAnswer(inv -> usedToday);
        when(quota.tryAcquire(eq(TENANT), anyLong(), anyInt())).thenAnswer(inv -> acquireResult);
        when(sysConfigService.getConfigValue(AssistantMemoryAutoLimits.CONFIG_KEY)).thenReturn(null);
        when(quotaService.billingAwareLimits(eq(TENANT), eq(USER)))
            .thenReturn(new AssistantUserQuotaService.BillingAwareLimits(50, 20, false, true, null, false));
    }

    // ---------------------------------------------------------------- 假表访问层

    private static AssistantConfigService.EffectiveConfig cfg(String memoryEnabled, Map<String, String> options) {
        return new AssistantConfigService.EffectiveConfig(true, true, 50, BigDecimal.ZERO,
            memoryEnabled, 60000, 20, "0", "助手", Map.of(), null, options);
    }

    private static AssistantMemory copyMemory(AssistantMemory m) {
        if (m == null) {
            return null;
        }
        AssistantMemory c = new AssistantMemory();
        c.setId(m.getId());
        c.setTenantId(m.getTenantId());
        c.setUserId(m.getUserId());
        c.setContent(m.getContent());
        c.setTitle(m.getTitle());
        c.setSummary(m.getSummary());
        c.setWhy(m.getWhy());
        c.setAppliesWhen(m.getAppliesWhen());
        c.setRelatedIds(m.getRelatedIds());
        c.setSource(m.getSource());
        c.setMemoryType(m.getMemoryType());
        c.setConversationId(m.getConversationId());
        c.setTopicKey(m.getTopicKey());
        c.setStatus(m.getStatus());
        c.setSupersededBy(m.getSupersededBy());
        c.setLastUsedAt(m.getLastUsedAt());
        c.setArchivedAt(m.getArchivedAt());
        c.setCreateDept(m.getCreateDept());
        c.setCreateBy(m.getCreateBy());
        c.setCreateTime(m.getCreateTime());
        c.setUpdateBy(m.getUpdateBy());
        c.setUpdateTime(m.getUpdateTime());
        c.setDelFlag(m.getDelFlag());
        return c;
    }

    private static AssistantMemoryConsolidationBatch copyBatch(AssistantMemoryConsolidationBatch b) {
        if (b == null) {
            return null;
        }
        AssistantMemoryConsolidationBatch c = new AssistantMemoryConsolidationBatch();
        c.setId(b.getId());
        c.setTenantId(b.getTenantId());
        c.setUserId(b.getUserId());
        c.setTriggerReason(b.getTriggerReason());
        c.setMode(b.getMode());
        c.setStatus(b.getStatus());
        c.setSnapshotCount(b.getSnapshotCount());
        c.setPlanJson(b.getPlanJson());
        c.setChangesJson(b.getChangesJson());
        c.setMergedGroups(b.getMergedGroups());
        c.setArchivedCount(b.getArchivedCount());
        c.setRuleDedupCount(b.getRuleDedupCount());
        c.setModelCalls(b.getModelCalls());
        c.setAppliedAt(b.getAppliedAt());
        c.setRestoredAt(b.getRestoredAt());
        c.setCreateBy(b.getCreateBy());
        c.setCreateTime(b.getCreateTime());
        c.setUpdateBy(b.getUpdateBy());
        c.setUpdateTime(b.getUpdateTime());
        c.setDelFlag(b.getDelFlag());
        return c;
    }

    private List<AssistantMemory> activeRows(String tenantId, Long userId) {
        List<AssistantMemory> out = new ArrayList<>();
        for (AssistantMemory m : memoryRows.values()) {
            if (tenantId.equals(m.getTenantId()) && userId.equals(m.getUserId())
                && "0".equals(m.getDelFlag()) && AssistantMemoryFacts.ST_ACTIVE.equals(m.getStatus())) {
                out.add(copyMemory(m));
            }
        }
        return out;
    }

    private boolean otherActiveWithTopic(String tenantId, Long userId, String topicKey, Long excludeId) {
        for (AssistantMemory m : memoryRows.values()) {
            if (tenantId.equals(m.getTenantId()) && userId.equals(m.getUserId())
                && "0".equals(m.getDelFlag()) && AssistantMemoryFacts.ST_ACTIVE.equals(m.getStatus())
                && topicKey != null && topicKey.equals(m.getTopicKey())
                && (excludeId == null || !excludeId.equals(m.getId()))) {
                return true;
            }
        }
        return false;
    }

    private void countWrite(String name) {
        writeCalls.merge(name, 1, Integer::sum);
    }

    private static boolean expectedFieldsMatch(AssistantMemory m, InvocationOnMock inv, int contentIdx) {
        AssistantMemoryConsolidationRules.TextFields expected =
            new AssistantMemoryConsolidationRules.TextFields(
                (String) inv.getArgument(contentIdx + 1),
                (String) inv.getArgument(contentIdx + 2),
                (String) inv.getArgument(contentIdx),
                (String) inv.getArgument(contentIdx + 3),
                (String) inv.getArgument(contentIdx + 4));
        return AssistantMemoryConsolidationRules.fieldsOf(m).equals(expected);
    }

    private int writes(String name) {
        return writeCalls.getOrDefault(name, 0);
    }

    @SuppressWarnings("unchecked")
    private Object answerMapper(InvocationOnMock inv) {
        String name = inv.getMethod().getName();
        switch (name) {
            case "insertPlanned": {
                AssistantMemoryConsolidationBatch b = inv.getArgument(0);
                boolean exists = batchRows.values().stream().anyMatch(x ->
                    b.getTenantId().equals(x.getTenantId()) && b.getUserId().equals(x.getUserId())
                        && "0".equals(x.getDelFlag())
                        && AssistantMemoryConsolidationRules.ST_PLANNED.equals(x.getStatus()));
                if (exists) {
                    return 0;
                }
                batchRows.put(b.getId(), copyBatch(b));
                countWrite(name);
                return 1;
            }
            case "selectOwn": {
                String tenantId = inv.getArgument(0);
                Long userId = inv.getArgument(1);
                Long id = inv.getArgument(2);
                AssistantMemoryConsolidationBatch b = batchRows.get(id);
                if (b == null || !tenantId.equals(b.getTenantId()) || !userId.equals(b.getUserId())
                    || !"0".equals(b.getDelFlag())) {
                    return null;
                }
                return copyBatch(b);
            }
            case "listRecent": {
                String tenantId = inv.getArgument(0);
                Long userId = inv.getArgument(1);
                int limit = inv.getArgument(2);
                List<AssistantMemoryConsolidationBatch> out = new ArrayList<>();
                for (AssistantMemoryConsolidationBatch b : batchRows.values()) {
                    if (tenantId.equals(b.getTenantId()) && userId.equals(b.getUserId())
                        && "0".equals(b.getDelFlag())) {
                        out.add(copyBatch(b));
                    }
                }
                out.sort(Comparator.comparing(AssistantMemoryConsolidationBatch::getCreateTime,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(AssistantMemoryConsolidationBatch::getId, Comparator.reverseOrder()));
                return out.size() > limit ? out.subList(0, limit) : out;
            }
            case "latestActivityAt": {
                String tenantId = inv.getArgument(0);
                Long userId = inv.getArgument(1);
                List<AssistantMemoryConsolidationBatch> out = new ArrayList<>();
                for (AssistantMemoryConsolidationBatch b : batchRows.values()) {
                    if (tenantId.equals(b.getTenantId()) && userId.equals(b.getUserId())
                        && "0".equals(b.getDelFlag()) && List.of("APPLIED", "PARTIAL", "RESTORED", "PREVIEW")
                        .contains(b.getStatus())) {
                        out.add(b);
                    }
                }
                out.sort(Comparator.comparing(AssistantMemoryConsolidationBatch::getCreateTime,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(AssistantMemoryConsolidationBatch::getId, Comparator.reverseOrder()));
                return out.isEmpty() ? null : out.get(0).getCreateTime();
            }
            case "countByStatus": {
                String tenantId = inv.getArgument(0);
                Long userId = inv.getArgument(1);
                String status = inv.getArgument(2);
                int n = 0;
                for (AssistantMemoryConsolidationBatch b : batchRows.values()) {
                    if (tenantId.equals(b.getTenantId()) && userId.equals(b.getUserId())
                        && "0".equals(b.getDelFlag()) && status.equals(b.getStatus())) {
                        n++;
                    }
                }
                return n;
            }
            case "finishPlanning": {
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemoryConsolidationBatch b = batchRows.get(id);
                if (b == null || !tenantId.equals(b.getTenantId()) || !userId.equals(b.getUserId())
                    || !"0".equals(b.getDelFlag())
                    || !AssistantMemoryConsolidationRules.ST_PLANNED.equals(b.getStatus())) {
                    return 0;
                }
                b.setStatus(inv.getArgument(3));
                b.setPlanJson(inv.getArgument(4));
                b.setChangesJson(inv.getArgument(5));
                b.setMergedGroups(inv.getArgument(6));
                b.setArchivedCount(inv.getArgument(7));
                b.setRuleDedupCount(inv.getArgument(8));
                b.setModelCalls(inv.getArgument(9));
                b.setAppliedAt(inv.getArgument(10));
                b.setUpdateBy(userId);
                b.setUpdateTime(inv.getArgument(11));
                countWrite(name);
                return 1;
            }
            case "abortPlanned": {
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemoryConsolidationBatch b = batchRows.get(id);
                if (b == null || !tenantId.equals(b.getTenantId()) || !userId.equals(b.getUserId())
                    || !"0".equals(b.getDelFlag())
                    || !AssistantMemoryConsolidationRules.ST_PLANNED.equals(b.getStatus())) {
                    return 0;
                }
                b.setStatus(inv.getArgument(3));
                b.setChangesJson(inv.getArgument(4));
                b.setModelCalls(inv.getArgument(5));
                b.setUpdateBy(userId);
                b.setUpdateTime(inv.getArgument(6));
                countWrite(name);
                return 1;
            }
            case "markApplied": {
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemoryConsolidationBatch b = batchRows.get(id);
                if (b == null || !tenantId.equals(b.getTenantId()) || !userId.equals(b.getUserId())
                    || !"0".equals(b.getDelFlag())
                    || !AssistantMemoryConsolidationRules.ST_PREVIEW.equals(b.getStatus())) {
                    return 0;
                }
                b.setStatus(AssistantMemoryConsolidationRules.ST_APPLIED);
                b.setChangesJson(inv.getArgument(3));
                b.setMergedGroups(inv.getArgument(4));
                b.setArchivedCount(inv.getArgument(5));
                b.setRuleDedupCount(inv.getArgument(6));
                b.setModelCalls(inv.getArgument(7));
                b.setAppliedAt(inv.getArgument(8));
                b.setUpdateBy(userId);
                b.setUpdateTime(inv.getArgument(9));
                countWrite(name);
                return 1;
            }
            case "markDiscarded": {
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemoryConsolidationBatch b = batchRows.get(id);
                if (b == null || !tenantId.equals(b.getTenantId()) || !userId.equals(b.getUserId())
                    || !"0".equals(b.getDelFlag())
                    || !AssistantMemoryConsolidationRules.ST_PREVIEW.equals(b.getStatus())) {
                    return 0;
                }
                b.setStatus(AssistantMemoryConsolidationRules.ST_DISCARDED);
                b.setUpdateBy(userId);
                b.setUpdateTime(inv.getArgument(3));
                countWrite(name);
                return 1;
            }
            case "markRestored": {
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemoryConsolidationBatch b = batchRows.get(id);
                if (b == null || !tenantId.equals(b.getTenantId()) || !userId.equals(b.getUserId())
                    || !"0".equals(b.getDelFlag())
                    || !List.of("APPLIED", "PARTIAL").contains(b.getStatus())) {
                    return 0;
                }
                b.setStatus(inv.getArgument(3));
                b.setRestoredAt(inv.getArgument(4));
                b.setUpdateBy(userId);
                b.setUpdateTime(inv.getArgument(5));
                countWrite(name);
                return 1;
            }
            case "listMemoriesOwn": {
                String tenantId = inv.getArgument(0);
                Long userId = inv.getArgument(1);
                List<AssistantMemory> out = new ArrayList<>();
                for (AssistantMemory m : memoryRows.values()) {
                    if (tenantId.equals(m.getTenantId()) && userId.equals(m.getUserId())
                        && "0".equals(m.getDelFlag())) {
                        out.add(copyMemory(m));
                    }
                }
                return out;
            }
            case "countActiveByTopic": {
                String tenantId = inv.getArgument(0);
                Long userId = inv.getArgument(1);
                String topicKey = inv.getArgument(2);
                Long excludeId = inv.getArgument(3);
                return otherActiveWithTopic(tenantId, userId, topicKey, excludeId) ? 1 : 0;
            }
            case "mergeKeeperText": {
                countWrite(name);
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemory m = memoryRows.get(id);
                String topicKey = inv.getArgument(9);
                if (m == null || !tenantId.equals(m.getTenantId()) || !userId.equals(m.getUserId())
                    || !"0".equals(m.getDelFlag()) || !AssistantMemoryFacts.ST_ACTIVE.equals(m.getStatus())
                    || !expectedFieldsMatch(m, inv, 10)
                    || otherActiveWithTopic(tenantId, userId, topicKey, id)) {
                    return 0;
                }
                m.setContent(inv.getArgument(3));
                m.setTitle(inv.getArgument(4));
                m.setSummary(inv.getArgument(5));
                m.setWhy(inv.getArgument(6));
                m.setAppliesWhen(inv.getArgument(7));
                m.setMemoryType(inv.getArgument(8));
                m.setTopicKey(topicKey);
                m.setUpdateBy(userId);
                m.setUpdateTime(inv.getArgument(15));
                return 1;
            }
            case "supersedeMemory": {
                countWrite(name);
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                Long keeperId = inv.getArgument(3);
                AssistantMemory m = memoryRows.get(id);
                if (m == null || !tenantId.equals(m.getTenantId()) || !userId.equals(m.getUserId())
                    || !"0".equals(m.getDelFlag()) || !AssistantMemoryFacts.ST_ACTIVE.equals(m.getStatus())
                    || !expectedFieldsMatch(m, inv, 4)) {
                    return 0;
                }
                if (supersedeMissId != null && supersedeMissId.equals(id)) {
                    return 0;
                }
                m.setStatus(AssistantMemoryFacts.ST_SUPERSEDED);
                m.setSupersededBy(keeperId);
                m.setUpdateBy(userId);
                m.setUpdateTime(inv.getArgument(9));
                return 1;
            }
            case "archiveMemory": {
                countWrite(name);
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemory m = memoryRows.get(id);
                if (m == null || !tenantId.equals(m.getTenantId()) || !userId.equals(m.getUserId())
                    || !"0".equals(m.getDelFlag()) || !AssistantMemoryFacts.ST_ACTIVE.equals(m.getStatus())
                    || !expectedFieldsMatch(m, inv, 3)) {
                    return 0;
                }
                m.setStatus(AssistantMemoryFacts.ST_ARCHIVED);
                m.setArchivedAt(inv.getArgument(8));
                m.setUpdateBy(userId);
                m.setUpdateTime(inv.getArgument(8));
                return 1;
            }
            case "restoreKeeperText": {
                countWrite(name);
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemory m = memoryRows.get(id);
                String topicKey = inv.getArgument(9);
                if (m == null || !tenantId.equals(m.getTenantId()) || !userId.equals(m.getUserId())
                    || !"0".equals(m.getDelFlag()) || !AssistantMemoryFacts.ST_ACTIVE.equals(m.getStatus())
                    || !expectedFieldsMatch(m, inv, 10)
                    || otherActiveWithTopic(tenantId, userId, topicKey, id)) {
                    return 0;
                }
                m.setContent(inv.getArgument(3));
                m.setTitle(inv.getArgument(4));
                m.setSummary(inv.getArgument(5));
                m.setWhy(inv.getArgument(6));
                m.setAppliesWhen(inv.getArgument(7));
                m.setMemoryType(inv.getArgument(8));
                m.setTopicKey(topicKey);
                m.setUpdateBy(userId);
                m.setUpdateTime(inv.getArgument(15));
                return 1;
            }
            case "reactivateMemory": {
                countWrite(name);
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemory m = memoryRows.get(id);
                if (m == null || !tenantId.equals(m.getTenantId()) || !userId.equals(m.getUserId())
                    || !"0".equals(m.getDelFlag())
                    || !List.of(AssistantMemoryFacts.ST_SUPERSEDED, AssistantMemoryFacts.ST_ARCHIVED)
                    .contains(m.getStatus())
                    || !expectedFieldsMatch(m, inv, 3)
                    || otherActiveWithTopic(tenantId, userId, m.getTopicKey(), id)) {
                    return 0;
                }
                m.setStatus(AssistantMemoryFacts.ST_ACTIVE);
                m.setSupersededBy(null);
                m.setArchivedAt(null);
                m.setUpdateBy(userId);
                m.setUpdateTime(inv.getArgument(8));
                return 1;
            }
            case "archiveConflictOnRestore": {
                countWrite(name);
                Long id = inv.getArgument(0);
                String tenantId = inv.getArgument(1);
                Long userId = inv.getArgument(2);
                AssistantMemory m = memoryRows.get(id);
                if (m == null || !tenantId.equals(m.getTenantId()) || !userId.equals(m.getUserId())
                    || !"0".equals(m.getDelFlag())
                    || !List.of(AssistantMemoryFacts.ST_SUPERSEDED, AssistantMemoryFacts.ST_ARCHIVED)
                    .contains(m.getStatus())
                    || !expectedFieldsMatch(m, inv, 3)) {
                    return 0;
                }
                m.setStatus(AssistantMemoryFacts.ST_ARCHIVED);
                m.setSupersededBy(null);
                m.setArchivedAt(inv.getArgument(8));
                m.setUpdateBy(userId);
                m.setUpdateTime(inv.getArgument(8));
                return 1;
            }
            case "purgeUser": {
                String tenantId = inv.getArgument(0);
                Long userId = inv.getArgument(1);
                memoryRows.values().removeIf(m -> tenantId.equals(m.getTenantId()) && userId.equals(m.getUserId()));
                batchRows.values().removeIf(b -> tenantId.equals(b.getTenantId()) && userId.equals(b.getUserId()));
                return 1;
            }
            default:
                return null;
        }
    }

    // ---------------------------------------------------------------- 造数

    private AssistantMemory seed(long id, String content, String title, String summary, String why,
                                 String appliesWhen, String topicKey) {
        AssistantMemory m = new AssistantMemory();
        m.setId(id);
        m.setTenantId(TENANT);
        m.setUserId(USER);
        m.setContent(content);
        m.setTitle(title);
        m.setSummary(summary);
        m.setWhy(why);
        m.setAppliesWhen(appliesWhen);
        m.setTopicKey(topicKey);
        m.setMemoryType(AssistantMemoryFacts.detectType(content));
        m.setStatus(AssistantMemoryFacts.ST_ACTIVE);
        m.setSource("AI");
        m.setDelFlag("0");
        m.setCreateTime(new Date(1_000L));
        m.setUpdateTime(new Date(1_000L));
        memoryRows.put(id, m);
        return m;
    }

    /** 六条记忆：1/2 规则重复（2 最近用过 → 去重留 2 并 1），5/6 让模型并成一组（合并后主题仍 call:name） */
    private void seedMergeScenario() {
        seed(1L, "项目周报固定三段式。", "旧周报", "旧摘要", "旧原因", "旧场景", null);
        AssistantMemory m2 = seed(2L, "  项目周报固定三段式 ", "周报语言", "三段式", "长期偏好", "写周报时", null);
        m2.setLastUsedAt(new Date(5_000L));
        seed(3L, "周报格式固定为三段", "周报格式", "三段格式", "偏好", "写周报", null);
        seed(4L, "周报固定三段格式", "周报格式2", "三段", "偏好", "写周报", null);
        seed(5L, "以后叫我老王", "称呼", "称呼老王", "偏好", "对话时", "call:name");
        seed(6L, "我的名字叫老王", "名字", "名字老王", "身份", "称呼时", null);
    }

    private String mergeReply(long keeperId, long absorbedId, String title, String summary, String content,
                              String why, String appliesWhen, List<Long> archivedIds) {
        try {
            Map<String, Object> merge = new LinkedHashMap<>();
            merge.put("keeper_id", keeperId);
            merge.put("absorbed_ids", List.of(absorbedId));
            merge.put("title", title);
            merge.put("summary", summary);
            merge.put("content", content);
            merge.put("why", why);
            merge.put("applies_when", appliesWhen);
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("merges", List.of(merge));
            root.put("archived_ids", archivedIds);
            return MAPPER.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private AssistantMemoryConsolidationBatch onlyBatch() {
        assertThat(batchRows).hasSize(1);
        return batchRows.values().iterator().next();
    }

    private AssistantMemoryConsolidationBatch insertBatch(Long id, String status, String changesJson,
                                                          Date createTime) {
        AssistantMemoryConsolidationBatch b = new AssistantMemoryConsolidationBatch();
        b.setId(id);
        b.setTenantId(TENANT);
        b.setUserId(USER);
        b.setTriggerReason(AssistantMemoryConsolidationRules.TRIGGER_COUNT_40);
        b.setMode(AssistantMemoryConsolidationRules.MODE_PREVIEW);
        b.setStatus(status);
        b.setSnapshotCount(2);
        b.setChangesJson(changesJson);
        b.setMergedGroups(0);
        b.setArchivedCount(0);
        b.setRuleDedupCount(0);
        b.setModelCalls(0);
        b.setCreateTime(createTime);
        b.setUpdateTime(createTime);
        b.setDelFlag("0");
        batchRows.put(id, b);
        return b;
    }

    // ---------------------------------------------------------------- 只出不改（preview）

    @Test
    void previewModeWritesNothingToMemoryTable() {
        seedMergeScenario();
        modelReplies.add(mergeReply(5L, 6L, "称呼老王", "称呼为老王", "以后称呼我老王",
            "长期偏好", "每次对话", List.of()));

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_COUNT_40);

        AssistantMemoryConsolidationBatch batch = onlyBatch();
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_PREVIEW);
        assertThat(batch.getMode()).isEqualTo(AssistantMemoryConsolidationRules.MODE_PREVIEW);
        assertThat(batch.getTriggerReason()).isEqualTo(AssistantMemoryConsolidationRules.TRIGGER_COUNT_40);
        assertThat(batch.getSnapshotCount()).isEqualTo(6);
        assertThat(batch.getMergedGroups()).isEqualTo(1);
        assertThat(batch.getArchivedCount()).isZero();
        assertThat(batch.getRuleDedupCount()).isEqualTo(1);
        assertThat(batch.getModelCalls()).isEqualTo(1);
        assertThat(batch.getAppliedAt()).isNull();
        assertThat(batch.getPlanJson()).contains("\"merges\"");

        // 记忆表：一行都没改
        assertThat(memoryRows.get(1L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(memoryRows.get(5L).getContent()).isEqualTo("以后叫我老王");
        assertThat(memoryRows.get(6L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(writes("mergeKeeperText")).isZero();
        assertThat(writes("supersedeMemory")).isZero();
        assertThat(writes("archiveMemory")).isZero();
        assertThat(writes("reactivateMemory")).isZero();
        assertThat(writes("restoreKeeperText")).isZero();
        assertThat(writes("archiveConflictOnRestore")).isZero();

        verify(quota).tryAcquire(TENANT, USER, 60);
        assertThat(modelCalls).hasValue(1);
        // 规则重复被去掉的 1 不进模型清单；剩下的 5 条里包括 5/6
        String prompt = capturedPrompts.get(0);
        assertThat(prompt).contains("#5 ", "#6 ").doesNotContain("#1 ");

        AssistantMemoryConsolidationRules.Changes changes =
            AssistantMemoryConsolidationRules.parseChanges(batch.getChangesJson());
        assertThat(changes).isNotNull();
        assertThat(changes.merges()).hasSize(1);
        assertThat(changes.merges().get(0).keeperId()).isEqualTo(5L);
        assertThat(changes.merges().get(0).before().content()).isEqualTo("以后叫我老王");
        assertThat(changes.merges().get(0).after().content()).isEqualTo("以后称呼我老王");
        assertThat(changes.merges().get(0).absorbed().get(0).content()).isEqualTo("我的名字叫老王");
        assertThat(changes.ruleDedup()).hasSize(1);
        assertThat(changes.ruleDedup().get(0).keeperId()).isEqualTo(2L);
        assertThat(changes.ruleDedup().get(0).gone()).extracting(AssistantMemoryConsolidationRules.GoneItem::id)
            .containsExactly(1L);
        assertThat(changes.summaryText()).isEqualTo("合并 1 组、去重 1 条");
    }

    // ---------------------------------------------------------------- 自动应用

    private AssistantMemoryConsolidationBatch runAutoApplyScenario() {
        seed(3L, "周报格式固定为三段", "周报格式", "三段格式", "偏好", "写周报", null);
        seed(4L, "周报固定三段格式", "周报格式2", "三段", "偏好", "写周报", null);
        seed(5L, "临时记一下今天的会议纪要", "临时", null, null, null, null);
        when(configService.effective(TENANT)).thenReturn(
            cfg("1", Map.of("consolidate", "auto")));
        modelReplies.add(mergeReply(3L, 4L, "周报格式", "三段式周报", "周报固定三段格式：进展、风险、计划",
            "长期偏好", "写周报时", List.of(5L)));

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_COUNT_40);
        return onlyBatch();
    }

    @Test
    void autoModeAppliesMergeArchiveAndDedupInOneTransaction() {
        AssistantMemoryConsolidationBatch batch = runAutoApplyScenario();

        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_APPLIED);
        assertThat(batch.getMode()).isEqualTo(AssistantMemoryConsolidationRules.MODE_AUTO);
        assertThat(batch.getAppliedAt()).isNotNull();
        assertThat(batch.getMergedGroups()).isEqualTo(1);
        assertThat(batch.getArchivedCount()).isEqualTo(1);
        assertThat(batch.getRuleDedupCount()).isZero();
        assertThat(batch.getModelCalls()).isEqualTo(1);

        AssistantMemory keeper = memoryRows.get(3L);
        assertThat(keeper.getContent()).isEqualTo("周报固定三段格式：进展、风险、计划");
        assertThat(keeper.getTitle()).isEqualTo("周报格式");
        assertThat(keeper.getSummary()).isEqualTo("三段式周报");
        assertThat(keeper.getWhy()).isEqualTo("长期偏好");
        assertThat(keeper.getAppliesWhen()).isEqualTo("写周报时");
        assertThat(keeper.getMemoryType()).isEqualTo(AssistantMemoryFacts.detectType("周报固定三段格式：进展、风险、计划"));
        assertThat(keeper.getTopicKey()).isEqualTo(AssistantMemoryFacts.topicKeyOf("周报固定三段格式：进展、风险、计划"));
        assertThat(keeper.getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);

        AssistantMemory absorbed = memoryRows.get(4L);
        assertThat(absorbed.getStatus()).isEqualTo(AssistantMemoryFacts.ST_SUPERSEDED);
        assertThat(absorbed.getSupersededBy()).isEqualTo(3L);
        assertThat(absorbed.getContent()).isEqualTo("周报固定三段格式");

        AssistantMemory archived = memoryRows.get(5L);
        assertThat(archived.getStatus()).isEqualTo(AssistantMemoryFacts.ST_ARCHIVED);
        assertThat(archived.getArchivedAt()).isNotNull();
        assertThat(archived.getSupersededBy()).isNull();

        assertThat(writes("mergeKeeperText")).isEqualTo(1);
        assertThat(writes("supersedeMemory")).isEqualTo(1);
        assertThat(writes("archiveMemory")).isEqualTo(1);
        verify(memoryService).invalidateDigestCache(TENANT, USER);

        AssistantMemoryConsolidationRules.Changes changes =
            AssistantMemoryConsolidationRules.parseChanges(batch.getChangesJson());
        assertThat(changes.merges().get(0).before().content()).isEqualTo("周报格式固定为三段");
        assertThat(changes.archived()).extracting(AssistantMemoryConsolidationRules.ArchivedItem::id)
            .containsExactly(5L);
    }

    @Test
    void autoModeAlsoSupersedesRuleDedupDuplicates() {
        seed(1L, "周报用中文。", "旧周报", null, null, null, null);
        AssistantMemory recent = seed(2L, "  周报用中文  ", "周报语言", "固定中文", "偏好", "写周报", null);
        recent.setLastUsedAt(new Date(9_000L));
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of("consolidate", "auto")));
        modelReplies.add(mergeReply(3L, 4L, "称呼", "称呼老王", "以后称呼我老王", null, null, List.of()));

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        assertThat(memoryRows.get(1L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_SUPERSEDED);
        assertThat(memoryRows.get(1L).getSupersededBy()).isEqualTo(2L);
        assertThat(memoryRows.get(2L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        AssistantMemoryConsolidationBatch batch = onlyBatch();
        assertThat(batch.getTriggerReason()).isEqualTo(AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);
        assertThat(batch.getRuleDedupCount()).isEqualTo(1);
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_APPLIED);
    }

    // ---------------------------------------------------------------- 还原

    @Test
    void restoreReturnsEveryFieldToBeforeConsolidation() {
        AssistantMemoryConsolidationBatch batch = runAutoApplyScenario();
        long batchId = batch.getId();
        Date beforeRestoreUpdate = memoryRows.get(3L).getUpdateTime();

        AssistantMemoryConsolidationService.ActionResult result =
            service.restore(TENANT, USER, batchId);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).isEqualTo("已还原本次整理");

        AssistantMemory keeper = memoryRows.get(3L);
        assertThat(keeper.getContent()).isEqualTo("周报格式固定为三段");
        assertThat(keeper.getTitle()).isEqualTo("周报格式");
        assertThat(keeper.getSummary()).isEqualTo("三段格式");
        assertThat(keeper.getWhy()).isEqualTo("偏好");
        assertThat(keeper.getAppliesWhen()).isEqualTo("写周报");
        assertThat(keeper.getMemoryType()).isEqualTo(AssistantMemoryFacts.detectType("周报格式固定为三段"));
        assertThat(keeper.getTopicKey()).isEqualTo(AssistantMemoryFacts.topicKeyOf("周报格式固定为三段"));
        assertThat(keeper.getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(keeper.getSupersededBy()).isNull();
        assertThat(keeper.getArchivedAt()).isNull();
        assertThat(keeper.getUpdateTime()).isAfterOrEqualTo(beforeRestoreUpdate);

        AssistantMemory absorbed = memoryRows.get(4L);
        assertThat(absorbed.getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(absorbed.getSupersededBy()).isNull();
        assertThat(absorbed.getArchivedAt()).isNull();
        assertThat(absorbed.getContent()).isEqualTo("周报固定三段格式");

        AssistantMemory archived = memoryRows.get(5L);
        assertThat(archived.getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(archived.getArchivedAt()).isNull();
        assertThat(archived.getSupersededBy()).isNull();

        AssistantMemoryConsolidationBatch after = batchRows.get(batchId);
        assertThat(after.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_RESTORED);
        assertThat(after.getRestoredAt()).isNotNull();

        AssistantMemoryConsolidationService.ActionResult again =
            service.restore(TENANT, USER, batchId);
        assertThat(again.ok()).isFalse();
        assertThat(again.message()).contains("已经还原过了");
    }

    // ---------------------------------------------------------------- 快照后改动 / 冲突

    private long runPreviewMergeOfTwoMemories(String afterContent) {
        seed(3L, "以后叫我老王", "称呼", "称呼老王", "偏好", "对话时", "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        modelReplies.add(mergeReply(3L, 4L, "称呼", "称呼老王", afterContent, "偏好", "对话时", List.of()));
        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);
        return onlyBatch().getId();
    }

    @Test
    void rowsChangedAfterSnapshotAreSkippedOnApply() {
        long batchId = runPreviewMergeOfTwoMemories("以后称呼我老王");
        memoryRows.get(4L).setContent("我改名字了");

        AssistantMemoryConsolidationService.ActionResult result = service.apply(TENANT, USER, batchId);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("跳过").contains("合并组 3").contains("被并入条 4");
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        AssistantMemoryConsolidationBatch batch = batchRows.get(batchId);
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_APPLIED);
        assertThat(batch.getMergedGroups()).isZero();
    }

    @Test
    void keeperChangedAfterSnapshotIsSkippedOnApply() {
        long batchId = runPreviewMergeOfTwoMemories("以后称呼我老王");
        memoryRows.get(3L).setTitle("用户改过标题");

        AssistantMemoryConsolidationService.ActionResult result = service.apply(TENANT, USER, batchId);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("跳过").contains("保留条内容在整理后已变化");
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(batchRows.get(batchId).getMergedGroups()).isZero();
    }

    @Test
    void uniqueTopicConflictSkipsGroupOnApplyAndRemainsActive() {
        long batchId = runPreviewMergeOfTwoMemories("以后称呼我老王");
        // 预览之后新存了一条同主题生效记忆（call:name）→ 合并后的主题撞唯一索引，这一组跳过
        AssistantMemory conflict = seed(9L, "称呼改为老李", "称呼", null, null, null, "call:name");

        AssistantMemoryConsolidationService.ActionResult result = service.apply(TENANT, USER, batchId);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("跳过").contains("合并组 3").contains("同主题");
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");
        assertThat(memoryRows.get(3L).getTopicKey()).isEqualTo("call:name");
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(conflict.getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(writes("mergeKeeperText")).isZero();
    }

    @Test
    void partialRestoreKeepsConflictingRowArchivedAndMarksPartial() {
        seed(3L, "周报格式固定为三段", "周报格式", "三段", "偏好", "写周报", null);
        seed(4L, "以后叫我老王", "称呼", "称呼老王", "偏好", "对话时", "call:name");
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of("consolidate", "auto")));
        modelReplies.add(mergeReply(3L, 4L, "周报格式", "周报三段", "周报固定三段格式",
            "偏好", "写周报", List.of()));
        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);
        AssistantMemoryConsolidationBatch batch = onlyBatch();
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_APPLIED);
        assertThat(memoryRows.get(3L).getTopicKey()).isNull();
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_SUPERSEDED);
        assertThat(memoryRows.get(4L).getTopicKey()).isEqualTo("call:name");

        // 应用之后用户又存了一条同主题（call:name）的生效记忆 → 被并条目恢复时撞唯一索引
        seed(9L, "称呼改为老李", "称呼", null, null, null, "call:name");

        AssistantMemoryConsolidationService.ActionResult result =
            service.restore(TENANT, USER, batch.getId());

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).isEqualTo("部分还原：1 条因同主题冲突仍归档");
        // 保留条文字照常还原
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("周报格式固定为三段");
        assertThat(memoryRows.get(3L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        // 撞主题的那一条留作归档（superseded_by 清空、archived_at 有值）
        AssistantMemory conflicted = memoryRows.get(4L);
        assertThat(conflicted.getStatus()).isEqualTo(AssistantMemoryFacts.ST_ARCHIVED);
        assertThat(conflicted.getSupersededBy()).isNull();
        assertThat(conflicted.getArchivedAt()).isNotNull();
        assertThat(writes("archiveConflictOnRestore")).isEqualTo(1);
        AssistantMemoryConsolidationBatch after = batchRows.get(batch.getId());
        assertThat(after.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_PARTIAL);
        assertThat(after.getRestoredAt()).isNotNull();
    }

    // ---------------------------------------------------------------- 额度 / 预算 / 失败

    @Test
    void dailyLimitComesFromSystemParamAndIsAcquiredOncePerRealCall() {
        when(sysConfigService.getConfigValue(AssistantMemoryAutoLimits.CONFIG_KEY)).thenReturn("2");
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        modelReplies.add(mergeReply(3L, 4L, "称呼", null, "以后称呼我老王", null, null, List.of()));

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        verify(quota).tryAcquire(TENANT, USER, 2);
        assertThat(onlyBatch().getModelCalls()).isEqualTo(1);
    }

    @Test
    void quotaExhaustedSkipsWithoutBatchAndWithoutModelCall() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        usedToday = 60L;

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        assertThat(batchRows).isEmpty();
        assertThat(modelCalls).hasValue(0);
        verify(quota, never()).tryAcquire(anyString(), anyLong(), anyInt());
    }

    @Test
    void quotaRaceAfterInsertDiscardsBatchAndNeverCallsModel() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        acquireResult = false;

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        assertThat(modelCalls).hasValue(0);
        verify(quota).tryAcquire(TENANT, USER, 60);
        AssistantMemoryConsolidationBatch batch = onlyBatch();
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_DISCARDED);
        assertThat(batch.getModelCalls()).isZero();
    }

    @Test
    void budgetGateRejectsWithoutModelCallQuotaOrBatch() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        when(quotaService.billingAwareLimits(eq(TENANT), eq(USER)))
            .thenReturn(new AssistantUserQuotaService.BillingAwareLimits(50, 20, false, false, null, false));
        doThrow(new ServiceException("本租户今日 AI 助手预算已用完，明日 0 点自动恢复", 429))
            .when(dailyQuota).checkBudget(eq(TENANT), any());

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        assertThat(batchRows).isEmpty();
        assertThat(modelCalls).hasValue(0);
        verify(quota, never()).tryAcquire(anyString(), anyLong(), anyInt());
    }

    @Test
    void modelFailureLeavesFailedBatchAndNoPlannedRow() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        modelFailure = new RuntimeException("model down");

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        AssistantMemoryConsolidationBatch batch = onlyBatch();
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_FAILED);
        assertThat(batch.getModelCalls()).isEqualTo(1);
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(writes("mergeKeeperText")).isZero();
    }

    @Test
    void parseFailureRetriesOnceThenLeavesFailedBatch() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        modelReplies.add("这不是 JSON");
        modelReplies.add("还是不是 JSON");

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        AssistantMemoryConsolidationBatch batch = onlyBatch();
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_FAILED);
        assertThat(batch.getModelCalls()).isEqualTo(2);
        assertThat(modelCalls).hasValue(2);
        assertThat(capturedPrompts).hasSize(2);
        assertThat(capturedPrompts.get(1)).contains("上一次输出不是合法的 JSON");
    }

    @Test
    void parseFailureRetriesOnceThenSucceeds() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        modelReplies.add("```这不是 JSON```");
        modelReplies.add(mergeReply(3L, 4L, "称呼", null, "以后称呼我老王", null, null, List.of()));

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        AssistantMemoryConsolidationBatch batch = onlyBatch();
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_PREVIEW);
        assertThat(batch.getModelCalls()).isEqualTo(2);
    }

    @Test
    void fewerThanTwoAfterRuleDedupSkipsWithoutBatchOrModelCall() {
        seed(3L, "周报用中文。", "a", null, null, null, null);
        seed(4L, "周报用中文", "b", null, null, null, null);

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        assertThat(batchRows).isEmpty();
        assertThat(modelCalls).hasValue(0);
        verify(quota, never()).tryAcquire(anyString(), anyLong(), anyInt());
    }

    @Test
    void promptMasksPiiAndTruncatesLongContent() {
        seed(3L, "联系我 13800138000", "电话", null, null, null, null);
        seed(4L, "甲".repeat(600) + "ENDMARKER", "长文", null, null, null, null);

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        String prompt = capturedPrompts.get(0);
        assertThat(prompt).contains("138****8000").doesNotContain("13800138000");
        assertThat(prompt).doesNotContain("ENDMARKER");
    }

    // ---------------------------------------------------------------- 应用 / 丢弃 / 还原的状态与归属

    @Test
    void applyOnlyAcceptsOwnPreviewBatch() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        modelReplies.add(mergeReply(3L, 4L, "称呼", null, "以后称呼我老王", null, null, List.of()));
        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);
        long batchId = onlyBatch().getId();

        AssistantMemoryConsolidationService.ActionResult otherOwner =
            service.apply(OTHER_TENANT, OTHER_USER, batchId);
        assertThat(otherOwner.ok()).isFalse();
        assertThat(otherOwner.message()).contains("不存在或不属于你");
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");

        AssistantMemoryConsolidationService.ActionResult missing =
            service.apply(TENANT, USER, 999_999L);
        assertThat(missing.ok()).isFalse();

        AssistantMemoryConsolidationService.ActionResult ok =
            service.apply(TENANT, USER, batchId);
        assertThat(ok.ok()).isTrue();
        assertThat(ok.message()).startsWith("已应用：");

        AssistantMemoryConsolidationService.ActionResult again =
            service.apply(TENANT, USER, batchId);
        assertThat(again.ok()).isFalse();
        assertThat(again.message()).contains("已经应用过了");
    }

    @Test
    void discardOnlyAcceptsOwnPreviewBatchAndNeverTouchesMemory() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        modelReplies.add(mergeReply(3L, 4L, "称呼", null, "以后称呼我老王", null, null, List.of()));
        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);
        long batchId = onlyBatch().getId();

        AssistantMemoryConsolidationService.ActionResult other =
            service.discard(OTHER_TENANT, OTHER_USER, batchId);
        assertThat(other.ok()).isFalse();
        assertThat(other.message()).contains("不存在或不属于你");

        AssistantMemoryConsolidationService.ActionResult ok =
            service.discard(TENANT, USER, batchId);
        assertThat(ok.ok()).isTrue();
        assertThat(ok.message()).contains("已丢弃");
        assertThat(batchRows.get(batchId).getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_DISCARDED);
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(writes("mergeKeeperText")).isZero();
        assertThat(writes("supersedeMemory")).isZero();

        AssistantMemoryConsolidationService.ActionResult discardAgain =
            service.discard(TENANT, USER, batchId);
        assertThat(discardAgain.ok()).isFalse();
        assertThat(discardAgain.message()).contains("已经丢弃过了");
    }

    @Test
    void restoreOnlyAcceptsOwnAppliedOrPartialBatch() {
        seed(3L, "以后叫我老王", "称呼", null, null, null, "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        modelReplies.add(mergeReply(3L, 4L, "称呼", null, "以后称呼我老王", null, null, List.of()));
        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);
        long previewId = onlyBatch().getId();

        AssistantMemoryConsolidationService.ActionResult notApplied =
            service.restore(TENANT, USER, previewId);
        assertThat(notApplied.ok()).isFalse();
        assertThat(notApplied.message()).contains("还没有应用");

        AssistantMemoryConsolidationService.ActionResult other =
            service.restore(OTHER_TENANT, OTHER_USER, previewId);
        assertThat(other.ok()).isFalse();
        assertThat(other.message()).contains("不存在或不属于你");

        service.apply(TENANT, USER, previewId);
        insertBatch(500L, AssistantMemoryConsolidationRules.ST_PARTIAL, "{}", new Date(2_000L));
        AssistantMemoryConsolidationService.ActionResult partialRestore =
            service.restore(TENANT, USER, 500L);
        assertThat(partialRestore.ok()).isTrue();
        assertThat(batchRows.get(500L).getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_RESTORED);
    }

    // ---------------------------------------------------------------- 列表与概览口径

    @Test
    void listMapsFrozenContractShapeAndEmptyChangesGiveEmptyArrays() throws Exception {
        AssistantMemoryConsolidationBatch batch = runAutoApplyScenario();
        long appliedId = batch.getId();
        long nowMs = System.currentTimeMillis();
        insertBatch(600L, AssistantMemoryConsolidationRules.ST_FAILED, null, new Date(nowMs + 60_000L));
        insertBatch(601L, AssistantMemoryConsolidationRules.ST_DISCARDED, null, new Date(nowMs + 30_000L));

        List<AssistantMemoryConsolidationVo> list = service.list(TENANT, USER);

        verify(batchMapper).listRecent(TENANT, USER, 20);
        assertThat(list).hasSize(3);
        AssistantMemoryConsolidationVo first = list.get(0);
        assertThat(first.getId()).isEqualTo(600L);
        assertThat(first.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_FAILED);
        assertThat(first.getMerges()).isEmpty();
        assertThat(first.getArchived()).isEmpty();
        assertThat(first.getRuleDedup()).isEmpty();
        assertThat(first.getSummaryText()).isNullOrEmpty();

        AssistantMemoryConsolidationVo applied = list.stream()
            .filter(v -> appliedId == v.getId()).findFirst().orElseThrow();
        assertThat(applied.getTriggerReason()).isEqualTo(AssistantMemoryConsolidationRules.TRIGGER_COUNT_40);
        assertThat(applied.getMode()).isEqualTo(AssistantMemoryConsolidationRules.MODE_AUTO);
        assertThat(applied.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_APPLIED);
        assertThat(applied.getCreatedAt()).isNotNull();
        assertThat(applied.getAppliedAt()).isNotNull();
        assertThat(applied.getRestoredAt()).isNull();
        assertThat(applied.getSummaryText()).isEqualTo("合并 1 组、归档 1 条");
        assertThat(applied.getMerges()).hasSize(1);
        AssistantMemoryConsolidationVo.MergeVo merge = applied.getMerges().get(0);
        assertThat(merge.getKeeperId()).isEqualTo(3L);
        assertThat(merge.getKeeperTitle()).isEqualTo("周报格式");
        assertThat(merge.getBefore().getContent()).isEqualTo("周报格式固定为三段");
        assertThat(merge.getAfter().getContent()).isEqualTo("周报固定三段格式：进展、风险、计划");
        assertThat(merge.getAfter().getAppliesWhen()).isEqualTo("写周报时");
        assertThat(merge.getAbsorbed()).hasSize(1);
        assertThat(merge.getAbsorbed().get(0).getId()).isEqualTo(4L);
        assertThat(merge.getAbsorbed().get(0).getTitle()).isEqualTo("周报格式2");
        assertThat(merge.getAbsorbed().get(0).getContent()).isEqualTo("周报固定三段格式");
        assertThat(applied.getArchived()).hasSize(1);
        assertThat(applied.getArchived().get(0).getId()).isEqualTo(5L);
        assertThat(applied.getArchived().get(0).getTitle()).isEqualTo("临时");
        // JSON 里的字段名与契约一致（camelCase appliesWhen）
        JsonNode raw = MAPPER.readTree(batch.getChangesJson());
        assertThat(raw.get("merges").get(0).get("after").has("appliesWhen")).isTrue();
    }

    // ---------------------------------------------------------------- 收口回修：完整快照校验与 CAS

    @Test
    void ruleDedupSkipsWholeGroupWhenKeeperChangedAfterPreview() {
        seedMergeScenario();
        modelReplies.add(mergeReply(5L, 6L, "称呼老王", "称呼为老王", "以后称呼我老王",
            "长期偏好", "每次对话", List.of()));
        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_COUNT_40);
        long batchId = onlyBatch().getId();
        assertThat(onlyBatch().getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_PREVIEW);

        memoryRows.get(2L).setSummary("用户改了摘要");

        AssistantMemoryConsolidationService.ActionResult result = service.apply(TENANT, USER, batchId);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("跳过").contains("去重组保留条 #2");
        assertThat(memoryRows.get(1L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(memoryRows.get(1L).getSupersededBy()).isNull();
        assertThat(batchRows.get(batchId).getRuleDedupCount()).isZero();
    }

    @Test
    void mergeSkipsGroupWhenAbsorbedOtherTextFieldChangedAfterPreview() {
        long batchId = runPreviewMergeOfTwoMemories("以后称呼我老王");
        memoryRows.get(4L).setSummary("用户改了摘要");

        AssistantMemoryConsolidationService.ActionResult result = service.apply(TENANT, USER, batchId);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("跳过").contains("被并入条 4");
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");
        assertThat(batchRows.get(batchId).getMergedGroups()).isZero();
    }

    @Test
    void mergeSupersedeMissRollsBackViaExceptionOnApply() {
        long batchId = runPreviewMergeOfTwoMemories("以后称呼我老王");
        supersedeMissId = 4L;

        assertThatThrownBy(() -> service.apply(TENANT, USER, batchId))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("合并组 3");
        assertThat(batchRows.get(batchId).getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_PREVIEW);
    }

    @Test
    void mergeSupersedeMissRollsBackWholeAutoTransactionAndMarksFailed() {
        seed(3L, "以后叫我老王", "称呼", "称呼老王", "偏好", "对话时", "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of("consolidate", "auto")));
        modelReplies.add(mergeReply(3L, 4L, "称呼", "称呼老王", "以后称呼我老王", "偏好", "对话时", List.of()));
        supersedeMissId = 4L;

        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);

        AssistantMemoryConsolidationBatch batch = onlyBatch();
        assertThat(batch.getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_FAILED);
        assertThat(batch.getMergedGroups()).isZero();
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");
        assertThat(memoryRows.get(3L).getTitle()).isEqualTo("称呼");
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
    }

    @Test
    void archiveSkipsWhenContentChangedButTitleSame() {
        seed(3L, "周报格式固定为三段", "周报格式", "三段格式", "偏好", "写周报", null);
        seed(4L, "周报固定三段格式", "周报格式2", "三段", "偏好", "写周报", null);
        seed(5L, "旧地址是 A 区", "常用地址", "地址", "偏好", "寄件时", null);
        modelReplies.add(mergeReply(3L, 4L, "周报格式", "三段式周报", "周报固定三段格式：进展、风险、计划",
            "长期偏好", "写周报时", List.of(5L)));
        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);
        long batchId = onlyBatch().getId();

        memoryRows.get(5L).setContent("用户刚改的地址正文");

        AssistantMemoryConsolidationService.ActionResult result = service.apply(TENANT, USER, batchId);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("跳过").contains("归档条 #5");
        assertThat(memoryRows.get(5L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(memoryRows.get(5L).getContent()).isEqualTo("用户刚改的地址正文");
        assertThat(batchRows.get(batchId).getArchivedCount()).isZero();
    }

    @Test
    void repeatedRestoreOnPartialReachesRestoredAfterConflictRemoved() {
        seed(3L, "周报格式固定为三段", "周报格式", "三段", "偏好", "写周报", null);
        seed(4L, "以后叫我老王", "称呼", "称呼老王", "偏好", "对话时", "call:name");
        when(configService.effective(TENANT)).thenReturn(cfg("1", Map.of("consolidate", "auto")));
        modelReplies.add(mergeReply(3L, 4L, "周报格式", "周报三段", "周报固定三段格式",
            "偏好", "写周报", List.of()));
        service.consolidate(TENANT, USER, AssistantMemoryConsolidationRules.TRIGGER_DAILY_5);
        long batchId = onlyBatch().getId();
        seed(9L, "称呼改为老李", "称呼", null, null, null, "call:name");

        AssistantMemoryConsolidationService.ActionResult first =
            service.restore(TENANT, USER, batchId);
        assertThat(first.ok()).isTrue();
        assertThat(first.message()).isEqualTo("部分还原：1 条因同主题冲突仍归档");
        assertThat(batchRows.get(batchId).getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_PARTIAL);
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ARCHIVED);

        memoryRows.remove(9L);

        AssistantMemoryConsolidationService.ActionResult second =
            service.restore(TENANT, USER, batchId);
        assertThat(second.ok()).isTrue();
        assertThat(second.message()).isEqualTo("已还原本次整理");
        assertThat(batchRows.get(batchId).getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_RESTORED);
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("周报格式固定为三段");
    }

    @Test
    void restorePreservesKeeperEditedByUserAfterApply() {
        long batchId = runPreviewMergeOfTwoMemories("以后称呼我老王");
        service.apply(TENANT, USER, batchId);
        memoryRows.get(3L).setTitle("用户改过标题");

        AssistantMemoryConsolidationService.ActionResult result =
            service.restore(TENANT, USER, batchId);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("部分还原");
        assertThat(memoryRows.get(3L).getTitle()).isEqualTo("用户改过标题");
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后称呼我老王");
        assertThat(batchRows.get(batchId).getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_PARTIAL);
    }

    @Test
    void legacyChangesWithoutSnapshotAreHandledExplicitlyOnApply() {
        seed(3L, "以后叫我老王", "称呼", "称呼老王", "偏好", "对话时", "call:name");
        seed(4L, "我的名字叫老王", "名字", null, null, null, null);
        String legacy = "{"
            + "\"merges\":[{"
            + "\"keeperId\":3,\"keeperTitle\":\"称呼\","
            + "\"before\":{\"title\":\"称呼\",\"summary\":\"称呼老王\",\"content\":\"以后叫我老王\","
            + "\"why\":\"偏好\",\"appliesWhen\":\"对话时\"},"
            + "\"after\":{\"title\":\"称呼\",\"summary\":\"称呼老王\",\"content\":\"以后称呼我老王\","
            + "\"why\":\"偏好\",\"appliesWhen\":\"对话时\"},"
            + "\"absorbed\":[{\"id\":4,\"title\":\"名字\",\"content\":\"我的名字叫老王\"}]}],"
            + "\"archived\":[],\"ruleDedup\":[],\"summaryText\":\"合并 1 组\"}";
        insertBatch(700L, AssistantMemoryConsolidationRules.ST_PREVIEW, legacy, new Date());

        AssistantMemoryConsolidationService.ActionResult result =
            service.apply(TENANT, USER, 700L);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("跳过").contains("被并入条 4").contains("快照缺少完整字段");
        assertThat(memoryRows.get(4L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ACTIVE);
        assertThat(memoryRows.get(3L).getContent()).isEqualTo("以后叫我老王");
    }

    @Test
    void legacyChangesWithoutSnapshotAreHandledExplicitlyOnRestore() {
        seed(5L, "临时记一下", "临时", null, null, null, null);
        memoryRows.get(5L).setStatus(AssistantMemoryFacts.ST_ARCHIVED);
        String legacy = "{\"merges\":[],\"archived\":[{\"id\":5,\"title\":\"临时\"}],"
            + "\"ruleDedup\":[],\"summaryText\":\"归档 1 条\"}";
        insertBatch(701L, AssistantMemoryConsolidationRules.ST_APPLIED, legacy, new Date());

        AssistantMemoryConsolidationService.ActionResult result =
            service.restore(TENANT, USER, 701L);

        assertThat(result.ok()).isTrue();
        assertThat(result.message()).contains("部分还原").contains("快照缺少完整字段");
        assertThat(memoryRows.get(5L).getStatus()).isEqualTo(AssistantMemoryFacts.ST_ARCHIVED);
        assertThat(batchRows.get(701L).getStatus()).isEqualTo(AssistantMemoryConsolidationRules.ST_PARTIAL);
    }
}
