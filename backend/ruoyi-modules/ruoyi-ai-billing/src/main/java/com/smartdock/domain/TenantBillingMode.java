package com.smartdock.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 租户 AI 计费开关（2026-10-14 建；两层账本批 2026-12-11 起语义变更）。
 *
 * <p>两层账本并存后不再有「钱包 / 积分二选一」：预付层（周池/加油包）与钱包可以同时使用，
 * 额度用完后是否回落到钱包由 {@link #walletFallbackEnabled} 决定（默认 false=直接拦）。
 * 旧 {@code consume_mode} 列保留为历史兼容：读取按「有没有生效订阅」推导
 * （见 {@code AiCreditServiceImpl#consumeMode}），订阅不再自动改写它。
 * 跨租户管理表（禁租户拦截），谓词显式 tenantId。</p>
 */
@Data
@TableName("tenant_billing_mode")
public class TenantBillingMode implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "tenant_id")
    private String tenantId;

    /** 历史兼容列：读取按有无生效订阅推导，两层并存后不再改写（见类注释） */
    private String consumeMode;

    /** 钱包余额兜底开关：true=预付费额度用完后自动扣钱包；false=直接拦。默认 false */
    private Boolean walletFallbackEnabled;

    /** Q21 计费模块关闭时的每日 AI 调用次数兜底上限；NULL=不设上限（仅平台管理员可配置） */
    private Integer dailyCallCap;

    private Long updateBy;

    private Date updateTime;
}
