package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 专家包扫描器（二期之三 · WP2，板 Q7-1 / §3.4）。
 *
 * <p>组合 ZIP 护栏、清单白名单、内容投影、疑似密钥 / 隐藏 Unicode 检查与脚本 / hooks / MCP
 * 标红：只做内存扫描，不落盘、不执行包内任何文件；疑似密钥原文不进 findings、日志或快照。</p>
 */
public final class ExpertPackageScanner {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> CAUTIOUS_PACKAGES = Set.of(
        "health-medical", "social-casework", "finance-accounting");
    private static final Set<String> PRIVATE_MARKERS = Set.of(
        ".codebuddy-plugin", ".workbuddy", "codebuddy.json", "buddy-plugin.json",
        "workbuddy.json", "plugin.yaml", "manifest.yaml");

    private static final List<Pattern> SECRET_PATTERNS = List.of(
        Pattern.compile("-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----"),
        Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b"),
        Pattern.compile("\\bASIA[0-9A-Z]{16}\\b"),
        Pattern.compile("\\bAIza[0-9A-Za-z_-]{35}\\b"),
        Pattern.compile("\\bgh[pousr]_[A-Za-z0-9]{20,}\\b"),
        Pattern.compile("\\bgithub_pat_[A-Za-z0-9_]{20,}\\b"),
        Pattern.compile("\\bsk-[A-Za-z0-9_-]{16,}\\b"),
        Pattern.compile("\\bxox[baprs]-[A-Za-z0-9-]{10,}\\b"),
        Pattern.compile("\\b(?:sk|rk)_(?:live|test)_[A-Za-z0-9]{10,}\\b"),
        Pattern.compile("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b"),
        Pattern.compile("(?i)\\bhttps?://[^\\s/:@]+:[^\\s/@]+@[^\\s]+"),
        Pattern.compile("(?i)(?:api[_-]?key|secret[_-]?key|access[_-]?token|auth[_-]?token"
            + "|private[_-]?key|password|passwd)\\s*[:=]\\s*[\"']?[A-Za-z0-9_\\-./+]{12,}"),
        Pattern.compile("(?i)\\b(?:token|secret)\\s*[:=]\\s*[\"'][A-Za-z0-9_\\-./+]{20,}[\"']")
    );

    private ExpertPackageScanner() {
    }

    /** 扫描结果（rejected=true 时不得进入确认导入；projection/filesJson 为空）。 */
    public record Outcome(
        boolean rejected,
        List<ExpertPackageFinding> findings,
        ExpertPackageManifest manifest,
        ExpertPackageProjection.Projection projection,
        String contentHash,
        String zipSha256,
        boolean cautious,
        int scriptCount,
        int mcpCount,
        int hookCount,
        String filesJson,
        String scanJson,
        long expandedBytes,
        int entryCount,
        double maxCompressionRatio
    ) {
        public Outcome(boolean rejected, List<ExpertPackageFinding> findings,
                       ExpertPackageManifest manifest,
                       ExpertPackageProjection.Projection projection,
                       String contentHash, String zipSha256, boolean cautious,
                       int scriptCount, int mcpCount, int hookCount,
                       String filesJson, String scanJson) {
            this(rejected, findings, manifest, projection, contentHash, zipSha256, cautious,
                scriptCount, mcpCount, hookCount, filesJson, scanJson, 0L, 0, 0.0);
        }

        public String packageId() {
            return manifest == null ? null : manifest.name();
        }

        public String version() {
            return manifest == null ? null : manifest.version();
        }

        public String license() {
            return manifest == null ? null : manifest.license();
        }

        public String displayName() {
            return manifest == null ? null : manifest.effectiveDisplayName();
        }

        public String description() {
            return manifest == null ? null : manifest.description();
        }

        public int expertCount() {
            return projection == null ? 0 : projection.expertCount();
        }

        public int skillCount() {
            return projection == null ? 0 : projection.skillCount();
        }

        public boolean structureOk() {
            return !rejected;
        }

        public boolean hasScripts() {
            return scriptCount > 0;
        }

        public boolean hasMcp() {
            return mcpCount > 0;
        }

        public boolean hasHooks() {
            return hookCount > 0;
        }

        /** 白名单投影后的清单 JSON（快照 manifest_json 列）。 */
        public String manifestJson() {
            if (projection != null) {
                return projection.manifestJson();
            }
            return manifest == null ? "{}" : manifest.toStorageJson();
        }
    }

