package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.bo.ExpertPackageImportConfirmBo;
import com.smartdock.assistant.domain.bo.ExpertPackageInstallBo;
import com.smartdock.assistant.domain.bo.ExpertPackageRollbackBo;
import com.smartdock.assistant.domain.bo.ExpertPackageUpdateConfirmBo;
import com.smartdock.assistant.domain.model.AssistantExpertPackage;
import com.smartdock.assistant.domain.model.AssistantExpertPackageImport;
import com.smartdock.assistant.domain.model.AssistantExpertPackageVersion;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.domain.model.AssistantSkillAudit;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.ExpertPackageActionVo;
import com.smartdock.assistant.domain.vo.ExpertPackageChangeSummaryVo;
import com.smartdock.assistant.domain.vo.ExpertPackageQualityVo;
import com.smartdock.assistant.domain.vo.ExpertPackageUpdatePreviewVo;
import com.smartdock.assistant.engine.core.SkillCacheBroadcaster;
import com.smartdock.assistant.mapper.AssistantExpertPackageImportMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageVersionMapper;
import com.smartdock.assistant.mapper.AssistantSkillAuditMapper;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageFinding;
import com.smartdock.assistant.support.ExpertPackageFingerprint;
import com.smartdock.assistant.support.ExpertPackageManifest;
import com.smartdock.assistant.support.ExpertPackageProjection;
import com.smartdock.assistant.support.ExpertPackageScanner;
import com.smartdock.assistant.support.ExpertPackageZipGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 专家包导入 / 安装 / 更新 / 回滚写路径（二期之三 · WP2，板 Q4-1 / Q5-1 / Q6-1 / Q7-1）。
 *
 * <p>一次写操作全部落在同一事务：版本快照、{@code assistant_skill}（带 package_id /
 * package_version / origin_sha256；含脚本技能只标 has_scripts=1 且停用）、
 * {@code assistant_subagent_def} 草稿行（publish_status='draft'、source_kind='package'、
 * builtin='0'、owner_id=操作人）、导入流水与审计。已发布专家只生成新草稿并保留
 * published_snapshot 不动；更新前把本地修改备份写进旧快照；回滚只切换指针与恢复快照。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExpertPackageImportService {

    private static final String SOURCE_KIND_BUILTIN = "builtin";
    private static final String SOURCE_KIND_ZIP = "zip";
    private static final String STATUS_IMPORTED = "IMPORTED";
    private static final String STATUS_REJECTED = "REJECTED";
    private static final String DEFAULT_EXPERT_COLOR = "#2f5fd0";

    private final AssistantExpertPackageMapper packageMapper;
    private final AssistantExpertPackageVersionMapper versionMapper;
    private final AssistantExpertPackageImportMapper importMapper;
    private final AssistantSkillMapper skillMapper;
    private final AssistantSubagentDefMapper defMapper;
    private final AssistantSkillAuditMapper auditMapper;
    private final ExpertPackageScanTokenStore tokenStore;
    private final ExpertPackageContentService contentService;

    // ------------------------------------------------------------------
    // 导入确认
    // ------------------------------------------------------------------

    @Transactional(rollbackFor = Exception.class)
    public ExpertPackageActionVo confirmImport(String tenantId, Long operatorId,
                                               ExpertPackageImportConfirmBo bo) {
        requireTenant(tenantId);
        requireActor(operatorId);
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        if (!bo.effectiveConfirmed()) {
            throw new ServiceException("请确认扫描结果后再导入", 400);
        }
        ExpertPackageScanTokenStore.Pending pending = tokenStore.peek(bo.scanToken(), tenantId, operatorId);
        ExpertPackageScanner.Outcome outcome = pending.outcome();
        requireImportable(outcome);
        String packageId = outcome.packageId();
        AssistantExpertPackage existing = packageMapper.selectByTenantAndPackage(tenantId, packageId);
        if (existing != null) {
            throw new ServiceException("该专家包已安装，请使用检查更新 / 更新预览", 409);
        }
        tokenStore.consume(bo.scanToken(), tenantId, operatorId);
        return persistNew(tenantId, operatorId, outcome, SOURCE_KIND_ZIP, null,
            "zip:" + outcome.zipSha256(), pending.originalFilename(), outcome.zipSha256(),
            "package_import");
    }

    // ------------------------------------------------------------------
    // 内置推荐包一键安装（幂等）
    // ------------------------------------------------------------------

    @Transactional(rollbackFor = Exception.class)
    public ExpertPackageActionVo installBuiltin(String tenantId, Long operatorId,
                                                ExpertPackageInstallBo bo) {
        requireTenant(tenantId);
        requireActor(operatorId);
        if (bo == null || bo.packageId() == null || bo.packageId().isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        String packageId = bo.packageId().trim();
        ExpertPackageContentService.requirePackageId(packageId);
        ExpertPackageScanner.Outcome outcome = contentService.scanBuiltinPack(packageId);
        if (outcome == null) {
            throw new ServiceException("内置专家包不存在：" + packageId, 404);
        }
        if (outcome.rejected()) {
            throw new ServiceException("内置专家包未通过结构检查：" + firstHardMessage(outcome), 400);
        }
        AssistantExpertPackage existing = packageMapper.selectByTenantAndPackage(tenantId, packageId);
        if (cautiousPackage(packageId, outcome) && existing == null
            && !Boolean.TRUE.equals(bo.cautiousConfirmed())) {
            throw new ServiceException("该内置专家包属于审慎类，请确认知悉风险后再安装", 400);
        }
        if (existing != null) {
            if (Objects.equals(existing.getContentHash(), outcome.contentHash())) {
                return action(packageId, existing.getCurrentVersion(), "ALREADY_INSTALLED",
                    "该专家包已安装最新版本", existing.getCurrentVersion(), existing.getContentHash(),
                    true, true, true, 0, 0, 0, outcome.skillCount(),
                    outcome.expertCount(), ExpertPackageChangeSummaryVo.empty());
            }
            return action(packageId, outcome.version(), "UPDATE_AVAILABLE",
                "该专家包已安装 v" + existing.getCurrentVersion() + "，检测到内置新版 v"
                    + outcome.version() + "，请先检查更新",
                existing.getCurrentVersion(), existing.getContentHash(),
                true, false, false, 0, 0, 0, 0, 0,
                ExpertPackageChangeSummaryVo.empty());
        }
        return persistNew(tenantId, operatorId, outcome, SOURCE_KIND_BUILTIN, null,
            "builtin:" + packageId, null, outcome.zipSha256(), "package_install");
    }

    // ------------------------------------------------------------------
    // 更新预览 / 确认
    // ------------------------------------------------------------------

    public ExpertPackageUpdatePreviewVo previewUpdate(String tenantId, Long operatorId, String packageId,
                                                      byte[] zipBytes, String originalFilename,
                                                      long declaredSize) {
        requireTenant(tenantId);
        requireActor(operatorId);
        if (packageId == null || packageId.isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        String pid = packageId.trim();
        AssistantExpertPackage existing = packageMapper.selectByTenantAndPackage(tenantId, pid);
        if (existing == null) {
            throw new ServiceException("专家包尚未安装：" + pid, 404);
        }
        if (zipBytes != null && SOURCE_KIND_BUILTIN.equalsIgnoreCase(existing.getSourceKind())) {
            throw new ServiceException("内置推荐包仅支持随应用版本升级，不能用 ZIP 覆盖", 400);
        }
        ExpertPackageScanner.Outcome outcome;
        long size = declaredSize;
        String fileName = originalFilename;
        // 内置推荐包升级的目标质量记录来自 catalog；ZIP 升级 targetQuality / targetQualityCheckedAt 恒为 null
        ExpertPackageContentService.RecommendedMeta targetMeta =
            zipBytes == null ? contentService.recommendedMeta(pid) : null;
        ExpertPackageQualityVo targetQuality = targetMeta == null ? null : targetMeta.quality();
        String targetQualityCheckedAt = targetMeta == null ? null : targetMeta.qualityCheckedAt();
        if (zipBytes != null) {
            if (zipBytes.length > ExpertPackageZipGuard.MAX_ARCHIVE_BYTES) {
                return rejectedPreview(tenantId, operatorId, pid, existing, List.of(
                    ExpertPackageFinding.hard("ARCHIVE_TOO_LARGE", null, "压缩包超过 32 MB 上限")),
                    ExpertPackageScanService.sanitizeFilename(originalFilename),
                    ExpertPackageFingerprint.sha256Hex(zipBytes), null, 0L, 0, 0.0, null, null);
            }
            outcome = ExpertPackageScanner.scan(zipBytes);
            if (size <= 0) {
                size = zipBytes.length;
            }
        } else {
            outcome = contentService.scanBuiltinPack(pid);
            if (outcome == null) {
                throw new ServiceException("该专家包不是内置推荐包，请上传新版 ZIP 文件", 400);
            }
            fileName = "builtin:" + pid;
            size = 0;
        }
        if (outcome.rejected()) {
            String zipSha = outcome.zipSha256() == null || outcome.zipSha256().isBlank()
                ? ExpertPackageFingerprint.sha256Hex(zipBytes) : outcome.zipSha256();
            return rejectedPreview(tenantId, operatorId, pid, existing, outcome.findings(),
                ExpertPackageScanService.sanitizeFilename(fileName), zipSha, outcome.license(),
                outcome.expandedBytes(), outcome.entryCount(), outcome.maxCompressionRatio(),
                targetQuality, targetQualityCheckedAt);
        }
        if (!pid.equals(outcome.packageId())) {
            throw new ServiceException("ZIP 包内标识（" + outcome.packageId()
                + "）与目标专家包（" + pid + "）不一致", 400);
        }
        if (Objects.equals(existing.getContentHash(), outcome.contentHash())) {
            return new ExpertPackageUpdatePreviewVo(
                false, true, true, pid, existing.getCurrentVersion(), outcome.version(),
                existing.getContentHash(), outcome.contentHash(), null, null,
                ExpertPackageChangeSummaryVo.empty(),
                ExpertPackageScanService.toFindingVos(outcome.findings()),
                "已是最新版本", outcome.expandedBytes(), outcome.entryCount(),
                outcome.maxCompressionRatio(), outcome.license(),
                targetQuality, targetQualityCheckedAt);
        }
        AssistantExpertPackageVersion currentSnapshot = versionMapper.selectByHash(tenantId, pid,
            existing.getContentHash());
        ExpertPackageProjection.Projection oldProjection = projectionOf(currentSnapshot);
        ExpertPackageChangeSummaryVo summary = computeSummary(tenantId, pid, oldProjection,
            outcome.projection(), kbEnforcedFor(pid, outcome));
        ExpertPackageScanTokenStore.Issued issued = tokenStore.issue(tenantId, operatorId, outcome,
            fileName, size);
        return new ExpertPackageUpdatePreviewVo(
            false, false, false, pid, existing.getCurrentVersion(), outcome.version(),
            existing.getContentHash(), outcome.contentHash(), issued.scanToken(),
            ExpertPackageScanService.toLocal(issued.expiresAtMillis()), summary,
            ExpertPackageScanService.toFindingVos(outcome.findings()),
            "检测到新版本，请确认更新", outcome.expandedBytes(), outcome.entryCount(),
            outcome.maxCompressionRatio(), outcome.license(),
            targetQuality, targetQualityCheckedAt);
    }

    public ExpertPackageUpdatePreviewVo rejectOversizedPreview(String tenantId, Long operatorId,
                                                               String packageId, String originalFilename,
                                                               long size, String zipSha256) {
        requireTenant(tenantId);
        requireActor(operatorId);
        if (packageId == null || packageId.isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        String pid = packageId.trim();
        AssistantExpertPackage existing = packageMapper.selectByTenantAndPackage(tenantId, pid);
        if (existing == null) {
            throw new ServiceException("专家包尚未安装：" + pid, 404);
        }
        String sha = zipSha256 == null || zipSha256.isBlank()
            ? ExpertPackageFingerprint.sha256Hex(new byte[0]) : zipSha256;
        return rejectedPreview(tenantId, operatorId, pid, existing, List.of(
            ExpertPackageFinding.hard("ARCHIVE_TOO_LARGE", null, "压缩包超过 32 MB 上限")),
            ExpertPackageScanService.sanitizeFilename(originalFilename), sha, null,
            0L, 0, 0.0, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public ExpertPackageActionVo confirmUpdate(String tenantId, Long operatorId,
                                               ExpertPackageUpdateConfirmBo bo) {
        requireTenant(tenantId);
        requireActor(operatorId);
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        if (!bo.effectiveConfirmed()) {
            throw new ServiceException("请确认更新内容后再执行", 400);
        }
        if (bo.packageId() == null || bo.packageId().isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        String packageId = bo.packageId().trim();
        AssistantExpertPackage existing = packageMapper.selectByTenantAndPackage(tenantId, packageId);
        if (existing == null) {
            throw new ServiceException("专家包尚未安装：" + packageId, 404);
        }
        ExpertPackageScanTokenStore.Pending pending = tokenStore.peek(bo.scanToken(), tenantId, operatorId);
        ExpertPackageScanner.Outcome outcome = pending.outcome();
        requireImportable(outcome);
        if (!packageId.equals(outcome.packageId())) {
            throw new ServiceException("扫描令牌对应的专家包标识与目标不一致", 400);
        }
        if (Objects.equals(existing.getContentHash(), outcome.contentHash())) {
            tokenStore.consume(bo.scanToken(), tenantId, operatorId);
            return action(packageId, existing.getCurrentVersion(), "UP_TO_DATE", "已是最新版本",
                existing.getCurrentVersion(), existing.getContentHash(), true,
                true, true,
                0, 0, 0, outcome.skillCount(), outcome.expertCount(),
                ExpertPackageChangeSummaryVo.empty());
        }
        LocalDateTime now = LocalDateTime.now();
        AssistantExpertPackageVersion currentSnapshot = versionMapper.selectByHash(tenantId, packageId,
            existing.getContentHash());
        ExpertPackageProjection.Projection oldProjection = projectionOf(currentSnapshot);
        ExpertPackageChangeSummaryVo summary = computeSummary(tenantId, packageId, oldProjection,
            outcome.projection(), kbEnforcedFor(packageId, outcome));
        if (!summary.publishedExperts().isEmpty()
            && !Boolean.TRUE.equals(bo.acknowledgedRepublish())) {
            throw new ServiceException("更新会改动已发布专家并生成新草稿，请确认知悉后再继续", 400);
        }
        tokenStore.consume(bo.scanToken(), tenantId, operatorId);
        if (Boolean.TRUE.equals(bo.backup())) {
            backupLocalOverrides(tenantId, packageId, currentSnapshot);
        }
        writeSnapshotIfAbsent(tenantId, packageId, outcome, operatorId, now);
        int updated = packageMapper.updateCurrent(tenantId, packageId,
            limit(outcome.displayName(), 128), limit(outcome.description(), 1024),
            outcome.version(), outcome.contentHash(), outcome.manifestJson(), operatorId, now,
            existing.getContentHash());
        if (updated == 0) {
            throw new ServiceException("专家包已被其他操作更新或移除，请刷新后重试", 409);
        }
        int writtenSkills = syncSkills(tenantId, operatorId, packageId, outcome.version(),
            outcome.projection().skills(), now);
        disableRemovedSkills(tenantId, operatorId, packageId, outcome.projection().skills());
        int draftCount = syncExperts(tenantId, operatorId, packageId, outcome.version(),
            outcome.projection().experts(), false, kbEnforcedFor(packageId, outcome));
        int pendingScripts = countScriptSkills(outcome.projection().skills());
        writeLedger(tenantId, packageId, pending.originalFilename(), outcome.zipSha256(),
            STATUS_IMPORTED, ExpertPackageScanService.findingsJson(outcome.findings()),
            limit(outcome.license(), 64), operatorId, now);
        writeAudit(tenantId, packageId, "package_update", existing.getSourceKind(), outcome.version(),
            outcome.contentHash(), operatorId,
            "更新专家包：技能 " + outcome.skillCount() + "，草稿专家 " + draftCount
                + "，本地修改技能 " + summary.localModifiedSkills().size());
        return action(packageId, outcome.version(), "UPDATED", "专家包已更新",
            outcome.version(), outcome.contentHash(), true,
            false, false,
            writtenSkills, draftCount, pendingScripts, outcome.skillCount(),
            outcome.expertCount(), summary);
    }

    // ------------------------------------------------------------------
    // 回滚
    // ------------------------------------------------------------------

    @Transactional(rollbackFor = Exception.class)
    public ExpertPackageActionVo rollback(String tenantId, Long operatorId, ExpertPackageRollbackBo bo) {
        requireTenant(tenantId);
        requireActor(operatorId);
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        if (!bo.effectiveConfirmed()) {
            throw new ServiceException("请确认要回滚到目标版本", 400);
        }
        if (bo.packageId() == null || bo.packageId().isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        String packageId = bo.packageId().trim();
        AssistantExpertPackage existing = packageMapper.selectByTenantAndPackage(tenantId, packageId);
        if (existing == null) {
            throw new ServiceException("专家包尚未安装：" + packageId, 404);
        }
        AssistantExpertPackageVersion target = resolveTargetSnapshot(tenantId, packageId, bo);
        if (target == null) {
            throw new ServiceException("目标版本快照不存在", 404);
        }
        if (Objects.equals(existing.getContentHash(), target.getContentHash())) {
            return action(packageId, target.getVersion(), "UP_TO_DATE", "当前已是目标版本",
                existing.getCurrentVersion(), existing.getContentHash(), true,
                true, true,
                0, 0, 0, 0, 0, ExpertPackageChangeSummaryVo.empty());
        }
        LocalDateTime now = LocalDateTime.now();
        AssistantExpertPackageVersion currentSnapshot = versionMapper.selectByHash(tenantId, packageId,
            existing.getContentHash());
        // 先用未备份的当前快照算旧投影（与更新预览/确认同口径），再把本地修改备份写进当前快照
        ExpertPackageProjection.Projection oldProjection = projectionOf(currentSnapshot);
        ExpertPackageProjection.Projection targetProjection = ExpertPackageProjection.fromSnapshot(
            target.getManifestJson(), target.getFilesJson());
        ExpertPackageChangeSummaryVo summary = computeSummary(tenantId, packageId, oldProjection,
            targetProjection, kbEnforcedFor(packageId, null));
        backupLocalOverrides(tenantId, packageId, currentSnapshot);
        ExpertPackageManifest targetManifest =
            ExpertPackageManifest.fromStorageJson(target.getManifestJson());
        String targetDisplayName = targetManifest != null
            && targetManifest.displayName() != null && !targetManifest.displayName().isBlank()
            ? limit(targetManifest.displayName(), 128) : existing.getDisplayName();
        String targetDescription = targetManifest != null && targetManifest.description() != null
            ? limit(targetManifest.description(), 1024) : existing.getDescription();
        int updated = packageMapper.updateCurrent(tenantId, packageId, targetDisplayName,
            targetDescription, target.getVersion(), target.getContentHash(),
            target.getManifestJson(), operatorId, now, existing.getContentHash());
        if (updated == 0) {
            throw new ServiceException("专家包已被其他操作更新或移除，请刷新后重试", 409);
        }
        int writtenSkills = syncSkills(tenantId, operatorId, packageId, target.getVersion(),
            targetProjection.skills(), now);
        disableRemovedSkills(tenantId, operatorId, packageId, targetProjection.skills());
        int draftCount = syncExperts(tenantId, operatorId, packageId, target.getVersion(),
            targetProjection.experts(), true, kbEnforcedFor(packageId, null));
        int pendingScripts = countScriptSkills(targetProjection.skills());
        writeAudit(tenantId, packageId, "package_rollback", existing.getSourceKind(),
            target.getVersion(), target.getContentHash(), operatorId,
            "回滚专家包：目标 v" + target.getVersion() + "，技能 " + targetProjection.skillCount()
                + "，草稿专家 " + draftCount);
        return action(packageId, target.getVersion(), "ROLLED_BACK", "已回滚到目标版本",
            target.getVersion(), target.getContentHash(), true,
            false, false,
            writtenSkills, draftCount, pendingScripts,
            targetProjection.skillCount(), targetProjection.expertCount(), summary);
    }

    private AssistantExpertPackageVersion resolveTargetSnapshot(String tenantId, String packageId,
                                                                ExpertPackageRollbackBo bo) {
        if (bo.versionId() != null) {
            return versionMapper.selectByIdAndPackage(tenantId, packageId, bo.versionId());
        }
        if (bo.contentHash() != null && !bo.contentHash().isBlank()) {
            return versionMapper.selectByHash(tenantId, packageId, bo.contentHash().trim());
        }
        if (bo.version() != null && !bo.version().isBlank()) {
            String targetVersion = bo.version().trim();
            List<AssistantExpertPackageVersion> rows = versionMapper.selectByPackage(tenantId, packageId);
            AssistantExpertPackageVersion match = null;
            int matches = 0;
            if (rows != null) {
                for (AssistantExpertPackageVersion row : rows) {
                    if (row != null && targetVersion.equals(row.getVersion())) {
                        matches++;
                        if (match == null) {
                            match = row;
                        }
                    }
                }
            }
            if (matches > 1) {
                throw new ServiceException("存在多个同版本快照，请指定快照指纹或版本 ID", 409);
            }
            return match;
        }
        throw new ServiceException("请指定回滚目标版本（version / contentHash / versionId）", 400);
    }

    // ------------------------------------------------------------------
    // 共用落库
    // ------------------------------------------------------------------

    private ExpertPackageActionVo persistNew(String tenantId, Long operatorId,
                                             ExpertPackageScanner.Outcome outcome, String sourceKind,
                                             String sourceUrl, String sourceRef, String originalFilename,
                                             String zipSha, String auditAction) {
        String packageId = outcome.packageId();
        LocalDateTime now = LocalDateTime.now();
        writeSnapshotIfAbsent(tenantId, packageId, outcome, operatorId, now);
        AssistantExpertPackage pkg = new AssistantExpertPackage();
        pkg.setId(IdWorker.getId());
        pkg.setTenantId(tenantId);
        pkg.setPackageId(packageId);
        pkg.setDisplayName(limit(outcome.displayName(), 128));
        pkg.setDescription(limit(outcome.description(), 1024));
        pkg.setSourceKind(sourceKind);
        pkg.setCertification(SOURCE_KIND_BUILTIN.equals(sourceKind) ? "official" : "self");
        pkg.setSourceUrl(sourceUrl);
        pkg.setSourceRef(limit(sourceRef, 500));
        pkg.setCurrentVersion(outcome.version());
        pkg.setContentHash(outcome.contentHash());
        pkg.setManifestJson(outcome.manifestJson());
        pkg.setInstalledBy(operatorId);
        pkg.setInstalledAt(now);
        pkg.setUpdateBy(operatorId);
        pkg.setUpdateTime(now);
        int inserted = packageMapper.insertPackage(pkg);
        if (inserted == 0) {
            AssistantExpertPackage raced = packageMapper.selectByTenantAndPackage(tenantId, packageId);
            if (raced != null) {
                return action(packageId, raced.getCurrentVersion(), "ALREADY_INSTALLED",
                    "该专家包已安装最新版本", raced.getCurrentVersion(), raced.getContentHash(),
                    true, true, true, 0, 0, 0, outcome.skillCount(), outcome.expertCount(),
                    ExpertPackageChangeSummaryVo.empty());
            }
            throw new ServiceException("专家包安装写入失败，请刷新后重试", 409);
        }
        int writtenSkills = syncSkills(tenantId, operatorId, packageId, outcome.version(),
            outcome.projection().skills(), now);
        int draftCount = syncExperts(tenantId, operatorId, packageId, outcome.version(),
            outcome.projection().experts(), false, kbEnforcedFor(packageId, outcome));
        int pendingScripts = countScriptSkills(outcome.projection().skills());
        writeLedger(tenantId, packageId, originalFilename, zipSha, STATUS_IMPORTED,
            ExpertPackageScanService.findingsJson(outcome.findings()),
            limit(outcome.license(), 64), operatorId, now);
        writeAudit(tenantId, packageId, auditAction, sourceKind, outcome.version(),
            outcome.contentHash(), operatorId,
            "导入专家包：技能 " + outcome.skillCount() + "，草稿专家 " + draftCount
                + "，待审批脚本技能 " + pendingScripts);
        return action(packageId, outcome.version(), "IMPORTED",
            SOURCE_KIND_BUILTIN.equals(sourceKind) ? "内置专家包已安装" : "专家包已导入为草稿",
            outcome.version(), outcome.contentHash(), true, false, false,
            writtenSkills, draftCount, pendingScripts, outcome.skillCount(),
            outcome.expertCount(), ExpertPackageChangeSummaryVo.empty());
    }

    private AssistantExpertPackageVersion writeSnapshotIfAbsent(String tenantId, String packageId,
                                                                ExpertPackageScanner.Outcome outcome,
                                                                Long operatorId, LocalDateTime now) {
        AssistantExpertPackageVersion existing = versionMapper.selectByHash(tenantId, packageId,
            outcome.contentHash());
        if (existing != null) {
            return existing;
        }
        AssistantExpertPackageVersion version = new AssistantExpertPackageVersion();
        version.setId(IdWorker.getId());
        version.setTenantId(tenantId);
        version.setPackageId(packageId);
        version.setVersion(outcome.version());
        version.setContentHash(outcome.contentHash());
        version.setManifestJson(outcome.manifestJson());
        version.setFilesJson(outcome.filesJson());
        version.setScanJson(outcome.scanJson());
        version.setCreatedBy(operatorId);
        version.setCreatedAt(now);
        int rows = versionMapper.insertVersion(version);
        if (rows == 0) {
            throw new ServiceException("专家包版本快照写入失败", 500);
        }
        return version;
    }

    private int syncSkills(String tenantId, Long operatorId, String packageId, String packageVersion,
                           List<ExpertPackageProjection.ProjectedSkill> skills, LocalDateTime now) {
        if (skills == null) {
            return 0;
        }
        int written = 0;
        for (ExpertPackageProjection.ProjectedSkill skill : skills) {
            if (skill == null) {
                continue;
            }
            if (skill.body() != null && skill.body().length() > ExpertPackageProjection.SKILL_BODY_MAX) {
                throw new ServiceException("包内技能 " + skill.skillId() + " 正文超过 "
                    + ExpertPackageProjection.SKILL_BODY_MAX + " 字上限", 400);
            }
            if (BuiltinSkillCatalog.isBuiltin(skill.skillId())) {
                continue;
            }
            AssistantSkill existing = skillMapper.selectLocalOne(tenantId, skill.skillId());
            if (existing != null) {
                if (existing.getPackageId() == null || !existing.getPackageId().equals(packageId)) {
                    throw new ServiceException("技能标识 " + skill.skillId()
                        + " 已被本租户其他来源占用，无法导入专家包", 409);
                }
                existing.setDisplayName(limit(skill.displayName(), 64));
                existing.setDescription(limit(skill.description(), 1024));
                existing.setMinRole(skill.minRole());
                existing.setBody(skill.body());
                existing.setModuleKey(limit(skill.moduleKey(), 32));
                existing.setSource(limit(packageId, 64));
                existing.setVersion(limit(skill.version(), 32));
                existing.setSha256(skill.sha256());
                existing.setOriginSha256(skill.originSha256());
                existing.setPackageId(packageId);
                existing.setPackageVersion(limit(packageVersion, 32));
                existing.setHasScripts(skill.hasScripts() ? 1 : 0);
                if (skill.hasScripts()) {
                    existing.setDisabled(1);
                } else if (existing.getDisabled() == null) {
                    existing.setDisabled(0);
                }
                if (existing.getInstalledBy() == null) {
                    existing.setInstalledBy(operatorId);
                }
                if (existing.getInstalledAt() == null) {
                    existing.setInstalledAt(new Date());
                }
                existing.setUpdateBy(operatorId);
                existing.setUpdateTime(new Date());
                int rows = skillMapper.updateById(existing);
                if (rows == 0) {
                    throw new ServiceException("技能 " + skill.skillId() + " 保存失败", 500);
                }
                written++;
            } else {
                AssistantSkill row = new AssistantSkill();
                row.setId(IdWorker.getId());
                row.setTenantId(tenantId);
                row.setSkillId(skill.skillId());
                row.setDisplayName(limit(skill.displayName(), 64));
                row.setDescription(limit(skill.description(), 1024));
                row.setMinRole(skill.minRole());
                row.setBody(skill.body());
                row.setModuleKey(limit(skill.moduleKey(), 32));
                row.setSource(limit(packageId, 64));
                row.setVersion(limit(skill.version(), 32));
                row.setSha256(skill.sha256());
                row.setOriginSha256(skill.originSha256());
                row.setPackageId(packageId);
                row.setPackageVersion(limit(packageVersion, 32));
                row.setHasScripts(skill.hasScripts() ? 1 : 0);
                row.setDisabled(skill.hasScripts() ? 1 : 0);
                row.setInstalledBy(operatorId);
                row.setInstalledAt(new Date());
                row.setCreateBy(operatorId);
                row.setCreateTime(new Date());
                row.setUpdateBy(operatorId);
                row.setUpdateTime(new Date());
                int rows = skillMapper.insert(row);
                if (rows == 0) {
                    throw new ServiceException("技能 " + skill.skillId() + " 写入失败", 500);
                }
                written++;
            }
        }
        // 2026-12-23 活体回修：导入 / 安装 / 更新 / 回滚都经这里写技能行（含随后的停用移除技能），
        // 漏了缓存失效广播会让技能清单/详情在 30 秒 TTL 内读到旧快照（A2 缓存断言 / A5 活体红）。
        // 事务内调用会登记 afterCommit，提交后才失效＋广播。
        SkillCacheBroadcaster.publishReload(tenantId);
        return written;
    }

    /** 目标版本已不包含的包内技能行置停用（不删行，保留正文与本地修改）。 */
    private void disableRemovedSkills(String tenantId, Long operatorId, String packageId,
                                      List<ExpertPackageProjection.ProjectedSkill> skills) {
        List<AssistantSkill> rows = skillMapper.selectLocalByTenant(tenantId);
        if (rows == null || rows.isEmpty()) {
            return;
        }
        Set<String> targetIds = new HashSet<>();
        if (skills != null) {
            for (ExpertPackageProjection.ProjectedSkill skill : skills) {
                if (skill != null) {
                    targetIds.add(skill.skillId());
                }
            }
        }
        for (AssistantSkill row : rows) {
            if (row == null || row.getId() == null || !packageId.equals(row.getPackageId())) {
                continue;
            }
            if (targetIds.contains(row.getSkillId()) || Integer.valueOf(1).equals(row.getDisabled())) {
                continue;
            }
            AssistantSkill update = new AssistantSkill();
            update.setId(row.getId());
            update.setDisabled(1);
            update.setUpdateBy(operatorId);
            update.setUpdateTime(new Date());
            int updated = skillMapper.updateById(update);
            if (updated == 0) {
                throw new ServiceException("技能 " + row.getSkillId() + " 停用失败", 500);
            }
        }
    }

    /**
     * 同步包内专家草稿行。
     *
     * @return 本轮处于草稿 / 被更新的专家数（用于回包 draftExperts）
     */
    private int syncExperts(String tenantId, Long operatorId, String packageId, String packageVersion,
                            List<ExpertPackageProjection.ProjectedExpert> experts, boolean forceDraft,
                            String kbEnforced) {
        String targetKb = "1".equals(kbEnforced) ? "1" : "0";
        List<AssistantSubagentDef> existingRows = defMapper.selectPackageExperts(tenantId, packageId);
        Map<String, AssistantSubagentDef> bySlug = new LinkedHashMap<>();
        if (existingRows != null) {
            for (AssistantSubagentDef row : existingRows) {
                if (row != null && row.getSlug() != null) {
                    bySlug.put(row.getSlug(), row);
                }
            }
        }
        Set<String> targetSlugs = new LinkedHashSet<>();
        int draftCount = 0;
        if (experts != null) {
            for (ExpertPackageProjection.ProjectedExpert expert : experts) {
                if (expert == null) {
                    continue;
                }
                String slug = expert.slug();
                if (!targetSlugs.add(slug)) {
                    throw new ServiceException("专家标识重复：" + slug, 400);
                }
                AssistantSubagentDef existing = bySlug.get(slug);
                if (existing != null) {
                    String currentKb = existing.getKbEnforced() == null || existing.getKbEnforced().isBlank()
                        ? "0" : existing.getKbEnforced().trim();
                    boolean changed = !Objects.equals(existing.getName(), expert.name())
                        || !Objects.equals(existing.getDescription(), expert.description())
                        || !Objects.equals(existing.getSystemPrompt(), expert.systemPrompt())
                        || !Objects.equals(currentKb, targetKb);
                    String status = existing.getPublishStatus();
                    if (changed || forceDraft) {
                        AssistantSubagentDef def = new AssistantSubagentDef();
                        def.setId(existing.getId());
                        def.setTenantId(tenantId);
                        def.setSlug(slug);
                        def.setName(limit(expert.name(), 64));
                        def.setDescription(limit(expert.description(), 1024));
                        def.setSystemPrompt(expert.systemPrompt());
                        def.setPublishStatus("draft");
                        def.setSourceKind("package");
                        def.setPackageId(packageId);
                        def.setPackageVersion(limit(packageVersion, 32));
                        def.setKbEnforced(targetKb);
                        def.setLockVersion((existing.getLockVersion() == null ? 0
                            : existing.getLockVersion()) + 1);
                        def.setUpdateBy(operatorId);
                        int expectedLock = existing.getLockVersion() == null ? 0 : existing.getLockVersion();
                        int rows = defMapper.updatePackageExpert(def, expectedLock);
                        if (rows == 0) {
                            throw new ServiceException("专家 " + slug + " 已被他人修改，请刷新后重试", 409);
                        }
                        draftCount++;
                    } else {
                        defMapper.updatePackageExpertVersion(tenantId, packageId, existing.getId(),
                            limit(packageVersion, 32), targetKb, operatorId);
                        if ("draft".equalsIgnoreCase(status) || "rejected".equalsIgnoreCase(status)) {
                            draftCount++;
                        }
                    }
                } else {
                    AssistantSubagentDef conflict = defMapper.selectBySlug(tenantId, slug);
                    if (conflict != null) {
                        throw new ServiceException("专家标识 " + slug + " 已被本租户其他专家占用", 409);
                    }
                    AssistantSubagentDef def = new AssistantSubagentDef();
                    def.setId(IdWorker.getId());
                    def.setTenantId(tenantId);
                    def.setSlug(slug);
                    def.setName(limit(expert.name(), 64));
                    def.setColor(DEFAULT_EXPERT_COLOR);
                    def.setDescription(limit(expert.description(), 1024));
                    def.setToolsMode("all");
                    def.setSystemPrompt(expert.systemPrompt());
                    def.setPublishStatus("draft");
                    def.setOwnerId(operatorId);
                    def.setSourceKind("package");
                    def.setPackageId(packageId);
                    def.setPackageVersion(limit(packageVersion, 32));
                    def.setKbEnforced(targetKb);
                    def.setVersion(1);
                    def.setLockVersion(0);
                    def.setSort(0);
                    def.setBuiltin("0");
                    def.setCreateBy(operatorId);
                    def.setUpdateBy(operatorId);
                    int rows = defMapper.insertPackageExpert(def);
                    if (rows == 0) {
                        throw new ServiceException("专家 " + slug + " 写入失败", 500);
                    }
                    draftCount++;
                }
            }
        }
        if (existingRows != null) {
            for (AssistantSubagentDef row : existingRows) {
                if (row == null || row.getSlug() == null || targetSlugs.contains(row.getSlug())) {
                    continue;
                }
                if ("draft".equalsIgnoreCase(row.getPublishStatus())
                    || "rejected".equalsIgnoreCase(row.getPublishStatus())) {
                    defMapper.softDeletePackageExpert(tenantId, packageId, row.getId(), operatorId);
                }
            }
        }
        return draftCount;
    }

    /** 更新 / 回滚前把本租户对旧版技能的本地修改备份进旧快照，避免升级覆盖后丢失。 */
    private void backupLocalOverrides(String tenantId, String packageId,
                                      AssistantExpertPackageVersion snapshot) {
        if (snapshot == null) {
            return;
        }
        List<AssistantSkill> rows = skillMapper.selectLocalByTenant(tenantId);
        if (rows == null || rows.isEmpty()) {
            return;
        }
        List<ExpertPackageProjection.LocalOverrideInput> overrides = new ArrayList<>();
        for (AssistantSkill row : rows) {
            if (row == null || !packageId.equals(row.getPackageId()) || !isLocallyModified(row)) {
                continue;
            }
            overrides.add(new ExpertPackageProjection.LocalOverrideInput(
                row.getSkillId(), row.getDisplayName(), row.getDescription(), row.getBody(),
                row.getMinRole(), row.getModuleKey()));
        }
        if (overrides.isEmpty()) {
            return;
        }
        String merged = ExpertPackageProjection.mergeLocalOverrides(snapshot.getFilesJson(), overrides);
        int updated = versionMapper.updateFilesJson(tenantId, packageId, snapshot.getId(), merged);
        if (updated == 0) {
            throw new ServiceException("旧版本快照备份本地修改失败", 500);
        }
        snapshot.setFilesJson(merged);
    }

    private void writeLedger(String tenantId, String packageId, String originalFilename, String zipSha256,
                             String status, String findingsJson, String license, Long operatorId,
                             LocalDateTime now) {
        AssistantExpertPackageImport row = new AssistantExpertPackageImport();
        row.setId(IdWorker.getId());
        row.setTenantId(tenantId);
        row.setPackageId(packageId);
        row.setOriginalFilename(originalFilename == null ? null : limit(originalFilename, 255));
        row.setZipSha256(zipSha256);
        row.setStatus(status);
        row.setFindingsJson(findingsJson == null ? "[]" : findingsJson);
        row.setLicense(license);
        row.setCreatedBy(operatorId);
        row.setCreatedAt(now);
        int inserted = importMapper.insertImport(row);
        if (inserted == 0) {
            throw new ServiceException("导入流水写入失败", 500);
        }
    }

    private void writeAudit(String tenantId, String packageId, String action, String sourceKind,
                            String version, String sha256, Long operatorId, String detail) {
        AssistantSkillAudit audit = new AssistantSkillAudit();
        audit.setId(IdWorker.getId());
        audit.setTenantId(tenantId);
        audit.setSkillId(limit(packageId, 64));
        audit.setAction(limit(action, 32));
        audit.setSource(limit(sourceKind, 64));
        audit.setVersion(limit(version, 32));
        audit.setSha256(sha256);
        audit.setOperatorId(operatorId);
        audit.setDetail(limit(detail, 1024));
        audit.setCreateTime(new Date());
        auditMapper.insert(audit);
    }

    /** 变更摘要（更新预览 / 更新确认 / 回滚共用；纯读）。 */
    ExpertPackageChangeSummaryVo computeSummary(String tenantId, String packageId,
                                                ExpertPackageProjection.Projection oldProjection,
                                                ExpertPackageProjection.Projection newProjection,
                                                String targetKbEnforced) {
        Map<String, String> oldSkills = skillsBySha(oldProjection);
        Map<String, String> newSkills = skillsBySha(newProjection);
        List<String> addedSkills = new ArrayList<>();
        List<String> modifiedSkills = new ArrayList<>();
        for (Map.Entry<String, String> e : newSkills.entrySet()) {
            if (!oldSkills.containsKey(e.getKey())) {
                addedSkills.add(e.getKey());
            } else if (!Objects.equals(oldSkills.get(e.getKey()), e.getValue())) {
                modifiedSkills.add(e.getKey());
            }
        }
        List<String> removedSkills = new ArrayList<>();
        for (String id : oldSkills.keySet()) {
            if (!newSkills.containsKey(id)) {
                removedSkills.add(id);
            }
        }
        List<String> localModifiedSkills = new ArrayList<>();
        List<AssistantSkill> localRows = skillMapper.selectLocalByTenant(tenantId);
        if (localRows != null) {
            for (AssistantSkill row : localRows) {
                if (row != null && packageId.equals(row.getPackageId()) && isLocallyModified(row)) {
                    localModifiedSkills.add(row.getSkillId());
                }
            }
        }
        Map<String, String> oldExperts = expertsBySha(oldProjection);
        Map<String, String> newExperts = expertsBySha(newProjection);
        Map<String, String> oldExpertNames = expertNames(oldProjection);
        Map<String, String> newExpertNames = expertNames(newProjection);
        List<String> addedExperts = new ArrayList<>();
        List<String> modifiedExperts = new ArrayList<>();
        for (Map.Entry<String, String> e : newExperts.entrySet()) {
            String display = newExpertNames.getOrDefault(e.getKey(), e.getKey());
            if (!oldExperts.containsKey(e.getKey())) {
                addedExperts.add(display);
            } else if (!Objects.equals(oldExperts.get(e.getKey()), e.getValue())) {
                modifiedExperts.add(display);
            }
        }
        List<String> removedExperts = new ArrayList<>();
        for (String slug : oldExperts.keySet()) {
            if (!newExperts.containsKey(slug)) {
                removedExperts.add(oldExpertNames.getOrDefault(slug, slug));
            }
        }
        List<String> publishedExperts = new ArrayList<>();
        String targetKb = "1".equals(targetKbEnforced) ? "1" : "0";
        List<AssistantSubagentDef> expertRows = defMapper.selectPackageExperts(tenantId, packageId);
        if (expertRows != null) {
            for (AssistantSubagentDef row : expertRows) {
                if (row == null || row.getSlug() == null || !newExperts.containsKey(row.getSlug())) {
                    continue;
                }
                if (!isPublishedStatus(row.getPublishStatus())) {
                    continue;
                }
                String oldSha = oldExperts.get(row.getSlug());
                String rowKb = row.getKbEnforced() == null || row.getKbEnforced().isBlank()
                    ? "0" : row.getKbEnforced().trim();
                if (oldSha == null || !Objects.equals(oldSha, newExperts.get(row.getSlug()))
                    || !Objects.equals(rowKb, targetKb)) {
                    publishedExperts.add(newExpertNames.getOrDefault(row.getSlug(), row.getSlug()));
                }
            }
        }
        return new ExpertPackageChangeSummaryVo(addedSkills, modifiedSkills, removedSkills,
            localModifiedSkills, addedExperts, modifiedExperts, removedExperts, publishedExperts);
    }

    public static boolean isLocallyModified(AssistantSkill row) {
        return row != null && row.getOriginSha256() != null && !row.getOriginSha256().isBlank()
            && row.getSha256() != null && !row.getSha256().isBlank()
            && !row.getOriginSha256().equals(row.getSha256());
    }

    private static boolean isPublishedStatus(String status) {
        return "shared".equalsIgnoreCase(status) || "disabled".equalsIgnoreCase(status);
    }

    private static Map<String, String> skillsBySha(ExpertPackageProjection.Projection p) {
        Map<String, String> out = new LinkedHashMap<>();
        if (p != null && p.skills() != null) {
            for (ExpertPackageProjection.ProjectedSkill s : p.skills()) {
                if (s != null && !BuiltinSkillCatalog.isBuiltin(s.skillId())) {
                    out.put(s.skillId(), s.sha256());
                }
            }
        }
        return out;
    }

    private static Map<String, String> expertsBySha(ExpertPackageProjection.Projection p) {
        Map<String, String> out = new LinkedHashMap<>();
        if (p != null && p.experts() != null) {
            for (ExpertPackageProjection.ProjectedExpert e : p.experts()) {
                if (e != null) {
                    out.put(e.slug(), e.sha256());
                }
            }
        }
        return out;
    }

    private static Map<String, String> expertNames(ExpertPackageProjection.Projection p) {
        Map<String, String> out = new LinkedHashMap<>();
        if (p != null && p.experts() != null) {
            for (ExpertPackageProjection.ProjectedExpert e : p.experts()) {
                if (e != null && e.name() != null && !e.name().isBlank()) {
                    out.put(e.slug(), e.name());
                }
            }
        }
        return out;
    }

    static ExpertPackageProjection.Projection projectionOf(AssistantExpertPackageVersion version) {
        if (version == null) {
            return null;
        }
        return ExpertPackageProjection.fromSnapshot(version.getManifestJson(), version.getFilesJson());
    }

    private ExpertPackageUpdatePreviewVo rejectedPreview(String tenantId, Long operatorId,
                                                         String packageId, AssistantExpertPackage existing,
                                                         List<ExpertPackageFinding> findings,
                                                         String originalFilename, String zipSha256,
                                                         String license, long expandedBytes,
                                                         int entryCount,
                                                         double maxCompressionRatio,
                                                         ExpertPackageQualityVo targetQuality,
                                                         String targetQualityCheckedAt) {
        writeLedger(tenantId, packageId, originalFilename, zipSha256, STATUS_REJECTED,
            ExpertPackageScanService.findingsJson(findings), license, operatorId,
            LocalDateTime.now());
        return new ExpertPackageUpdatePreviewVo(
            true, false, false, packageId, existing.getCurrentVersion(), null,
            existing.getContentHash(), null, null, null,
            ExpertPackageChangeSummaryVo.empty(),
            ExpertPackageScanService.toFindingVos(findings),
            "结构检查或安全检查未通过，已拒收", expandedBytes, entryCount,
            maxCompressionRatio, license, targetQuality, targetQualityCheckedAt);
    }

    /**
     * 包是否审慎：扫描结果 / 包标识常量 / 推荐目录（cautious 或 kbBindingRequired）任一命中即审慎。
     */
    private boolean cautiousPackage(String packageId, ExpertPackageScanner.Outcome outcome) {
        if (outcome != null && outcome.cautious()) {
            return true;
        }
        if (ExpertPackageScanner.isCautiousPackage(packageId)) {
            return true;
        }
        ExpertPackageContentService.RecommendedMeta meta = contentService.recommendedMeta(packageId);
        return meta != null && (meta.cautious() || meta.kbBindingRequired());
    }

    /** 专家行 kb_enforced 落库值：审慎包=1（发布/绑定强制知识库且拒绝回答），非审慎/存量=0。 */
    private String kbEnforcedFor(String packageId, ExpertPackageScanner.Outcome outcome) {
        return cautiousPackage(packageId, outcome) ? "1" : "0";
    }

    private static void requireImportable(ExpertPackageScanner.Outcome outcome) {
        if (outcome == null || outcome.rejected()) {
            throw new ServiceException("专家包未通过扫描，不能导入", 400);
        }
        if (outcome.manifest() == null || outcome.projection() == null) {
            throw new ServiceException("专家包内容无效，不能导入", 400);
        }
    }

    private static String firstHardMessage(ExpertPackageScanner.Outcome outcome) {
        if (outcome.findings() != null) {
            for (ExpertPackageFinding f : outcome.findings()) {
                if (f != null && f.isHard()) {
                    return f.message();
                }
            }
        }
        return "结构检查未通过";
    }

    private static int countScriptSkills(List<ExpertPackageProjection.ProjectedSkill> skills) {
        int count = 0;
        if (skills != null) {
            for (ExpertPackageProjection.ProjectedSkill s : skills) {
                if (s != null && s.hasScripts() && !BuiltinSkillCatalog.isBuiltin(s.skillId())) {
                    count++;
                }
            }
        }
        return count;
    }

    private static ExpertPackageActionVo action(String packageId, String version, String status,
                                                String message, String currentVersion,
                                                String contentHash, boolean installed,
                                                boolean alreadyLatest, boolean upToDate,
                                                int importedSkills, int draftExperts,
                                                int pendingApprovalSkills, int skillCount,
                                                int expertCount,
                                                ExpertPackageChangeSummaryVo summary) {
        return new ExpertPackageActionVo(packageId, version, status, message, currentVersion,
            contentHash, installed, alreadyLatest, upToDate, importedSkills, draftExperts,
            pendingApprovalSkills, skillCount, expertCount,
            summary == null ? ExpertPackageChangeSummaryVo.empty() : summary);
    }

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
    }

    private static void requireActor(Long operatorId) {
        if (operatorId == null) {
            throw new ServiceException("未登录", 401);
        }
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
