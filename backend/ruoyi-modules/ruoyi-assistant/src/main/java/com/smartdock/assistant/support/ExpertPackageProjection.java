package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dromara.common.core.exception.ServiceException;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 专家包白名单投影（二期之三 · WP2，板 Q2-1 / Q7-1）。
 *
 * <p>只认 Agent Plugins 1.1.0 + {@code extensions.com.smartdock.experts.dir}：
 * {@code skills/<name>/SKILL.md} 投影为技能，专家目录下直接子级 {@code *.md} 投影为专家，
 * {@code LICENSE} / {@code NOTICE} 文本保留；{@code assets/icon.png} 仅校验 PNG 与 ≤256 KB；
 * 脚本 / hooks / MCP 只存路径、大小、sha256 元数据；其余二进制与未知字段不进入快照。</p>
 */
public final class ExpertPackageProjection {

    public static final int SKILL_BODY_MAX = 20_000;
    /** 专家一句话说明上限，与 assistant_subagent_def.description varchar(1024) 同口径（指纹/摘要/落库一致） */
    public static final int EXPERT_DESCRIPTION_MAX = 1024;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> VALID_MODULES = Set.of(
        "core", "profile", "billing", "risk", "mission", "file_security");
    private static final Set<String> SCRIPT_EXTENSIONS = Set.of(
        ".sh", ".bash", ".zsh", ".ps1", ".psm1", ".bat", ".cmd", ".py", ".pyw", ".js",
        ".mjs", ".cjs", ".ts", ".rb", ".pl", ".pm", ".php", ".lua", ".groovy", ".java",
        ".class", ".jar", ".exe", ".dll", ".so", ".dylib", ".vbs", ".wsf", ".awk", ".sed");
    private static final Set<String> TEXT_EXTENSIONS = Set.of(
        ".md", ".markdown", ".txt", ".json", ".yaml", ".yml", ".csv", ".tsv", ".toml",
        ".ini", ".conf", ".xml", ".html", ".htm", ".css");
    private static final Set<String> TEXT_NAMES = Set.of(
        "license", "notice", "readme", "changelog", "authors", "copying",
        "third-party-licenses", "third-party-licenses.md");
    private static final String ICON_PATH = "assets/icon.png";

    private ExpertPackageProjection() {
    }

    /** 投影后的技能条目（originSha256=包内原始正文哈希；恢复本地修改备份时 sha256 可与 origin 不同）。 */
    public record ProjectedSkill(
        String skillId,
        String displayName,
        String description,
        String body,
        String minRole,
        String version,
        String moduleKey,
        boolean hasScripts,
        String sourcePath,
        String sha256,
        String originSha256
    ) {
    }

    public record ProjectedExpert(
        String sourceFile,
        String slug,
        String name,
        String description,
        String systemPrompt,
        String sha256
    ) {
    }

    public record ProjectedIcon(boolean present, boolean valid, String path, int size, String sha256) {
    }

    public record ProjectedFile(
        String path,
        String kind,
        int size,
        String sha256,
        String content,
        String contentBase64
    ) {
    }

