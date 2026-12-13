package com.smartdock.risk.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.domain.ModuleProvisioningHandler;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import com.smartdock.risk.domain.RiskRule;
import com.smartdock.risk.mapper.RiskRuleMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 风控的默认规则：某个租户第一次打开「风控」时，从默认租户抄一份过来。
 *
 * <p>平台转向（2026-12-14 主审回修）以前它挂在「建租户」上无条件跑：新租户五个模块全关，
 * 名下却先有了 8 条风控规则；默认租户没有规则时它直接抛异常，整个建租户跟着回滚——
 * 一个没有演示数据的干净新装里根本建不了租户。现在只由 {@code ModuleSwitchService} 在
 * 「打开风控」的事务里调用（{@link ModuleProvisioningHandler}）：抛异常只回滚这一次「开风控」。</p>
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
public class RiskTenantProvisioningHandler implements ModuleProvisioningHandler {

    private final RiskRuleMapper ruleMapper;

    @Override
    public String moduleKey() {
        return ModuleKeys.RISK;
    }

    /**
     * 幂等：这个租户已经有规则就什么都不做（关了再开不会补第二遍，也不会盖掉租户自己改过的规则）。
     * 线程上不保证有租户上下文：查询和写入都显式带租户、绕开租户插件。
     */
    @Override
    public void provision(String tenantId) {
        Long owned = TenantHelper.ignore(() -> ruleMapper.selectCount(
            new LambdaQueryWrapper<RiskRule>().eq(RiskRule::getTenantId, tenantId)));
        if (owned != null && owned > 0) {
            return;
        }
        List<RiskRule> defaultRules = TenantHelper.ignore(() -> ruleMapper.selectList(
            new LambdaQueryWrapper<RiskRule>()
                .eq(RiskRule::getTenantId, TenantConstants.DEFAULT_TENANT_ID)
                .orderByAsc(RiskRule::getRuleId)
        ));
        if (defaultRules.isEmpty()) {
            throw new ServiceException("默认租户未配置风控规则，无法创建安全基线");
        }

        List<RiskRule> tenantRules = defaultRules.stream()
            .map(rule -> copyForTenant(rule, tenantId))
            .toList();
        boolean inserted = TenantHelper.ignore(() -> ruleMapper.insertBatch(tenantRules));
        if (!inserted) {
            throw new ServiceException("风控默认规则写入失败，这次没有打开风控，请稍后重试");
        }
    }

    private RiskRule copyForTenant(RiskRule source, String tenantId) {
        RiskRule target = new RiskRule();
        target.setTenantId(tenantId);
        target.setEventType(source.getEventType());
        target.setRuleScope(source.getRuleScope());
        target.setWeight(source.getWeight());
        target.setEnabled(source.getEnabled());
        target.setThresholdL1(source.getThresholdL1());
        target.setThresholdL2(source.getThresholdL2());
        target.setThresholdL3(source.getThresholdL3());
        target.setThresholdL4(source.getThresholdL4());
        target.setWindowMinutes(source.getWindowMinutes());
        target.setDescription(source.getDescription());
        return target;
    }
}
