package com.smartdock.shared.ui.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.shared.ui.ThemePalettes;
import lombok.RequiredArgsConstructor;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.mapper.SysConfigMapper;
import org.springframework.stereotype.Service;

/**
 * 读租户默认色板（平台转向 Q4，2026-12-14）。
 *
 * <p>为什么不走 {@code ISysConfigService.selectConfigByKey}：它带 Spring Cache，租户隔离靠
 * {@code TenantSpringCacheManager} 在取 cache 时拼 {@code tenantId:} 前缀，而不是靠缓存键；
 * 一旦调用落在 {@code TenantHelper.ignore} 上下文（或无租户上下文的线程），该管理器直接返回
 * 全局 cache，同名的 {@code ui.theme.palette} 就会跨租户串读。色板是每租户单值的配置，
 * 这里每次直查一行（走 tenant_id + config_key 唯一索引，租户插件自动加条件）最稳，
 * 只在登录拿用户信息时读一次，代价可忽略。</p>
 */
@Service
@RequiredArgsConstructor
public class ThemePaletteService {

    private final SysConfigMapper sysConfigMapper;

    /**
     * 当前租户的默认色板；没配 / 配错返回 null（调用方回落到包默认暖纸）。
     */
    public String tenantDefault() {
        SysConfig config = sysConfigMapper.selectOne(new LambdaQueryWrapper<SysConfig>()
            .eq(SysConfig::getConfigKey, ThemePalettes.TENANT_CONFIG_KEY));
        return config == null ? null : ThemePalettes.normalize(config.getConfigValue());
    }
}
