package com.smartdock.assistant.engine.core;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 系统先查接线守卫（Q1）：工厂必须用同一 KnowledgeSearchGuard 装配先查中间件，并注入信号仓；
 * 非 Spring 直构单测通过 setter 接 enricher 信号仓不得被删。
 */
@Tag("local")
class AssistantKnowledgePreSearchWiringTest {

    @Test
    void 工厂装配_注册系统先查中间件并共享守卫与信号仓() throws Exception {
        String src = sourceOf(
            "src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java");
        String compact = src.replaceAll("\\s+", "");

        assertThat(compact)
            .as("工厂必须注册系统先查中间件")
            .contains(".middleware(newAssistantKnowledgePreSearchMiddleware(");
        assertThat(compact)
            .as("工厂必须把专家快照、共享守卫、thread、租户与信号仓传给中间件，且只读运行不参与")
            .contains("kbSearchService,expertId,user.getUserId(),expertSnapshot,knowledgeSearchGuard,aguiThreadId,fileTenantId,knowledgePreSearchSignal,!readOnly)");
        assertThat(compact)
            .as("工厂必须注入系统先查信号仓")
            .contains("privatefinalAssistantKnowledgePreSearchSignalknowledgePreSearchSignal;");
        assertThat(compact)
            .as("先查中间件必须在 BLOCK 停止中间件之后注册（同 order 保证先查先于后续推理）")
            .contains(".middleware(newAssistantKnowledgeBlockMiddleware(knowledgeSearchGuard,aguiThreadId)).middleware(newAssistantKnowledgePreSearchMiddleware(");
    }

    @Test
    void enricher必须保留系统先查信号仓setter() throws Exception {
        String src = sourceOf(
            "src/main/java/com/smartdock/assistant/engine/core/AssistantEventEnricher.java");

        assertThat(src)
            .contains("setKnowledgePreSearchSignal(AssistantKnowledgePreSearchSignal")
            .contains("\"knowledge_pre_search\"")
            .contains("knowledgePreSearchSignal.take(run.getTenantId(), run.getUserId(), context.getThreadId())")
            .contains("actionService.findRun(context.getRunId())");
    }

    private static String sourceOf(String rel) throws Exception {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            for (Path base : List.of(p.resolve(rel),
                p.resolve("ruoyi-modules/ruoyi-assistant").resolve(rel),
                p.resolve("backend/ruoyi-modules/ruoyi-assistant").resolve(rel))) {
                if (Files.isRegularFile(base)) {
                    return Files.readString(base, StandardCharsets.UTF_8);
                }
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到文件：" + rel);
    }
}
