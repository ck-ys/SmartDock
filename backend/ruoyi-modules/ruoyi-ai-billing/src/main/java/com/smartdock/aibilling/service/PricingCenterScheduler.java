package com.smartdock.aibilling.service;

import com.baomidou.lock.annotation.Lock4j;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定价中心预约生效调度（2026-12-30 定价中心计划 §4.5）。
 *
 * <p>每分钟扫描 sys_config 的定价 .pending 键，到点按保存同样的校验/重算/通知/留痕流程应用；
 * {@code @Lock4j} 防多实例重复应用；失败由 {@link PricingCenterService#applyPending()}
 * 保留 pending 并记 error 日志，下轮重试。</p>
 *
 * <p>调度开关沿用 {@code AiBillingSchedulingConfig} 的 {@code @EnableScheduling}，不新增配置类。</p>
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PricingCenterScheduler {

    private final PricingCenterService pricingCenterService;

    /** 每分钟扫一次到点的预约变更 */
    @Scheduled(fixedDelay = 60000)
    @Lock4j(keys = {"'pricing-center-pending-apply'"})
    public void applyPendingJob() {
        try {
            int applied = pricingCenterService.applyPending();
            if (applied > 0) {
                log.info("[PricingCenterScheduler] 预约变更到点生效 {} 条", applied);
            }
        } catch (Exception e) {
            log.error("[PricingCenterScheduler] 扫描预约变更失败", e);
        }
    }
}
