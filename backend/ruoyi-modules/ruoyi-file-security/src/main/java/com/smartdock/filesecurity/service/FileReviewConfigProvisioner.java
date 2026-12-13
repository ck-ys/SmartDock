package com.smartdock.filesecurity.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.smartdock.domain.FileReviewConfig;
import com.smartdock.fileguard.FileGuardCheckerImpl;
import com.smartdock.mapper.FileReviewConfigMapper;
import com.smartdock.shared.module.domain.TenantCoreProvisioner;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 新建租户时给文件审核补一行默认配置（平台转向 STEP 0「文件安全默认行」，主审回修 2026-12-14）。
 *
 * <p>为什么必须有这一行：{@code FileReviewConfigService.getEffective()} 查不到行时按「功能关闭」兜底，
 * 审查闸对这个租户的上传直接放行。迁移脚本第 8 节给存量租户补过行，但迁移之后新建的租户没人管——
 * 活体实测：新建的租户 {@code file_review_config} 是 0 行，而计划门禁 18 要求「新租户首传必须进 file_review」。</p>
 *
 * <p>口径与迁移脚本第 8 节一致：审核开着、类目 DOCUMENT,IMAGE、file-guard 只观察不拦、深扫上限 50MB。
 * 重复调用不会重复插。线程上不保证有租户上下文：显式写 tenantId、绕开租户插件。</p>
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
public class FileReviewConfigProvisioner implements TenantCoreProvisioner {

    private final FileReviewConfigMapper configMapper;

    /** 排在模块开关行（0）之后；数字本身没有别的含义 */
    static final int ORDER = 300;

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void provision(String tenantId) {
        Long existing = configMapper.selectCount(
            Wrappers.lambdaQuery(FileReviewConfig.class).eq(FileReviewConfig::getTenantId, tenantId));
        if (existing != null && existing > 0) {
            return;
        }
        FileReviewConfig cfg = new FileReviewConfig();
        cfg.setTenantId(tenantId);
        cfg.setEnabled("1");
        cfg.setCategories("DOCUMENT,IMAGE");
        cfg.setGuardMode(FileGuardCheckerImpl.MODE_OBSERVE);
        cfg.setGuardDeepScanMaxMb(FileGuardCheckerImpl.DEFAULT_DEEP_SCAN_MAX_MB);
        configMapper.insert(cfg);
    }
}
