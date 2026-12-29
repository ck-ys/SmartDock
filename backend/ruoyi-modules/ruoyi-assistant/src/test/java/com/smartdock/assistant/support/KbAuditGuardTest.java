package com.smartdock.assistant.support;

import com.smartdock.assistant.domain.model.KbCallLog;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 外接知识库（二期之二 WP5）日志 / 账本隐私守卫。
 *
 * <p>钉两件事：① KB 生产代码的日志语句不得打印 query 原文与任何凭据变量；
 * ② 调用账本实体只存 query 的 SHA-256 哈希与截断后的问题文本（≤200 字符，Q4-1），
 * 不存回答 / 片段 / 凭据。</p>
 */
@Tag("local")
class KbAuditGuardTest {

    static final Pattern LOG_CALL = Pattern.compile(
        "(?s)\\blog\\.(?:trace|debug|info|warn|error)\\((.*?)\\);");
    static final Pattern SENSITIVE_LOG_ARG = Pattern.compile(
        "(?i)\\b(?:query\\w*|getquery\\w*|plainkey|apikey|credentialciphertext|credential|secret|password|token)\\b");

    private static Path backendRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }

    private static List<Path> kbProductionFiles() throws Exception {
        Path base = backendRoot().resolve("ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant");
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(base)) {
            stream.filter(Files::isRegularFile).filter(p -> {
                String name = p.getFileName().toString();
                String rel = base.relativize(p).toString().replace('\\', '/');
                return rel.contains("/kb/") || name.startsWith("Kb") || name.startsWith("AssistantKb")
                    || name.startsWith("KnowledgeSearch") || name.startsWith("AssistantKnowledge")
                    || name.startsWith("WeKnora");
            }).forEach(files::add);
        }
        return files;
    }

    @Test
    void 日志语句不打印query原文与凭据变量() throws Exception {
        List<Path> files = kbProductionFiles();
        assertThat(files).as("阳性计数：必须扫到 KB 生产文件").hasSizeGreaterThanOrEqualTo(25);
        int logCount = 0;
        for (Path file : files) {
            String src = Files.readString(file, StandardCharsets.UTF_8);
            Matcher m = LOG_CALL.matcher(src);
            while (m.find()) {
                logCount++;
                String call = m.group(1);
                String label = file.getFileName() + " → log(" + call.replaceAll("\\s+", " ").trim() + ")";
                assertThat(SENSITIVE_LOG_ARG.matcher(call).find())
                    .as("日志不得输出 query 原文或凭据变量: " + label).isFalse();
            }
            assertThat(src).as("%s 不得用 printStackTrace 泄露堆栈细节", file.getFileName())
                .doesNotContain("printStackTrace");
        }
        assertThat(logCount).as("阳性计数：必须真的扫到日志语句（防正则失效）").isGreaterThanOrEqualTo(8);
    }

    @Test
    void 调用账本只存queryHash与截断queryText_不含原文片段凭据字段() {
        List<String> fields = new ArrayList<>();
        for (Field f : KbCallLog.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            fields.add(f.getName());
        }
        assertThat(fields).as("调用账本必须有 queryHash 字段").contains("queryHash");
        assertThat(fields).as("调用账本必须存截断后的问题文本 queryText（Q4-1）").contains("queryText");
        assertThat(fields).as("字段命名应与 kb_call_log 列一一对应").contains(
            "id", "tenantId", "connectionId", "expertId", "userId", "queryHash", "queryText",
            "hitCount", "durationMs", "status", "errorType", "createTime");
        for (String name : fields) {
            if ("queryHash".equals(name) || "queryText".equals(name)) {
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            assertThat(lower)
                .as("KbCallLog 不得存 query 原文 / 片段 / 凭据字段: " + name)
                .doesNotContain("query")
                .doesNotContain("snippet")
                .doesNotContain("content")
                .doesNotContain("secret")
                .doesNotContain("credential")
                .doesNotContain("cipher")
                .doesNotContain("apikey")
                .doesNotContain("password")
                .doesNotContain("token")
                .doesNotContain("url");
        }
    }

    @Test
    void 日志守卫正则命中queryText与getQueryText() {
        for (String sample : new String[] {
            "log.warn(\"q={}\", row.getQueryText());",
            "log.info(\"q={}\", queryText);"}) {
            Matcher m = LOG_CALL.matcher(sample);
            assertThat(m.find()).as("示例必须被日志正则捕获: " + sample).isTrue();
            assertThat(SENSITIVE_LOG_ARG.matcher(m.group(1)).find())
                .as("敏感日志守卫必须命中 queryText: " + sample).isTrue();
        }
    }
}
