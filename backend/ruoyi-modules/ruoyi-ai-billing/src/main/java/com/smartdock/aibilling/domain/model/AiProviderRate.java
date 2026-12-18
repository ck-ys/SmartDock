package com.smartdock.aibilling.domain.model;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;
import java.math.BigDecimal;

/**
 * 厂商倍率（2026-12-17 模型倍率板 Q2-1）。
 *
 * <p>每租户每厂商一行，默认 1.00，范围 0.01–100；同厂多把钥匙共用这一个数。
 * 本批只影响模型选择器/详情里的显示倍率（最终 = 厂商倍率 × 模型倍率），
 * 不改钱包/积分实际扣费；字段先存下来，后续接扣费再单独拍板。</p>
 *
 * <p>显式保存 tenantId、不继承 TenantEntity：与 ai_provider_access 同口径，
 * 由服务层用 TenantHelper.ignore + 显式 tenant_id 谓词访问。</p>
 *
 * @author smartdock
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("ai_provider_rate")
public class AiProviderRate extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id")
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 模型厂商（与 ai_config.provider / ai_provider_access.provider 同域） */
    private String provider;

    /** 厂商倍率（默认 1.00，范围 0.01–100） */
    private BigDecimal providerMultiplier;

    /** 删除标志 */
    @TableLogic
    private String delFlag;
}
