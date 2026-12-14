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
 * <p>为什么不走 {@code ISysConfigService.selectConfigByKey}：它的缓存键只有 configKey、不含租户，
 * 而 sys_config 是按租户隔离的（唯一索引 tenant_id + config_key）——A 租户改一次，
 * B 租户会读到 A 的值。这里每次直查一行（走 tenant_id + config_key 唯一索引，租户插件自动加条件），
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
