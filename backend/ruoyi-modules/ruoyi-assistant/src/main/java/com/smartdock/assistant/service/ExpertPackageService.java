package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantExpertPackage;
import com.smartdock.assistant.domain.model.AssistantExpertPackageVersion;
import com.smartdock.assistant.domain.model.AssistantSkill;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.ExpertPackageBuiltinSkillsVo;
import com.smartdock.assistant.domain.vo.ExpertPackageChangeSummaryVo;
import com.smartdock.assistant.domain.vo.ExpertPackageDetailVo;
import com.smartdock.assistant.domain.vo.ExpertPackageExpertVo;
import com.smartdock.assistant.domain.vo.ExpertPackageFindingVo;
import com.smartdock.assistant.domain.vo.ExpertPackageGeneralSkillVo;
import com.smartdock.assistant.domain.vo.ExpertPackageInstalledVo;
import com.smartdock.assistant.domain.vo.ExpertPackageListVo;
import com.smartdock.assistant.domain.vo.ExpertPackageRecommendedVo;
import com.smartdock.assistant.domain.vo.ExpertPackageSkillVo;
import com.smartdock.assistant.domain.vo.ExpertPackageVersionVo;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertPackageVersionMapper;
import com.smartdock.assistant.mapper.AssistantSkillMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageManifest;
import com.smartdock.assistant.support.ExpertPackageProjection;
import com.smartdock.assistant.support.ExpertPackageScanner;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 专家包读路径（二期之三 · WP2，板 Q1-1 / Q4-1 / Q8-1）。
 *
 * <p>成员只读查看（不返回内部存储路径）；安装 / 导入 / 更新 / 回滚写路径在
 * {@link ExpertPackageImportService}。</p>
 */
