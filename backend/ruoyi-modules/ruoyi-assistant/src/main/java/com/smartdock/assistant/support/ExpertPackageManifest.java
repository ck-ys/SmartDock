package com.smartdock.assistant.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.common.core.exception.ServiceException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Agent Plugins 1.1.0 根清单投影（二期之三 · WP2，板 Q2-1）。
 *
 * <p>必填 {@code $schema} / {@code name} / {@code version} / {@code license}；未知顶层字段只记
 * findings 并丢弃，绝不落库。SmartDock 扩展只认 {@code extensions.com.smartdock.experts.dir}
 * （每个 {@code *.md} 为专家定义）。</p>
 */
public record ExpertPackageManifest(
    String schema,
    String name,
    String version,
    String license,
    String displayName,
    String description,
    String homepage,
    String repository,
    String expertsDir
) {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> KNOWN_FIELDS = Set.of(
        "$schema", "name", "version", "license", "displayName", "description",
        "homepage", "repository", "author", "keywords", "extensions");
    public static final String EXPERTS_EXTENSION = "com.smartdock.experts";

    /**
     * 解析根 plugin.json，向 findings 追加 findings（硬错误不抛异常，由 scanner 汇总拒收）。
     *
     * @return 解析成功返回清单；JSON 非法或根对象不合法返回 null
     */
    public static ExpertPackageManifest parse(byte[] bytes, List<ExpertPackageFinding> findings) {
        if (bytes == null || bytes.length == 0) {
            findings.add(ExpertPackageFinding.hard("MISSING_PLUGIN_JSON", "plugin.json",
                "根目录缺少 plugin.json"));
            return null;
        }
        JsonNode root;
        try {
            root = JSON.readTree(new String(bytes, StandardCharsets.UTF_8));
        } catch (Exception e) {
            findings.add(ExpertPackageFinding.hard("PLUGIN_JSON_INVALID", "plugin.json",
                "plugin.json 不是合法 JSON"));
            return null;
        }
        if (root == null || !root.isObject()) {
            findings.add(ExpertPackageFinding.hard("PLUGIN_JSON_INVALID", "plugin.json",
                "plugin.json 必须是 JSON 对象"));
            return null;
        }
        for (Iterator<String> it = root.fieldNames(); it.hasNext(); ) {
            String field = it.next();
            if (!KNOWN_FIELDS.contains(field)) {
                findings.add(ExpertPackageFinding.warn("UNKNOWN_MANIFEST_FIELD",
                    "plugin.json#" + field, "包清单里有系统不认识的字段，已忽略"));
            }
        }
        String schema = requiredText(root, "$schema", findings);
        String name = requiredText(root, "name", findings);
        String version = requiredText(root, "version", findings);
        String license = requiredText(root, "license", findings);
        if (name != null && !name.matches("[a-z0-9][a-z0-9._-]{0,63}")) {
            findings.add(ExpertPackageFinding.hard("INVALID_PACKAGE_ID", "plugin.json#name",
                "包标识只能是英文小写/数字/点/下划线/中划线（≤64 位）"));
        }
        if (version != null && !version.matches("[0-9A-Za-z][0-9A-Za-z._+-]{0,31}")) {
            findings.add(ExpertPackageFinding.hard("INVALID_VERSION", "plugin.json#version",
                "版本号格式非法或超长（≤32 位）"));
        }
        String displayName = optionalText(root, "displayName", findings);
        String description = optionalText(root, "description", findings);
        String homepage = optionalText(root, "homepage", findings);
        String repository = optionalText(root, "repository", findings);
        String expertsDir = parseExpertsDir(root, findings);
        return new ExpertPackageManifest(schema, name, version, license, displayName, description,
            homepage, repository, expertsDir);
    }

    /** 从版本快照的 manifest_json 恢复清单（只含白名单字段）。 */
    public static ExpertPackageManifest fromStorageJson(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        try {
            JsonNode root = JSON.readTree(stored);
            if (root == null || !root.isObject()) {
                return null;
            }
            String expertsDir = null;
            JsonNode extensions = root.get("extensions");
            if (extensions != null && extensions.isObject()) {
                JsonNode smartdock = extensions.get(EXPERTS_EXTENSION);
                if (smartdock != null && smartdock.isObject()) {
                    JsonNode dir = smartdock.get("dir");
                    if (dir != null && dir.isTextual()) {
                        expertsDir = normalizeDirectory(dir.asText());
                    }
                }
            }
            return new ExpertPackageManifest(
                textOrNull(root.get("$schema")),
                textOrNull(root.get("name")),
                textOrNull(root.get("version")),
                textOrNull(root.get("license")),
                textOrNull(root.get("displayName")),
                textOrNull(root.get("description")),
                textOrNull(root.get("homepage")),
                textOrNull(root.get("repository")),
                expertsDir);
        } catch (Exception e) {
            throw new ServiceException("专家包清单快照损坏", 500);
        }
    }

    /** 白名单投影后的清单 JSON（固定字段序；未知字段不出现）。 */
    public String toStorageJson() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("$schema", schema);
        out.put("name", name);
        out.put("version", version);
        out.put("license", license);
        if (notBlank(displayName)) {
            out.put("displayName", displayName);
        }
        if (notBlank(description)) {
            out.put("description", description);
        }
        if (notBlank(homepage)) {
            out.put("homepage", homepage);
        }
        if (notBlank(repository)) {
            out.put("repository", repository);
        }
        if (notBlank(expertsDir)) {
            Map<String, Object> extension = new LinkedHashMap<>();
            Map<String, Object> dir = new LinkedHashMap<>();
            dir.put("dir", expertsDir);
            extension.put(EXPERTS_EXTENSION, dir);
            out.put("extensions", extension);
        }
        try {
            return JSON.writeValueAsString(out);
        } catch (Exception e) {
            throw new ServiceException("专家包清单序列化失败", 500);
        }
    }

    public String effectiveDisplayName() {
        return notBlank(displayName) ? displayName : name;
    }

    private static String requiredText(JsonNode root, String field, List<ExpertPackageFinding> findings) {
        JsonNode node = root.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            findings.add(ExpertPackageFinding.hard("MISSING_MANIFEST_FIELD", "plugin.json#" + field,
                "缺少必填字段 " + field));
            return null;
        }
        return node.asText().trim();
    }

    private static String optionalText(JsonNode root, String field, List<ExpertPackageFinding> findings) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            findings.add(ExpertPackageFinding.warn("INVALID_MANIFEST_FIELD", "plugin.json#" + field,
                "包清单里有字段格式不对，已忽略"));
            return null;
        }
        String value = node.asText().trim();
        return value.isEmpty() ? null : value;
    }

    private static String parseExpertsDir(JsonNode root, List<ExpertPackageFinding> findings) {
        JsonNode extensions = root.get("extensions");
        if (extensions == null || extensions.isNull()) {
            return null;
        }
        if (!extensions.isObject()) {
            findings.add(ExpertPackageFinding.hard("PLUGIN_JSON_INVALID", "plugin.json#extensions",
                "extensions 必须是对象"));
            return null;
        }
        for (Iterator<String> it = extensions.fieldNames(); it.hasNext(); ) {
            String key = it.next();
            if (!EXPERTS_EXTENSION.equals(key)) {
                findings.add(ExpertPackageFinding.warn("UNKNOWN_EXTENSION",
                    "plugin.json#extensions." + key, "未知扩展已忽略"));
            }
        }
        JsonNode smartdock = extensions.get(EXPERTS_EXTENSION);
        if (smartdock == null || smartdock.isNull()) {
            return null;
        }
        if (!smartdock.isObject()) {
            findings.add(ExpertPackageFinding.hard("INVALID_EXTENSION",
                "plugin.json#extensions." + EXPERTS_EXTENSION, "专家扩展必须是对象"));
            return null;
        }
        JsonNode dir = smartdock.get("dir");
        if (dir == null || !dir.isTextual() || dir.asText().isBlank()) {
            findings.add(ExpertPackageFinding.hard("INVALID_EXTENSION",
                "plugin.json#extensions." + EXPERTS_EXTENSION + ".dir", "专家目录声明缺失或非法"));
            return null;
        }
        String normalized = normalizeDirectory(dir.asText());
        if (normalized == null) {
            findings.add(ExpertPackageFinding.hard("EXTENSION_PATH_OUTSIDE",
                "plugin.json#extensions." + EXPERTS_EXTENSION + ".dir",
                "专家目录必须留在包内相对路径（不允许 .. / 绝对路径 / 反斜杠）"));
            return null;
        }
        return normalized;
    }

    /** 目录声明归一：允许 ./agents 与 agents/；拒绝绝对路径、反斜杠、..、空段与盘符。 */
    public static String normalizeDirectory(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty() || value.indexOf('\\') >= 0 || value.indexOf('\0') >= 0) {
            return null;
        }
        while (value.startsWith("./")) {
            value = value.substring(2);
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty() || value.startsWith("/") || value.matches("^[A-Za-z]:.*")) {
            return null;
        }
        for (String segment : value.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return null;
            }
        }
        return value;
    }

    private static String textOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asText();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
