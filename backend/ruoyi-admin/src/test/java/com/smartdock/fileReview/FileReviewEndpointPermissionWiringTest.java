package com.smartdock.fileReview;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.controller.FileReviewController;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件审核接口的权限串接线守卫（平台转向 B4/F4，2026-12-14）。
 *
 * <p>待审收件箱前端按 {@code smartdock:fileReview:list} 显隐入口、按 {@code approve / reject}
 * 显示按钮，后端 Controller 上的注解是这些按钮真正的门卫。两处各写各的字符串时，单测、构建、
 * 页面渲染都不会报错——只有点到按钮才回 403（收件箱「最小可用」直接失效）。所以这里把
 * 接口 → 权限串的对应关系钉死：新增 / 改名 / 漏注解都会红。</p>
 *
 * <p>{@link org.dromara.test.arch.PermSegmentGuardTest} 只保证「三段式」这个形状；
 * 本类保证「哪个接口用哪个权限点」这个具体映射。</p>
 *
 * @author smartdock
 */
@Tag("local")
class FileReviewEndpointPermissionWiringTest {

    /** 审核接口 → 权限串。前端 v-hasPermi / 入口显隐用的就是这几串，别只改一边。 */
    private static final Map<String, String> EXPECTED = new LinkedHashMap<>();

    static {
        EXPECTED.put("list", "smartdock:fileReview:list");
        EXPECTED.put("pendingCount", "smartdock:fileReview:list");
        EXPECTED.put("guardStats", "smartdock:fileReview:list");
        EXPECTED.put("guardLogs", "smartdock:fileReview:list");
        EXPECTED.put("getInfo", "smartdock:fileReview:query");
        EXPECTED.put("approve", "smartdock:fileReview:approve");
        EXPECTED.put("reject", "smartdock:fileReview:reject");
        EXPECTED.put("getConfig", "smartdock:fileReview:config");
        EXPECTED.put("saveConfig", "smartdock:fileReview:config");
    }

    @Test
    void 控制器挂在_fileReview_路径下() {
        RequestMapping mapping = FileReviewController.class.getAnnotation(RequestMapping.class);
        assertNotNull(mapping, "FileReviewController 必须声明 @RequestMapping");
        assertArrayEquals(new String[]{"/fileReview"}, mapping.value(),
            "前端 api/smartdock/fileReview 的 BASE_URL 是 /fileReview，两边必须一致");
    }

    @Test
    void 每个审核接口的权限串与前端按钮约定一致() {
        Map<String, Method> endpoints = endpoints();
        assertEquals(EXPECTED.keySet(), endpoints.keySet(),
            "审核接口清单变了：新增 / 删除接口时必须同步更新本测试与前端按钮权限");

        for (Map.Entry<String, String> entry : EXPECTED.entrySet()) {
            Method method = endpoints.get(entry.getKey());
            SaCheckPermission permission = method.getAnnotation(SaCheckPermission.class);
            assertNotNull(permission, entry.getKey() + " 缺 @SaCheckPermission——接口会裸奔");
            assertEquals(entry.getValue(), String.join(",", permission.value()),
                entry.getKey() + " 的权限串与前端约定不一致");
            assertTrue(permission.value()[0].startsWith("smartdock:fileReview:"),
                entry.getKey() + " 的权限串必须以 smartdock:fileReview: 开头：" + permission.value()[0]);
        }
    }

    @Test
    void 不允许有没登记权限串的接口() {
        Map<String, Method> endpoints = endpoints();
        Set<String> unregistered = endpoints.keySet().stream()
            .filter(name -> !EXPECTED.containsKey(name))
            .collect(Collectors.toSet());
        assertTrue(unregistered.isEmpty(),
            "这些审核接口没有登记权限串预期（新增接口请同时更新前端按钮权限）：" + unregistered);
    }

    private static Map<String, Method> endpoints() {
        return Arrays.stream(FileReviewController.class.getDeclaredMethods())
            .filter(FileReviewEndpointPermissionWiringTest::isEndpoint)
            .collect(Collectors.toMap(Method::getName, method -> method,
                (a, b) -> {
                    throw new AssertionError("控制器里出现同名接口：" + a.getName());
                }, LinkedHashMap::new));
    }

    private static boolean isEndpoint(Method method) {
        return method.isAnnotationPresent(GetMapping.class)
            || method.isAnnotationPresent(PostMapping.class)
            || method.isAnnotationPresent(PutMapping.class)
            || method.isAnnotationPresent(DeleteMapping.class)
            || method.isAnnotationPresent(PatchMapping.class)
            || method.isAnnotationPresent(RequestMapping.class);
    }
}
