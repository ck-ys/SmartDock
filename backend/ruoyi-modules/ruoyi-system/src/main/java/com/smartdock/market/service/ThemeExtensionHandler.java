package com.smartdock.market.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.mapper.ThemeConfigMapper;
import com.smartdock.shared.ui.ThemePalettes;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.constant.CacheNames;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.redis.utils.CacheUtils;
import org.dromara.system.domain.SysConfig;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;
import java.util.function.BiConsumer;

/**
 * 主题扩展处理器（平台转向 B6，2026-12-14）：装 / 启停 / 卸载都是对租户
 * {@code ui.theme.palette} 参数行（sys_config，按租户隔离）的动作。
 *
 * <p>装 / 更新 = upsert 本租户色板行（没有就建，有就改，写完清 sys_config 缓存）；
 * 停用 = 删这一行（回到包默认暖纸，安装行保留）；卸载 = 同样删行（安装行由市场服务删）。
 * 色板归一化直接用 {@link ThemePalettes}，认不出的值报人话错，不静默猜。</p>
 *
 * <p>SQL 走 {@link ThemeConfigMapper}（显式租户条件，绕开租户插件），处理器契约里
 * tenantId 全部显式传入。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ThemeExtensionHandler implements ExtensionKindHandler {

    /** 缓存清理钩子（空则走 CacheUtils；单测可替换，避免未起 Spring 时初始化 CacheUtils 静态缓存管理器） */
    static volatile BiConsumer<String, String> configEvictor;

    private final ThemeConfigMapper themeConfigMapper;

    @Override
    public String kind() {
        return SysExtension.KIND_THEME;
    }

    @Override
    public String install(SysExtension ext, String tenantId, Long userId) {
        upsertPalette(ext, tenantId);
        return null;
    }

    @Override
    public void setEnabled(SysExtension ext, String tenantId, boolean enabled) {
        if (enabled) {
            upsertPalette(ext, tenantId);
        } else {
            removePalette(tenantId);
        }
    }

    @Override
    public void uninstall(SysExtension ext, String tenantId) {
        removePalette(tenantId);
    }

    /** 载荷里的 palette 写进租户参数行；色板名认不出直接拒绝（不把人锁进坏样式） */
    private void upsertPalette(SysExtension ext, String tenantId) {
        String palette = readPalette(ext);
        SysConfig existing = themeConfigMapper.selectTenantConfig(tenantId, ThemePalettes.TENANT_CONFIG_KEY);
        Date now = new Date();
        if (existing == null) {
            themeConfigMapper.insertTenantConfig(IdWorker.getId(), tenantId, "租户默认外观色板",
                ThemePalettes.TENANT_CONFIG_KEY, palette, now);
        } else {
            themeConfigMapper.updateTenantConfigValue(palette, tenantId, ThemePalettes.TENANT_CONFIG_KEY, now);
        }
        evictConfigAfterCommit();
    }

    private void removePalette(String tenantId) {
        themeConfigMapper.deleteTenantConfig(tenantId, ThemePalettes.TENANT_CONFIG_KEY);
        evictConfigAfterCommit();
    }

    /** 市场写路径在事务内：提交前清缓存会被别的读请求用旧行重新灌满（终审 hy4fh P2） */
    private void evictConfigAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictConfig();
                }
            });
        } else {
            evictConfig();
        }
    }

    private void evictConfig() {
        if (configEvictor != null) {
            configEvictor.accept(CacheNames.SYS_CONFIG, ThemePalettes.TENANT_CONFIG_KEY);
        } else {
            CacheUtils.evict(CacheNames.SYS_CONFIG, ThemePalettes.TENANT_CONFIG_KEY);
        }
    }

    private static String readPalette(SysExtension ext) {
        String palette;
        try {
            JsonNode payload = new ObjectMapper().readTree(ext.getPayload() == null ? "" : ext.getPayload());
            palette = payload.get("palette") == null ? null : payload.get("palette").asText();
        } catch (Exception badPayload) {
            throw new ServiceException("「" + ext.getExtKey() + "」的主题载荷不是合法 JSON，装不了");
        }
        String normalized = ThemePalettes.normalize(palette);
        if (normalized == null) {
            throw new ServiceException("「" + ext.getExtKey() + "」的色板名只支持 warm / cool，收到：" + palette);
        }
        return normalized;
    }
}
