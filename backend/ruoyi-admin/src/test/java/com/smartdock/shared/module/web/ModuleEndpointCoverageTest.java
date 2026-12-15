package com.smartdock.shared.module.web;

import com.smartdock.shared.module.domain.ModuleRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 源码层的归属覆盖：层优先的老包（{@code com.smartdock.controller}）里每个 Controller 都必须标明属于哪个模块；
 * 全仓写下的归属值必须在值域内。
 *
 * <p>运行期 {@link ModuleEndpointRegistry} 启动时会再查一遍并拒绝启动；这里是不起 Spring 的那一遍，
 * 写错了在 {@code local} 组就红，不用等起服务。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleEndpointCoverageTest {

    private static final String EXPLICIT_PACKAGE_DIR = "/com/smartdock/controller/";
    private static final Pattern CLASS_DECLARATION = Pattern.compile("\\b(?:class|record|interface|enum)\\s+(\\w+)");
    private static final Pattern ANNOTATION_VALUE = Pattern.compile("@ModuleEndpoint\\(\\s*\"([^\"]*)\"");

    @Test
    void 层优先老包里的每个Controller都必须标明归属() throws IOException {
        List<Path> controllers = mainSources(p -> p.toString().replace('\\', '/').contains(EXPLICIT_PACKAGE_DIR)
            && p.getFileName().toString().endsWith("Controller.java"));
        assertTrue(controllers.size() >= 13,
            "只扫到 " + controllers.size() + " 个 Controller，目录定位错了（计费 12 个 + 文件安全至少 1 个）");

        List<String> unannotated = new ArrayList<>();
        for (Path file : controllers) {
            if (!classHeader(file).contains("@ModuleEndpoint(\"")) {
                unannotated.add(location(file));
            }
        }
        assertTrue(unannotated.isEmpty(),
            "这些 Controller 在 com.smartdock.controller 包里，按包猜不出属于哪个模块，必须在类上标 @ModuleEndpoint：\n  "
                + String.join("\n  ", unannotated));
    }

    @Test
    void 全仓的归属标注值都必须在值域内() throws IOException {
        List<String> bad = new ArrayList<>();
        int annotated = 0;
        for (Path file : mainSources(p -> p.getFileName().toString().endsWith(".java"))) {
            Matcher m = ANNOTATION_VALUE.matcher(withoutComments(file));
            while (m.find()) {
                annotated++;
                if (!ModuleRegistry.isKnown(m.group(1))) {
                    bad.add(location(file) + " 标了「" + m.group(1) + "」");
                }
            }
        }
        assertTrue(annotated >= 20, "只找到 " + annotated + " 处 @ModuleEndpoint，扫描范围不对");
        assertTrue(bad.isEmpty(), "归属值只能是 core / profile / billing / risk / mission / file_security：\n  " + String.join("\n  ", bad));
    }

    @Test
    void 每个业务模块的接口都有一条归属路径_标注或包前缀() throws IOException {
        List<Path> sources = mainSources(p -> p.getFileName().toString().endsWith(".java"));
        TreeSet<String> annotated = new TreeSet<>();
        for (Path file : sources) {
            Matcher m = ANNOTATION_VALUE.matcher(withoutComments(file));
            while (m.find()) {
                annotated.add(m.group(1));
            }
        }
        assertTrue(annotated.contains("core"), "核心接口的标注没了");
        assertFalse(annotated.contains("nope"), "测试样本混进了生产代码");
        for (String key : ModuleRegistry.moduleKeys()) {
            boolean byAnnotation = annotated.contains(key);
            boolean byPackage = ModuleEndpointRegistry.PACKAGE_PREFIXES.containsValue(key)
                && sources.stream().anyMatch(p -> p.toString().replace('\\', '/').contains(
                    "/src/main/java/" + packagePrefixOf(key).replace('.', '/')));
            assertTrue(byAnnotation || byPackage,
                "「" + key + "」的接口既没有标归属、包前缀表里也没有它（或那个包根本不存在）——模块关了它的接口拦不住");
        }
    }

    private static String packagePrefixOf(String key) {
        return ModuleEndpointRegistry.PACKAGE_PREFIXES.entrySet().stream()
            .filter(e -> e.getValue().equals(key)).map(Map.Entry::getKey).findFirst().orElseThrow();
    }

    /** 类声明之前的文本（含注解），注释去掉 */
    private static String classHeader(Path file) throws IOException {
        String text = withoutComments(file);
        String simpleName = file.getFileName().toString().replace(".java", "");
        Matcher m = CLASS_DECLARATION.matcher(text);
        while (m.find()) {
            if (m.group(1).equals(simpleName)) {
                return text.substring(0, m.start());
            }
        }
        throw new IllegalStateException("没找到类声明：" + location(file));
    }

    private static String withoutComments(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        return text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)//.*$", " ");
    }

    private static String location(Path file) {
        String normalized = file.toString().replace('\\', '/');
        return normalized.substring(normalized.indexOf("src/main/java/") + "src/main/java/".length());
    }

    private static List<Path> mainSources(Predicate<Path> filter) throws IOException {
        List<Path> out = new ArrayList<>();
        List<Path> roots = new ArrayList<>();
        roots.add(backendRoot().resolve("ruoyi-admin"));
        collectModuleRoots(backendRoot().resolve("ruoyi-modules"), roots);
        collectModuleRoots(backendRoot().resolve("ruoyi-common"), roots);
        for (Path root : roots) {
            Path sources = root.resolve("src/main/java");
            if (!Files.isDirectory(sources)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(sources)) {
                walk.filter(Files::isRegularFile).filter(filter).forEach(out::add);
            }
        }
        return out;
    }

    /** 聚合目录（ruoyi-modules / ruoyi-common）下面每个带 pom.xml 的子目录是一个模块 */
    private static void collectModuleRoots(Path aggregator, List<Path> roots) throws IOException {
        if (!Files.isDirectory(aggregator)) {
            return;
        }
        try (Stream<Path> children = Files.list(aggregator)) {
            children.filter(Files::isDirectory).filter(dir -> Files.isRegularFile(dir.resolve("pom.xml"))).forEach(roots::add);
        }
    }

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录（从 " + Paths.get("").toAbsolutePath() + " 向上没看到 ruoyi-modules/pom.xml）");
    }
}
