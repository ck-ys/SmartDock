package com.smartdock.market.service;

import com.smartdock.market.domain.ExtensionKindHandler;
import com.smartdock.market.domain.SysExtension;
import com.smartdock.market.mapper.ThemeConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 主题扩展处理器。
 *
 * <p>Q1.3（2026-12-29 缺陷审计）：主题卡已下架，装 / 启停 / 卸载不再写删租户
 * {@code ui.theme.palette} 配置行，也不再清 sys_config 缓存；保留类与 kind 映射，
 * 让历史已安装的主题扩展仍能被市场正常停用、卸载（坏载荷也不阻断）。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ThemeExtensionHandler implements ExtensionKindHandler {

    /** 保留依赖兼容旧装配与测试构造；下架后不再使用 */
    private final ThemeConfigMapper themeConfigMapper;

    @Override
    public String kind() {
        return SysExtension.KIND_THEME;
    }

    @Override
    public String install(SysExtension ext, String tenantId, Long userId) {
        log.debug("主题扩展已下架，跳过安装写入：tenant={}, extKey={}", tenantId,
            ext == null ? null : ext.getExtKey());
        return null;
    }

    @Override
    public void setEnabled(SysExtension ext, String tenantId, boolean enabled) {
        log.debug("主题扩展已下架，跳过启停写入：tenant={}, enabled={}", tenantId, enabled);
    }

    @Override
    public void uninstall(SysExtension ext, String tenantId) {
        log.debug("主题扩展已下架，跳过卸载写入：tenant={}, extKey={}", tenantId,
            ext == null ? null : ext.getExtKey());
    }
}
