package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 租户侧价格说明（不含任何成本、利润、订阅人数）。
 *
 * @author smartdock
 */
@Data
public class PriceNoteVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private BigDecimal defaultMultiplier;

    private BigDecimal minEffectiveMultiplier;

    private BigDecimal maxEffectiveMultiplier;

    /** 最近一次生效调整时间 */
    private Date lastAdjustedAt;

    /** 最近一次生效调整原因 */
    private String lastReason;

    /** 最近变更摘要（时间 + 人话摘要，绝不含成本数值/利润） */
    private List<Change> recentChanges = new ArrayList<>();

    /** 已显式配置的厂商倍率 */
    private List<ProviderMultiplier> providerMultipliers = new ArrayList<>();

    /** 已显式配置的模型倍率 */
    private List<ModelOverride> modelOverrides = new ArrayList<>();

    /** 规则文案 */
    private List<String> rules = new ArrayList<>();

    @Data
    public static class Change implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Date time;

        private String summary;
    }

    @Data
    public static class ProviderMultiplier implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private String provider;

        private String label;

        private BigDecimal multiplier;
    }

    @Data
    public static class ModelOverride implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private String provider;

        private String modelName;

        private BigDecimal multiplier;
    }
}
