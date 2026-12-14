package com.smartdock.shared.security.web;

import com.smartdock.assistant.controller.AssistantMcpController;
import com.smartdock.assistant.controller.AssistantModelSettingController;
import com.smartdock.assistant.controller.AssistantStatusController;
import com.smartdock.assistant.controller.AssistantToolGateController;
import com.smartdock.controller.AiConfigController;
import com.smartdock.shared.deployment.domain.OwnerOnly;
import org.dromara.system.controller.system.SysConfigController;
import org.dromara.system.controller.system.SysMenuController;
import org.dromara.system.controller.system.SysRoleController;
import org.dromara.system.controller.system.SysTenantController;
import org.dromara.system.controller.system.SysUserController;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * owner 专属接口的覆盖守卫（B5 §5）：清单里的 Controller，每个非 GET 接口都必须带 {@code @OwnerOnly}，
 * 例外逐条写进允许列表并注明原因；任何 {@code @OwnerOnly} 都不许落在 GET 接口上。
 *
 * <p>清单（按工单 §5 点名）：{@link AiConfigController}、{@link AssistantMcpController}、
 * {@link AssistantToolGateController}、{@link AssistantStatusController}、{@link SysUserController}。
 * 端点从映射注解枚举（{@code RequestMapping} 及其派生注解），不在测试里手写方法名清单——新加接口自动在册。</p>
 *
 * <p>另有一条源码扫描：清单外的生产类不许出现 {@code @OwnerOnly}，防止注解被顺手贴到范围外的接口上。</p>
 *
 * <p>阳性对照：{@link #verdict(boolean, boolean, String, Map)} 是纯函数，把清单里某个写方法名临时塞进
 * 允许列表，判定从「漏打」翻成「例外」；不碰生产代码。</p>
 *
 * @author smartdock
 */
@Tag("local")
class OwnerOnlyCoverageTest {

    /** 清单：工单 §5 点名的五组 Controller + 助手模型设置（同属租户配置写，主审 2026-12-14 纳入）。 */
    private static final List<Class<?>> COVERED_CONTROLLERS = List.of(
        AiConfigController.class,
        AssistantMcpController.class,
        AssistantToolGateController.class,
        AssistantStatusController.class,
        AssistantModelSettingController.class,
        SysRoleController.class,
        SysConfigController.class,
        SysMenuController.class,
        SysTenantController.class,
        SysUserController.class);

    /**
     * 允许不带 {@code @OwnerOnly} 的非 GET 接口：只读探测 / 下载 / 工单未点名的写操作。
     * 键 = 类全名#方法名；值 = 原因。死条目同样会让测试变红。
     */
    private static final Map<String, String> ALLOWED_WITHOUT_OWNER_ONLY = Map.ofEntries(
        Map.entry(key(AiConfigController.class, "detectPrice"),
            "只读探测：抓官方文档识别计费参数，不落库"),
        Map.entry(key(AiConfigController.class, "test"),
            "连通性测试：实际调一次模型，不改配置"),
        Map.entry(key(AiConfigController.class, "probeModels"),
            "未保存参数的模型探测，不落库"),
        Map.entry(key(AiConfigController.class, "probeBalance"),
            "未保存参数的余额探测，不落库"),
        Map.entry(key(AiConfigController.class, "probeSpeed"),
            "未保存参数的速度探测，不落库"),
        Map.entry(key(AiConfigController.class, "probeSavedModels"),
            "已存配置的模型探测，不改配置"),
        Map.entry(key(AiConfigController.class, "probeSavedBalance"),
            "已存配置的余额探测，不改配置"),
        Map.entry(key(AiConfigController.class, "probeSavedSpeed"),
            "已存配置的速度探测，不改配置"),
        Map.entry(key(AiConfigController.class, "balances"),
            "批量查余额（只读），不落库"),
        Map.entry(key(AiConfigController.class, "healthCheck"),
            "批量健康检查（只读），不改配置"),
        Map.entry(key(AiConfigController.class, "refreshKeyBalance"),
            "刷新单把钥匙的余额快照；权限串是 query，不属于配置写入"),
        Map.entry(key(AiConfigController.class, "refreshAllKeyBalances"),
            "批量刷新余额快照；权限串是 query，不属于配置写入"),
        Map.entry(key(AssistantStatusController.class, "websearchTest"),
            "联网搜索连通测试（只读，不落库）"),
        Map.entry(key(SysUserController.class, "export"),
            "导出用户列表（只读下载，POST 只是下载表单的形状）"),
        Map.entry(key(SysUserController.class, "importTemplate"),
            "下载导入模板（只读）"),
        Map.entry(key(SysRoleController.class, "export"),
            "导出角色列表（只读下载，POST 只是下载表单的形状）"),
        Map.entry(key(SysConfigController.class, "export"),
            "导出参数列表（只读下载，POST 只是下载表单的形状）"),
        Map.entry(key(SysTenantController.class, "export"),
            "导出租户列表（只读下载，POST 只是下载表单的形状）"));

    @Test
    void 清单里的Controller_每个非GET接口都带OwnerOnly_例外逐条登记() {
        List<String> problems = new ArrayList<>();
        Set<String> actualExceptions = new TreeSet<>();
        for (Class<?> type : COVERED_CONTROLLERS) {
            for (Method method : mappedMethods(type)) {
                String key = key(type, method.getName());
                Verdict verdict = verdict(hasOwnerOnly(type, method), isGetOnly(method), key,
                    ALLOWED_WITHOUT_OWNER_ONLY);
                switch (verdict) {
                    case MISSING -> problems.add(key + " 是写接口（非 GET）却没打 @OwnerOnly，也不在允许列表里");
                    case EXEMPTED -> actualExceptions.add(key);
                    default -> {
                        // OK
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), "这些写接口没登记：\n  " + String.join("\n  ", problems));
        assertEquals(new TreeSet<>(ALLOWED_WITHOUT_OWNER_ONLY.keySet()), actualExceptions,
            "允许列表与实际例外不一致：多出来的键是死条目（删掉），少掉的键是漏登记");
        ALLOWED_WITHOUT_OWNER_ONLY.forEach((key, reason) ->
            assertFalse(reason == null || reason.isBlank(), "允许列表条目没写原因：" + key));
    }

    @Test
    void 任何OwnerOnly都不在GET接口上() {
        List<String> problems = new ArrayList<>();
        for (Class<?> type : COVERED_CONTROLLERS) {
            for (Method method : mappedMethods(type)) {
                if (hasOwnerOnly(type, method) && isGetOnly(method)) {
                    problems.add(key(type, method.getName()) + " 是 GET 接口却打了 @OwnerOnly");
                }
            }
        }
        assertTrue(problems.isEmpty(), "GET 接口不许打 @OwnerOnly（只打写操作）：\n  " + String.join("\n  ", problems));
    }

    @Test
    void 清单外的生产源码里不许出现OwnerOnly() throws IOException {
        Set<String> allowedSimpleNames = COVERED_CONTROLLERS.stream()
            .map(Class::getSimpleName)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        List<String> stray = new ArrayList<>();
        for (Path file : productionSources()) {
            String source = stripComments(Files.readString(file, StandardCharsets.UTF_8));
            if (!source.contains("@OwnerOnly")) {
                continue;
            }
            String simpleName = file.getFileName().toString().replace(".java", "");
            if (!allowedSimpleNames.contains(simpleName)) {
                stray.add(simpleName + "（" + file + "）");
            }
        }
        assertTrue(stray.isEmpty(),
            "清单外的生产类出现 @OwnerOnly，要么挪进清单并接受覆盖断言，要么去掉注解：\n  " + String.join("\n  ", stray));
    }

    @Test
    void 阳性对照_写方法临时加入允许列表时判定翻转() {
        String writeMethod = key(SysUserController.class, "add");
        assertEquals(Verdict.MISSING, verdict(false, false, writeMethod, Map.of()),
            "没打注解、不在允许列表 = 漏登记");
        assertEquals(Verdict.EXEMPTED, verdict(false, false, writeMethod, Map.of(writeMethod, "临时")),
            "同一输入塞进允许列表 = 判定翻成例外");
        assertEquals(Verdict.OK, verdict(true, false, writeMethod, Map.of()),
            "打了注解就是合格，不需要允许列表");
        assertEquals(Verdict.GET_ANNOTATED, verdict(true, true, writeMethod, Map.of()),
            "GET 上打注解 = 违规，允许列表也救不了");
    }

    // ---------------------------------------------------------------- 判定（纯函数）

    enum Verdict {
        /** 合格：写接口已打注解，或 GET 接口没打注解 */
        OK,
        /** 写接口没打注解，但在允许列表里 */
        EXEMPTED,
        /** 写接口没打注解、也不在允许列表里 */
        MISSING,
        /** GET 接口却打了 @OwnerOnly */
        GET_ANNOTATED
    }

    static Verdict verdict(boolean hasOwnerOnly, boolean getOnly, String key, Map<String, String> allowed) {
        if (getOnly) {
            return hasOwnerOnly ? Verdict.GET_ANNOTATED : Verdict.OK;
        }
        if (hasOwnerOnly) {
            return Verdict.OK;
        }
        return allowed.containsKey(key) ? Verdict.EXEMPTED : Verdict.MISSING;
    }

    private static String key(Class<?> type, String methodName) {
        return type.getName() + "#" + methodName;
    }

    private static List<Method> mappedMethods(Class<?> type) {
        return Arrays.stream(type.getDeclaredMethods())
            .filter(m -> AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class) != null)
            .sorted((a, b) -> a.getName().compareTo(b.getName()))
            .toList();
    }

    private static boolean hasOwnerOnly(Class<?> type, Method method) {
        return AnnotatedElementUtils.findMergedAnnotation(method, OwnerOnly.class) != null
            || AnnotatedElementUtils.findMergedAnnotation(type, OwnerOnly.class) != null;
    }

    private static boolean isGetOnly(Method method) {
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        RequestMethod[] methods = mapping == null ? new RequestMethod[0] : mapping.method();
        return methods.length > 0 && Arrays.stream(methods).allMatch(m -> m == RequestMethod.GET);
    }

    // ---------------------------------------------------------------- 源码扫描

    private static List<Path> productionSources() throws IOException {
        Path backend = backendRoot();
        List<Path> roots = new ArrayList<>();
        roots.add(backend.resolve("ruoyi-admin"));
        collectModuleRoots(backend.resolve("ruoyi-modules"), roots);
        collectModuleRoots(backend.resolve("ruoyi-common"), roots);
        List<Path> out = new ArrayList<>();
        for (Path root : roots) {
            Path sources = root.resolve("src/main/java");
            if (!Files.isDirectory(sources)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(sources)) {
                walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .forEach(out::add);
            }
        }
        return out;
    }

    private static void collectModuleRoots(Path aggregator, List<Path> roots) throws IOException {
        if (!Files.isDirectory(aggregator)) {
            return;
        }
        try (Stream<Path> children = Files.list(aggregator)) {
            children.filter(Files::isDirectory)
                .filter(dir -> Files.isRegularFile(dir.resolve("pom.xml")))
                .forEach(roots::add);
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
        throw new IllegalStateException("找不到 backend 根目录（从 " + Paths.get("").toAbsolutePath()
            + " 向上没看到 ruoyi-modules/pom.xml）");
    }

    private static String stripComments(String text) {
        return text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)//.*$", " ");
    }
}
