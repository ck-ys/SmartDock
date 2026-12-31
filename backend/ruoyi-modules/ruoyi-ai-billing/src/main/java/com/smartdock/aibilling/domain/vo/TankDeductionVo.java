package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.util.Date;

/**
 * 2026-12-31 定价优化 Q4：加油包 tank 扣费事件行（时间线重放输入）。
 *
 * <p>只读投影：发生时刻 + 当笔从加油包扣掉的积分；按时间升序、id 兜底排列。</p>
 */
@Data
public class TankDeductionVo {

    /** 扣费发生时刻（ai_credit_ledger.create_time） */
    private Date createTime;

    /** 当笔从加油包扣掉的积分（ai_credit_ledger.tank_credits） */
    private Long credits;
}
