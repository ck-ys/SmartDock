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
 * 计费接线守卫（计划 §7.7 / §9.1-11）：子体模型装饰器必须挂个人额度 + 计费闸；
 * 派活路径（dispatch）不得调用 tryTurn 额外扣轮次。
 */
@Tag("local")
class SubagentBillingWiringTest {

    private static Path mainRoot() {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return p.resolve("ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant");
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }

    private static String read(String relative) throws IOException {
        return Files.readString(mainRoot().resolve(relative), StandardCharsets.UTF_8);
    }

    @Test
    void 子体工厂计费装饰器带个人额度与计费闸() throws IOException {
        String src = read("engine/subagent/SubagentChildFactory.java");
        assertThat(src).contains(".quotaService(quotaService)");
        assertThat(src).contains(".billingResolver(billingResolver)");
        assertThat(src).contains("BillingModelDecorator");
    }

    @Test
    void 派活路径不调用tryTurn() throws IOException {
        String runner = read("engine/subagent/SubagentRunnerService.java");
        assertThat(Pattern.compile("tryTurn\\s*\\(").matcher(runner).find())
            .as("SubagentRunnerService.dispatch 不得调用 tryTurn（团队/子体不额外扣轮次）")
            .isFalse();
        String childFactory = read("engine/subagent/SubagentChildFactory.java");
        assertThat(Pattern.compile("tryTurn\\s*\\(").matcher(childFactory).find())
            .as("SubagentChildFactory 不得调用 tryTurn")
            .isFalse();
    }
}
