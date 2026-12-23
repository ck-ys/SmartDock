package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 更新预览结果（POST /assistant/expert-package/update/preview）。
 */
public record ExpertPackageUpdatePreviewVo(
    boolean rejected,
    boolean upToDate,
    boolean alreadyLatest,
    String packageId,
    String currentVersion,
    String newVersion,
    String currentHash,
    String targetHash,
    String scanToken,
    LocalDateTime expiresAt,
    ExpertPackageChangeSummaryVo summary,
    List<ExpertPackageFindingVo> findings,
    String message,
    long expandedBytes,
    int entryCount,
    double maxCompressionRatio,
    String license
) {
    public ExpertPackageUpdatePreviewVo(
        boolean rejected, boolean upToDate, boolean alreadyLatest, String packageId,
        String currentVersion, String newVersion, String currentHash, String targetHash,
        String scanToken, LocalDateTime expiresAt, ExpertPackageChangeSummaryVo summary,
        List<ExpertPackageFindingVo> findings, String message) {
        this(rejected, upToDate, alreadyLatest, packageId, currentVersion, newVersion,
            currentHash, targetHash, scanToken, expiresAt, summary, findings, message,
            0L, 0, 0.0, null);
    }
}
