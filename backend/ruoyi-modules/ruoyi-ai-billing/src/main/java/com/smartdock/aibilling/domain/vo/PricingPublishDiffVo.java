package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 发布当前租户显式积分价差异 / 结果。
 *
 * @author smartdock
 */
@Data
public class PricingPublishDiffVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String tenantId;

    /** 是否已实际覆盖（confirm=true 时为 true） */
    private Boolean applied;

    /** 实际更新的模型行数 */
    private Integer updated;

    private List<TenantPriceDiffVo> diffs = new ArrayList<>();

    /** 缺成本跳过等提示 */
    private List<String> warnings = new ArrayList<>();
}
