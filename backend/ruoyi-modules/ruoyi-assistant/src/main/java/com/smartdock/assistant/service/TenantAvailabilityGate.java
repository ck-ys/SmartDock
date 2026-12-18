package com.smartdock.assistant.service;

import org.dromara.common.core.constant.TenantConstants;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.bo.SysTenantBo;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.system.service.ISysTenantService;
import org.dromara.system.service.SysTenantLoginChecker;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;

/**
 * 租户可用状态闸（Q20-1）：后台任务认领/开跑/摘要推送前检查租户是否启用且未到期。
 * 默认租户 000000 按既有口径豁免。
 */
@Service
@RequiredArgsConstructor
public class TenantAvailabilityGate {

    private final ISysTenantService tenantService;

    public SysTenantVo tenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return null;
        }
        try {
            return TenantHelper.ignore(() -> tenantService.queryByTenantId(tenantId));
        } catch (Exception e) {
            return null;
        }
    }

    public boolean isAvailable(String tenantId) {
        if (TenantConstants.DEFAULT_TENANT_ID.equals(tenantId)) {
            return true;
        }
        return SysTenantLoginChecker.isLoginable(tenant(tenantId), new Date());
    }

    public void assertAvailable(String tenantId) {
        if (!isAvailable(tenantId)) {
            throw new ServiceException("租户已停用或已到期，当前不可执行", 403);
        }
    }

    public boolean isExpiringWithin(SysTenantVo tenant) {
        return SysTenantLoginChecker.isExpiringWithin(tenant, new Date());
    }

    public List<SysTenantVo> listTenants() {
        try {
            return TenantHelper.ignore(() -> tenantService.queryList(new SysTenantBo()));
        } catch (Exception e) {
            return List.of();
        }
    }
}
