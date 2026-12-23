package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 导入扫描结果（POST /assistant/expert-package/import/scan）。
 *
 * <p>硬拒收时 {@code rejected=true} 且 {@code scanToken=null}；通过时返回一次性
 * {@code scanToken} 与脱敏 findings。</p>
 */
public record ExpertPackageScanVo(
    boolean rejected,
    String scanToken,
    LocalDateTime expiresAt,
    String packageId,
    String name,
    String displayName,
    String version,
    String license,
    String fileName,
    long sizeBytes,
    boolean structureOk,
    boolean cautious,
    int expertCount,
    int skillCount,
    int scriptCount,
    int mcpCount,
    int hookCount,
    boolean hasScripts,
    boolean hasHooks,
    boolean hasMcp,
    String contentHash,
    String zipSha256,
    /** 包内专家显示名（确认页右栏展示前 3 个；无投影时为空数组） */
    List<String> expertNames,
    List<ExpertPackageFindingVo> findings,
    String message,
    long expandedBytes,
    int entryCount,
    double maxCompressionRatio
) {
    public ExpertPackageScanVo(
        boolean rejected, String scanToken, LocalDateTime expiresAt, String packageId,
        String name, String displayName, String version, String license, String fileName,
        long sizeBytes, boolean structureOk, boolean cautious, int expertCount, int skillCount,
        int scriptCount, int mcpCount, int hookCount, boolean hasScripts, boolean hasHooks,
        boolean hasMcp, String contentHash, String zipSha256,
        List<ExpertPackageFindingVo> findings, String message) {
        this(rejected, scanToken, expiresAt, packageId, name, displayName, version, license,
            fileName, sizeBytes, structureOk, cautious, expertCount, skillCount, scriptCount,
            mcpCount, hookCount, hasScripts, hasHooks, hasMcp, contentHash, zipSha256,
            List.of(), findings, message, 0L, 0, 0.0);
    }

    public ExpertPackageScanVo(
        boolean rejected, String scanToken, LocalDateTime expiresAt, String packageId,
        String name, String displayName, String version, String license, String fileName,
        long sizeBytes, boolean structureOk, boolean cautious, int expertCount, int skillCount,
        int scriptCount, int mcpCount, int hookCount, boolean hasScripts, boolean hasHooks,
        boolean hasMcp, String contentHash, String zipSha256,
        List<ExpertPackageFindingVo> findings, String message,
        long expandedBytes, int entryCount, double maxCompressionRatio) {
        this(rejected, scanToken, expiresAt, packageId, name, displayName, version, license,
            fileName, sizeBytes, structureOk, cautious, expertCount, skillCount, scriptCount,
            mcpCount, hookCount, hasScripts, hasHooks, hasMcp, contentHash, zipSha256,
            List.of(), findings, message, expandedBytes, entryCount, maxCompressionRatio);
    }
}
