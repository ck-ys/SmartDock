package com.smartdock.assistant.domain.bo;

/**
 * 专家包导入确认入参（POST /assistant/expert-package/import/confirm）。
 *
 * <p>{@code scanToken} 是扫描接口签发的一次性令牌，绑定租户 / 操作人 / 有效期；
 * {@code confirmed}（兼容字段 {@code confirm}）为人工确认标记，只有显式 true 才视为已确认。</p>
 */
public record ExpertPackageImportConfirmBo(String scanToken, Boolean confirmed, Boolean confirm) {

    /** 只有显式 true 才视为已确认；缺省 / null / false 均拒绝 */
    public boolean effectiveConfirmed() {
        return Boolean.TRUE.equals(confirmed) || Boolean.TRUE.equals(confirm);
    }
}
