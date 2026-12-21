package org.dromara.test.deploy;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D14 部署编码守卫：容器运行环境与裸机启动入口必须同时具备 UTF-8 文件系统编码（JVM 参数
 * {@code -Dfile.encoding=UTF-8}、{@code -Dsun.jnu.encoding=UTF-8}）与 C.UTF-8 locale
 * （Dockerfile ENV、compose backend.environment、POSIX 启动脚本/文档的 LANG / LC_ALL）。
 * 缺任一项，Unix 容器里含中文文件名的 {@code Path.resolve} 会抛 InvalidPathException（500 白页）。
 * 守卫探针证明检测逻辑对缺项非空（防止测试静默失效）。
 */
@Tag("local")
class DeployEncodingGuardTest {

    @Test
    void Dockerfile带UTF8编码JVM参数与C_UTF8_locale() throws IOException {
        List<String> problems = encodingProblems(dockerfile(), compose());
        assertTrue(problems.isEmpty(), "部署编码配置缺项：\n  " + String.join("\n  ", problems));
    }

    @Test
    void 守卫探针_去掉任一编码项都能报出来() throws IOException {
        String dockerfile = dockerfile();
        String compose = compose();
        List<String> brokenDockerfiles = List.of(
            dockerfile.replace("-Dfile.encoding=UTF-8", ""),
            dockerfile.replace("-Dsun.jnu.encoding=UTF-8", ""),
            dockerfile.replace("LANG=C.UTF-8", "LANG=POSIX"),
            dockerfile.replace("LC_ALL=C.UTF-8", "LC_ALL=POSIX"),
            dockerfile.replace("ENTRYPOINT [", "# ENTRYPOINT ["));
        for (String broken : brokenDockerfiles) {
            assertTrue(!encodingProblems(broken, compose).isEmpty(),
                "守卫漏掉了 Dockerfile 缺项（检测逻辑是空的）：\n" + broken);
        }
        List<String> brokenCompose = List.of(
            compose.replace("      LANG: C.UTF-8", "      LANG: POSIX"),
            compose.replace("      LC_ALL: C.UTF-8", "      LC_ALL: POSIX"),
            compose.replace("-Dfile.encoding=UTF-8", ""),
            compose.replace("-Dsun.jnu.encoding=UTF-8", ""),
            compose.replace("  backend:\n", "  backend-renamed:\n"));
        for (String broken : brokenCompose) {
            assertTrue(!encodingProblems(dockerfile, broken).isEmpty(),
                "守卫漏掉了 compose 缺项（检测逻辑是空的）：\n" + broken);
        }
    }

    @Test
    void 裸机启动脚本与文档也带UTF8编码配置() throws IOException {
        List<String> problems = bareMetalProblems();
        assertTrue(problems.isEmpty(), "裸机启动入口编码配置缺项：\n  " + String.join("\n  ", problems));
    }

