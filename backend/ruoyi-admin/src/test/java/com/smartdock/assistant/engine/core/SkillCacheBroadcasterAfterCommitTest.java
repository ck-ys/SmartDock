package com.smartdock.assistant.engine.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 技能缓存失效广播必须等事务提交后再发（2026-12-15 终审 hy4fh P2）。
 *
 * <p>市场安装 / 启停 / 卸载是 {@code @Transactional}，处理器在事务内调
 * {@link SkillCacheBroadcaster#publishReload(String)}。提交前广播时，别的实例收到后会清缓存，
 * 若正好在提交前读库，会把旧技能集合重新灌进缓存（30 秒 TTL 内都是旧数据）。
 * 修法：有事务同步时登记 afterCommit；没有事务时保持立即失效。</p>
 *
 * <p>红绿验证：修前事务内调用会立刻把 {@code DatabaseSkillRepository.GEN} 加一 → 本测试红；
 * 修后提交前不变、afterCommit 后加一。事务外路径仍然立即加一。</p>
 *
 * @author smartdock
 */
@Tag("local")
class SkillCacheBroadcasterAfterCommitTest {

    private static final AtomicInteger BROADCASTS = new AtomicInteger();

    @BeforeEach
    void stubPublisher() {
        BROADCASTS.set(0);
        // 不碰 RedisUtils：它静态初始化时依赖 Spring 容器；替换发布器只验证本机失效与广播时机
        SkillCacheBroadcaster.reloadPublisher = tenantId -> BROADCASTS.incrementAndGet();
    }

    @AfterEach
    void clearTxSync() {
        SkillCacheBroadcaster.reloadPublisher = SkillCacheBroadcaster::publishViaRedis;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 事务内_提交前不失效_提交后才失效() {
        long before = DatabaseSkillRepository.GEN.get();
        TransactionSynchronizationManager.initSynchronization();

        SkillCacheBroadcaster.publishReload("000000");
        assertEquals(before, DatabaseSkillRepository.GEN.get(),
            "事务还没提交就失效缓存：别的实例会趁提交前把旧技能重新灌进缓存");
        assertEquals(0, BROADCASTS.get(), "事务未提交不应广播");

        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, syncs.size(), "事务内调用应登记一个 afterCommit 回调");
        syncs.forEach(TransactionSynchronization::afterCommit);
        assertEquals(before + 1, DatabaseSkillRepository.GEN.get(), "提交后应真正失效缓存");
        assertEquals(1, BROADCASTS.get(), "提交后应广播一次");
    }

    @Test
    void 事务外_仍然立即失效() {
        long before = DatabaseSkillRepository.GEN.get();
        SkillCacheBroadcaster.publishReload("000000");
        assertTrue(DatabaseSkillRepository.GEN.get() > before, "非事务路径不能因为改造变得不失效");
        assertEquals(1, BROADCASTS.get(), "非事务路径应立即广播一次");
    }
}
