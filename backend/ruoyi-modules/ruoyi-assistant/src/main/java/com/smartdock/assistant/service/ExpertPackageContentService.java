package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.vo.ExpertPackageAcceptanceQuestionVo;
import com.smartdock.assistant.domain.vo.ExpertPackageQualityVo;
import com.smartdock.assistant.domain.vo.ExpertPackageSelfCheckVo;
import com.smartdock.assistant.domain.vo.ExpertPackageUpdateRecordVo;
import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageScanner;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 专家包内置内容读取（二期之三 · WP2，Q3-1 / Q8-1；本批正式化扩展）。
 *
 * <p>只读 classpath：推荐包来自 {@code expert-packs/<package-id>/}，推荐目录来自
 * {@code expert-packs/catalog.json}（唯一推荐目录来源），质量记录来自
 * {@code expert-packs/quality/<package-id>.json}（可缺失=null），通用技能来自
 * {@code skills/<id>/SKILL.md}。不写租户库、不自动安装、不执行包内脚本；测试可用自定义
 * {@link ClassLoader} 注入夹具，无需依赖 WP3 资源文件。</p>
 */
@Service
public class ExpertPackageContentService {

    public static final String DEFAULT_PACKS_ROOT = "expert-packs";
    private static final String CATALOG_FILE = "catalog.json";
    private static final String QUALITY_DIR = "quality";
    private static final Set<String> CERTIFICATIONS = Set.of("official", "verified", "self");
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * 推荐目录条目（catalog.json 一行）。{@code quality} 为同包质量记录的解析结果，
     * quality 文件缺失时为 null。
     */
    public record RecommendedMeta(
        String packageId,
        String name,
        String description,
        String version,
        String license,
        int expertCount,
        int skillCount,
        boolean cautious,
        String certification,
        String sourceRepo,
        String sourceCommit,
        String sourcePath,
        String disclaimer,
        List<String> prohibited,
        boolean kbBindingRequired,
        String qualityCheckedAt,
        ExpertPackageQualityVo quality
    ) {
        public RecommendedMeta {
            prohibited = prohibited == null ? List.of() : List.copyOf(prohibited);
        }

        /** 兼容旧 8 参构造（测试夹具 / 历史调用方）：certification 默认 official，无质量记录。 */
        public RecommendedMeta(String packageId, String name, String description, String version,
                               String license, int expertCount, int skillCount, boolean cautious) {
            this(packageId, name, description, version, license, expertCount, skillCount, cautious,
                "official", null, null, null, "", List.of(), cautious, null, null);
        }
    }

    private final ClassLoader classLoader;
    private final String packsRoot;
    private final PathMatchingResourcePatternResolver resolver;
    private final Map<String, Optional<ExpertPackageScanner.Outcome>> builtinCache =
        new ConcurrentHashMap<>();
    private volatile List<RecommendedMeta> catalogCache;
    private static volatile List<RecommendedMeta> defaultCatalogCache;

    @Autowired
    public ExpertPackageContentService() {
        this(defaultClassLoader(), DEFAULT_PACKS_ROOT);
    }

    public ExpertPackageContentService(ClassLoader classLoader, String packsRoot) {
        this.classLoader = classLoader == null ? defaultClassLoader() : classLoader;
        this.packsRoot = packsRoot == null || packsRoot.isBlank()
            ? DEFAULT_PACKS_ROOT : packsRoot.replaceAll("^/+|/+$", "");
        this.resolver = new PathMatchingResourcePatternResolver(this.classLoader);
    }

    /**
     * 推荐目录（catalog.json）：缺文件返回空列表（自定义 ClassLoader 夹具场景）；
     * 文件存在但字段非法一律 500，不静默跳过坏条目。
     */
    public List<RecommendedMeta> recommendedCatalog() {
        List<RecommendedMeta> cached = catalogCache;
        if (cached == null) {
            synchronized (this) {
                cached = catalogCache;
                if (cached == null) {
                    cached = loadCatalog();
                    catalogCache = cached;
                }
            }
        }
        return cached;
    }

    /** 按 packageId 查推荐目录元数据；不在推荐目录返回 null（不触发包扫描）。 */
    public RecommendedMeta recommendedMeta(String packageId) {
        if (packageId == null || packageId.isBlank()) {
            return null;
        }
        String pid = packageId.trim();
        for (RecommendedMeta meta : recommendedCatalog()) {
            if (meta != null && pid.equals(meta.packageId())) {
                return meta;
            }
        }
        return null;
    }

