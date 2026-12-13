package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.domain.TenantWallet;
import com.smartdock.mapper.TenantWalletMapper;
import com.smartdock.shared.module.domain.TenantCoreProvisioner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 新建租户的计费核心数据：一行主钱包（余额 0）。
 *
 * <p>计划 §3.6 ④「新租户 provisioning 一次建出可用租户」：钱包是核心表（不随计费模块开关走），
 * 租户建起来就该有一行主钱包，第一个账号配好模型后能直接对话；不给体验金，余额 0 由表默认值兜住，
 * 其余列（币种 CNY / 状态 ACTIVE / 阈值 1.00 / 禁透支 / 版本 0）同样跟表走——这里只写
 * tenantId 与 walletType，列口径和 DDL 永远同源。</p>
 *
 * <p>幂等：已有 MAIN 钱包就跳过；建租户事务没有租户上下文，tenantId 必须显式写进实体，
 * 不能依赖租户插件自动填充。异常向上传——provisioning 失败要回滚建租户，不吞。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BillingCoreProvisioner implements TenantCoreProvisioner {

    /** 主钱包类型（与 tenant_wallet.wallet_type 值域一致） */
    private static final String WALLET_TYPE_MAIN = "MAIN";

    /** 租户钱包 Mapper（本表关闭租户拦截器，SQL 自带 tenant_id） */
    private final TenantWalletMapper walletMapper;

    @Override
    public int order() {
        return 200;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void provision(String tenantId) {
        if (StringUtils.isBlank(tenantId)) {
            throw new IllegalArgumentException("新建租户钱包缺少 tenantId");
        }
        Long existing = walletMapper.selectCount(new LambdaQueryWrapper<TenantWallet>()
            .eq(TenantWallet::getTenantId, tenantId)
            .eq(TenantWallet::getWalletType, WALLET_TYPE_MAIN)
            .eq(TenantWallet::getDelFlag, "0"));
        if (existing != null && existing > 0) {
            return;
        }
        TenantWallet wallet = new TenantWallet();
        // 建租户事务里没有租户上下文：显式写，防止租户插件/自动填充把归属弄错
        wallet.setTenantId(tenantId);
        wallet.setWalletType(WALLET_TYPE_MAIN);
        walletMapper.insert(wallet);
        log.info("[BillingProvisioner] 新租户主钱包已建 tenant={} walletId={}", tenantId, wallet.getWalletId());
    }
}
