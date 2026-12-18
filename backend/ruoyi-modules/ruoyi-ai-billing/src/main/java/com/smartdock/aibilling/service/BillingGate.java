package com.smartdock.aibilling.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.domain.AiConfig;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.mapper.AiConfigMapper;
import com.smartdock.mapper.AiProviderAccessMapper;
import com.smartdock.mapper.AiUsageMapper;
import com.smartdock.mapper.TenantBillingModeMapper;
import com.smartdock.shared.module.domain.ModuleDisableGuard;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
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
 * <p>Q21 计费关闭前提（Billing 层）：关闭计费前校验本单位至少有一把可用模型钥匙；
 * 已关闭单位由平台管理员配置每日调用次数兜底上限，主链入口按上限拦截并返回 429。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
public class BillingGate implements ModuleDisableGuard {

    /** 每日调用统计的自然日时区（与计费运营口径一致） */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 业务模块读口（状态按请求直读库，不做本地缓存） */
    private final ModuleGate moduleGate;
    /** 租户计费模式（关闭计费后的每日调用兜底上限） */
    private final TenantBillingModeMapper billingModeMapper;
    /** 用量台账（按自然日统计成功调用次数） */
    private final AiUsageMapper usageMapper;
    /** 厂商接入层钥匙（关闭计费前校验） */
    private final AiProviderAccessMapper accessMapper;
    /** 旧行内钥匙回退（接入层未配置时的存量兼容） */
    private final AiConfigMapper aiConfigMapper;

    @Autowired
    public BillingGate(ModuleGate moduleGate, TenantBillingModeMapper billingModeMapper,
                       AiUsageMapper usageMapper, AiProviderAccessMapper accessMapper,
                       AiConfigMapper aiConfigMapper) {
        this.moduleGate = moduleGate;
        this.billingModeMapper = billingModeMapper;
        this.usageMapper = usageMapper;
        this.accessMapper = accessMapper;
        this.aiConfigMapper = aiConfigMapper;
    }

    /** 兼容只读开关单测/旧调用方；Q21 校验方法需要五参构造（Spring 注入用 @Autowired 五参）。 */
    public BillingGate(ModuleGate moduleGate) {
        this(moduleGate, null, null, null, null);
    }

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

    /**
     * Q21：本单位是否已有可用模型钥匙（未删、启用中且 API Key 非空的厂商接入行，
     * 或接入层迁移前的旧行内启用配置）。关闭计费会免扣费，必须先确认租户自带钥匙。
     */
    public boolean hasUsableKey(String tenantId) {
        if (StringUtils.isBlank(tenantId)) {
            return false;
        }
        try {
            Long accessCount = TenantHelper.ignore(() -> accessMapper.selectCount(
                new LambdaQueryWrapper<AiProviderAccess>()
                    .eq(AiProviderAccess::getTenantId, tenantId)
                    .and(w -> w.isNull(AiProviderAccess::getEnabled)
                        .or().eq(AiProviderAccess::getEnabled, "1"))
                    .isNotNull(AiProviderAccess::getApiKey)
                    .ne(AiProviderAccess::getApiKey, "")));
            if (accessCount != null && accessCount > 0) {
                return true;
            }
            Long inlineCount = TenantHelper.ignore(() -> aiConfigMapper.selectCount(
                new LambdaQueryWrapper<AiConfig>()
                    .eq(AiConfig::getTenantId, tenantId)
                    .eq(AiConfig::getEnabled, "1")
                    .isNotNull(AiConfig::getApiKey)
                    .ne(AiConfig::getApiKey, "")));
            return inlineCount != null && inlineCount > 0;
        } catch (Exception e) {
            log.warn("[BillingGate] 校验可用模型钥匙失败 tenant={} err={}", tenantId, e.getMessage());
            throw new ServiceException("校验本单位可用模型钥匙失败，请稍后重试", 503);
        }
    }

    /**
     * Q21：关闭计费模块前的前置校验（由模块开关事务经 {@link ModuleDisableGuard} 在把
     * billing 从开切成关之前调用）。没有可用钥匙时抛 409，整个开关事务回滚。
     */
    public void assertCanDisableBilling(String tenantId) {
        if (StringUtils.isBlank(tenantId)) {
            throw new ServiceException("租户ID不能为空", 400);
        }
        if (!hasUsableKey(tenantId)) {
            throw new ServiceException(
                "本单位尚未配置可用的模型钥匙，不能关闭计费模块；请先配置并启用至少一把模型钥匙", 409);
        }
    }

    /** 模块开关层（ruoyi-system）通过跨模块端口调用；与 {@link #assertCanDisableBilling} 同一口径。 */
    @Override
    public String moduleKey() {
        return ModuleKeys.BILLING;
    }

    @Override
    public void assertCanDisable(String tenantId) {
        assertCanDisableBilling(tenantId);
    }

    /** Q21：读计费关闭单位的每日调用次数兜底上限；null=未配置。 */
    public Integer getClosedCallCap(String tenantId) {
        if (StringUtils.isBlank(tenantId)) {
            throw new ServiceException("租户ID不能为空", 400);
        }
        return billingModeMapper.selectDailyCallCap(tenantId);
    }

    /** Q21：平台管理员设置/清除计费关闭单位的每日调用次数兜底上限（null=清除）。 */
    public void updateClosedCallCap(String tenantId, Integer dailyCallCap) {
        if (StringUtils.isBlank(tenantId)) {
            throw new ServiceException("租户ID不能为空", 400);
        }
        if (dailyCallCap != null && dailyCallCap <= 0) {
            throw new ServiceException("每日调用次数上限必须大于 0；传空表示不设上限", 400);
        }
        Long updateBy = LoginHelper.getUserId();
        Date now = new Date();
        TenantHelper.ignore(() -> {
            billingModeMapper.upsertDailyCallCap(tenantId, dailyCallCap, updateBy, now);
        });
    }

    /**
     * Q21：计费关闭单位的每日调用次数兜底拦截（主链入口在已确认计费关闭后调用）。
     * 未配置上限直接放行；已配置时按北京时间自然日统计成功调用次数，达到上限抛 429。
     */
    public void assertClosedBillingCallAllowed(String tenantId) {
        if (StringUtils.isBlank(tenantId)) {
            throw new ServiceException("租户ID不能为空", 400);
        }
        Integer cap = billingModeMapper.selectDailyCallCap(tenantId);
        if (cap == null || cap <= 0) {
            return;
        }
        Date dayStart = Date.from(LocalDate.now(ZONE).atStartOfDay(ZONE).toInstant());
        long used = usageMapper.countSuccessSince(tenantId, dayStart);
        if (used >= cap) {
            throw new ServiceException(
                "本单位今日 AI 调用次数已达每日兜底上限（" + cap + " 次），请明日再试或联系平台管理员调整", 429);
        }
    }
}
