package com.smartdock.shared.demo.service;

import com.baomidou.lock.annotation.Lock4j;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 演示模式每日 04:00 数据复原定时任务（对应顶栏文案「数据每天 04:00 自动复原」）。
 *
 * <p>跨实例用 {@code @Lock4j} 互斥；复位逻辑在 {@link DemoDataResetService} 里只针对演示账号自身，
 * 异常吞掉只记日志，不影响其他调度任务。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DemoDataResetJob {

    private final DemoDataResetService resetService;

    @Lock4j(name = "demo-data-reset-daily", keys = {"'demo-data-reset-daily'"})
    @Scheduled(cron = "0 0 4 * * ?", zone = "Asia/Shanghai")
    public void resetDaily() {
        try {
            DemoDataResetService.ResetSummary r = resetService.resetNow();
            log.info("[DemoDataResetJob] 04:00 复原完成：清理 {} 行", r.deletedRows());
        } catch (Exception e) {
            log.warn("[DemoDataResetJob] 04:00 复原失败（不影响服务运行）：{}", e.getMessage());
        }
    }
}
