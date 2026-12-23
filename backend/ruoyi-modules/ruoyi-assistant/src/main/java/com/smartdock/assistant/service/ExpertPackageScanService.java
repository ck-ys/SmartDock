package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantExpertPackageImport;
import com.smartdock.assistant.domain.vo.ExpertPackageFindingVo;
import com.smartdock.assistant.domain.vo.ExpertPackageScanVo;
import com.smartdock.assistant.mapper.AssistantExpertPackageImportMapper;
import com.smartdock.assistant.support.ExpertPackageFinding;
import com.smartdock.assistant.support.ExpertPackageFingerprint;
import com.smartdock.assistant.support.ExpertPackageProjection;
import com.smartdock.assistant.support.ExpertPackageScanner;
import com.smartdock.assistant.support.ExpertPackageZipGuard;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 专家包上传扫描（二期之三 · WP2，板 Q7-1）。
 *
 * <p>只做内存解析、结构检查与安全扫描：不落盘、不执行包内任何文件；扫描通过与拒收均向
 * 导入流水只追加一行记录（SCANNED / REJECTED），流水写入失败直接令请求失败。
 * 通过时向隔离区签发一次性 scanToken（绑定租户 / 操作人 / 10 分钟有效），
 * 硬拒收时直接返回 findings 与 {@code rejected=true}，绝不签发令牌。</p>
 */
@Service
@RequiredArgsConstructor
public class ExpertPackageScanService {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneOffset GMT8 = ZoneOffset.ofHours(8);
    private static final String STATUS_SCANNED = "SCANNED";
    private static final String STATUS_REJECTED = "REJECTED";

    private final ExpertPackageScanTokenStore tokenStore;
    private final AssistantExpertPackageImportMapper importMapper;

