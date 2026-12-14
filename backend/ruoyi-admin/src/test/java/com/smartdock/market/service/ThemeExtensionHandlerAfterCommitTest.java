package com.smartdock.market.service;

import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.mapper.ThemeConfigMapper;
import org.dromara.common.core.constant.CacheNames;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 主题处理器的事务内缓存清理也必须推迟到提交后（2026-12-15 终审 hy4fh P2 同类）。
 *
 * <p>市场安装主题在 {@code @Transactional} 里调 {@code upsertPalette}；提交前清 sys_config
 * 缓存，另一个请求可能在提交前把旧值读回缓存。红绿：修前 install 当场调 CacheUtils.evict → 红。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ThemeExtensionHandlerAfterCommitTest {

    private static final List<String> EVICTED = new ArrayList<>();

    @BeforeEach
    void stubEvictor() {
        EVICTED.clear();
        // 不碰 CacheUtils：它静态初始化时依赖 Spring 容器；替换清理器只验证清理时机
        ThemeExtensionHandler.configEvictor = (cache, key) -> EVICTED.add(cache + "|" + key);
    }

    @AfterEach
    void clearTxSync() {
        ThemeExtensionHandler.configEvictor = null;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 事务内安装主题_提交前不清缓存_提交后清一次() {
        ThemeConfigMapper mapper = mock(ThemeConfigMapper.class);
        ThemeExtensionHandler handler = new ThemeExtensionHandler(mapper);
        SysExtension ext = new SysExtension();
        ext.setExtKey("theme-warm");
        ext.setPayload("{\"palette\":\"warm\"}");

        TransactionSynchronizationManager.initSynchronization();
        handler.install(ext, "000000", 1L);
        assertTrue(EVICTED.isEmpty(), "事务还没提交就清缓存：别的读请求会把旧色板重新灌进缓存");

        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        assertEquals(1, syncs.size(), "事务内调用应登记一个 afterCommit 回调");
        syncs.forEach(TransactionSynchronization::afterCommit);
        assertEquals(List.of(CacheNames.SYS_CONFIG + "|ui.theme.palette"), EVICTED, "提交后应清一次 sys_config 缓存");
    }

    @Test
    void 非事务卸载主题_立即清一次() {
        ThemeConfigMapper mapper = mock(ThemeConfigMapper.class);
        ThemeExtensionHandler handler = new ThemeExtensionHandler(mapper);
        SysExtension ext = new SysExtension();
        ext.setExtKey("theme-warm");
        ext.setPayload("{\"palette\":\"warm\"}");

        handler.uninstall(ext, "000000");
        assertEquals(List.of(CacheNames.SYS_CONFIG + "|ui.theme.palette"), EVICTED, "非事务路径不能因为改造变得不清缓存");
    }
}
