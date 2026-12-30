package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 套餐双利润视图（参考利润 + 保底利润；折扣与倍率无关）。
 *
 * @author smartdock
 */
@Data
public class PlanProfitVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    private String planCode;

    private String planName;

    private String kind;

    /** 售价（元） */
    private BigDecimal priceYuan;

    private Integer durationWeeks;

    /** 整周期总积分 */
    private Long totalCredits;

    private Integer weeklyCredits;

    private Integer windowCredits;

    private Integer windowHours;

    /** 1=在售 0=下架 */
    private String enabled;

    /** 当前生效订阅租户数（仅平台管理员视角下发） */
    private Long activeSubscribers;

    /** 按量折扣（price×100/total） */
    private BigDecimal discount;

    /** 参考倍率下的 kp */
    private BigDecimal kpStd;

    /** 参考利润（1−1/kpStd） */
    private BigDecimal referenceProfit;

    /** 最低生效倍率下的 kp */
    private BigDecimal kpMin;

    /** 保底利润（1−1/kpMin） */
    private BigDecimal floorProfit;

    /** GREEN / YELLOW / RED */
    private String profitLevel;

    /** 在售且保底利润 < 0 → 不可发布/保存 */
    private Boolean blocking;
}
