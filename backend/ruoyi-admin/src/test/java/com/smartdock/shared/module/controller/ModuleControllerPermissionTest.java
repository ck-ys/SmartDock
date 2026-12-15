package com.smartdock.shared.module.controller;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模块开关接口的权限注解：三个会改状态的接口都必须挂 {@code smartdock:module:edit}，目录接口只要登录。
 *
 * <p>服务端还有第二道（owner / 平台管理员判定，见 DeploymentServiceTest）；这一道是权限点，
 * 丢了它普通角色也能打到开关服务。运行期由活体验证（普通用户访问回 403）再验一遍。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleControllerPermissionTest {

    private static final Pattern ENDPOINT = Pattern.compile(
        "@(Get|Put|Post|Delete)Mapping\\(\"([^\"]*)\"\\)([^{]*?)\\{", Pattern.DOTALL);

    @Test
    void 三个写接口都挂权限点_目录接口只要登录() throws IOException {
        String source = withoutComments(controller());
        List<String> problems = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        Matcher m = ENDPOINT.matcher(source);
        int previousEnd = 0;
        while (m.find()) {
            String method = m.group(1);
            String path = m.group(2);
            // 注解写在路由注解上面，所以要看「上一个方法结束到这个方法开头」的一整段
            String between = source.substring(previousEnd, m.end());
            previousEnd = m.end();
            seen.add(method + " " + path);
            boolean write = !method.equals("Get");
            if (write && !between.contains("@SaCheckPermission(\"smartdock:module:edit\")")) {
                problems.add(method + " " + path + " 改状态，却没挂 smartdock:module:edit");
            }
            if (write && !between.contains("@RepeatSubmit")) {
                problems.add(method + " " + path + " 改状态，却没挂 @RepeatSubmit（防连点）");
            }
            if (!write && !between.contains("@SaCheckLogin")) {
                problems.add(method + " " + path + " 没挂 @SaCheckLogin");
            }
        }
        assertEquals(List.of("Get /list", "Put /switch", "Post /preset", "Post /restore-last"), seen,
            "接口清单变了要同步改这里");
        assertTrue(problems.isEmpty(), String.join("\n", problems));
    }

    private static String controller() throws IOException {
        Path file = repoRoot().resolve(
            "backend/ruoyi-modules/ruoyi-system/src/main/java/com/smartdock/shared/module/controller/ModuleController.java");
        assertTrue(Files.isRegularFile(file), "找不到 " + file);
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    private static String withoutComments(String text) {
        return text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)//.*$", " ");
    }

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath() + " 向上没看到 backend/script/sql/baseline）");
    }
}
