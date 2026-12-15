package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 两层覆盖缺口（计费运营闭环 Q4，2026-12-13）：成功、CNY、未标免扣的调用，
 * 在积分与钱包两本账都找不到对应 request_id 的流水——即「两边都没扣」。
 */
@Data
public class WalletReconcileCoverageVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String tenantId;

    /** 该租户缺口笔数 */
    private Long missingCount;
}
