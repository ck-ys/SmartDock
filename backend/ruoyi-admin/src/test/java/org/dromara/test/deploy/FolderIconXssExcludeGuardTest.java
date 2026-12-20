package org.dromara.test.deploy;

import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.dromara.common.web.filter.XssFilter;
import org.dromara.common.web.filter.XssHttpServletRequestWrapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 项目图标端点 XSS 排除守卫：/assistant/folder/icon 必须绕过 XssHttpServletRequestWrapper，
 * 让服务层白名单校验收到原始 HTML/SVG 并报 400；否则会被清洗成空串误当“恢复默认”静默覆盖图标。
 */
@Tag("local")
@SuppressWarnings("unchecked")
class FolderIconXssExcludeGuardTest {

    private static final String ICON_PATH = "/assistant/folder/icon";
    private static final String SVG_JSON = "{\"folderId\":123,\"icon\":\"<svg></svg>\"}";

    @Test
    void applicationYml_开启Xss且排除项目图标端点() throws Exception {
        Map<String, Object> xss = xssConfig();
        assertThat(xss).as("application.yml 缺 xss 配置块").isNotNull();
        assertThat(xss.get("enabled")).isEqualTo(true);
        List<String> excludes = (List<String>) xss.get("excludeUrls");
        assertThat(excludes).contains(ICON_PATH);
    }

    @Test
    void xssFilter_图标端点原样放行_普通POST仍清洗() throws Exception {
        List<String> excludes = readExcludes();
        XssFilter filter = new XssFilter();
        filter.excludes = new ArrayList<>(excludes);

        AtomicReference<ServletRequest> iconReq = new AtomicReference<>();
        AtomicReference<String> iconBody = new AtomicReference<>();
        runFilter(filter, ICON_PATH, SVG_JSON, iconReq, iconBody);
        assertThat(iconReq.get())
            .as("图标端点必须绕过 XssHttpServletRequestWrapper，让服务层收到原始 HTML/SVG 并报 400")
            .isNotInstanceOf(XssHttpServletRequestWrapper.class);
        assertThat(iconBody.get()).isEqualTo(SVG_JSON);

        // 阳性对照：同一 filter、同一请求体，非排除端点必须仍被清洗
        AtomicReference<ServletRequest> normalReq = new AtomicReference<>();
        AtomicReference<String> normalBody = new AtomicReference<>();
        runFilter(filter, "/assistant/folder/rename", SVG_JSON, normalReq, normalBody);
        assertThat(normalReq.get()).isInstanceOf(XssHttpServletRequestWrapper.class);
        assertThat(normalBody.get()).doesNotContain("<svg>");
    }

    private static List<String> readExcludes() throws Exception {
        Map<String, Object> xss = xssConfig();
        return (List<String>) xss.get("excludeUrls");
    }

    /**
     * 只截取 application.yml 的 xss 顶层块解析：整份文件是多文档 YAML 且含 Maven @占位符@，
     * SnakeYAML 直接 load 整份会解析失败。
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> xssConfig() throws Exception {
        List<String> lines = Files.readAllLines(applicationYml(), StandardCharsets.UTF_8);
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).trim().equals("xss:")) {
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
        return (Map<String, Object>) root.get("xss");
    }

    private static void runFilter(XssFilter filter, String path, String body,
                                  AtomicReference<ServletRequest> seenReq,
                                  AtomicReference<String> seenBody) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", path);
        req.setServletPath(path);
        req.setContentType(MediaType.APPLICATION_JSON_VALUE);
        req.setContent(body.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse resp = new MockHttpServletResponse();
        filter.doFilter(req, resp, (request, response) -> {
            seenReq.set(request);
            seenBody.set(new String(
                ((HttpServletRequest) request).getInputStream().readAllBytes(),
                StandardCharsets.UTF_8));
        });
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
