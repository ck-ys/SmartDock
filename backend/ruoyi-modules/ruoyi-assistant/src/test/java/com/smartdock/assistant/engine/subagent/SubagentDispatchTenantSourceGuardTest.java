package com.smartdock.assistant.engine.subagent;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 子智能体派活快照租户源守卫（2026-12-19 收口）：{@code AssistantAgentFactory} 建
 * {@link SubagentDispatchContext} 时，第一参（运行行归属租户）必须与 parentThreadId 所在租户同源，
 * 即动态优先的 {@code fileTenantId}（超管切租户后父会话落在被切到的租户）；不能再用登录快照
 * {@code user.getTenantId()}，否则运行行落到登录租户、控制器按动态租户查不到。
 */
@Tag("local")
class SubagentDispatchTenantSourceGuardTest {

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

    @Test
    void 派活上下文租户必须取动态优先的fileTenantId() throws IOException {
        String src = Files.readString(backendRoot().resolve(
            "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java"),
            StandardCharsets.UTF_8);
        Pattern good = Pattern.compile("new SubagentDispatchContext\\(\\s*fileTenantId,\\s*user\\.getUserId\\(\\),\\s*fileTenantId,");
        assertThat(good.matcher(src).find())
            .as("SubagentDispatchContext 第一参应为 fileTenantId（动态优先租户），不能用 user.getTenantId()")
            .isTrue();
        Pattern bad = Pattern.compile("new SubagentDispatchContext\\(\\s*user\\.getTenantId\\(\\),");
        assertThat(bad.matcher(src).find())
            .as("不能再用登录快照 user.getTenantId() 建派活上下文")
            .isFalse();
    }
}