    /** 扫描上传的 ZIP 字节（≥32MB / 损坏 / 恶意样本由 ZIP 护栏内存拒收）。 */
    public static Outcome scan(byte[] zipBytes) {
        ExpertPackageZipGuard.Inspection inspection = ExpertPackageZipGuard.inspect(zipBytes);
        List<ExpertPackageFinding> findings = new ArrayList<>(inspection.findings());
        String zipSha = inspection.zipSha256();
        long expandedBytes = inspection.expandedBytes();
        int entryCount = inspection.entryCount();
        double maxCompressionRatio = inspection.maxCompressionRatio();
        if (inspection.hardRejected()) {
            return outcome(true, findings, null, null, "", zipSha, false, 0, 0, 0, "{}",
                expandedBytes, entryCount, maxCompressionRatio);
        }
        return scanFilesInternal(inspection.files(), zipSha, findings, expandedBytes, entryCount,
            maxCompressionRatio);
    }

    /** 扫描已读取的包内文件（内置 classpath 包 / 测试夹具用；仍走路径与内容护栏）。 */
    public static Outcome scanFiles(Map<String, byte[]> rawFiles) {
        List<ExpertPackageFinding> findings = new ArrayList<>();
        Map<String, byte[]> files = new LinkedHashMap<>();
        if (rawFiles != null) {
            for (Map.Entry<String, byte[]> entry : rawFiles.entrySet()) {
                String raw = entry.getKey();
                if (raw == null || raw.endsWith("/")) {
                    continue;
                }
                String normalized = ExpertPackageZipGuard.validateEntryPath(raw, findings);
                if (normalized != null) {
                    if (files.put(normalized, entry.getValue() == null ? new byte[0] : entry.getValue()) != null) {
                        findings.add(ExpertPackageFinding.hard("DUPLICATE_ENTRY", normalized,
                            "包内存在重复路径"));
                    }
                }
            }
        }
        if (hasHard(findings)) {
            return outcome(true, findings, null, null, "", "", false, 0, 0, 0, "{}",
                0L, 0, 0.0);
        }
        long expandedBytes = 0L;
        for (byte[] data : files.values()) {
            expandedBytes += data == null ? 0 : data.length;
        }
        String hash = ExpertPackageFingerprint.fingerprint(files);
        return scanFilesInternal(files, hash, findings, expandedBytes, files.size(), 1.0);
    }

    private static Outcome scanFilesInternal(Map<String, byte[]> files, String zipSha,
                                             List<ExpertPackageFinding> findings,
                                             long expandedBytes, int entryCount,
                                             double maxCompressionRatio) {
        String contentHash = ExpertPackageFingerprint.fingerprint(files);

        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            scanPathAndContent(entry.getKey(), entry.getValue(), findings);
        }

        int scriptCount = 0;
        int mcpCount = 0;
        int hookCount = 0;
        long declarativeBytes = 0;
        for (String path : ExpertPackageProjection.sortedEffectivePaths(files)) {
            String kind = ExpertPackageProjection.classifyKind(path);
            if ("manifest".equals(kind) || "license".equals(kind) || "notice".equals(kind)
                || "skill".equals(kind) || "expert".equals(kind) || "text".equals(kind)
                || "icon".equals(kind)) {
                byte[] bytes = files.get(path);
                declarativeBytes += bytes == null ? 0 : bytes.length;
            }
            switch (kind) {
                case "script" -> {
                    scriptCount++;
                    findings.add(ExpertPackageFinding.warn("SCRIPTS_NOT_EXECUTED", path,
                        "包含脚本文件，导入后只记录信息，不会执行"));
                }
                case "mcp" -> {
                    mcpCount++;
                    findings.add(ExpertPackageFinding.warn("MCP_NOT_MOUNTED", path,
                        "包含 MCP 配置，导入后只标红展示，不会挂载到 MCP 服务器"));
                }
                case "hook" -> {
                    hookCount++;
                    findings.add(ExpertPackageFinding.warn("HOOKS_NOT_EXECUTED", path,
                        "包含 hooks 配置，导入后只标红展示，不会执行"));
                }
                case "binary" -> findings.add(ExpertPackageFinding.warn("BINARY_IGNORED", path,
                    "包里带多余的二进制文件，已忽略，不会导入"));
                default -> {
                }
            }
        }
        if (declarativeBytes > ExpertPackageZipGuard.MAX_DECLARATIVE_BYTES) {
            findings.add(ExpertPackageFinding.hard("DECLARATIVE_TOO_LARGE", null,
                "声明式文本内容超过 5 MB 上限"));
        }

