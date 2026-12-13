package com.smartdock.aibilling.service;

import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.StringUtils;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 计费模块闸：这个租户的计费模块是不是开着。
 *
 * <p>口径与工具面相反，读不出来时<b>按开处理</b>：计费闸读不到状态时若当作「关」，
 * 计费开着的那一瞬所有调用都会落成 PAUSED（不扣费）=白送额度；按开处理只是多扣一次
 * 本该扣的钱，方向是可解释的。读失败会打一条 warn，运维能看见。</p>
 *
 * <p>租户为空一律按关：定时任务 / 异步线程没有租户上下文时，调用方必须显式传 tenantId，
 * 不能靠框架上下文猜。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BillingGate {

    /** 业务模块读口（状态按请求直读库，不做本地缓存） */
    private final ModuleGate moduleGate;

    /**
     * 该租户的计费模块是否开着。
     *
     * @param tenantId 租户；为空返回 false
     * @return true=开着（正常计费）
     */
    public boolean isOpen(String tenantId) {
        if (StringUtils.isBlank(tenantId)) {
            return false;
        }
        try {
            Map<String, Boolean> status = moduleGate.statusByModule(tenantId);
            return status != null && Boolean.TRUE.equals(status.get(ModuleKeys.BILLING));
        } catch (ModuleGateException e) {
            // 计费闸读不出来不能白送额度：按开处理，多扣一笔总比整段免单可解释
            log.warn("[BillingGate] 计费模块状态读取失败，按开启处理（不白送额度） tenant={} err={}",
                tenantId, e.getMessage());
            return true;
        }
    }
}