    /**
     * 默认 classpath 推荐目录里的包元数据（供专家 VO / 审慎边界判定读取免责声明与禁止项）；
     * 目录缺文件或未命中返回 null。
     */
    public static RecommendedMeta defaultRecommendedMeta(String packageId) {
        if (packageId == null || packageId.isBlank()) {
            return null;
        }
        List<RecommendedMeta> catalog = defaultCatalogCache;
        if (catalog == null) {
            synchronized (ExpertPackageContentService.class) {
                catalog = defaultCatalogCache;
                if (catalog == null) {
                    catalog = new ExpertPackageContentService().recommendedCatalog();
                    defaultCatalogCache = catalog;
                }
            }
        }
        String pid = packageId.trim();
        for (RecommendedMeta meta : catalog) {
            if (meta != null && pid.equals(meta.packageId())) {
                return meta;
            }
        }
        return null;
    }

    public List<BuiltinSkillCatalog.BuiltinSkillMeta> generalSkills() {
        return BuiltinSkillCatalog.generalSkills(classLoader);
    }

    public Optional<BuiltinSkillCatalog.BuiltinSkillMeta> readBuiltinSkill(String skillId) {
        return BuiltinSkillCatalog.readClasspathSkill(classLoader, skillId);
    }

    /** 读取 classpath 内置包文件（返回相对路径 → 字节；路径校验拒绝越界；缺失返回空 map）。 */
    public Map<String, byte[]> readBuiltinPack(String packageId) {
        requirePackageId(packageId);
        String root = packsRoot + "/" + packageId + "/";
        Map<String, byte[]> files = new LinkedHashMap<>();
        try {
            Resource[] resources = resolver.getResources("classpath*:" + root + "**");
            for (Resource resource : resources) {
                if (resource == null || !resource.exists() || !resource.isReadable()) {
                    continue;
                }
                String rel = relativePath(resource, root);
                if (rel == null || rel.isEmpty() || rel.endsWith("/")
                    || rel.contains("..") || rel.startsWith("/") || rel.indexOf('\\') >= 0) {
                    continue;
                }
                try (var in = resource.getInputStream()) {
                    files.put(rel, in.readAllBytes());
                }
            }
        } catch (IOException | RuntimeException ignore) {
            // 目录枚举失败时走固定文件名兜底
        }
        if (files.isEmpty()) {
            readFixedIfExists(root, "plugin.json", files);
            readFixedIfExists(root, "LICENSE", files);
            readFixedIfExists(root, "NOTICE", files);
            readFixedIfExists(root, "assets/icon.png", files);
            readFixedIfExists(root, "mcp.json", files);
            readFixedIfExists(root, "hooks.json", files);
        }
        return files;
    }

    /** 扫描内置包（带缓存）；资源不存在返回 null。 */
    public ExpertPackageScanner.Outcome scanBuiltinPack(String packageId) {
        requirePackageId(packageId);
        return builtinCache.computeIfAbsent(packageId, id -> {
            Map<String, byte[]> files = readBuiltinPack(id);
            if (files.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(ExpertPackageScanner.scanFiles(files));
        }).orElse(null);
    }

    public void clearCacheForTest() {
        builtinCache.clear();
        catalogCache = null;
        defaultCatalogCache = null;
    }

    // ------------------------------------------------------------------
    // 推荐目录 / 质量记录解析
    // ------------------------------------------------------------------

    private List<RecommendedMeta> loadCatalog() {
        Resource resource = resolver.getResource("classpath:" + packsRoot + "/" + CATALOG_FILE);
        if (resource == null || !resource.exists() || !resource.isReadable()) {
            return List.of();
        }
        JsonNode root;
        try (InputStream in = resource.getInputStream()) {
            root = JSON.readTree(in);
        } catch (IOException | RuntimeException e) {
            throw new ServiceException("推荐专家包目录格式非法：" + packsRoot + "/" + CATALOG_FILE, 500);
        }
        if (root == null || !root.isObject()) {
            throw new ServiceException("推荐专家包目录格式非法：顶层必须是对象", 500);
        }
        JsonNode packages = root.get("packages");
        if (packages == null || !packages.isArray()) {
            throw new ServiceException("推荐专家包目录格式非法：缺少 packages 数组", 500);
        }
        List<RecommendedMeta> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode node : packages) {
            RecommendedMeta meta = parseCatalogEntry(node);
            if (!seen.add(meta.packageId())) {
                throw new ServiceException("推荐专家包目录存在重复 packageId：" + meta.packageId(), 500);
            }
            out.add(meta);
        }
        return List.copyOf(out);
    }

