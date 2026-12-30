package com.smartdock.market.service;

import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.mapper.ThemeConfigMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Q1.3（2026-12-29 缺陷审计）：主题卡已下架，{@link ThemeExtensionHandler} 不再写 sys_config。
 *
 * <p>历史背景：本类原钉「事务内安装主题提交后才清缓存」；主题卡下架后写路径整体停用，
 * 改为钉「装 / 启停 / 卸都不写配置、不登记清缓存回调，历史坏载荷也不阻断市场操作」。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ThemeExtensionHandlerAfterCommitTest {

    private static final String TENANT = "000000";

    @AfterEach
    void clearTxSync() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void 主题安装启停卸载均不再写sys_config_也不清缓存() {
        ThemeConfigMapper mapper = mock(ThemeConfigMapper.class);
        ThemeExtensionHandler handler = new ThemeExtensionHandler(mapper);
        SysExtension ext = new SysExtension();
        ext.setExtKey("theme-warm");
        ext.setPayload("{\"palette\":\"warm\"}");

        TransactionSynchronizationManager.initSynchronization();
        handler.install(ext, TENANT, 1L);
        handler.setEnabled(ext, TENANT, true);
        handler.setEnabled(ext, TENANT, false);
        handler.uninstall(ext, TENANT);
        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty(),
            "主题已下架：不应再登记清缓存回调");
        verifyNoInteractions(mapper);
    }

    @Test
    void 历史主题扩展坏载荷也能停用卸载_不阻断市场操作() {
        ThemeConfigMapper mapper = mock(ThemeConfigMapper.class);
        ThemeExtensionHandler handler = new ThemeExtensionHandler(mapper);
        SysExtension bad = new SysExtension();
        bad.setExtKey("theme-legacy");
        bad.setPayload("not-json");

        assertDoesNotThrow(() -> handler.install(bad, TENANT, 1L));
        assertDoesNotThrow(() -> handler.setEnabled(bad, TENANT, false));
        assertDoesNotThrow(() -> handler.uninstall(bad, TENANT));
        verifyNoInteractions(mapper);
    }
}
