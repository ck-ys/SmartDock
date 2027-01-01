package com.smartdock.aibilling.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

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

    /** 当前租户已确认发布且全部写入成功。发生并发冲突时为 false，实际更新数见 updated。 */
    private Boolean applied;

    /** 实际更新的模型行数 */
    private Integer updated;

    private List<TenantPriceDiffVo> diffs = new ArrayList<>();

    /** 缺成本跳过等提示 */
    private List<String> warnings = new ArrayList<>();

    /** 是否被阻断（存在缺成本且未显式标免费的在用模型，Q3-1） */
    private Boolean blocked = false;

    /** 阻断原因（人话） */
    private List<String> blockedReasons = new ArrayList<>();

    /** 缺成本且未显式标免费的在用模型清单 */
    private List<MissingCostVo> missingCosts = new ArrayList<>();

    /** 缺成本模型条目（provider/modelName） */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MissingCostVo implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private String provider;

        private String modelName;
    }
}