    private RecommendedMeta parseCatalogEntry(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new ServiceException("推荐专家包目录条目必须是对象", 500);
        }
        String packageId = requiredText(node, "packageId");
        try {
            requirePackageId(packageId);
        } catch (ServiceException e) {
            throw new ServiceException("推荐专家包标识非法：" + packageId, 500);
        }
        String name = requiredText(node, "name");
        String description = text(node, "description");
        String version = requiredText(node, "version");
        String license = requiredText(node, "license");
        int expertCount = intValue(node, "expertCount", null);
        int skillCount = intValue(node, "skillCount", null);
        boolean cautious = booleanValue(node, "cautious", false);
        String certification = requiredText(node, "certification");
        if (!CERTIFICATIONS.contains(certification)) {
            throw new ServiceException("推荐专家包 " + packageId
                + " 的 certification 只能是 official / verified / self", 500);
        }
        String sourceRepo = requiredText(node, "sourceRepo");
        String sourceCommit = requiredText(node, "sourceCommit");
        String sourcePath = requiredText(node, "sourcePath");
        String disclaimer = text(node, "disclaimer");
        List<String> prohibited = textList(node, "prohibited");
        boolean kbBindingRequired = booleanValue(node, "kbBindingRequired", false);
        String qualityCheckedAt = requiredText(node, "qualityCheckedAt");
        if (cautious) {
            if (disclaimer == null || disclaimer.isBlank()) {
                throw new ServiceException("审慎专家包 " + packageId + " 缺少 disclaimer", 500);
            }
            if (prohibited.isEmpty()) {
                throw new ServiceException("审慎专家包 " + packageId + " 缺少 prohibited", 500);
            }
            if (!kbBindingRequired) {
                throw new ServiceException("审慎专家包 " + packageId + " 必须声明 kbBindingRequired=true", 500);
            }
        }
        ExpertPackageQualityVo quality = loadQuality(packageId);
        return new RecommendedMeta(packageId, name, description == null ? "" : description, version,
            license, expertCount, skillCount, cautious, certification, sourceRepo, sourceCommit,
            sourcePath, disclaimer == null ? "" : disclaimer, prohibited, kbBindingRequired,
            qualityCheckedAt, quality);
    }

    /** 质量记录：文件缺失返回 null；文件存在但格式非法或 packageId 不符一律 500。 */
    private ExpertPackageQualityVo loadQuality(String packageId) {
        Resource resource = resolver.getResource(
            "classpath:" + packsRoot + "/" + QUALITY_DIR + "/" + packageId + ".json");
        if (resource == null || !resource.exists() || !resource.isReadable()) {
            return null;
        }
        JsonNode root;
        try (InputStream in = resource.getInputStream()) {
            root = JSON.readTree(in);
        } catch (IOException | RuntimeException e) {
            throw new ServiceException("专家包质量记录格式非法：" + packageId, 500);
        }
        if (root == null || !root.isObject()) {
            throw new ServiceException("专家包质量记录格式非法：" + packageId, 500);
        }
        String declaredId = text(root, "packageId");
        if (declaredId != null && !declaredId.isBlank() && !packageId.equals(declaredId.trim())) {
            throw new ServiceException("专家包质量记录 packageId 不符：期望 " + packageId
                + "，实际 " + declaredId, 500);
        }
        String checkedAt = text(root, "checkedAt");
        JsonNode acceptance = root.get("acceptance");
        JsonNode selfCheck = root.get("selfCheck");
        if (acceptance == null || !acceptance.isObject()
            || selfCheck == null || !selfCheck.isObject()) {
            throw new ServiceException("专家包质量记录缺少 acceptance / selfCheck：" + packageId, 500);
        }
        int acceptancePassed = intValue(acceptance, "passed", 0);
        int acceptanceTotal = intValue(acceptance, "total", 0);
        String acceptanceMethod = text(acceptance, "method");
        List<ExpertPackageAcceptanceQuestionVo> acceptanceQuestions = new ArrayList<>();
        JsonNode questionNodes = acceptance.get("questions");
        if (questionNodes != null && questionNodes.isArray()) {
            for (JsonNode q : questionNodes) {
                if (q == null || !q.isObject()) {
                    throw new ServiceException("专家包质量记录 acceptance.questions 格式非法：" + packageId, 500);
                }
                acceptanceQuestions.add(new ExpertPackageAcceptanceQuestionVo(
                    text(q, "id"),
                    text(q, "question"),
                    textList(q, "points"),
                    booleanValue(q, "covered", false)));
            }
        }
        int selfCheckPassed = intValue(selfCheck, "passed", 0);
        int selfCheckTotal = intValue(selfCheck, "total", 0);
        List<ExpertPackageSelfCheckVo> selfChecks = new ArrayList<>();
        JsonNode items = selfCheck.get("items");
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                if (item == null || !item.isObject()) {
                    throw new ServiceException("专家包质量记录 selfCheck.items 格式非法：" + packageId, 500);
                }
                selfChecks.add(new ExpertPackageSelfCheckVo(
                    text(item, "id"),
                    text(item, "label"),
                    booleanValue(item, "ok", false),
                    booleanValue(item, "applicable", true),
                    text(item, "detail")));
            }
        }
        List<ExpertPackageUpdateRecordVo> updates = new ArrayList<>();
        JsonNode updateNodes = root.get("updates");
        if (updateNodes != null && updateNodes.isArray()) {
            for (JsonNode update : updateNodes) {
                if (update == null || !update.isObject()) {
                    throw new ServiceException("专家包质量记录 updates 格式非法：" + packageId, 500);
                }
                updates.add(new ExpertPackageUpdateRecordVo(
                    text(update, "version"),
                    text(update, "date"),
                    text(update, "acceptance"),
                    text(update, "selfCheck"),
                    textList(update, "changes")));
            }
        }
        return new ExpertPackageQualityVo(
            acceptancePassed,
            acceptanceTotal,
            acceptanceMethod,
            checkedAt,
            acceptanceQuestions,
            selfCheckPassed,
            selfCheckTotal,
            checkedAt,
            selfChecks,
            updates);
    }

    private static String requiredText(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null || value.isBlank()) {
            throw new ServiceException("推荐专家包目录缺少必填字段：" + field, 500);
        }
        return value.trim();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull() || !value.isTextual()) {
            return null;
        }
        return value.asText();
    }

    private static int intValue(JsonNode node, String field, Integer fallback) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            if (fallback != null) {
                return fallback;
            }
            throw new ServiceException("推荐专家包目录缺少必填字段：" + field, 500);
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
            throw new ServiceException("推荐专家包目录字段非法：" + field, 500);
        }
        return value.intValue();
    }

    private static boolean booleanValue(JsonNode node, String field, boolean fallback) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isBoolean()) {
            throw new ServiceException("推荐专家包目录字段非法：" + field, 500);
        }
        return value.asBoolean();
    }

    private static List<String> textList(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull()) {
            return List.of();
        }
        if (!value.isArray()) {
            throw new ServiceException("推荐专家包目录字段非法：" + field, 500);
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : value) {
            if (item == null || !item.isTextual() || item.asText().isBlank()) {
                throw new ServiceException("推荐专家包目录字段非法：" + field, 500);
            }
            out.add(item.asText().trim());
        }
        return List.copyOf(out);
    }

    private void readFixedIfExists(String root, String rel, Map<String, byte[]> files) {
        String location = "classpath:" + root + rel;
        try {
            Resource resource = resolver.getResource(location);
            if (resource.exists() && resource.isReadable()) {
                try (var in = resource.getInputStream()) {
                    files.put(rel, in.readAllBytes());
                }
            }
        } catch (IOException | RuntimeException ignore) {
            // 不存在则跳过
        }
    }

    private String relativePath(Resource resource, String root) {
        String marker = root;
        try {
            String url = resource.getURL().toString();
            int idx = url.indexOf(marker);
            if (idx >= 0) {
                return decode(url.substring(idx + marker.length()));
            }
        } catch (IOException | RuntimeException ignore) {
            // 回退 URI
        }
        try {
            String uri = resource.getURI().toString();
            int idx = uri.indexOf(marker);
            if (idx >= 0) {
                return decode(uri.substring(idx + marker.length()));
            }
            int alt = uri.indexOf("/" + marker);
            if (alt >= 0) {
                return decode(uri.substring(alt + 1 + marker.length()));
            }
        } catch (IOException | RuntimeException ignore) {
            // 回退文件名
        }
        String filename = resource.getFilename();
        return filename == null ? null : filename;
    }

    private static String decode(String raw) {
        String value = raw;
        int query = value.indexOf('?');
        if (query >= 0) {
            value = value.substring(0, query);
        }
        int hash = value.indexOf('#');
        if (hash >= 0) {
            value = value.substring(0, hash);
        }
        try {
            return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    public static void requirePackageId(String packageId) {
        if (packageId == null || packageId.isBlank()) {
            throw new ServiceException("专家包标识不能为空", 400);
        }
        String id = packageId.trim();
        if (!id.matches("[a-z0-9][a-z0-9._-]{0,63}") || id.contains("..")) {
            throw new ServiceException("专家包标识只能是小写英文/数字/点/下划线/中划线（≤64 位）", 400);
        }
    }

    private static ClassLoader defaultClassLoader() {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        return cl == null ? ExpertPackageContentService.class.getClassLoader() : cl;
    }

    /** 测试辅助：列出已缓存的内置包 key（不参与业务）。 */
    List<String> cachedBuiltinIdsForTest() {
        return new ArrayList<>(builtinCache.keySet());
    }
}