    public ExpertPackageScanVo scan(String tenantId, Long operatorId, byte[] zipBytes,
                                    String originalFilename, long declaredSize) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
        if (operatorId == null) {
            throw new ServiceException("未登录", 401);
        }
        long size = declaredSize > 0 ? declaredSize : (zipBytes == null ? 0 : zipBytes.length);
        String fileName = sanitizeFilename(originalFilename);
        String actualSha = ExpertPackageFingerprint.sha256Hex(zipBytes);
        if (size > ExpertPackageZipGuard.MAX_ARCHIVE_BYTES) {
            List<ExpertPackageFinding> findings = new ArrayList<>();
            findings.add(ExpertPackageFinding.hard("ARCHIVE_TOO_LARGE", null,
                "压缩包超过 32 MB 上限"));
            writeLedger(tenantId, operatorId, null, fileName, actualSha, STATUS_REJECTED,
                findings, null);
            return rejectedVo(findings, null, null, null, null, fileName, size, "",
                actualSha, List.of(), false, 0, 0, 0, 0, 0, 0L, 0, 0.0);
        }
        ExpertPackageScanner.Outcome outcome = ExpertPackageScanner.scan(zipBytes);
        String zipSha = outcome.zipSha256() == null || outcome.zipSha256().isBlank()
            ? actualSha : outcome.zipSha256();
        if (outcome.rejected()) {
            writeLedger(tenantId, operatorId, outcome.packageId(), fileName, zipSha,
                STATUS_REJECTED, outcome.findings(), outcome.license());
            return rejectedVo(outcome.findings(), outcome.packageId(), outcome.displayName(),
                outcome.version(), outcome.license(), fileName, size, outcome.contentHash(),
                zipSha, expertNames(outcome.projection()), outcome.cautious(),
                outcome.skillCount(), outcome.expertCount(),
                outcome.scriptCount(), outcome.mcpCount(), outcome.hookCount(),
                outcome.expandedBytes(), outcome.entryCount(), outcome.maxCompressionRatio());
        }
        writeLedger(tenantId, operatorId, outcome.packageId(), fileName, zipSha, STATUS_SCANNED,
            outcome.findings(), outcome.license());
        ExpertPackageScanTokenStore.Issued issued = tokenStore.issue(tenantId, operatorId, outcome,
            fileName, size);
        String scannedName = outcome.displayName() == null || outcome.displayName().isBlank()
            ? outcome.packageId() : outcome.displayName();
        return new ExpertPackageScanVo(
            false,
            issued.scanToken(),
            toLocal(issued.expiresAtMillis()),
            outcome.packageId(),
            scannedName,
            outcome.displayName(),
            outcome.version(),
            outcome.license(),
            fileName,
            size,
            true,
            outcome.cautious(),
            outcome.expertCount(),
            outcome.skillCount(),
            outcome.scriptCount(),
            outcome.mcpCount(),
            outcome.hookCount(),
            outcome.hasScripts(),
            outcome.hasHooks(),
            outcome.hasMcp(),
            outcome.contentHash(),
            zipSha,
            expertNames(outcome.projection()),
            toFindingVos(outcome.findings()),
            outcome.hasScripts() || outcome.hasMcp() || outcome.hasHooks()
                ? "扫描通过，请确认脚本 / hooks / MCP 仅标红不执行后导入"
                : "扫描通过，请确认后导入为草稿",
            outcome.expandedBytes(),
            outcome.entryCount(),
            outcome.maxCompressionRatio()
        );
    }

    /** 32 MB 以上的上传不读入内存，流式算好 sha256 后直接给拒收结果并记流水。 */
    public ExpertPackageScanVo rejectOversized(String tenantId, Long operatorId,
                                               String originalFilename, long size,
                                               String zipSha256) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
        if (operatorId == null) {
            throw new ServiceException("未登录", 401);
        }
        String fileName = sanitizeFilename(originalFilename);
        String sha = zipSha256 == null || zipSha256.isBlank()
            ? ExpertPackageFingerprint.sha256Hex(new byte[0]) : zipSha256;
        List<ExpertPackageFinding> findings = new ArrayList<>();
        findings.add(ExpertPackageFinding.hard("ARCHIVE_TOO_LARGE", null,
            "压缩包超过 32 MB 上限"));
        writeLedger(tenantId, operatorId, null, fileName, sha, STATUS_REJECTED, findings, null);
        return rejectedVo(findings, null, null, null, null, fileName,
            Math.max(0, size), "", sha, List.of(), false, 0, 0, 0, 0, 0, 0L, 0, 0.0);
    }

    private void writeLedger(String tenantId, Long operatorId, String packageId, String fileName,
                             String zipSha256, String status, List<ExpertPackageFinding> findings,
                             String license) {
        if (importMapper == null) {
            throw new ServiceException("扫描记录写入失败，请稍后重试", 500);
        }
        AssistantExpertPackageImport row = new AssistantExpertPackageImport();
        row.setId(IdWorker.getId());
        row.setTenantId(tenantId);
        row.setPackageId(packageId == null || packageId.isBlank()
            ? null : limit(packageId.trim(), 64));
        row.setOriginalFilename(limit(fileName, 255));
        row.setZipSha256(limit(zipSha256, 64));
        row.setStatus(status);
        row.setFindingsJson(findingsJson(findings));
        row.setLicense(limit(license, 128));
        row.setCreatedBy(operatorId);
        row.setCreatedAt(LocalDateTime.now());
        int inserted = importMapper.insertImport(row);
        if (inserted == 0) {
            throw new ServiceException("扫描记录写入失败，请稍后重试", 500);
        }
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private ExpertPackageScanVo rejectedVo(List<ExpertPackageFinding> findings, String packageId,
                                           String displayName, String version, String license,
                                           String fileName, long size, String contentHash,
                                           String zipSha, List<String> expertNames, boolean cautious,
                                           int skillCount,
                                           int expertCount, int scriptCount, int mcpCount,
                                           int hookCount, long expandedBytes, int entryCount,
                                           double maxCompressionRatio) {
        boolean hasScripts = scriptCount > 0;
        boolean hasMcp = mcpCount > 0;
        boolean hasHooks = hookCount > 0;
        boolean structureOk = false;
        return new ExpertPackageScanVo(
            true,
            null,
            null,
            packageId,
            displayName == null || displayName.isBlank() ? packageId : displayName,
            displayName,
            version,
            license,
            fileName,
            size,
            structureOk,
            cautious,
            expertCount,
            skillCount,
            scriptCount,
            mcpCount,
            hookCount,
            hasScripts,
            hasHooks,
            hasMcp,
            contentHash,
            zipSha,
            expertNames == null ? List.of() : expertNames,
            toFindingVos(findings),
            "结构检查或安全检查未通过，已拒收，请修正后重新上传",
            expandedBytes,
            entryCount,
            maxCompressionRatio
        );
    }

    private static List<String> expertNames(ExpertPackageProjection.Projection projection) {
        List<String> names = new ArrayList<>();
        if (projection != null && projection.experts() != null) {
            for (ExpertPackageProjection.ProjectedExpert expert : projection.experts()) {
                if (expert != null && expert.name() != null && !expert.name().isBlank()) {
                    names.add(expert.name());
                }
            }
        }
        return names;
    }

    public static List<ExpertPackageFindingVo> toFindingVos(List<ExpertPackageFinding> findings) {
        List<ExpertPackageFindingVo> out = new ArrayList<>();
        if (findings == null) {
            return out;
        }
        for (ExpertPackageFinding f : findings) {
            if (f != null) {
                out.add(new ExpertPackageFindingVo(f.code(), f.severity(),
                    ExpertPackageFinding.safePath(f.path()), f.message()));
            }
        }
        return out;
    }

    public static String findingsJson(List<ExpertPackageFinding> findings) {
        List<Map<String, Object>> list = new ArrayList<>();
        if (findings != null) {
            for (ExpertPackageFinding f : findings) {
                if (f != null) {
                    list.add(f.toMap());
                }
            }
        }
        try {
            return JSON.writeValueAsString(list);
        } catch (Exception e) {
            return "[]";
        }
    }

    public static LocalDateTime toLocal(long epochMillis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), GMT8);
    }

    public static String sanitizeFilename(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        return name.length() > 200 ? name.substring(0, 200) : name;
    }

    /** 扫描结果 JSON 里 findings 列表（详情页读取；脱敏后字段）。 */
    public static List<Map<String, Object>> parseFindingsMaps(String scanJson) {
        if (scanJson == null || scanJson.isBlank()) {
            return List.of();
        }
        try {
            var root = JSON.readTree(scanJson);
            var arr = root == null ? null : (root.isArray() ? root : root.get("findings"));
            List<Map<String, Object>> out = new ArrayList<>();
            if (arr != null && arr.isArray()) {
                for (var node : arr) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("code", node.path("code").asText(""));
                    item.put("severity", node.path("severity").asText("info"));
                    item.put("path", node.hasNonNull("path") ? node.get("path").asText() : null);
                    item.put("message", node.path("message").asText(""));
                    out.add(item);
                }
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }
}
