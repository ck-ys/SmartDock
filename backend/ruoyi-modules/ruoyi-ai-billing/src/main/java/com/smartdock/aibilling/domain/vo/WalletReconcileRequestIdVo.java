package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * request_id 卫生异常（计费运营闭环 Q4，2026-12-13）：两层账本新流水缺 request_id、
 * 同一 request_id 在同一本账重复出现、或同一 request_id 跨了租户。
 */
@Data
public class WalletReconcileRequestIdVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String tenantId;

    /** NULL_ID / DUP / CROSS_TENANT */
    private String kind;

    /** 人话明细（含 request_id / 两租户） */
    private String detail;

    /** 异常条数 */
    private Long cnt;
}
