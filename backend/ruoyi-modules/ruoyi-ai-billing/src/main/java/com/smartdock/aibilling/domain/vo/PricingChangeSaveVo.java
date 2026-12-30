package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 保存定价变更出参（立即生效 / 预约生效 + 重算摘要 + 预览）。
 *
 * @author smartdock
 */
@Data
public class PricingChangeSaveVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 已立即写入并重算 */
    private Boolean applied;

    /** 已登记预约（等待到点应用） */
    private Boolean scheduled;

    /** 预约生效时间（ISO 带偏移；立即生效为空） */
    private String effectiveAt;

    /** 立即生效时的重算摘要 */
    private RecomputeResultVo recompute;

    private PricingChangePreviewVo preview;
}