        if (hasHard(findings)) {
            return outcome(true, findings, null, null, contentHash, zipSha, false,
                scriptCount, mcpCount, hookCount, "{}", expandedBytes, entryCount,
                maxCompressionRatio);
        }

        byte[] pluginBytes = files.get("plugin.json");
        ExpertPackageManifest manifest = null;
        if (pluginBytes == null) {
            if (hasPrivateMarker(files)) {
                findings.add(ExpertPackageFinding.hard("PRIVATE_FORMAT", "plugin.json",
                    "不兼容私有格式（只支持 Agent Plugins 1.1.0 标准包）"));
            } else {
                findings.add(ExpertPackageFinding.hard("MISSING_PLUGIN_JSON", "plugin.json",
                    "根目录缺少 plugin.json"));
            }
        } else {
            manifest = ExpertPackageManifest.parse(pluginBytes, findings);
        }
        byte[] licenseBytes = files.get("LICENSE");
        if (licenseBytes == null || licenseBytes.length == 0) {
            findings.add(ExpertPackageFinding.hard("MISSING_LICENSE", "LICENSE",
                "根目录缺少 LICENSE 许可文件"));
        }
        if (hasHard(findings) || manifest == null) {
            return outcome(true, findings, manifest, null, contentHash, zipSha, false,
                scriptCount, mcpCount, hookCount, "{}", expandedBytes, entryCount,
                maxCompressionRatio);
        }