    @Test
    void 裸机守卫探针_去掉任一编码项都能报出来() throws IOException {
        String startSh = read("backend/script/bin/start-backend.sh");
        String startPs1 = read("backend/script/bin/start-backend.ps1");
        String rySh = read("backend/script/bin/ry.sh");
        String ryBat = read("backend/script/bin/ry.bat");
        String deployDoc = read("docs/deploy.md");
        String manualHtml = read("docs/backend-dev-manual.html");

        List<String> brokenStartSh = List.of(
            startSh.replace("-Dfile.encoding=UTF-8", ""),
            startSh.replace("-Dsun.jnu.encoding=UTF-8", ""),
            startSh.replace("LANG=C.UTF-8", "LANG=POSIX"),
            startSh.replace("LC_ALL=C.UTF-8", "LC_ALL=POSIX"));
        for (String broken : brokenStartSh) {
            assertTrue(!bareMetalProblems(broken, startPs1, rySh, ryBat, deployDoc, manualHtml).isEmpty(),
                "守卫漏掉了 start-backend.sh 缺项：\n" + broken);
        }
        List<String> brokenRySh = List.of(
            rySh.replace("-Dfile.encoding=UTF-8", ""),
            rySh.replace("-Dsun.jnu.encoding=UTF-8", ""),
            rySh.replace("LANG=C.UTF-8", "LANG=POSIX"),
            rySh.replace("LC_ALL=C.UTF-8", "LC_ALL=POSIX"));
        for (String broken : brokenRySh) {
            assertTrue(!bareMetalProblems(startSh, startPs1, broken, ryBat, deployDoc, manualHtml).isEmpty(),
                "守卫漏掉了 ry.sh 缺项：\n" + broken);
        }
        for (String broken : List.of(
            startPs1.replace("-Dfile.encoding=UTF-8", ""),
            startPs1.replace("-Dsun.jnu.encoding=UTF-8", ""))) {
            assertTrue(!bareMetalProblems(startSh, broken, rySh, ryBat, deployDoc, manualHtml).isEmpty(),
                "守卫漏掉了 start-backend.ps1 缺项：\n" + broken);
        }
        for (String broken : List.of(
            ryBat.replace("-Dfile.encoding=UTF-8", ""),
            ryBat.replace("-Dsun.jnu.encoding=UTF-8", ""))) {
            assertTrue(!bareMetalProblems(startSh, startPs1, rySh, broken, deployDoc, manualHtml).isEmpty(),
                "守卫漏掉了 ry.bat 缺项：\n" + broken);
        }
        for (String broken : List.of(
            deployDoc.replace("-Dfile.encoding=UTF-8", ""),
            deployDoc.replace("-Dsun.jnu.encoding=UTF-8", ""),
            deployDoc.replace("LANG=C.UTF-8", "LANG=POSIX"),
            deployDoc.replace("LC_ALL=C.UTF-8", "LC_ALL=POSIX"))) {
            assertTrue(!bareMetalProblems(startSh, startPs1, rySh, ryBat, broken, manualHtml).isEmpty(),
                "守卫漏掉了 docs/deploy.md 缺项：\n" + broken);
        }
        for (String broken : List.of(
            manualHtml.replace("-Dfile.encoding=UTF-8", ""),
            manualHtml.replace("-Dsun.jnu.encoding=UTF-8", ""))) {
            assertTrue(!bareMetalProblems(startSh, startPs1, rySh, ryBat, deployDoc, broken).isEmpty(),
                "守卫漏掉了 docs/backend-dev-manual.html 缺项：\n" + broken);
        }
        assertCommentedOutCommandsAreReported(startSh, startPs1, rySh, ryBat, deployDoc, manualHtml);
    }

    /**
     * 「把带参数的那行命令注释掉」的裸机探针（复核 P2-5）：注释里的参数不许顶数。
     * 每条先确认文本真的被改了，防止探针写错原文却静默通过。
     */
    private static void assertCommentedOutCommandsAreReported(String startSh, String startPs1, String rySh,
                                                              String ryBat, String deployDoc, String manualHtml) {
        String[][] cases = {
            {"start-backend.sh 启动命令被注释", startSh.replace("exec java", "# exec java"), null, null, null, null, null},
            {"ry.sh 的 JVM_OPTS 被注释", null, null, rySh.replace("JVM_OPTS=\"", "# JVM_OPTS=\""), null, null, null},
            {"start-backend.ps1 的参数行被注释", null, startPs1.replace("$javaArgs = @(", "# $javaArgs = @("), null, null, null, null},
            {"ry.bat 的 JVM_OPTS 被注释", null, null, null, ryBat.replace("set JVM_OPTS=", "rem set JVM_OPTS="), null, null},
            {"docs/deploy.md 裸机启动命令被注释", null, null, null, null,
                deployDoc.replace("LANG=C.UTF-8 LC_ALL=C.UTF-8 java -Duser.timezone",
                        "# LANG=C.UTF-8 LC_ALL=C.UTF-8 java -Duser.timezone")
                    .replace("-Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 \\",
                        "# -Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8 \\"), null},
            {"docs/backend-dev-manual.html 启动命令被整段注释", null, null, null, null, null,
                manualHtml.replace("<pre>LANG=C.UTF-8", "<!-- <pre>LANG=C.UTF-8")
                    .replace("-jar ruoyi-admin.jar</pre>", "-jar ruoyi-admin.jar</pre> -->")},
        };
        for (String[] c : cases) {
            String sh = c[1] == null ? startSh : c[1];
            String ps1 = c[2] == null ? startPs1 : c[2];
            String ry = c[3] == null ? rySh : c[3];
            String bat = c[4] == null ? ryBat : c[4];
            String doc = c[5] == null ? deployDoc : c[5];
            String manual = c[6] == null ? manualHtml : c[6];
            assertTrue(!sh.equals(startSh) || !ps1.equals(startPs1) || !ry.equals(rySh) || !bat.equals(ryBat)
                    || !doc.equals(deployDoc) || !manual.equals(manualHtml),
                "探针没改到原文（写错了匹配串）：" + c[0]);
            assertTrue(!bareMetalProblems(sh, ps1, ry, bat, doc, manual).isEmpty(),
                "命令被注释掉后守卫仍然放行（注释里的参数顶了数）：" + c[0]);
        }
    }

