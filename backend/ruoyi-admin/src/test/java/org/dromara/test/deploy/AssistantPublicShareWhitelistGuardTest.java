package org.dromara.test.deploy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 公开分享匿名白名单守卫（Q8-S 回修 D-09，2026-12-27）：公开分享读取端点必须绕过 Sa-Token 登录拦截，
 * 否则匿名访问拿到 401；但分享管理端点（/assistant/share/**）必须仍要求登录，不能被前缀放宽误放行。
 * 读 application.yml 的 security.excludes 顶层块核对。
 */
@Tag("local")
@SuppressWarnings("unchecked")
class AssistantPublicShareWhitelistGuardTest {

    private static final String PUBLIC_PREFIX = "/assistant/public/share/**";
    private static final String MANAGE_PREFIX = "/assistant/share/**";

    @Test
    void applicationYml_securityExcludes包含公开分享前缀且不放宽管理端点() throws Exception {
        List<String> excludes = readSecurityExcludes();
        assertThat(excludes).as("匿名公开分享读取必须免登录").contains(PUBLIC_PREFIX);
        // 阳性对照：登录态管理端点不在白名单（写错成 /assistant/share/** 会把创建/撤销/删除暴露成匿名）
        assertThat(excludes).as("分享管理端点不能免登录").doesNotContain(MANAGE_PREFIX);
    }

    private static List<String> readSecurityExcludes() throws Exception {
        Map<String, Object> security = securityConfig();
        assertThat(security).as("application.yml 缺 security 配置块").isNotNull();
        List<String> excludes = (List<String>) security.get("excludes");
        assertThat(excludes).as("security.excludes 缺失").isNotNull();
        return excludes;
    }

    /** 只截取 application.yml 的 security 顶层块解析：整份文件是多文档 YAML 且含 Maven @占位符@。 */
    private static Map<String, Object> securityConfig() throws Exception {
        List<String> lines = Files.readAllLines(applicationYml(), StandardCharsets.UTF_8);
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).equals("security:")) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            return null;
        }
        StringBuilder block = new StringBuilder();
        for (int i = start; i < lines.size(); i++) {
            String line = lines.get(i);
            if (i > start) {
                if (line.startsWith("---")) {
                    break;
                }
                if (!line.isEmpty() && !line.startsWith(" ") && !line.startsWith("\t")
                    && !line.startsWith("#")) {
                    break;
                }
            }
            block.append(line).append('\n');
        }
        Map<String, Object> root = new Yaml().load(block.toString());
        return (Map<String, Object>) root.get("security");
    }

    private static Path applicationYml() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            Path candidate = p.resolve("backend/ruoyi-admin/src/main/resources/application.yml");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend/ruoyi-admin/src/main/resources/application.yml");
    }
}
