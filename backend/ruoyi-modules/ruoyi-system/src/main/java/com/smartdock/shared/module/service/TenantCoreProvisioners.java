package com.smartdock.shared.module.service;

import com.smartdock.shared.module.domain.TenantCoreProvisioner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;

/**
 * 建租户时跑一遍全部 {@link TenantCoreProvisioner}：按 order 从小到大，同序按类名，保证每次顺序一致。
 *
 * <p>在 {@code SysTenantServiceImpl.insertByBo} 的事务里调用；任何一个抛异常都原样往外传，让整个建租户回滚——
 * 新租户缺了核心数据（比如没有模块开关行）比建不出来更糟。</p>
 *
 * <p>用 {@link ObjectProvider} 延迟取实现类：实现类分散在各模块，里面可能又依赖租户服务，
 * 直接注成 List 会在启动时绕成循环依赖。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantCoreProvisioners {

    private final ObjectProvider<TenantCoreProvisioner> provisioners;

    /**
     * 按顺序给新租户补核心数据。
     *
     * @param tenantId 新租户（显式传：这时线程上没有租户上下文）
     */
    public void runAll(String tenantId) {
        int count = 0;
        for (TenantCoreProvisioner provisioner : ordered()) {
            provisioner.provision(tenantId);
            count++;
        }
        log.info("新租户核心初始化完成：tenant={} provisioners={}", tenantId, count);
    }

    private List<TenantCoreProvisioner> ordered() {
        return provisioners.orderedStream()
            .sorted(Comparator.comparingInt(TenantCoreProvisioner::order)
                .thenComparing(p -> p.getClass().getName()))
            .toList();
    }
}