    public record Projection(
        ExpertPackageManifest manifest,
        List<ProjectedSkill> skills,
        List<ProjectedExpert> experts,
        ProjectedIcon icon,
        List<ProjectedFile> files,
        String licenseText,
        String noticeText,
        String filesJson
    ) {
        public String packageId() {
            return manifest == null ? null : manifest.name();
        }

        public String version() {
            return manifest == null ? null : manifest.version();
        }

        public String displayName() {
            return manifest == null ? null : manifest.effectiveDisplayName();
        }

        public String manifestJson() {
            return manifest == null ? "{}" : manifest.toStorageJson();
        }

        public int skillCount() {
            return skills == null ? 0 : skills.size();
        }

        public int expertCount() {
            return experts == null ? 0 : experts.size();
        }

        public boolean hasScripts() {
            if (skills != null) {
                for (ProjectedSkill skill : skills) {
                    if (skill.hasScripts()) {
                        return true;
                    }
                }
            }
            if (files != null) {
                for (ProjectedFile file : files) {
                    if ("script".equals(file.kind()) || "hook".equals(file.kind())) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private record LocalOverride(
        String skillId,
        String displayName,
        String description,
        String body,
        String minRole,
        String moduleKey
    ) {
    }

    /** 从有效文件集合投影出技能 / 专家 / 文件清单；发现结构问题追加 findings。 */
    public static Projection project(ExpertPackageManifest manifest, Map<String, byte[]> files,
                                     List<ExpertPackageFinding> findings) {
        List<String> paths = sortedEffectivePaths(files);
        Set<String> scriptPaths = new HashSet<>();
        for (String path : paths) {
            if (isScriptPath(path)) {
                scriptPaths.add(path);
            }
        }
        return build(manifest, files, paths, scriptPaths, Map.of(), findings);
    }

    /** 从版本快照恢复投影（files_json 里只含声明式正文与脚本元数据，另可含 localOverrides）。 */
    public static Projection fromSnapshot(String manifestJson, String filesJson) {
        ExpertPackageManifest manifest = ExpertPackageManifest.fromStorageJson(manifestJson);
        if (manifest == null) {
            throw new ServiceException("专家包清单快照损坏", 500);
        }
        JsonNode root;
        try {
            root = JSON.readTree(filesJson == null || filesJson.isBlank() ? "{}" : filesJson);
        } catch (Exception e) {
            throw new ServiceException("专家包文件快照损坏", 500);
        }
        if (root == null || !root.isObject()) {
            throw new ServiceException("专家包文件快照损坏", 500);
        }
        Map<String, byte[]> textFiles = new LinkedHashMap<>();
        Set<String> scriptPaths = new HashSet<>();
        Map<String, LocalOverride> overrides = new LinkedHashMap<>();
        JsonNode filesNode = root.get("files");
        if (filesNode != null && filesNode.isArray()) {
            for (JsonNode entry : filesNode) {
                if (entry == null || !entry.isObject()) {
                    continue;
                }
                String path = entry.path("path").asText("");
                String kind = entry.path("kind").asText("");
                if ("script".equals(kind) || "hook".equals(kind)) {
                    scriptPaths.add(path);
                }
                JsonNode content = entry.get("content");
                if (content != null && content.isTextual()) {
                    textFiles.put(path, content.asText().getBytes(StandardCharsets.UTF_8));
                } else {
                    byte[] base64 = decodeBase64(entry.get("contentBase64"));
                    if (base64 != null) {
                        textFiles.put(path, base64);
                    }
                }
            }
        }
        JsonNode overrideNode = root.get("localOverrides");
        if (overrideNode != null && overrideNode.isArray()) {
            for (JsonNode entry : overrideNode) {
                if (entry == null || !entry.isObject()) {
                    continue;
                }
                String skillId = entry.path("skillId").asText("");
                if (skillId.isBlank()) {
                    continue;
                }
                overrides.put(skillId, new LocalOverride(skillId,
                    textOrNull(entry.get("displayName")),
                    textOrNull(entry.get("description")),
                    textOrNull(entry.get("body")),
                    textOrNull(entry.get("minRole")),
                    textOrNull(entry.get("moduleKey"))));
            }
        }
        List<String> paths = new ArrayList<>(textFiles.keySet());
        paths.sort(ExpertPackageFingerprint.utf8PathComparator());
        return build(manifest, textFiles, paths, scriptPaths, overrides, new ArrayList<>());
    }

    /** 把本地修改备份写入 files_json（保留原 files 数组；无修改时返回原串）。 */
    public static String mergeLocalOverrides(String filesJson, List<LocalOverrideInput> overrides) {
        if (overrides == null || overrides.isEmpty()) {
            return filesJson;
        }
        ObjectNode root;
        try {
            JsonNode parsed = JSON.readTree(filesJson == null || filesJson.isBlank() ? "{}" : filesJson);
            if (parsed != null && parsed.isObject()) {
                root = (ObjectNode) parsed;
            } else {
                root = JSON.createObjectNode();
                root.set("files", JSON.createArrayNode());
            }
        } catch (Exception e) {
            root = JSON.createObjectNode();
            root.set("files", JSON.createArrayNode());
        }
        ArrayNode arr = root.putArray("localOverrides");
        for (LocalOverrideInput input : overrides) {
            ObjectNode item = arr.addObject();
            item.put("skillId", input.skillId());
            if (input.displayName() != null) {
                item.put("displayName", input.displayName());
            }
            if (input.description() != null) {
                item.put("description", input.description());
            }
            if (input.body() != null) {
                item.put("body", input.body());
            }
            if (input.minRole() != null) {
                item.put("minRole", input.minRole());
            }
            if (input.moduleKey() != null) {
                item.put("moduleKey", input.moduleKey());
            }
        }
        try {
            return JSON.writeValueAsString(root);
        } catch (Exception e) {
            throw new ServiceException("专家包本地修改备份序列化失败", 500);
        }
    }

    public record LocalOverrideInput(String skillId, String displayName, String description,
                                     String body, String minRole, String moduleKey) {
    }

    private static Projection build(ExpertPackageManifest manifest, Map<String, byte[]> files,
                                    List<String> paths, Set<String> scriptPaths,
                                    Map<String, LocalOverride> overrides,
                                    List<ExpertPackageFinding> findings) {
        List<ProjectedFile> projectedFiles = new ArrayList<>();
        List<ProjectedSkill> skills = new ArrayList<>();
        List<ProjectedExpert> experts = new ArrayList<>();
        String licenseText = null;
        String noticeText = null;
        ProjectedIcon icon = new ProjectedIcon(false, false, ICON_PATH, 0, null);
        String expertsPrefix = manifest != null && manifest.expertsDir() != null
            ? manifest.expertsDir() + "/" : null;
        Map<String, String> skillContents = new LinkedHashMap<>();
        Map<String, String> expertContents = new LinkedHashMap<>();
        Set<String> usedSlugs = new HashSet<>();
        Map<String, String> seenExpertNames = new LinkedHashMap<>();
        for (String path : paths) {
            byte[] bytes = files.get(path);
            String sha = ExpertPackageFingerprint.sha256Hex(bytes);
            if ("plugin.json".equals(path)) {
                String text = decodeStrict(bytes);
                if (text != null) {
                    projectedFiles.add(new ProjectedFile(path, "manifest", bytes.length, sha, text, null));
                }
                continue;
            }
            if ("LICENSE".equals(path)) {
                String text = decodeStrict(bytes);
                if (text != null) {
                    licenseText = text;
                    projectedFiles.add(new ProjectedFile(path, "license", bytes.length, sha, text, null));
                }
                continue;
            }
            if (isNoticePath(path)) {
                String text = decodeStrict(bytes);
                if (text != null) {
                    if (noticeText == null) {
                        noticeText = text;
                    }
                    projectedFiles.add(new ProjectedFile(path, "notice", bytes.length, sha, text, null));
                }
                continue;
            }
            if (ICON_PATH.equals(path)) {
                boolean tooLarge = bytes.length > ExpertPackageZipGuard.MAX_ICON_BYTES;
                boolean validPng = !tooLarge && isValidPng(bytes);
                if (tooLarge) {
                    findings.add(ExpertPackageFinding.warn("ICON_TOO_LARGE", path,
                        "包图标超过 256 KB，已忽略"));
                } else if (!validPng) {
                    findings.add(ExpertPackageFinding.warn("ICON_INVALID", path,
                        "包图标不是有效的 PNG，已忽略"));
                }
                icon = new ProjectedIcon(true, validPng && !tooLarge, path, bytes.length, sha);
                if (icon.valid()) {
                    String base64 = Base64.getEncoder().encodeToString(bytes);
                    projectedFiles.add(new ProjectedFile(path, "icon", bytes.length, sha, null, base64));
                }
                continue;
            }
            if (isSkillPath(path)) {
                String text = decodeStrict(bytes);
                if (text == null) {
                    findings.add(ExpertPackageFinding.hard("INVALID_SKILL", path, "技能文件编码读不出来（需要 UTF-8 文本）"));
                    continue;
                }
                projectedFiles.add(new ProjectedFile(path, "skill", bytes.length, sha, text, null));
                skillContents.put(path, text);
                continue;
            }
            if (isExpertPath(path, expertsPrefix)) {
                String text = decodeStrict(bytes);
                if (text == null) {
                    findings.add(ExpertPackageFinding.hard("INVALID_EXPERT", path, "专家定义的文件编码读不出来（需要 UTF-8 文本）"));
                    continue;
                }
                projectedFiles.add(new ProjectedFile(path, "expert", bytes.length, sha, text, null));
                expertContents.put(path, text);
                continue;
            }
            if (isMcpPath(path)) {
                projectedFiles.add(new ProjectedFile(path, "mcp", bytes.length, sha, null, null));
                continue;
            }
            if (isHookPath(path)) {
                projectedFiles.add(new ProjectedFile(path, "hook", bytes.length, sha, null, null));
                continue;
            }
            if ("script".equals(classifyKind(path)) || scriptPaths.contains(path)) {
                projectedFiles.add(new ProjectedFile(path, "script", bytes.length, sha, null, null));
                continue;
            }
            String text = decodeStrict(bytes);
            if (text != null && isTextPath(path)) {
                projectedFiles.add(new ProjectedFile(path, "text", bytes.length, sha, text, null));
            }
        }
        if (manifest != null) {
            for (Map.Entry<String, String> e : skillContents.entrySet()) {
                ProjectedSkill skill = parseSkill(manifest, e.getKey(), e.getValue(), scriptPaths, findings);
                if (skill != null) {
                    skills.add(applyOverride(skill, overrides.get(skill.skillId())));
                }
            }
            skills.sort((a, b) -> ExpertPackageFingerprint.utf8PathComparator()
                .compare(a.skillId(), b.skillId()));
            for (Map.Entry<String, String> e : expertContents.entrySet()) {
                ProjectedExpert expert = parseExpert(manifest, e.getKey(), e.getValue(), usedSlugs,
                    seenExpertNames, findings);
                if (expert != null) {
                    experts.add(expert);
                }
            }
            experts.sort((a, b) -> ExpertPackageFingerprint.utf8PathComparator()
                .compare(a.sourceFile(), b.sourceFile()));
        }
        projectedFiles.sort((a, b) -> ExpertPackageFingerprint.utf8PathComparator()
            .compare(a.path(), b.path()));
        String filesJson = buildFilesJson(projectedFiles);
        return new Projection(manifest, List.copyOf(skills), List.copyOf(experts), icon,
            List.copyOf(projectedFiles), licenseText, noticeText, filesJson);
    }

    private static ProjectedSkill parseSkill(ExpertPackageManifest manifest, String path, String text,
                                             Set<String> scriptPaths,
                                             List<ExpertPackageFinding> findings) {
        String skillId = path.substring("skills/".length(), path.length() - "/SKILL.md".length());
        if (!skillId.matches("[a-z0-9][a-z0-9-]{0,63}")) {
            findings.add(ExpertPackageFinding.hard("INVALID_SKILL_ID", path,
                "技能标识只能是英文小写/数字/中划线（≤64 位）"));
            return null;
        }
        ExpertPackageFrontmatter.Parsed parsed = ExpertPackageFrontmatter.parse(text);
        String description = parsed.get("description");
        if (description == null || description.isBlank()) {
            findings.add(ExpertPackageFinding.hard("INVALID_SKILL", path, "SKILL.md 缺少 description"));
            return null;
        }
        if (parsed.body() == null || parsed.body().isBlank()) {
            findings.add(ExpertPackageFinding.hard("INVALID_SKILL", path, "SKILL.md 正文为空"));
            return null;
        }
        String name = parsed.get("name");
        if (name != null && !name.isBlank() && !name.equals(skillId)) {
            findings.add(ExpertPackageFinding.warn("SKILL_NAME_MISMATCH", path,
                "技能文件夹名与清单里的名字不一致，已按文件夹名登记"));
        }
        String displayName = parsed.get("displayName");
        if (displayName == null || displayName.isBlank()) {
            displayName = name == null || name.isBlank() ? skillId : name;
        }
        String minRole = normalizeMinRole(parsed.get("minRole"), path, findings);
        String version = parsed.get("version");
        if (version == null || version.isBlank()) {
            version = manifest.version();
        }
        String moduleKey = parsed.get("moduleKey");
        if (moduleKey == null || !VALID_MODULES.contains(moduleKey.trim())) {
            moduleKey = "core";
        } else {
            moduleKey = moduleKey.trim();
        }
        boolean hasScripts = false;
        String prefix = "skills/" + skillId + "/";
        for (String scriptPath : scriptPaths) {
            if (scriptPath.startsWith(prefix)) {
                hasScripts = true;
                break;
            }
        }
        String body = parsed.body();
        String sha = ExpertPackageFingerprint.sha256Hex(body);
        return new ProjectedSkill(skillId, displayName.trim(), description.trim(), body,
            minRole, version.trim(), moduleKey, hasScripts, path, sha, sha);
    }

    private static ProjectedSkill applyOverride(ProjectedSkill skill, LocalOverride override) {
        if (override == null) {
            return skill;
        }
        String body = override.body() == null || override.body().isBlank() ? skill.body() : override.body();
        String displayName = override.displayName() == null || override.displayName().isBlank()
            ? skill.displayName() : override.displayName();
        String description = override.description() == null || override.description().isBlank()
            ? skill.description() : override.description();
        String minRole = override.minRole() == null || override.minRole().isBlank()
            ? skill.minRole() : override.minRole();
        String moduleKey = override.moduleKey() == null || override.moduleKey().isBlank()
            ? skill.moduleKey() : override.moduleKey();
        String sha = ExpertPackageFingerprint.sha256Hex(body);
        return new ProjectedSkill(skill.skillId(), displayName, description, body, minRole,
            skill.version(), moduleKey, skill.hasScripts(), skill.sourcePath(), sha, skill.originSha256());
    }

    private static ProjectedExpert parseExpert(ExpertPackageManifest manifest, String path, String text,
                                               Set<String> usedSlugs,
                                               Map<String, String> seenExpertNames,
                                               List<ExpertPackageFinding> findings) {
        ExpertPackageFrontmatter.Parsed parsed = ExpertPackageFrontmatter.parse(text);
        String name = parsed.get("name");
        String description = parsed.get("description");
        if (name == null || name.isBlank() || description == null || description.isBlank()
            || parsed.body() == null || parsed.body().isBlank()) {
            findings.add(ExpertPackageFinding.hard("INVALID_EXPERT", path,
                "专家定义缺少名字、一句话说明，或人设正文为空"));
            return null;
        }
        String expertName = name.trim();
        String previousPath = seenExpertNames.putIfAbsent(expertName, path);
        if (previousPath != null) {
            findings.add(ExpertPackageFinding.hard("DUPLICATE_EXPERT_NAME", path,
                "专家名称「" + expertName + "」重复（与 " + previousPath + " 相同）"));
            return null;
        }
        String fileName = path.substring(path.lastIndexOf('/') + 1);
        String base = fileName.substring(0, fileName.length() - 3);
        String slug = deriveExpertSlug(manifest.name(), base);
        if (!usedSlugs.add(slug)) {
            slug = appendHashSuffix(slug, path);
            usedSlugs.add(slug);
        }
        String displayName = parsed.get("displayName");
        if (displayName == null || displayName.isBlank()) {
            displayName = expertName;
        }
        displayName = displayName.trim();
        if (displayName.length() > 64) {
            displayName = displayName.substring(0, 64);
        }
        String body = parsed.body().trim();
        // 说明先按 DDL 口径截断再算指纹：否则 >1024 字时摘要按全量比、落库/比较按截断，已发布专家会被静默降草稿
        String expertDescription = description.trim();
        if (expertDescription.length() > EXPERT_DESCRIPTION_MAX) {
            expertDescription = expertDescription.substring(0, EXPERT_DESCRIPTION_MAX);
        }
        // 指纹覆盖展示名 / 说明 / 正文：syncExperts 按三者判变化并降为草稿，摘要与已发布判定必须同口径
        String expertSha = ExpertPackageFingerprint.sha256Hex(
            displayName + "\n" + expertDescription + "\n" + body);
        return new ProjectedExpert(path, slug, displayName, expertDescription, body, expertSha);
    }

    /** 稳定专家 slug：包名 + 文件名基，最多 48 位、符合 [a-z0-9][a-z0-9_-]*。 */
    public static String deriveExpertSlug(String packageId, String fileNameBase) {
        String pkg = slugPart(packageId);
        String base = slugPart(fileNameBase);
        String combined = pkg.isEmpty() ? base : (base.isEmpty() ? pkg : pkg + "-" + base);
        if (combined.isEmpty()) {
            combined = "expert-" + ExpertPackageFingerprint.sha256Hex(packageId + ":" + fileNameBase)
                .substring(0, 8);
        }
        if (combined.length() > 48) {
            combined = combined.substring(0, 48);
            while (combined.endsWith("-") || combined.endsWith("_")) {
                combined = combined.substring(0, combined.length() - 1);
            }
        }
        return combined;
    }

    private static String slugPart(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9_-]+", "-")
            .replaceAll("-{2,}", "-")
            .replaceAll("^[-_]+|[-_]+$", "");
        return s;
    }

    private static String appendHashSuffix(String slug, String salt) {
        String hash = ExpertPackageFingerprint.sha256Hex(salt).substring(0, 4);
        String maxPrefix = slug.length() > 43 ? slug.substring(0, 43) : slug;
        return maxPrefix + "-" + hash;
    }

    private static String normalizeMinRole(String raw, String path, List<ExpertPackageFinding> findings) {
        if (raw == null || raw.isBlank()) {
            return "member";
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "member", "0" -> "member";
            case "publisher", "1" -> "publisher";
            case "admin", "2" -> "admin";
            default -> {
                findings.add(ExpertPackageFinding.warn("SKILL_MIN_ROLE_INVALID", path,
                    "技能里写的「谁能用」不是有效档位，已按成员可用处理"));
                yield "member";
            }
        };
    }

    private static String buildFilesJson(List<ProjectedFile> files) {
        Map<String, Object> root = new LinkedHashMap<>();
        List<Map<String, Object>> list = new ArrayList<>();
        for (ProjectedFile file : files) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("path", file.path());
            item.put("kind", file.kind());
            item.put("size", file.size());
            item.put("sha256", file.sha256());
            if (file.content() != null) {
                item.put("content", file.content());
            }
            if (file.contentBase64() != null) {
                item.put("contentBase64", file.contentBase64());
            }
            list.add(item);
        }
        root.put("files", list);
        try {
            return JSON.writeValueAsString(root);
        } catch (Exception e) {
            throw new ServiceException("专家包文件快照序列化失败", 500);
        }
    }

    // ------------------------------------------------------------------
    // 路径分类（纯函数，scanner 与 projection 共用）
    // ------------------------------------------------------------------

    public static List<String> sortedEffectivePaths(Map<String, byte[]> files) {
        List<String> paths = new ArrayList<>();
        if (files != null) {
            for (String raw : files.keySet()) {
                String path = ExpertPackageFingerprint.normalizePath(raw);
                if (!path.isEmpty() && !ExpertPackageFingerprint.isIgnored(path)) {
                    paths.add(path);
                }
            }
        }
        paths.sort(ExpertPackageFingerprint.utf8PathComparator());
        return paths;
    }

    public static boolean isSkillPath(String path) {
        if (path == null) {
            return false;
        }
        return path.startsWith("skills/") && path.endsWith("/SKILL.md")
            && path.length() > "skills//SKILL.md".length()
            && path.indexOf('/', "skills/".length()) == path.length() - "/SKILL.md".length();
    }

    public static boolean isExpertPath(String path, String expertsPrefix) {
        if (path == null || expertsPrefix == null || expertsPrefix.isBlank()) {
            return false;
        }
        if (!path.startsWith(expertsPrefix)) {
            return false;
        }
        String rest = path.substring(expertsPrefix.length());
        return !rest.isEmpty() && rest.indexOf('/') < 0 && rest.toLowerCase(Locale.ROOT).endsWith(".md")
            && rest.length() > 3;
    }

    public static boolean isNoticePath(String path) {
        return "NOTICE".equals(path) || "NOTICE.md".equals(path)
            || "THIRD-PARTY-LICENSES.md".equals(path);
    }

    public static boolean isMcpPath(String path) {
        if (path == null) {
            return false;
        }
        return "mcp.json".equals(path) || path.startsWith("mcp/") || path.endsWith("/mcp.json");
    }

    public static boolean isHookPath(String path) {
        if (path == null) {
            return false;
        }
        return "hooks.json".equals(path) || path.startsWith("hooks/");
    }

    public static boolean isScriptPath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        for (String suffix : SCRIPT_EXTENSIONS) {
            if (lower.endsWith(suffix)) {
                return true;
            }
        }
        for (String segment : lower.split("/")) {
            if ("scripts".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    public static String classifyKind(String path) {
        if (path == null) {
            return "binary";
        }
        if ("plugin.json".equals(path)) {
            return "manifest";
        }
        if ("LICENSE".equals(path)) {
            return "license";
        }
        if (isNoticePath(path)) {
            return "notice";
        }
        if (isSkillPath(path)) {
            return "skill";
        }
        if (isMcpPath(path)) {
            return "mcp";
        }
        if (isHookPath(path)) {
            return "hook";
        }
        if (ICON_PATH.equals(path)) {
            return "icon";
        }
        if (isScriptPath(path)) {
            return "script";
        }
        if (isTextPath(path)) {
            return "text";
        }
        return "binary";
    }

    public static boolean isTextPath(String path) {
        if (path == null || path.isBlank()) {
            return false;
        }
        String lower = path.toLowerCase(Locale.ROOT);
        int slash = lower.lastIndexOf('/');
        String name = slash >= 0 ? lower.substring(slash + 1) : lower;
        if (TEXT_NAMES.contains(name)) {
            return true;
        }
        for (String suffix : TEXT_EXTENSIONS) {
            if (lower.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    /** 严格 UTF-8 解码（含 NUL 或非法序列返回 null）。 */
    public static String decodeStrict(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        for (byte b : bytes) {
            if (b == 0) {
                return null;
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** PNG 基础校验：签名 + IHDR 宽高 >0 + 存在 IEND 块。 */
    public static boolean isValidPng(byte[] bytes) {
        if (bytes == null || bytes.length < 33) {
            return false;
        }
        byte[] sig = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        for (int i = 0; i < sig.length; i++) {
            if (bytes[i] != sig[i]) {
                return false;
            }
        }
        int pos = 8;
        boolean sawIhdr = false;
        boolean sawIend = false;
        while (pos + 12 <= bytes.length) {
            long len = ((long) (bytes[pos] & 0xFF) << 24)
                | ((long) (bytes[pos + 1] & 0xFF) << 16)
                | ((long) (bytes[pos + 2] & 0xFF) << 8)
                | (bytes[pos + 3] & 0xFF);
            if (len < 0 || pos + 12 + len > bytes.length) {
                return false;
            }
            String type = new String(bytes, pos + 4, 4, StandardCharsets.US_ASCII);
            if (!sawIhdr) {
                if (!"IHDR".equals(type) || len != 13) {
                    return false;
                }
                int width = ((bytes[pos + 8] & 0xFF) << 24) | ((bytes[pos + 9] & 0xFF) << 16)
                    | ((bytes[pos + 10] & 0xFF) << 8) | (bytes[pos + 11] & 0xFF);
                int height = ((bytes[pos + 12] & 0xFF) << 24) | ((bytes[pos + 13] & 0xFF) << 16)
                    | ((bytes[pos + 14] & 0xFF) << 8) | (bytes[pos + 15] & 0xFF);
                if (width <= 0 || height <= 0) {
                    return false;
                }
                sawIhdr = true;
            }
            if ("IEND".equals(type)) {
                sawIend = true;
            }
            pos += (int) (12 + len);
        }
        return sawIhdr && sawIend;
    }

    private static String textOrNull(JsonNode node) {
        return node == null || node.isNull() || !node.isTextual() ? null : node.asText();
    }

    private static byte[] decodeBase64(JsonNode node) {
        if (node == null || node.isNull() || !node.isTextual()) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(node.asText());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
