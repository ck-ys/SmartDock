package com.smartdock.assistant.domain.bo;

/**
 * 内置推荐专家包一键安装入参（POST /assistant/expert-package/install）。
 *
 * <p>{@code cautiousConfirmed} 仅审慎类内置包（健康 / 社工）需要显式传 true。</p>
 */
public record ExpertPackageInstallBo(String packageId, Boolean cautiousConfirmed) {

    public ExpertPackageInstallBo(String packageId) {
        this(packageId, null);
    }
}