    /** 返回缺项清单；为空表示部署编码配置完整 */
    static List<String> encodingProblems(String dockerfile, String compose) {
        List<String> problems = new ArrayList<>();
        String dockerfileCode = stripCommentLines(dockerfile);
        if (!dockerfileCode.contains("-Dfile.encoding=UTF-8")) {
            problems.add("Dockerfile ENTRYPOINT 缺 -Dfile.encoding=UTF-8");
        }
        if (!dockerfileCode.contains("-Dsun.jnu.encoding=UTF-8")) {
            problems.add("Dockerfile ENTRYPOINT 缺 -Dsun.jnu.encoding=UTF-8");
        }
        if (!dockerfileCode.contains("LANG=C.UTF-8")) {
            problems.add("Dockerfile ENV 缺 LANG=C.UTF-8");
        }
        if (!dockerfileCode.contains("LC_ALL=C.UTF-8")) {
            problems.add("Dockerfile ENV 缺 LC_ALL=C.UTF-8");
        }
        List<String> backend = serviceBlock(compose, "backend");
        if (backend.isEmpty()) {
            problems.add("docker-compose.yml 找不到 backend 服务块");
            return problems;
        }
        boolean lang = backend.stream().anyMatch(l -> l.trim().equals("LANG: C.UTF-8"));
        boolean lcAll = backend.stream().anyMatch(l -> l.trim().equals("LC_ALL: C.UTF-8"));
        if (!lang) {
            problems.add("docker-compose.yml backend.environment 缺 LANG: C.UTF-8");
        }
        if (!lcAll) {
            problems.add("docker-compose.yml backend.environment 缺 LC_ALL: C.UTF-8");
        }
        boolean javaOpts = backend.stream().anyMatch(l -> l.trim().startsWith("JAVA_OPTS:")
            && l.contains("-Dfile.encoding=UTF-8") && l.contains("-Dsun.jnu.encoding=UTF-8"));
        if (!javaOpts) {
            problems.add("docker-compose.yml backend.environment 的 JAVA_OPTS 缺 UTF-8 编码参数");
        }
        return problems;
    }

    private static List<String> bareMetalProblems() throws IOException {
        return bareMetalProblems(
            read("backend/script/bin/start-backend.sh"),
            read("backend/script/bin/start-backend.ps1"),
            read("backend/script/bin/ry.sh"),
            read("backend/script/bin/ry.bat"),
            read("docs/deploy.md"),
            read("docs/backend-dev-manual.html"));
    }

