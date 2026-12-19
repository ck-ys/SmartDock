package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.ToolRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件拍板板（2026-12-04）Q10-1 的探针：钉住「裸智能体没有沙箱上下文」这件事。
 *
 * <p>本仓的助手是裸 ReActAgent：不接框架的沙箱 / HarnessAgent。写文件总板 v1.2（2026-12-05，全部按推荐）
 * Q2-2 把「运行环境」做成选配的第二道围栏之后，沙箱相关的类<b>只许</b>出现在
 * {@code com/smartdock/assistant/engine/runtime/} 这一个包里（取 / 还小房间、加固、命令名单都在那儿）；
 * 别的地方出现 = 有人绕过运行环境直接把沙箱类挂了上去，先变红再说。
 * {@code HarnessAgent}（带沙箱生命周期的智能体）任何时候都不许引用——主链仍是裸 ReActAgent。</p>
 *
 * <p>2026-12-06 重钉（总板 STEP 0）：原标记里的 {@code FilesystemTool}（框架自带文件工具）删掉——
 * Q3-2 定了「官方底座 ＋ 本仓薄壳」，读文件 / 搜内容 / 找文件三件从此就是官方类上的薄壳
 * （钉在 {@code ToolRegistryGuardTest.readToolsAreThinShellsOverTheOfficialFilesystemTool}）；
 * 自研的写三件不动。</p>
 *
 * <p>运行上下文（{@code io.agentscope.core.agent.RuntimeContext}）<b>不算</b>沙箱标记：它是中间件钩子和工具方法的
 * 参数类型，主链本来就有 8 个类在用。第一版把它列进了标记，结果在今天的代码上直接红（2026-12-04 跑探针的
 * 「干净跑必须绿」时发现），已删。</p>
 *
 * <p>查的是编译产物（classpath 上 {@code com/smartdock/assistant} 下的全部 .class）而不是源码文本：
 * 字符串里提到沙箱不算，字节码里真的引用了才算。阳性对照 {@link #scannerSpotsAMarkerInASyntheticClassFile()}
 * 保证扫描器本身没坏、扫描范围不为空（否则这条探针永远绿 = 休眠门禁）。</p>
 *
 * <p>放在 local 组（不在任何常规门禁之外的组里）：每次跑后端单测都会跑到。</p>
 */
@Tag("local")
class BareAgentSandboxProbeTest {

    /** 沙箱本体 / 运行命令：只许在运行环境这一个包里引用 */
    private static final List<String> SANDBOX_MARKERS = List.of(
        "io/agentscope/harness/agent/sandbox/",                  // 沙箱本体（容器 / 执行器 / 快照）
        "io/agentscope/harness/agent/tool/ShellExecuteTool");    // 运行命令

    /** 任何时候都不许引用：带沙箱生命周期的智能体（主链是裸 ReActAgent） */
    private static final String HARNESS_AGENT_MARKER = "io/agentscope/harness/agent/HarnessAgent";

    /** 唯一允许引用沙箱类的包（总板 Q2-2 的「运行环境」） */
    private static final String RUNTIME_PACKAGE = "com/smartdock/assistant/engine/runtime/";

    /** 运行命令类工具名：平台注册表里只许有 execute 这一个，且运行环境没开时不注册 */
    private static final Set<String> COMMAND_TOOL_NAMES = Set.of(
        "execute", "shell", "bash", "shell_execute", "run_command", "run_script", "run_terminal_cmd");

    @Test
    void assistantBytecodeCarriesNoSandboxContextOutsideTheRuntimePackage() throws Exception {
        List<String> offenders = new ArrayList<>();
        int scanned = scanAssistantClasses(offenders);

        assertTrue(scanned >= 100, "扫描范围不能是空的：实际扫到 " + scanned + " 个 class（探针没扫到东西 = 休眠门禁）");
        assertTrue(offenders.isEmpty(),
            () -> "助手模块的编译产物里，运行环境包（" + RUNTIME_PACKAGE + "）以外出现了沙箱 / 运行命令相关的引用，"
                + "或者任何地方引用了 HarnessAgent:\n" + String.join("\n", offenders));
    }

    /** 运行环境默认关（总板 Q4-1）：默认装配下，运行命令类工具一个都不注册。 */
    @Test
    void noCommandExecutionToolIsRegisteredWhenTheRuntimeIsOff() {
        Set<String> registered = ToolRegistry.registerAll(new io.agentscope.core.tool.Toolkit(),
            new com.smartdock.assistant.engine.tools.ToolIdentity(1L, "000000", 0, null),
            deps(), io.agentscope.core.permission.PermissionContextState.builder(), null);
        for (String name : COMMAND_TOOL_NAMES) {
            assertFalse(registered.contains(name), "运行环境没开，却注册了运行命令类工具: " + name);
        }
        // 阳性对照：别的工具照常注册着，说明上面那句「没注册」不是因为整个注册表都是空的
        assertTrue(registered.contains("write_file"), "写文件工具应当在（证明本测试的装配是有效的）");
    }

    /** 阳性对照：同一段扫描逻辑喂一个带标记的假 class 字节，必须报出来——证明上面的「没报」是真的没引用，
     *  不是扫描器坏了。 */
    @Test
    void scannerSpotsAMarkerInASyntheticClassFile() {
        for (String marker : SANDBOX_MARKERS) {
            byte[] fake = concat(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0},
                marker.getBytes(StandardCharsets.UTF_8), new byte[] {1, 2, 3});
            List<String> hits = markersIn(fake, "Fake.class");
            assertEquals(List.of("Fake.class → " + marker), hits, "扫描器必须认得出 " + marker);
        }
        byte[] harnessFake = concat(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0},
            HARNESS_AGENT_MARKER.getBytes(StandardCharsets.UTF_8), new byte[] {1, 2, 3});
        assertEquals(List.of("Fake.class → " + HARNESS_AGENT_MARKER), markersIn(harnessFake, "Fake.class"),
            "HarnessAgent 在运行环境包里也不许出现");
        assertEquals(List.of(), markersIn(new byte[] {1, 2, 3, 4}, "Clean.class"), "干净字节不误报");
    }

    private static ToolRegistry.ToolDeps deps() {
        return new ToolRegistry.ToolDeps(
            null, null, null,
            null, null, true, "thread-sandbox-probe", "000000", "000000", null, null, null, null,
            null,
            null,
            Path.of("."),
            null,
            null,
            true,
            null);
    }

    /** 扫描 classpath 上 com/smartdock/assistant 下的全部 class；返回扫过的个数，命中追加进 offenders */
    private static int scanAssistantClasses(List<String> offenders) throws Exception {
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        int scanned = 0;
        for (URL root : Collections.list(cl.getResources("com/smartdock/assistant"))) {
            if ("file".equals(root.getProtocol())) {
                Path dir = Paths.get(root.toURI());
                try (Stream<Path> files = Files.walk(dir)) {
                    for (Path p : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                        scanned++;
                        offenders.addAll(markersIn(Files.readAllBytes(p), displayName(dir, p)));
                    }
                }
            } else if ("jar".equals(root.getProtocol())) {
                String spec = root.toString();
                try (JarFile jar = new JarFile(spec.substring(spec.indexOf("file:") + 5, spec.indexOf("!")))) {
                    for (JarEntry e : Collections.list(jar.entries())) {
                        if (e.getName().startsWith("com/smartdock/assistant/") && e.getName().endsWith(".class")) {
                            scanned++;
                            try (InputStream in = jar.getInputStream(e)) {
                                offenders.addAll(markersIn(in.readAllBytes(), e.getName()));
                            }
                        }
                    }
                }
            }
        }
        return scanned;
    }

    private static String displayName(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    /** 沙箱标记只对运行环境包以外的 class 生效；HarnessAgent 对谁都不许 */
    private static List<String> markersIn(byte[] classBytes, String where) {
        String text = new String(classBytes, StandardCharsets.ISO_8859_1);
        List<String> hits = new ArrayList<>();
        if (!where.startsWith(RUNTIME_PACKAGE)) {
            for (String marker : SANDBOX_MARKERS) {
                if (text.contains(marker)) {
                    hits.add(where + " → " + marker);
                }
            }
        }
        if (text.contains(HARNESS_AGENT_MARKER)) {
            hits.add(where + " → " + HARNESS_AGENT_MARKER);
        }
        return hits;
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) {
            n += p.length;
        }
        byte[] out = new byte[n];
        int at = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, at, p.length);
            at += p.length;
        }
        return out;
    }
}
