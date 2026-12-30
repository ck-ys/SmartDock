package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 定价变更影响预览（preview 接口出参，保存前看影响）。
 *
 * @author smartdock
 */
@Data
public class PricingChangePreviewVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 任一校验失败或在售套餐新保底 < 0 */
    private Boolean blocked;

    /** 阻止原因（校验错误 + 保底利润为负的套餐） */
    private List<String> blockedReasons = new ArrayList<>();

    /** 有在售套餐新保底在 0–20% 区间，需要确认 */
    private Boolean requiresLowMarginConfirm;

    private List<AffectedModelVo> affectedModels = new ArrayList<>();

    private List<PlanImpactVo> planImpacts = new ArrayList<>();

    private BigDecimal minMultiplierOld;

    private BigDecimal minMultiplierNew;

    private Boolean minMultiplierFallbackOld;

    private Boolean minMultiplierFallbackNew;

    /** 当前租户已配置模型旧显式价→新显式价 */
    private List<TenantPriceDiffVo> currentTenantPriceDiff = new ArrayList<>();

    /** 同范围已有预约时的提示（保存会覆盖旧预约） */
    private String pendingConflict;
}
