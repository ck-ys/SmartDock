package com.smartdock.aibilling.service;

import com.baomidou.lock.annotation.Lock4j;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.smartdock.aibilling.domain.model.AiProviderRate;
import com.smartdock.aibilling.domain.vo.AiProviderRateVo;
import com.smartdock.aibilling.domain.vo.StandardRoundCostVo;
import com.smartdock.aibilling.mapper.AiProviderRateMapper;
import com.smartdock.aibilling.support.AiCreditPricing;
import com.smartdock.aibilling.support.AiModelRateMath;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.enums.AiProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.system.domain.SysConfig;
import org.dromara.system.mapper.SysConfigMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 模型倍率展示服务实现（2026-12-17 模型倍率板 Q1-1 / Q2-1）。
 *
 * <p>标准轮成本落 sys_config 平台行（tenant_id='000000'，键 ai.rate.standard-round-cost）；
 * 厂商倍率落 ai_provider_rate（每租户每厂商一行）。读取走 TenantHelper.ignore + 显式租户条件，
 * 避免平台配置在超管切换租户/无登录上下文时被租户插件误过滤。</p>
 *
 * @author smartdock
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiModelRateServiceImpl implements IAiModelRateService {

    /** 平台统一标准轮成本配置键（sys_config，tenant_id='000000'） */
    public static final String STANDARD_ROUND_COST_KEY = "ai.rate.standard-round-cost";

    /** 平台默认租户编号（平台级 sys_config 行所在租户） */
    public static final String PLATFORM_TENANT_ID = "000000";

    private final AiProviderRateMapper providerRateMapper;
    private final SysConfigMapper sysConfigMapper;

    @Override
    public BigDecimal standardRoundCost() {
        try {
            SysConfig config = TenantHelper.ignore(() -> sysConfigMapper.selectOne(
                new LambdaQueryWrapper<SysConfig>()
                    .eq(SysConfig::getTenantId, PLATFORM_TENANT_ID)
                    .eq(SysConfig::getConfigKey, STANDARD_ROUND_COST_KEY)
                    .last("limit 1")));
            return AiModelRateMath.parseStandardRoundCost(config == null ? null : config.getConfigValue());
        } catch (Exception e) {
            log.warn("[AiModelRate] 标准轮成本读取失败，按默认值 {} 兜底",
                AiModelRateMath.DEFAULT_STANDARD_ROUND_COST, e);
            return AiModelRateMath.DEFAULT_STANDARD_ROUND_COST;
        }
    }

    @Override
    public StandardRoundCostVo standardRoundCostInfo() {
        StandardRoundCostVo vo = new StandardRoundCostVo();
        vo.setStandardRoundCost(standardRoundCost());
        vo.setDefaultStandardRoundCost(AiModelRateMath.DEFAULT_STANDARD_ROUND_COST);
        vo.setRoundInputTokens(AiModelRateMath.ROUND_INPUT_TOKENS);
        vo.setRoundOutputTokens(AiModelRateMath.ROUND_OUTPUT_TOKENS);
        return vo;
    }

    @Override
    @Lock4j(keys = {"'ai-standard-round-cost-save'"})
    @Transactional(rollbackFor = Exception.class)
    public void updateStandardRoundCost(BigDecimal standardRoundCost) {
        if (standardRoundCost == null
            || standardRoundCost.compareTo(AiModelRateMath.MIN_STANDARD_ROUND_COST) < 0
            || standardRoundCost.compareTo(AiModelRateMath.MAX_STANDARD_ROUND_COST) > 0) {
            throw new ServiceException("标准轮成本须在 0.0001 到 1000 元/轮之间", 400);
        }
        String value = standardRoundCost.stripTrailingZeros().toPlainString();
        TenantHelper.ignore(() -> {
            SysConfig existing = sysConfigMapper.selectOne(new LambdaQueryWrapper<SysConfig>()
                .eq(SysConfig::getTenantId, PLATFORM_TENANT_ID)
                .eq(SysConfig::getConfigKey, STANDARD_ROUND_COST_KEY)
                .last("limit 1"));
            if (existing != null) {
                SysConfig patch = new SysConfig();
                patch.setConfigId(existing.getConfigId());
                patch.setConfigValue(value);
                sysConfigMapper.updateById(patch);
            } else {
                SysConfig row = new SysConfig();
                row.setTenantId(PLATFORM_TENANT_ID);
                row.setConfigName("模型倍率-标准轮成本（元/轮）");
                row.setConfigKey(STANDARD_ROUND_COST_KEY);
                row.setConfigValue(value);
                row.setConfigType("N");
                row.setRemark("模型倍率 = 一轮成本 ÷ 本值；一轮 = 输入 2 万 token + 输出 800 token，缓存折扣不计");
                sysConfigMapper.insert(row);
            }
            return null;
        });
        log.info("[AiModelRate] 标准轮成本保存 value={} operatorTenant={}", value, safeTenant());
    }

    @Override
    public BigDecimal providerMultiplier(String tenantId, String provider) {
        String tid = trimToNull(tenantId);
        String p = AiModelRateMath.normalizeProviderKey(provider);
        if (tid == null || p == null) {
            return AiModelRateMath.DEFAULT_PROVIDER_MULTIPLIER;
        }
        try {
            AiProviderRate row = TenantHelper.ignore(() -> providerRateMapper.selectOne(
                new LambdaQueryWrapper<AiProviderRate>()
                    .eq(AiProviderRate::getTenantId, tid)
                    .eq(AiProviderRate::getProvider, p)
                    .last("limit 1")));
            return AiModelRateMath.normalizeProviderMultiplier(row == null ? null : row.getProviderMultiplier());
        } catch (Exception e) {
            log.warn("[AiModelRate] 厂商倍率读取失败，按 1.00 兜底 tenant={} provider={}", tid, p, e);
            return AiModelRateMath.DEFAULT_PROVIDER_MULTIPLIER;
        }
    }

    @Override
    public Map<String, BigDecimal> providerMultipliers(String tenantId) {
        String tid = trimToNull(tenantId);
        Map<String, BigDecimal> out = new HashMap<>();
        if (tid == null) {
            return out;
        }
        try {
            List<AiProviderRate> rows = TenantHelper.ignore(() -> providerRateMapper.selectList(
                new LambdaQueryWrapper<AiProviderRate>().eq(AiProviderRate::getTenantId, tid)));
            if (rows != null) {
                for (AiProviderRate row : rows) {
                    if (row == null || row.getProvider() == null) {
                        continue;
                    }
                    String key = AiModelRateMath.normalizeProviderKey(row.getProvider());
                    if (key == null) {
                        continue;
                    }
                    out.put(key,
                        AiModelRateMath.normalizeProviderMultiplier(row.getProviderMultiplier()));
                }
            }
        } catch (Exception e) {
            log.warn("[AiModelRate] 厂商倍率批量读取失败，全部按 1.00 兜底 tenant={}", tid, e);
        }
        return out;
    }

    @Override
    public AiProviderRateVo getProviderRate(String tenantId, String provider) {
        String tid = requireTenant(tenantId);
        String p = requireProvider(provider);
        AiProviderRateVo vo = new AiProviderRateVo();
        vo.setTenantId(tid);
        vo.setProvider(p);
        vo.setProviderMultiplier(providerMultiplier(tid, p));
        return vo;
    }

    @Override
    @Lock4j(keys = {"'ai-provider-rate-save:' + #tenantId"})
    @Transactional(rollbackFor = Exception.class)
    public AiProviderRateVo saveProviderRate(String tenantId, String provider, BigDecimal providerMultiplier) {
        String tid = requireTenant(tenantId);
        String p = requireProvider(provider);
        if (providerMultiplier == null
            || providerMultiplier.compareTo(AiModelRateMath.MIN_PROVIDER_MULTIPLIER) < 0
            || providerMultiplier.compareTo(AiModelRateMath.MAX_PROVIDER_MULTIPLIER) > 0) {
            throw new ServiceException("厂商倍率须在 0.01 到 100 之间", 400);
        }
        BigDecimal value = providerMultiplier.setScale(4, RoundingMode.HALF_UP);
        TenantHelper.ignore(() -> {
            AiProviderRate existing = providerRateMapper.selectOne(new LambdaQueryWrapper<AiProviderRate>()
                .eq(AiProviderRate::getTenantId, tid)
                .eq(AiProviderRate::getProvider, p)
                .last("limit 1"));
            if (existing == null) {
                AiProviderRate row = new AiProviderRate();
                row.setTenantId(tid);
                row.setProvider(p);
                row.setProviderMultiplier(value);
                row.setDelFlag("0");
                try {
                    providerRateMapper.insert(row);
                } catch (DuplicateKeyException e) {
                    throw new ServiceException("厂商倍率保存冲突，请刷新后重试", 409);
                }
            } else {
                AiProviderRate patch = new AiProviderRate();
                patch.setId(existing.getId());
                patch.setProviderMultiplier(value);
                providerRateMapper.updateById(patch);
            }
            return null;
        });
        AiProviderRateVo vo = new AiProviderRateVo();
        vo.setTenantId(tid);
        vo.setProvider(p);
        vo.setProviderMultiplier(value);
        log.info("[AiModelRate] 厂商倍率保存 tenant={} provider={} multiplier={}", tid, p, value);
        return vo;
    }

    @Override
    public void fillRate(AiConfigVo vo, AiModelPrice price, BigDecimal standardRoundCost,
                         BigDecimal providerMultiplier) {
        if (vo == null) {
            return;
        }
        BigDecimal providerRate = AiModelRateMath.normalizeProviderMultiplier(providerMultiplier);
        vo.setProviderMultiplier(providerRate);
        String mode = vo.getBillingMode() == null ? "" : vo.getBillingMode().trim().toUpperCase(Locale.ROOT);
        boolean free = AiCreditPricing.isFree(vo.getCreditPricingMode(), vo.getBillingMode(),
            vo.getUnitPricePerCall());
        vo.setFree(free);
        if (free) {
            vo.setCostKnown(true);
            vo.setModelMultiplier(new BigDecimal("0.00"));
            vo.setFinalMultiplier(new BigDecimal("0.00"));
            vo.setRateUnderflow(false);
            return;
        }
        // 积分优先（2026-12-29）：填了独立积分价的模型不依赖人民币价目，价格已知但人民币倍率不适用
        if (AiCreditPricing.hasExplicitPricing(vo.getCreditPricingMode(), vo.getCreditInputPerMillion(),
            vo.getCreditOutputPerMillion(), vo.getCreditPerCall())) {
            vo.setCostKnown(true);
            vo.setModelMultiplier(null);
            vo.setFinalMultiplier(null);
            vo.setRateUnderflow(false);
            return;
        }
        // 按次计费：一轮就是一次调用，成本直接取按次单价（空/负按计费默认 0.01，避免非免费模型显示成 0.00x）
        if ("FIXED_PER_CALL".equals(mode)) {
            BigDecimal cost = AiModelRateMath.perCallCostOf(vo.getUnitPricePerCall());
            BigDecimal modelRate = AiModelRateMath.modelMultiplierOf(cost, standardRoundCost);
            BigDecimal finalRate = AiModelRateMath.finalMultiplierOf(modelRate, providerRate);
            vo.setCostKnown(true);
            vo.setModelMultiplier(modelRate);
            vo.setFinalMultiplier(finalRate);
            vo.setRateUnderflow(AiModelRateMath.isUnderflow(cost, modelRate, finalRate));
            return;
        }
        // 标准轮成本是人民币口径：非 CNY 价目不做汇率换算，按「缺价」展示「—」
        boolean priceKnown = price != null && "CNY".equalsIgnoreCase(price.getCurrency());
        if (!priceKnown) {
            vo.setCostKnown(false);
            vo.setModelMultiplier(null);
            vo.setFinalMultiplier(null);
            vo.setRateUnderflow(false);
            return;
        }
        BigDecimal cost = AiModelRateMath.roundCostOfPrices(
            price.getInputPricePerMillion(), price.getOutputPricePerMillion());
        // 官方价＋每次固定服务费：服务费属于这一轮的真实成本，与计费侧同口径计入
        if ("OFFICIAL_PLUS_FEE".equals(mode)) {
            cost = cost.add(AiModelRateMath.perCallCostOf(vo.getUnitPricePerCall()));
        }
        BigDecimal modelRate = AiModelRateMath.modelMultiplierOf(cost, standardRoundCost);
        BigDecimal finalRate = AiModelRateMath.finalMultiplierOf(modelRate, providerRate);
        vo.setCostKnown(true);
        vo.setModelMultiplier(modelRate);
        vo.setFinalMultiplier(finalRate);
        vo.setRateUnderflow(AiModelRateMath.isUnderflow(cost, modelRate, finalRate));
    }

    private static String requireTenant(String tenantId) {
        String tid = trimToNull(tenantId);
        if (tid == null) {
            throw new ServiceException("租户编号不能为空", 400);
        }
        return tid;
    }

    private static String requireProvider(String provider) {
        String p = AiModelRateMath.normalizeProviderKey(provider);
        if (p == null) {
            throw new ServiceException("模型厂商不能为空", 400);
        }
        if (!AiProvider.supported(p)) {
            throw new ServiceException("暂不支持该模型厂商", 400);
        }
        return p;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String safeTenant() {
        try {
            return TenantHelper.getTenantId();
        } catch (Exception e) {
            return "";
        }
    }
}
