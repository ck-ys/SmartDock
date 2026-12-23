package com.smartdock.assistant.domain.bo;

/**
 * 专家包更新确认入参（POST /assistant/expert-package/update/confirm）。
 */
public record ExpertPackageUpdateConfirmBo(String packageId, String scanToken,
                                           Boolean confirmed, Boolean confirm,
                                           Boolean backup, Boolean acknowledgedRepublish) {

    /** 只有显式 true 才视为已确认；缺省 / null / false 均拒绝 */
    public boolean effectiveConfirmed() {
        return Boolean.TRUE.equals(confirmed) || Boolean.TRUE.equals(confirm);
    }

    public ExpertPackageUpdateConfirmBo(String packageId, String scanToken,
                                        Boolean confirmed, Boolean confirm) {
        this(packageId, scanToken, confirmed, confirm, null, null);
    }
}
