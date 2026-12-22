package com.smartdock.assistant.config;

import com.smartdock.assistant.service.AssistantExpertService;
import com.smartdock.assistant.service.TenantAvailabilityGate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.system.domain.vo.SysTenantVo;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 预置专家种子启动器（专家模式一期）：启动时给已存在的租户幂等写入 3 个预置专家。
 *
 * <p>按 (tenant_id, slug) 先查再插且插入走 ON CONFLICT DO NOTHING——重复启动/多实例并发
 * 不重复插入、不覆盖租户改过的行；租户清单读取失败或为空只 warn 不阻断启动
 * （{@link TenantAvailabilityGate#listTenants} 读失败会吞掉异常回空清单，这里分不出「读失败」和「真没有租户」，
 * 所以空清单一律按 warn 记，2026-12-22 字面一致性核对 R3-P2-01 由 info 改 warn）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantExpertSeedRunner implements ApplicationRunner {

    private final TenantAvailabilityGate tenantAvailabilityGate;
    private final AssistantExpertService expertService;

    @Override
    public void run(ApplicationArguments args) {
        List<SysTenantVo> tenants = tenantAvailabilityGate.listTenants();
        if (tenants == null || tenants.isEmpty()) {
            log.warn("[ExpertSeed] 未发现可写入的租户（租户清单为空或读取失败），跳过预置专家种子");
            return;
        }
        int ok = 0;
        int failed = 0;
        for (SysTenantVo tenant : tenants) {
            if (tenant == null || tenant.getTenantId() == null || tenant.getTenantId().isBlank()) {
                continue;
            }
            try {
                expertService.seedBuiltinExperts(tenant.getTenantId());
                ok++;
            } catch (Exception e) {
                failed++;
                log.warn("[ExpertSeed] 租户预置专家种子写入失败 tenant={}: {}",
                    tenant.getTenantId(), e.getMessage());
            }
        }
        log.info("[ExpertSeed] 预置专家种子完成：成功租户 {} 个，失败 {} 个", ok, failed);
    }
}
