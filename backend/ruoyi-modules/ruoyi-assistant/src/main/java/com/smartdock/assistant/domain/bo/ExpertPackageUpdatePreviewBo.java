package com.smartdock.assistant.domain.bo;

/**
 * 内置专家包更新预览入参（JSON 形式，POST /assistant/expert-package/update/preview）。
 */
public record ExpertPackageUpdatePreviewBo(String packageId) {
}