        ExpertPackageProjection.Projection projection =
            ExpertPackageProjection.project(manifest, files, findings);
        if (projection != null && projection.skills() != null) {
            for (ExpertPackageProjection.ProjectedSkill skill : projection.skills()) {
                if (skill == null) {
                    continue;
                }
                if (BuiltinSkillCatalog.isBuiltin(skill.skillId())) {
                    findings.add(ExpertPackageFinding.warn("BUILTIN_SKILL_KEPT", skill.sourcePath(),
                        "与应用内置技能同名：导入后沿用应用内置版本，包内这份不写入技能库、也不会覆盖内置技能"));
                }
                if (skill.body() != null
                    && skill.body().length() > ExpertPackageProjection.SKILL_BODY_MAX) {
                    findings.add(ExpertPackageFinding.hard("SKILL_BODY_TOO_LARGE", skill.sourcePath(),
                        "技能 " + skill.skillId() + " 正文超过 "
                            + ExpertPackageProjection.SKILL_BODY_MAX + " 字上限"));
                }
            }
        }
        if (hasHard(findings)) {
            return outcome(true, findings, manifest, null, contentHash, zipSha,
                cautiousOf(manifest.name()), scriptCount, mcpCount, hookCount, "{}",
                expandedBytes, entryCount, maxCompressionRatio);
        }
        boolean cautious = cautiousOf(manifest.name());
        return outcome(false, findings, manifest, projection, contentHash, zipSha, cautious,
            scriptCount, mcpCount, hookCount, projection.filesJson(), expandedBytes, entryCount,
            maxCompressionRatio);
    }

    private static Outcome outcome(boolean rejected, List<ExpertPackageFinding> findings,
                                   ExpertPackageManifest manifest,
                                   ExpertPackageProjection.Projection projection,
                                   String contentHash, String zipSha256, boolean cautious,
                                   int scriptCount, int mcpCount, int hookCount,
                                   String filesJson, long expandedBytes, int entryCount,
                                   double maxCompressionRatio) {
        String scanJson = buildScanJson(rejected, findings, manifest, contentHash, zipSha256,
            cautious, scriptCount, mcpCount, hookCount);
        return new Outcome(rejected, List.copyOf(findings), manifest, projection, contentHash,
            zipSha256, cautious, scriptCount, mcpCount, hookCount, filesJson, scanJson,
            expandedBytes, entryCount, maxCompressionRatio);
    }

    private static String buildScanJson(boolean rejected, List<ExpertPackageFinding> findings,
                                        ExpertPackageManifest manifest, String contentHash,
                                        String zipSha256, boolean cautious, int scriptCount,
                                        int mcpCount, int hookCount) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("rejected", rejected);
        root.put("contentHash", contentHash == null ? "" : contentHash);
        root.put("zipSha256", zipSha256 == null ? "" : zipSha256);
        root.put("cautious", cautious);
        root.put("license", manifest == null ? null : manifest.license());
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("scripts", scriptCount);
        counts.put("mcp", mcpCount);
        counts.put("hooks", hookCount);
        root.put("counts", counts);
        List<Map<String, Object>> list = new ArrayList<>();
        for (ExpertPackageFinding f : findings) {
            list.add(f.toMap());
        }
        root.put("findings", list);
        try {
            return JSON.writeValueAsString(root);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static void scanPathAndContent(String path, byte[] bytes,
                                           List<ExpertPackageFinding> findings) {
        if (containsHiddenUnicode(path)) {
            findings.add(ExpertPackageFinding.hard("HIDDEN_UNICODE", sanitizePath(path),
                "文件名包含隐藏或双向控制字符"));
            return;
        }
        if (bytes == null || bytes.length == 0) {
            return;
        }
        String text = ExpertPackageProjection.decodeStrict(bytes);
        if (text == null) {
            return;
        }
        if (containsHiddenUnicode(text)) {
            findings.add(ExpertPackageFinding.hard("HIDDEN_UNICODE", sanitizePath(path),
                "内容包含隐藏或双向控制字符，已拦截"));
        }
        for (Pattern pattern : SECRET_PATTERNS) {
            if (pattern.matcher(text).find()) {
                findings.add(ExpertPackageFinding.hard("SUSPECTED_SECRET", sanitizePath(path),
                    "疑似包含密钥或凭据，请移除后再导入"));
                break;
            }
        }
    }

    private static boolean containsHiddenUnicode(String text) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\uFEFF' && i == 0) {
                continue;
            }
            if ((c >= '\u200B' && c <= '\u200F') || (c >= '\u202A' && c <= '\u202E')
                || (c >= '\u2060' && c <= '\u206F') || (c >= '\u2066' && c <= '\u2069')
                || c == '\u00AD' || c == '\uFEFF') {
                return true;
            }
        }
        return false;
    }

    /** 路径脱敏：隐藏 Unicode 不原样进 findings / 日志（替换成 ? 并限长）。 */
    private static String sanitizePath(String path) {
        if (path == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < path.length() && sb.length() < 240; i++) {
            char c = path.charAt(i);
            boolean bad = (c >= '\u200B' && c <= '\u200F') || (c >= '\u202A' && c <= '\u202E')
                || (c >= '\u2060' && c <= '\u206F') || (c >= '\u2066' && c <= '\u2069')
                || c == '\u00AD' || c == '\uFEFF' || Character.isISOControl(c);
            sb.append(bad ? '?' : c);
        }
        return sb.toString();
    }

    private static boolean hasPrivateMarker(Map<String, byte[]> files) {
        for (String path : files.keySet()) {
            String lower = path.toLowerCase(Locale.ROOT);
            if (PRIVATE_MARKERS.contains(lower) || lower.startsWith(".codebuddy-plugin/")
                || lower.contains("/.codebuddy-plugin")) {
                return true;
            }
        }
        return false;
    }

    private static boolean cautiousOf(String packageId) {
        return isCautiousPackage(packageId);
    }

    /** 审慎包判定（按包标识常量；catalog 不可用时专家 VO / 导入路径的兜底口径）。 */
    public static boolean isCautiousPackage(String packageId) {
        return packageId != null && CAUTIOUS_PACKAGES.contains(packageId);
    }

    private static boolean hasHard(List<ExpertPackageFinding> findings) {
        for (ExpertPackageFinding f : findings) {
            if (f.isHard()) {
                return true;
            }
        }
        return false;
    }
}
