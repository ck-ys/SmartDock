package com.smartdock.assistant.service;

import com.smartdock.assistant.support.BuiltinSkillCatalog;
import com.smartdock.assistant.support.ExpertPackageScanner;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 专家包内置内容读取（二期之三 · WP2，Q3-1 / Q8-1）。
 *
 * <p>只读 classpath：推荐包来自 {@code expert-packs/<package-id>/}，通用技能来自
 * {@code skills/<id>/SKILL.md}。不写租户库、不自动安装、不执行包内脚本；测试可用自定义
 * {@link ClassLoader} 注入夹具，无需依赖 WP3 资源文件。</p>
 */
@Service
public class ExpertPackageContentService {

    public static final String DEFAULT_PACKS_ROOT = "expert-packs";

    public record RecommendedMeta(
        String packageId,
        String name,
        String description,
        String version,
        String license,
        int expertCount,
        int skillCount,
        boolean cautious
    ) {
    }

    private static final List<RecommendedMeta> RECOMMENDED = List.of(
        new RecommendedMeta("software-engineering", "软件工程",
            "开源软件工程专家与技能包（代码审查、测试、可访问性、安全、性能）",
            "1.0.0", "MIT", 5, 12, false),
        new RecommendedMeta("product-requirements", "产品与需求",
            "产品需求梳理、用户故事与验收标准专家包",
            "1.0.0", "Apache-2.0", 3, 12, false),
        new RecommendedMeta("marketing-content", "市场与内容",
            "市场内容策划与文案协作专家包",
            "1.0.0", "Apache-2.0", 3, 12, false),
        new RecommendedMeta("thinking-decision", "思路与决策",
            "结构化思考与决策分析专家包",
            "1.0.0", "Apache-2.0", 3, 10, false),
        new RecommendedMeta("academic-paper", "学术与论文",
            "学术论文写作与研究辅助专家包",
            "1.0.0", "Apache-2.0", 3, 8, false),
        new RecommendedMeta("research-insight", "研究与调研",
            "用户研究与调研洞察专家包",
            "1.0.0", "Apache-2.0", 3, 8, false),
        new RecommendedMeta("health-medical", "健康与医疗",
            "审慎版健康科普与就医准备专家包（不替代医生）",
            "1.0.0", "Apache-2.0", 3, 8, true),
        new RecommendedMeta("social-casework", "社工与个案",
            "审慎版社工个案梳理与资源链接专家包（不替代持证社工）",
            "1.0.0", "Apache-2.0", 3, 5, true)
    );

    private final ClassLoader classLoader;
    private final String packsRoot;
    private final PathMatchingResourcePatternResolver resolver;
    private final Map<String, Optional<ExpertPackageScanner.Outcome>> builtinCache =
        new ConcurrentHashMap<>();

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

    public List<RecommendedMeta> recommendedCatalog() {
        return RECOMMENDED;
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
