package com.smartdock.assistant.engine.tools;

import com.smartdock.assistant.engine.core.AssistantRuntimeLimits;
import com.smartdock.assistant.engine.runtime.RuntimeProbe;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运行脚本拷入/交回与子智能体目录隔离（契约 §4 / P1-3）：父会话 / 项目共享 store
 * 拷贝时跳过 {@code subagents/} 前缀（大小写不敏感），子体自身 store 不跳自己的文件。
 */
@Tag("local")
class RuntimeExecSubagentCopyTest {

    private static final String TENANT = "000000";
    private static final Long USER = 9L;
    private static final String PROJECT_KEY = "proj-exec-key";

    private static RuntimeExecTool tool(WorkspaceStore store) {
        return new RuntimeExecTool(store, null, "thread-exec",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(10), "img"),
            (argv, timeout) -> new RuntimeProbe.CmdResult(false, "", "", false),
            () -> new RuntimeProbe.Step(true, "ok"), "docker");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Boolean> invokeCopyIn(RuntimeExecTool tool, Path sandbox) throws Exception {
        Method m = RuntimeExecTool.class.getDeclaredMethod("copyIn", Path.class);
        m.setAccessible(true);
        return (Map<String, Boolean>) m.invoke(tool, sandbox);
    }

    @Test
    void 父项目store拷入沙箱跳过subagents大小写变体(@TempDir Path base) throws Exception {
        WorkspaceStore parent = new WorkspaceStore(base, TENANT, USER, PROJECT_KEY, "task-1", true);
        parent.write("parent.txt", "parent\n");
        Path subDir = parent.sessionDir().resolve("subagents/task-1/gen");
        Files.createDirectories(subDir);
        Files.writeString(subDir.resolve("secret.txt"), "secret\n", StandardCharsets.UTF_8);
        Files.createDirectories(parent.sessionDir().resolve("SUBAGENTS/upper"));
        Files.writeString(parent.sessionDir().resolve("SUBAGENTS/upper/x.txt"), "upper\n", StandardCharsets.UTF_8);
        Path sandbox = Files.createTempDirectory(base, "sandbox-in-");

        invokeCopyIn(tool(parent), sandbox);

        assertTrue(Files.isRegularFile(sandbox.resolve("parent.txt")), "普通文件照常拷进沙箱");
        assertFalse(Files.exists(sandbox.resolve("subagents")), "父/项目 store 不能把子体目录带进沙箱");
        assertFalse(Files.exists(sandbox.resolve("SUBAGENTS")), "大小写变体同样跳过");
    }

    @Test
    void 子体store拷入沙箱保留自己的文件(@TempDir Path base) throws Exception {
        WorkspaceStore child = WorkspaceStore.forSubagent(base, TENANT, USER, PROJECT_KEY, "task-1",
            "gen", "child-key", true);
        child.write("own.txt", "own\n");
        Path sandbox = Files.createTempDirectory(base, "sandbox-child-in-");

        invokeCopyIn(tool(child), sandbox);

        assertTrue(Files.isRegularFile(sandbox.resolve("own.txt")), "子体自身文件（位于 subagents 下）不能被跳过");
        assertEquals("own\n", Files.readString(sandbox.resolve("own.txt"), StandardCharsets.UTF_8));
    }

    @Test
    void 父项目store交回跳过subagents大小写变体(@TempDir Path base) throws Exception {
        WorkspaceStore parent = new WorkspaceStore(base, TENANT, USER, PROJECT_KEY, "task-1", true);
        Path sandbox = Files.createTempDirectory(base, "sandbox-back-");
        Files.writeString(sandbox.resolve("ok.txt"), "new\n", StandardCharsets.UTF_8);
        Files.createDirectories(sandbox.resolve("subagents/task-1/gen"));
        Files.writeString(sandbox.resolve("subagents/task-1/gen/hack.txt"), "bad\n", StandardCharsets.UTF_8);
        Files.createDirectories(sandbox.resolve("SUBAGENTS/upper"));
        Files.writeString(sandbox.resolve("SUBAGENTS/upper/up.txt"), "bad2\n", StandardCharsets.UTF_8);

        Map<String, String> copied = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        List<String> originalsKept = new ArrayList<>();
        List<String> notCopiedNamed = new ArrayList<>();
        new RuntimeExecTool(parent, null, "thread-exec",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(10), "img"),
            (argv, timeout) -> new RuntimeProbe.CmdResult(false, "", "", false),
            () -> new RuntimeProbe.Step(true, "ok"), "docker")
            .copyBack(sandbox, Map.of(), copied, skipped, originalsKept, notCopiedNamed,
                p -> Files.readAllBytes(p));

        assertEquals(List.of("ok.txt"), new ArrayList<>(copied.keySet()), "只交回普通文件");
        assertTrue(Files.isRegularFile(parent.sessionDir().resolve("ok.txt")));
        assertFalse(Files.exists(parent.sessionDir().resolve("subagents")), "脚本不能借交回写进子体隔离目录");
        assertFalse(Files.exists(parent.sessionDir().resolve("SUBAGENTS")), "大小写变体同样跳过");
    }

    @Test
    void 子体store交回自己文件不被跳过(@TempDir Path base) throws Exception {
        WorkspaceStore child = WorkspaceStore.forSubagent(base, TENANT, USER, PROJECT_KEY, "task-1",
            "gen", "child-key", true);
        Path sandbox = Files.createTempDirectory(base, "sandbox-child-back-");
        Files.writeString(sandbox.resolve("result.txt"), "child-out\n", StandardCharsets.UTF_8);

        Map<String, String> copied = new LinkedHashMap<>();
        List<String> skipped = new ArrayList<>();
        List<String> originalsKept = new ArrayList<>();
        List<String> notCopiedNamed = new ArrayList<>();
        new RuntimeExecTool(child, null, "thread-exec",
            new AssistantRuntimeLimits.Limits(Duration.ofSeconds(10), "img"),
            (argv, timeout) -> new RuntimeProbe.CmdResult(false, "", "", false),
            () -> new RuntimeProbe.Step(true, "ok"), "docker")
            .copyBack(sandbox, new HashMap<>(), copied, skipped, originalsKept, notCopiedNamed,
                p -> Files.readAllBytes(p));

        assertEquals(List.of("result.txt"), new ArrayList<>(copied.keySet()));
        assertEquals("child-out\n",
            Files.readString(WorkspacePaths.subagentSessionDir(base, TENANT, USER, PROJECT_KEY, "task-1", "gen")
                .resolve("result.txt"), StandardCharsets.UTF_8));
    }
}
