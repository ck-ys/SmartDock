package com.smartdock.aibilling.service;

import com.smartdock.aibilling.domain.vo.AiProviderRateVo;
import com.smartdock.aibilling.domain.vo.StandardRoundCostVo;
import com.smartdock.domain.AiModelPrice;
import com.smartdock.domain.vo.AiConfigVo;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 模型倍率展示服务（2026-12-17 模型倍率板 Q1-1 / Q2-1）。
 *
 * <p>本批只负责「显示倍率」：标准轮成本（平台一个值）+ 厂商倍率（每租户每厂商一个值）
 * × 模型倍率（按一轮成本现算）；不参与钱包/积分实际扣费。</p>
 *
 * @author smartdock
 */
public interface IAiModelRateService {

    /** 平台标准轮成本（元/轮），缺省/坏值回落 0.05 */
    BigDecimal standardRoundCost();

    /** 标准轮成本完整视图（页面展示用：当前值 + 默认值 + 一轮 token 形状） */
    StandardRoundCostVo standardRoundCostInfo();

    /** 修改平台标准轮成本（仅平台管理员接口调用；范围 0.0001–1000） */
    void updateStandardRoundCost(BigDecimal standardRoundCost);

    /** 某租户某厂商的厂商倍率（未配置回 1.00；脏数据回落 1.00） */
    BigDecimal providerMultiplier(String tenantId, String provider);

    /** 某租户全部厂商倍率（provider -> 倍率）；读失败返回空 Map（调用方按 1.00 兜底） */
    Map<String, BigDecimal> providerMultipliers(String tenantId);

    /** 厂商倍率视图（未配置时回 1.00，前端厂商详情头部直接展示） */
    AiProviderRateVo getProviderRate(String tenantId, String provider);

    /** 保存厂商倍率（范围 0.01–100，按 tenant+provider upsert，写审计由 Controller @Log 落） */
    AiProviderRateVo saveProviderRate(String tenantId, String provider, BigDecimal providerMultiplier);

    /**
     * 把展示倍率写进模型配置 VO（模型选择器/厂商详情模型卡用）：
     * 免费 0.00x；缺 CNY 价目 null（界面「—」）；其余 = 厂商倍率 ×（一轮成本 ÷ 标准轮成本）。
     */
    void fillRate(AiConfigVo vo, AiModelPrice price, BigDecimal standardRoundCost, BigDecimal providerMultiplier);
}
