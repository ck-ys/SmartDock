package com.smartdock.shared.module.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.shared.module.domain.ModuleRegistry;
import com.smartdock.shared.module.domain.SysModule;
import com.smartdock.shared.module.domain.TenantCoreProvisioner;
import com.smartdock.shared.module.mapper.SysModuleMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * 新建租户时补五个模块的开关行，全部按「关」——新租户从零开始，要哪个开哪个。
 *
 * <p>它是{@link TenantCoreProvisioner} 里排最前面的一个（order = 0）：别的初始化可能要读模块状态，
 * 开关行必须先在。调用方（SysTenantServiceImpl.insertByBo）没有设置动态租户，线程上没有租户上下文：
 * 这里显式写 tenantId，不依赖租户插件。重复调用不会重复插。</p>
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
public class ModuleTenantProvisioningHandler implements TenantCoreProvisioner {

    private final SysModuleMapper moduleMapper;

    @Override
    public int order() {
        return 0;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void provision(String tenantId) {
        Set<String> existing = moduleMapper.selectByTenant(tenantId).stream()
            .map(SysModule::getModuleKey).collect(Collectors.toSet());
        for (String key : ModuleRegistry.moduleKeys()) {
            if (existing.contains(key)) {
                continue;
            }
            SysModule row = new SysModule();
            row.setId(IdWorker.getId());
            row.setTenantId(tenantId);
            row.setModuleKey(key);
            row.setStatus(ModuleGateImpl.CLOSED);
            row.setVersion(0L);
            moduleMapper.insertRow(row);
        }
    }
}
