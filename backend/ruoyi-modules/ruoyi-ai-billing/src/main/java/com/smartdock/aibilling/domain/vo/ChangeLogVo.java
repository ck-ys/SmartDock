package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 定价中心变更记录视图（sys_oper_log title=定价中心）。
 *
 * @author smartdock
 */
@Data
public class ChangeLogVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long operId;

    private String operName;

    private Date operTime;

    /** DEFAULT / PROVIDER / MODEL / COST / PUBLISH / PLAN */
    private String scope;

    private String provider;

    private String modelName;

    private String oldValue;

    private String newValue;

    private String reason;

    /** 生效时间（ISO 带偏移；立即生效可为空） */
    private String effectiveAt;

    /** SCHEDULED / APPLIED / CANCELED */
    private String status;

    private String result;

    /** 人话摘要（不含成本数值，可安全复用于租户价格说明） */
    private String summary;
}
