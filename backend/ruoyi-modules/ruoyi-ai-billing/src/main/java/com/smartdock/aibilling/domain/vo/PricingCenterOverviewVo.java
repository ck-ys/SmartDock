package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 定价中心总览（平台管理员）。
 *
 * @author smartdock
 */
@Data
public class PricingCenterOverviewVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String snapshotDate;

    private Integer referenceModelCount;

    private BigDecimal defaultMultiplier;

    /** 默认倍率毛利 = 1 − 1/defaultK */
    private BigDecimal grossMargin;

    /** 最低生效倍率（有正成本模型中最小的生效倍率） */
    private BigDecimal minEffectiveMultiplier;

    /** 无正成本模型回退默认 K 时为 true */
    private Boolean minMultiplierFallback;

    /** 最低生效倍率提示（来自哪个模型 / 回退说明） */
    private String minMultiplierHint;

    private String currentTenantId;

    private Boolean platformAdmin;

    private List<ProviderPricingVo> providers = new ArrayList<>();

    private List<PlanProfitVo> plans = new ArrayList<>();

    private List<PendingChangeVo> pendingChanges = new ArrayList<>();

    /** 最近一条变更留痕摘要 */
    private ChangeLogVo lastChange;
}
