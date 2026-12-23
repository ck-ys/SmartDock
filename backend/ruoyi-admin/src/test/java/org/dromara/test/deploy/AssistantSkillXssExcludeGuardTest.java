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
 * 技能保存端点 XSS 排除守卫（2026-12-23 活体回修）：16 个通用内置技能的正文含
 * {@code <topic>} / {@code <HARD-GATE>} 这类尖括号文本；XssHttpServletRequestWrapper 会把 JSON 里的标签
 * 全部洗掉，导致 R13「内置通用技能正文只读」比对必然不等——只调最低角色或停用也会被拒。
 * /assistant/skill/save 必须绕过 XSS 清洗（管理员权限端点，正文是提示词纯文本）。
 */
@Tag("local")
@SuppressWarnings("unchecked")
class AssistantSkillXssExcludeGuardTest {

    private static final String SAVE_PATH = "/assistant/skill/save";
    private static final String BODY_JSON = "{\"skillId\":\"brainstorming\",\"body\":\"<HARD-GATE>先想清楚</HARD-GATE>\"}";

    @Test
    void applicationYml_开启Xss且排除技能保存端点() throws Exception {
        Map<String, Object> xss = xssConfig();
        assertThat(xss).as("application.yml 缺 xss 配置块").isNotNull();
        assertThat(xss.get("enabled")).isEqualTo(true);
        List<String> excludes = (List<String>) xss.get("excludeUrls");
        assertThat(excludes).contains(SAVE_PATH);
    }

    @Test
    void xssFilter_技能保存端点原样放行_普通POST仍清洗() throws Exception {
        List<String> excludes = readExcludes();
        XssFilter filter = new XssFilter();
        filter.excludes = new ArrayList<>(excludes);

        AtomicReference<ServletRequest> saveReq = new AtomicReference<>();
        AtomicReference<String> saveBody = new AtomicReference<>();
        runFilter(filter, SAVE_PATH, BODY_JSON, saveReq, saveBody);
        assertThat(saveReq.get())
            .as("技能保存端点必须绕过 XssHttpServletRequestWrapper，正文里的尖括号文本不能被洗掉")
            .isNotInstanceOf(XssHttpServletRequestWrapper.class);
        assertThat(saveBody.get()).isEqualTo(BODY_JSON);

        // 阳性对照：同一 filter、同一请求体，非排除端点必须仍被清洗
        AtomicReference<ServletRequest> normalReq = new AtomicReference<>();
        AtomicReference<String> normalBody = new AtomicReference<>();
        runFilter(filter, "/assistant/skill/list", BODY_JSON, normalReq, normalBody);
        assertThat(normalReq.get()).isInstanceOf(XssHttpServletRequestWrapper.class);
        assertThat(normalBody.get()).doesNotContain("<HARD-GATE>");
    }

    private static List<String> readExcludes() throws Exception {
        Map<String, Object> xss = xssConfig();
        return (List<String>) xss.get("excludeUrls");
    }

    /** 只截取 application.yml 的 xss 顶层块解析：整份文件是多文档 YAML 且含 Maven @占位符@。 */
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
