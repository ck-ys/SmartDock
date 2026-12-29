package com.smartdock.assistant.domain.vo;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 专家包详情（GET /assistant/expert-package/detail）：已安装与推荐包未安装预览共用。
 *
 * <p>预览态 installed=false：currentVersion/latestBuiltinVersion=目录版本、hasUpdate=false、
 * versions=[]、skills/experts 来自内置包扫描投影（专家 publishStatus=preview）、findings 来自扫描警告；
 * 未安装且非推荐包仍 404。已安装包 certification/quality 来自推荐目录（ZIP 自导入 self、quality=null）。</p>
 */
public record ExpertPackageDetailVo(
    String packageId,
    String name,
    String displayName,
    String description,
    String sourceKind,
    String sourceUrl,
    String sourceRef,
    String currentVersion,
    String contentHash,
    String license,
    Long installedBy,
    LocalDateTime installedAt,
    LocalDateTime updateTime,
    boolean localModified,
    List<String> localModifiedSkills,
    int expertCount,
    int skillCount,
    String latestBuiltinVersion,
    boolean hasUpdate,
    List<ExpertPackageVersionVo> versions,
    List<ExpertPackageSkillVo> skills,
    List<ExpertPackageExpertVo> experts,
    List<ExpertPackageFindingVo> findings,
    boolean installed,
    String certification,
    String sourceRepo,
    String sourceCommit,
    String sourcePath,
    String qualityCheckedAt,
    ExpertPackageQualityVo quality,
    boolean cautious,
    String disclaimer,
    List<String> prohibited,
    boolean kbBindingRequired
) {
    public ExpertPackageDetailVo {
        prohibited = prohibited == null ? List.of() : List.copyOf(prohibited);
    }
}
