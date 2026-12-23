package com.smartdock.assistant.domain.bo;

/**
 * 专家包回滚入参（POST /assistant/expert-package/rollback）。
 *
 * <p>目标版本可传 {@code version} / {@code contentHash} / {@code versionId} 任一；都不传按 400 拒绝。</p>
 */
public record ExpertPackageRollbackBo(String packageId, String version, String contentHash,
                                      Long versionId, Boolean confirmed) {

    /** 只有显式 true 才视为已确认；缺省 / null / false 均拒绝 */
    public boolean effectiveConfirmed() {
        return Boolean.TRUE.equals(confirmed);
    }

    public ExpertPackageRollbackBo(String packageId, String version, String contentHash,
                                   Long versionId) {
        this(packageId, version, contentHash, versionId, null);
    }
}
