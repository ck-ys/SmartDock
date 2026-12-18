package com.smartdock.domain.bo;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * Q4-1 商业化 P0：充值申请 BO（金额 + 付款凭证）。
 *
 * <p>提交只生成 PENDING 订单，不直接动钱包；由 owner/平台管理员确认后入账。</p>
 */
@Data
public class WalletPaymentOrderAddBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 充值目标钱包 ID */
    @NotNull(message = "请填写要充值的目标钱包 ID")
    private Long walletId;

    /** 充值金额（元） */
    @NotNull(message = "请填写充值金额")
    @DecimalMin(value = "0.01", message = "充值金额要大于 0 元")
    private BigDecimal amount;

    /** 支付渠道，缺省 MANUAL（线下转账申请） */
    private String channel;

    /** 付款凭证号（转账回单号或流水号） */
    @NotBlank(message = "请填写付款凭证号（转账回单号或流水号）")
    @Size(max = 64, message = "凭证号最多 64 个字")
    private String voucherNo;

    /** 备注 */
    @Size(max = 200, message = "备注最多 200 个字")
    private String remark;
}