@Service
@RequiredArgsConstructor
public class ExpertPackageService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AssistantExpertPackageMapper packageMapper;
    private final AssistantExpertPackageVersionMapper versionMapper;
    private final AssistantSkillMapper skillMapper;
    private final AssistantSubagentDefMapper defMapper;
    private final ExpertPackageContentService contentService;

    public ExpertPackageListVo list(String tenantId) {
        requireTenant(tenantId);
        List<AssistantExpertPackage> installedRows = packageMapper.selectByTenant(tenantId);
        if (installedRows == null) {
            installedRows = List.of();
        }
        Map<String, AssistantExpertPackage> installedById = new LinkedHashMap<>();
        for (AssistantExpertPackage row : installedRows) {
            if (row != null && row.getPackageId() != null) {
                installedById.put(row.getPackageId(), row);
            }
        }
        List<AssistantSkill> localSkills = skillMapper.selectLocalByTenant(tenantId);
        Map<String, List<AssistantSkill>> skillsByPackage = new LinkedHashMap<>();
        if (localSkills != null) {
            for (AssistantSkill row : localSkills) {
                if (row != null && row.getPackageId() != null) {
                    skillsByPackage.computeIfAbsent(row.getPackageId(), k -> new ArrayList<>()).add(row);
                }
            }
        }

        List<ExpertPackageInstalledVo> installed = new ArrayList<>();
        for (AssistantExpertPackage row : installedById.values()) {
            installed.add(toInstalledVo(tenantId, row, skillsByPackage.get(row.getPackageId())));
        }

        List<ExpertPackageRecommendedVo> recommended = new ArrayList<>();
        for (ExpertPackageContentService.RecommendedMeta meta : contentService.recommendedCatalog()) {
            ExpertPackageScanner.Outcome outcome = contentService.scanBuiltinPack(meta.packageId());
            boolean available = outcome != null && !outcome.rejected();
            String version = available ? outcome.version() : meta.version();
            String license = available ? outcome.license() : meta.license();
            String displayName = available ? outcome.displayName() : meta.name();
            String description = available ? outcome.description() : meta.description();
            int expertCount = available ? outcome.expertCount() : meta.expertCount();
            int skillCount = available ? outcome.skillCount() : meta.skillCount();
            String targetHash = available ? outcome.contentHash() : "";
            boolean cautious = meta.cautious() || (available && outcome.cautious());
            AssistantExpertPackage installedRow = installedById.get(meta.packageId());
            boolean isInstalled = installedRow != null;
            String installedVersion = isInstalled ? installedRow.getCurrentVersion() : null;
            String currentVersion = isInstalled ? installedRow.getCurrentVersion() : "";
            boolean hasUpdate = isInstalled && available
                && !Objects.equals(installedRow.getContentHash(), targetHash);
            recommended.add(new ExpertPackageRecommendedVo(
                meta.packageId(),
                displayName == null || displayName.isBlank() ? meta.name() : displayName,
                displayName == null || displayName.isBlank() ? meta.name() : displayName,
                description == null ? meta.description() : description,
                version,
                license == null ? meta.license() : license,
                expertCount,
                skillCount,
                isInstalled,
                installedVersion,
                currentVersion,
                hasUpdate,
                cautious,
                isInstalled && "zip".equalsIgnoreCase(installedRow.getSourceKind())
                    ? certificationOf(installedRow, null) : meta.certification(),
                meta.sourceRepo(),
                meta.sourceCommit(),
                meta.sourcePath(),
                meta.qualityCheckedAt(),
                meta.quality(),
                meta.disclaimer(),
                meta.prohibited(),
                meta.kbBindingRequired()));
        }

        List<ExpertPackageGeneralSkillVo> generalSkillRows = new ArrayList<>();
        Map<String, AssistantSkill> localBySkill = new LinkedHashMap<>();
        if (localSkills != null) {
            for (AssistantSkill row : localSkills) {
                if (row != null && row.getSkillId() != null && row.getPackageId() == null) {
                    localBySkill.put(row.getSkillId(), row);
                }
            }
        }
        for (BuiltinSkillCatalog.BuiltinSkillMeta meta : contentService.generalSkills()) {
            AssistantSkill override = localBySkill.get(meta.skillId());
            boolean disabled = override != null && override.getDisabled() != null && override.getDisabled() == 1;
            String displayName = override != null && override.getDisplayName() != null
                && !override.getDisplayName().isBlank()
                ? override.getDisplayName() : meta.displayName();
            String description = override != null && override.getDescription() != null
                && !override.getDescription().isBlank()
                ? override.getDescription() : meta.description();
            String minRole = override != null && override.getMinRole() != null
                && !override.getMinRole().isBlank()
                ? override.getMinRole() : BuiltinSkillCatalog.minRoleName(meta.minRole());
            generalSkillRows.add(new ExpertPackageGeneralSkillVo(
                meta.skillId(),
                displayName,
                displayName,
                description,
                meta.version(),
                minRole,
                !disabled,
                disabled));
        }
        return new ExpertPackageListVo(
            new ExpertPackageBuiltinSkillsVo(generalSkillRows.size(), generalSkillRows),
            recommended,
            installed);
    }

    public ExpertPackageDetailVo detail(String tenantId, String packageId) {
        requireTenant(tenantId);
        if (packageId == null || packageId.isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        String pid = packageId.trim();
        AssistantExpertPackage pkg = packageMapper.selectByTenantAndPackage(tenantId, pid);
        if (pkg == null) {
            // 未安装推荐包：按内置包扫描投影返回预览（installed=false）；非推荐包仍 404
            return previewDetail(pid);
        }
        List<AssistantExpertPackageVersion> versions = versionMapper.selectByPackage(tenantId, pid);
        if (versions == null) {
            versions = List.of();
        }
        AssistantExpertPackageVersion currentSnapshot = null;
        for (AssistantExpertPackageVersion v : versions) {
            if (v != null && Objects.equals(v.getContentHash(), pkg.getContentHash())) {
                currentSnapshot = v;
                break;
            }
        }
        if (currentSnapshot == null) {
            currentSnapshot = versionMapper.selectByHash(tenantId, pid, pkg.getContentHash());
        }
        ExpertPackageProjection.Projection projection = null;
        if (currentSnapshot != null) {
            try {
                projection = ExpertPackageProjection.fromSnapshot(currentSnapshot.getManifestJson(),
                    currentSnapshot.getFilesJson());
            } catch (RuntimeException e) {
                projection = null;
            }
        }

        List<AssistantSkill> localSkills = skillMapper.selectLocalByTenant(tenantId);
        Map<String, AssistantSkill> localBySkill = new LinkedHashMap<>();
        Map<String, AssistantSkill> generalBySkill = new LinkedHashMap<>();
        List<String> localModifiedSkills = new ArrayList<>();
        if (localSkills != null) {
            for (AssistantSkill row : localSkills) {
                if (row == null || row.getSkillId() == null) {
                    continue;
                }
                if (pid.equals(row.getPackageId())) {
                    localBySkill.put(row.getSkillId(), row);
                    if (ExpertPackageImportService.isLocallyModified(row)) {
                        localModifiedSkills.add(row.getSkillId());
                    }
                } else if (row.getPackageId() == null) {
                    generalBySkill.put(row.getSkillId(), row);
                }
            }
        }
        List<ExpertPackageSkillVo> skillVos = new ArrayList<>();
        if (projection != null) {
            for (ExpertPackageProjection.ProjectedSkill skill : projection.skills()) {
                AssistantSkill row = localBySkill.get(skill.skillId());
                boolean builtin = BuiltinSkillCatalog.isBuiltin(skill.skillId());
                // 通用内置技能在租户层停用/覆盖写的是 package_id IS NULL 的行，详情与列表必须同口径
                AssistantSkill viewRow = row != null ? row
                    : (builtin ? generalBySkill.get(skill.skillId()) : null);
                boolean locallyModified = row != null && ExpertPackageImportService.isLocallyModified(row);
                boolean disabled = viewRow != null && viewRow.getDisabled() != null && viewRow.getDisabled() == 1;
                boolean hasScripts = skill.hasScripts() || (row != null && row.getHasScripts() != null
                    && row.getHasScripts() == 1);
                skillVos.add(new ExpertPackageSkillVo(skill.skillId(),
                    viewRow != null && viewRow.getDisplayName() != null && !viewRow.getDisplayName().isBlank()
                        ? viewRow.getDisplayName() : skill.displayName(),
                    viewRow != null && viewRow.getDescription() != null && !viewRow.getDescription().isBlank()
                        ? viewRow.getDescription() : skill.description(),
                    viewRow != null && viewRow.getMinRole() != null && !viewRow.getMinRole().isBlank()
                        ? viewRow.getMinRole() : skill.minRole(),
                    viewRow != null && viewRow.getVersion() != null && !viewRow.getVersion().isBlank()
                        ? viewRow.getVersion() : skill.version(),
                    locallyModified, disabled, hasScripts, builtin));
            }
        }

        List<AssistantSubagentDef> expertRows = defMapper.selectPackageExperts(tenantId, pid);
        Map<String, AssistantSubagentDef> expertBySlug = new LinkedHashMap<>();
        if (expertRows != null) {
            for (AssistantSubagentDef row : expertRows) {
                if (row != null && row.getSlug() != null) {
                    expertBySlug.put(row.getSlug(), row);
                }
            }
        }
        List<ExpertPackageExpertVo> expertVos = new ArrayList<>();
        if (projection != null) {
            for (ExpertPackageProjection.ProjectedExpert expert : projection.experts()) {
                AssistantSubagentDef row = expertBySlug.remove(expert.slug());
                String status = row == null || row.getPublishStatus() == null
                    ? "draft" : row.getPublishStatus();
                String version = row == null || row.getPackageVersion() == null
                    ? pkg.getCurrentVersion() : row.getPackageVersion();
                boolean published = row != null && isPublishedStatus(status);
                expertVos.add(new ExpertPackageExpertVo(expert.slug(), expert.name(),
                    expert.description(), status, version, published));
            }
        }
        for (AssistantSubagentDef row : expertBySlug.values()) {
            String status = row.getPublishStatus() == null ? "draft" : row.getPublishStatus();
            expertVos.add(new ExpertPackageExpertVo(row.getSlug(), row.getName(), row.getDescription(),
                status, row.getPackageVersion(), isPublishedStatus(status)));
        }

        List<ExpertPackageFindingVo> findings = new ArrayList<>();
        if (currentSnapshot != null) {
            for (Map<String, Object> item : ExpertPackageScanService.parseFindingsMaps(
                currentSnapshot.getScanJson())) {
                findings.add(new ExpertPackageFindingVo(
                    String.valueOf(item.getOrDefault("code", "")),
                    String.valueOf(item.getOrDefault("severity", "info")),
                    item.get("path") == null ? null : String.valueOf(item.get("path")),
                    String.valueOf(item.getOrDefault("message", ""))));
            }
        }

        List<ExpertPackageVersionVo> versionVos = new ArrayList<>();
        for (AssistantExpertPackageVersion v : versions) {
            if (v == null) {
                continue;
            }
            int[] counts = findingCounts(v.getScanJson());
            versionVos.add(new ExpertPackageVersionVo(
                v.getId(),
                v.getVersion(),
                v.getContentHash(),
                v.getCreatedAt(),
                v.getCreatedBy(),
                Objects.equals(v.getContentHash(), pkg.getContentHash()),
                snapshotHasLocalOverrides(v.getFilesJson()),
                counts[0], counts[1], counts[2],
                ""));
        }

        ExpertPackageScanner.Outcome builtin = contentService.scanBuiltinPack(pid);
        boolean builtinAvailable = builtin != null && !builtin.rejected();
        String latestBuiltinVersion = builtinAvailable ? builtin.version() : null;
        boolean hasUpdate = builtinAvailable
            && !Objects.equals(pkg.getContentHash(), builtin.contentHash());
        ExpertPackageContentService.RecommendedMeta meta = contentService.recommendedMeta(pid);
        boolean isZip = "zip".equalsIgnoreCase(pkg.getSourceKind());
        boolean cautious = meta != null ? meta.cautious()
            : (ExpertPackageScanner.isCautiousPackage(pid)
                || (builtinAvailable && builtin.cautious()));
        String disclaimer = meta != null ? meta.disclaimer() : "";
        List<String> prohibited = meta != null ? meta.prohibited() : List.of();
        boolean kbBindingRequired = meta != null ? meta.kbBindingRequired() : cautious;

        return new ExpertPackageDetailVo(
            pid,
            pkg.getDisplayName() == null || pkg.getDisplayName().isBlank()
                ? pid : pkg.getDisplayName(),
            pkg.getDisplayName() == null || pkg.getDisplayName().isBlank()
                ? pid : pkg.getDisplayName(),
            pkg.getDescription(),
            pkg.getSourceKind(),
            pkg.getSourceUrl(),
            pkg.getSourceRef(),
            pkg.getCurrentVersion(),
            pkg.getContentHash(),
            licenseOf(pkg, projection),
            pkg.getInstalledBy(),
            pkg.getInstalledAt(),
            pkg.getUpdateTime(),
            !localModifiedSkills.isEmpty(),
            List.copyOf(localModifiedSkills),
            projection == null ? 0 : projection.expertCount(),
            projection == null ? 0 : projection.skillCount(),
            latestBuiltinVersion,
            hasUpdate,
            versionVos,
            skillVos,
            expertVos,
            findings,
            true,
            certificationOf(pkg, meta),
            isZip ? null : (meta == null ? null : meta.sourceRepo()),
            isZip ? null : (meta == null ? null : meta.sourceCommit()),
            isZip ? null : (meta == null ? null : meta.sourcePath()),
            isZip ? null : (meta == null ? null : meta.qualityCheckedAt()),
            isZip ? null : (meta == null ? null : meta.quality()),
            cautious,
            disclaimer,
            prohibited,
            kbBindingRequired);
    }

    /**
     * 未安装推荐包预览详情：200、installed=false、currentVersion/latestBuiltinVersion=目录版本、
     * hasUpdate=false、versions=[]；技能/专家来自内置包扫描投影（专家 publishStatus=preview）、
     * findings 来自扫描结果；未安装且非推荐包 404。
     */
    private ExpertPackageDetailVo previewDetail(String pid) {
        ExpertPackageContentService.RecommendedMeta meta = contentService.recommendedMeta(pid);
        if (meta == null) {
            throw new ServiceException("专家包未安装或不存在", 404);
        }
        ExpertPackageScanner.Outcome outcome = contentService.scanBuiltinPack(pid);
        boolean available = outcome != null && !outcome.rejected();
        ExpertPackageProjection.Projection projection = available ? outcome.projection() : null;
        String displayName = available && outcome.displayName() != null && !outcome.displayName().isBlank()
            ? outcome.displayName() : meta.name();
        String description = available && outcome.description() != null && !outcome.description().isBlank()
            ? outcome.description() : meta.description();
        String license = available && outcome.license() != null && !outcome.license().isBlank()
            ? outcome.license() : meta.license();
        String contentHash = available && outcome.contentHash() != null ? outcome.contentHash() : "";
        int expertCount = projection != null ? projection.expertCount() : meta.expertCount();
        int skillCount = projection != null ? projection.skillCount() : meta.skillCount();
        boolean cautious = meta.cautious() || (available && outcome.cautious());

        List<ExpertPackageSkillVo> skillVos = new ArrayList<>();
        List<ExpertPackageExpertVo> expertVos = new ArrayList<>();
        if (projection != null) {
            for (ExpertPackageProjection.ProjectedSkill skill : projection.skills()) {
                skillVos.add(new ExpertPackageSkillVo(skill.skillId(), skill.displayName(),
                    skill.description(), skill.minRole(), skill.version(), false, false,
                    skill.hasScripts(), BuiltinSkillCatalog.isBuiltin(skill.skillId())));
            }
            for (ExpertPackageProjection.ProjectedExpert expert : projection.experts()) {
                expertVos.add(new ExpertPackageExpertVo(expert.slug(), expert.name(),
                    expert.description(), "preview", meta.version(), false));
            }
        }
        List<ExpertPackageFindingVo> findings = outcome == null ? List.of()
            : ExpertPackageScanService.toFindingVos(outcome.findings());

        return new ExpertPackageDetailVo(
            pid,
            displayName,
            displayName,
            description,
            "builtin",
            null,
            null,
            meta.version(),
            contentHash,
            license,
            null,
            null,
            null,
            false,
            List.of(),
            expertCount,
            skillCount,
            meta.version(),
            false,
            List.of(),
            skillVos,
            expertVos,
            findings,
            false,
            meta.certification(),
            meta.sourceRepo(),
            meta.sourceCommit(),
            meta.sourcePath(),
            meta.qualityCheckedAt(),
            meta.quality(),
            cautious,
            meta.disclaimer(),
            meta.prohibited(),
            meta.kbBindingRequired());
    }

    private static String certificationOf(AssistantExpertPackage pkg,
                                          ExpertPackageContentService.RecommendedMeta meta) {
        if (pkg != null && pkg.getCertification() != null && !pkg.getCertification().isBlank()) {
            return pkg.getCertification();
        }
        if (pkg != null && "zip".equalsIgnoreCase(pkg.getSourceKind())) {
            return "self";
        }
        if (meta != null && meta.certification() != null && !meta.certification().isBlank()) {
            return meta.certification();
        }
        return "official";
    }

    private ExpertPackageInstalledVo toInstalledVo(String tenantId, AssistantExpertPackage pkg,
                                                    List<AssistantSkill> skills) {
        boolean localModified = false;
        if (skills != null) {
            for (AssistantSkill row : skills) {
                if (ExpertPackageImportService.isLocallyModified(row)) {
                    localModified = true;
                    break;
                }
            }
        }
        int expertCount = 0;
        int skillCount = 0;
        try {
            AssistantExpertPackageVersion snapshot = versionMapper.selectByHash(tenantId,
                pkg.getPackageId(), pkg.getContentHash());
            if (snapshot != null) {
                ExpertPackageProjection.Projection projection = ExpertPackageProjection.fromSnapshot(
                    snapshot.getManifestJson(), snapshot.getFilesJson());
                expertCount = projection.expertCount();
                skillCount = projection.skillCount();
            }
        } catch (RuntimeException ignore) {
            // 快照缺失或解析失败：数量回落 0，不影响列表读取
        }
        String latestVersion = pkg.getCurrentVersion();
        boolean hasUpdate = false;
        ExpertPackageScanner.Outcome builtin = contentService.scanBuiltinPack(pkg.getPackageId());
        if (builtin != null && !builtin.rejected()) {
            latestVersion = builtin.version();
            hasUpdate = !Objects.equals(pkg.getContentHash(), builtin.contentHash());
        }
        ExpertPackageContentService.RecommendedMeta meta = contentService.recommendedMeta(pkg.getPackageId());
        return new ExpertPackageInstalledVo(
            pkg.getPackageId(),
            pkg.getDisplayName() == null || pkg.getDisplayName().isBlank()
                ? pkg.getPackageId() : pkg.getDisplayName(),
            pkg.getDisplayName() == null || pkg.getDisplayName().isBlank()
                ? pkg.getPackageId() : pkg.getDisplayName(),
            pkg.getDescription(),
            licenseOf(pkg, null),
            pkg.getSourceKind(),
            pkg.getSourceUrl(),
            pkg.getSourceRef(),
            pkg.getCurrentVersion(),
            pkg.getContentHash(),
            latestVersion,
            expertCount,
            skillCount,
            hasUpdate,
            localModified,
            pkg.getInstalledBy(),
            pkg.getInstalledAt(),
            pkg.getUpdateTime(),
            certificationOf(pkg, meta));
    }

    private static String licenseOf(AssistantExpertPackage pkg,
                                    ExpertPackageProjection.Projection projection) {
        if (projection != null && projection.manifest() != null) {
            return projection.manifest().license();
        }
        try {
            ExpertPackageManifest manifest = ExpertPackageManifest.fromStorageJson(pkg.getManifestJson());
            return manifest == null ? null : manifest.license();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isPublishedStatus(String status) {
        return "shared".equalsIgnoreCase(status) || "disabled".equalsIgnoreCase(status);
    }

    private static boolean snapshotHasLocalOverrides(String filesJson) {
        if (filesJson == null || filesJson.isBlank()) {
            return false;
        }
        try {
            var root = JSON.readTree(filesJson);
            var arr = root == null ? null : root.get("localOverrides");
            return arr != null && arr.isArray() && !arr.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private static int[] findingCounts(String scanJson) {
        int total = 0;
        int hard = 0;
        int warn = 0;
        if (scanJson == null || scanJson.isBlank()) {
            return new int[] {0, 0, 0};
        }
        try {
            var root = JSON.readTree(scanJson);
            var arr = root == null ? null : root.get("findings");
            if (arr != null && arr.isArray()) {
                for (var node : arr) {
                    total++;
                    String severity = node.path("severity").asText("info");
                    if ("hard".equals(severity)) {
                        hard++;
                    } else if ("warn".equals(severity)) {
                        warn++;
                    }
                }
            }
        } catch (Exception ignore) {
            return new int[] {0, 0, 0};
        }
        return new int[] {total, hard, warn};
    }

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
    }
}