    /**
     * 裸机入口编码缺项：POSIX 脚本/文档要同时查 JVM 参数与 LANG/LC_ALL，Windows 脚本查 JVM 参数。
     * 一律先按各自语法去掉注释再看（复核 P2-5）：命令被注释掉时，注释里的参数不许顶数；
     * 文档只认代码块里的命令，正文里提到参数不算数。
     */
    static List<String> bareMetalProblems(String startSh, String startPs1, String rySh, String ryBat,
                                          String deployDoc, String manualHtml) {
        List<String> problems = new ArrayList<>();
        posixProblems("start-backend.sh", stripCommentLines(startSh), problems);
        posixProblems("ry.sh", stripCommentLines(rySh), problems);
        jvmEncodingProblems("start-backend.ps1", stripCommentLines(startPs1), problems);
        jvmEncodingProblems("ry.bat", stripBatchCommentLines(ryBat), problems);
        int sectionStart = deployDoc.indexOf("## 6. 裸机部署");
        int sectionEnd = deployDoc.indexOf("## 7. 升级", sectionStart + 1);
        String bareMetalSection = sectionStart >= 0 && sectionEnd > sectionStart
            ? deployDoc.substring(sectionStart, sectionEnd) : "";
        if (bareMetalSection.isEmpty()) {
            problems.add("docs/deploy.md 找不到「## 6. 裸机部署」到「## 7. 升级」的章节");
        } else {
            posixProblems("docs/deploy.md 裸机部署节", stripCommentLines(fencedCode(bareMetalSection)), problems);
        }
        posixProblems("docs/backend-dev-manual.html 启动命令", stripHtmlComments(manualHtml), problems);
        return problems;
    }

    /** 只留 ``` 代码块里的行（围栏行本身不算）：Markdown 正文里提到参数不算「写了命令」 */
    private static String fencedCode(String markdown) {
        StringBuilder sb = new StringBuilder();
        boolean inFence = false;
        for (String line : markdown.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inFence = !inFence;
                continue;
            }
            if (inFence) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    /** 批处理注释：rem ... / REM ... / :: ... */
    private static String stripBatchCommentLines(String text) {
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.regionMatches(true, 0, "rem ", 0, 4) || trimmed.startsWith("::")) {
                continue;
            }
            sb.append(line).append('\n');
        }
        return sb.toString();
    }

    /** HTML 注释 &lt;!-- ... --&gt; 整段去掉（可跨行） */
    private static String stripHtmlComments(String html) {
        return html.replaceAll("(?s)<!--.*?-->", "");
    }

    private static void posixProblems(String label, String content, List<String> problems) {
        jvmEncodingProblems(label, content, problems);
        if (!content.contains("LANG=C.UTF-8")) {
            problems.add(label + " 缺 LANG=C.UTF-8");
        }
        if (!content.contains("LC_ALL=C.UTF-8")) {
            problems.add(label + " 缺 LC_ALL=C.UTF-8");
        }
    }

    private static void jvmEncodingProblems(String label, String content, List<String> problems) {
        if (!content.contains("-Dfile.encoding=UTF-8")) {
            problems.add(label + " 缺 -Dfile.encoding=UTF-8");
        }
        if (!content.contains("-Dsun.jnu.encoding=UTF-8")) {
            problems.add(label + " 缺 -Dsun.jnu.encoding=UTF-8");
        }
    }

    private static String stripCommentLines(String text) {
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            if (!line.trim().startsWith("#")) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private static String read(String relativePath) throws IOException {
        return Files.readString(repoRoot().resolve(relativePath), StandardCharsets.UTF_8)
            .replace("\r\n", "\n");
    }

    private static String dockerfile() throws IOException {
        return Files.readString(repoRoot().resolve("deploy/backend/Dockerfile"), StandardCharsets.UTF_8)
            .replace("\r\n", "\n");
    }

    private static String compose() throws IOException {
        return Files.readString(repoRoot().resolve("deploy/docker-compose.yml"), StandardCharsets.UTF_8)
            .replace("\r\n", "\n");
    }

    private static List<String> serviceBlock(String yaml, String service) {
        List<String> lines = List.of(yaml.split("\n", -1));
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).matches("^  " + Pattern.quote(service) + ":\\s*$")) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            return List.of();
        }
        int end = lines.size();
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.matches("^  [A-Za-z0-9_.-]+:\\s*$") || line.matches("^[A-Za-z0-9_.-]+:\\s*$")) {
                end = i;
                break;
            }
        }
        return lines.subList(start + 1, end);
    }

    private static Path repoRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/script/sql/baseline"))
                && Files.isDirectory(p.resolve("deploy/sql/initdb"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓根（从 " + Paths.get("").toAbsolutePath() + " 向上没看到部署目录）");
    }
}
