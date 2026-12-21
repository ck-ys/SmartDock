package org.dromara.test.assistant;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantConfig;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryConsolidationBatch;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.mapper.AssistantConfigMapper;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper.ConsolidationCandidate;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0-T17 探针（P3-2 自动整理触发条件真库）：候选扫描 SQL 在实验库上能跑出预期——
 * ① 生效记忆 40 条（同人同时满足两条取 COUNT_40）；② 2 条 + 近 24 小时本人发言 5 条 → DAILY_5；
 * ③ 近 24 小时有批次（任何状态）→ 不命中；④ 租户记忆关 / 个人关 → 不命中。
 * 只在实验库跑（@Tag("p0probe")），本席（P3 后端）连不了库，只写不跑，由主代理在实验库执行。
 */
@Tag("p0probe")
@SpringBootTest
class P17MemoryConsolidationTriggerProbeTest {

    private static final String TENANT = "p17probe";
    private static final String TENANT_OFF = "p17probe0";
    private static final Long U40 = 17001L;
    private static final Long UDAILY = 17002L;
    private static final Long URECENT = 17003L;
    private static final Long UPREF_OFF = 17004L;
    private static final Long UOFF = 17005L;
    private static final Long UBOTH = 17006L;

    @Autowired
    AssistantMemoryConsolidationBatchMapper batchMapper;
    @Autowired
    AssistantMemoryMapper memoryMapper;
    @Autowired
    AssistantMessageMapper messageMapper;
    @Autowired
    AssistantMemoryPrefMapper prefMapper;
    @Autowired
    AssistantConfigMapper configMapper;

    @BeforeEach
    void seedTenants() {
        upsertTenantConfig(TENANT, "1");
        upsertTenantConfig(TENANT_OFF, "0");
    }

    @AfterEach
    void cleanup() {
        for (Long user : List.of(U40, UDAILY, URECENT, UPREF_OFF, UBOTH)) {
            purge(TENANT, user);
        }
        purge(TENANT_OFF, UOFF);
        configMapper.deleteById(TENANT);
        configMapper.deleteById(TENANT_OFF);
    }

    private void upsertTenantConfig(String tenantId, String memoryEnabled) {
        AssistantConfig c = new AssistantConfig();
        c.setTenantId(tenantId);
        c.setMemoryEnabled(memoryEnabled);
        configMapper.upsert(c);
    }

    private void purge(String tenantId, Long userId) {
        memoryMapper.purgeUser(tenantId, userId);
        messageMapper.purgeUser(tenantId, userId);
        batchMapper.purgeUser(tenantId, userId);
        prefMapper.purgeUser(tenantId, userId);
    }

    private void insertMemories(String tenantId, Long userId, int count) {
        long now = System.currentTimeMillis();
        for (int i = 1; i <= count; i++) {
            AssistantMemory m = new AssistantMemory();
            m.setId(IdWorker.getId());
            m.setTenantId(tenantId);
            m.setUserId(userId);
            m.setContent("探针记忆第" + i + "条：内容各自不同" + i);
            m.setTitle("探针" + i);
            m.setSource("AI");
            m.setMemoryType("reference");
            m.setStatus("ACTIVE");
            m.setDelFlag("0");
            m.setCreateTime(new Date(now));
            m.setUpdateTime(new Date(now));
            memoryMapper.insert(m);
        }
    }

    private void insertUserMessages(String tenantId, Long userId, int count) {
        long now = System.currentTimeMillis();
        for (int i = 1; i <= count; i++) {
            AssistantMessage msg = new AssistantMessage();
            msg.setId(IdWorker.getId());
            msg.setTenantId(tenantId);
            msg.setUserId(userId);
            msg.setConversationId(1L);
            msg.setRole("user");
            msg.setContent("探针发言" + i);
            msg.setCreateTime(new Date(now));
            messageMapper.insert(msg);
        }
    }

