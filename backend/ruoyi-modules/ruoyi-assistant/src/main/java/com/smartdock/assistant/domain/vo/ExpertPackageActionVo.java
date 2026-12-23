package com.smartdock.assistant.domain.vo;

/**
 * 导入 / 安装 / 更新 / 回滚动作结果。
 */
public record ExpertPackageActionVo(
    String packageId,
    String version,
    String status,
    String message,
    String currentVersion,
    String contentHash,
    boolean installed,
    boolean alreadyLatest,
    boolean upToDate,
    int importedSkills,
    int draftExperts,
    int pendingApprovalSkills,
    int skillCount,
    int expertCount,
    ExpertPackageChangeSummaryVo summary
) {
}