    private void insertRecentBatch(Long userId, String status) {
        long now = System.currentTimeMillis();
        AssistantMemoryConsolidationBatch b = new AssistantMemoryConsolidationBatch();
        b.setId(IdWorker.getId());
        b.setTenantId(TENANT);
        b.setUserId(userId);
        b.setTriggerReason("DAILY_5");
        b.setMode("PREVIEW");
        b.setStatus(status);
        b.setSnapshotCount(2);
        b.setMergedGroups(0);
        b.setArchivedCount(0);
        b.setRuleDedupCount(0);
        b.setModelCalls(0);
        b.setCreateTime(new Date(now));
        b.setUpdateTime(new Date(now));
        b.setDelFlag("0");
        batchMapper.insert(b);
    }

    private List<ConsolidationCandidate> candidates(String tenantId, Long userId) {
        List<ConsolidationCandidate> all = batchMapper.listCandidates(20, tenantId);
        return all.stream().filter(c -> userId.equals(c.getUserId())).toList();
    }

    @Test
    void count40CandidateIsHitAndNotDaily5() {
        insertMemories(TENANT, U40, 40);

        List<ConsolidationCandidate> hits = candidates(TENANT, U40);

        assertEquals(1, hits.size(), "生效记忆 40 条应命中候选");
        assertEquals(TENANT, hits.get(0).getTenantId());
        assertEquals("COUNT_40", hits.get(0).getTriggerReason());
    }

    @Test
    void daily5CandidateIsHitWhenTwoMemoriesAndFiveRecentUserMessages() {
        insertMemories(TENANT, UDAILY, 2);
        insertUserMessages(TENANT, UDAILY, 5);

        List<ConsolidationCandidate> hits = candidates(TENANT, UDAILY);

        assertEquals(1, hits.size(), "2 条生效记忆 + 近 24 小时 5 条本人发言应命中 DAILY_5");
        assertEquals("DAILY_5", hits.get(0).getTriggerReason());
    }

    @Test
    void recentBatchSuppressesCandidate() {
        insertMemories(TENANT, UDAILY, 2);
        insertUserMessages(TENANT, UDAILY, 5);
        insertMemories(TENANT, URECENT, 2);
        insertUserMessages(TENANT, URECENT, 5);
        insertRecentBatch(URECENT, "APPLIED");

        assertTrue(candidates(TENANT, UDAILY).stream().anyMatch(c -> "DAILY_5".equals(c.getTriggerReason())),
            "正对照：同租户无近 24h 批次的 UDAILY 必须命中");
        assertTrue(candidates(TENANT, URECENT).isEmpty(), "近 24 小时已有批次（任何状态）的人不应再命中");
    }

    @Test
    void userPrefOffSuppressesCandidate() {
        insertMemories(TENANT, U40, 40);
        insertMemories(TENANT, UPREF_OFF, 40);
        prefMapper.upsertOwn(IdWorker.getId(), TENANT, UPREF_OFF, "0", new Date());

        assertTrue(candidates(TENANT, U40).stream().anyMatch(c -> "COUNT_40".equals(c.getTriggerReason())),
            "正对照：同租户未关个人开关的 U40 必须命中");
        assertTrue(candidates(TENANT, UPREF_OFF).isEmpty(), "assistant_memory_pref.enabled='0' 的人不应命中");
    }

    @Test
    void tenantMemoryOffSuppressesCandidate() {
        insertMemories(TENANT, UDAILY, 2);
        insertUserMessages(TENANT, UDAILY, 5);
        insertMemories(TENANT_OFF, UOFF, 40);

        assertTrue(candidates(TENANT, UDAILY).stream().anyMatch(c -> "DAILY_5".equals(c.getTriggerReason())),
            "正对照：租户记忆开着的 UDAILY 必须命中");
        assertTrue(batchMapper.listCandidates(20, TENANT_OFF).isEmpty(),
            "assistant_config.memory_enabled='0' 的租户不应有任何候选");
    }

    @Test
    void count40WinsWhenBothConditionsMatch() {
        insertMemories(TENANT, UBOTH, 40);
        insertUserMessages(TENANT, UBOTH, 5);

        List<ConsolidationCandidate> hits = candidates(TENANT, UBOTH);

        assertEquals(1, hits.size());
        assertEquals("COUNT_40", hits.get(0).getTriggerReason(), "两条都满足时必须取 COUNT_40");
        assertNotNull(hits.get(0).getTenantId());
        assertNotNull(hits.get(0).getUserId());
    }
}
