package org.dromara.test.assistant;

import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.tools.WorkspaceWriteTools;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import io.agentscope.core.permission.PermissionContextState;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件落地二轮多审（2026-12-05）第 3 席 S3-1：会话文件归哪个租户。
 *
 * <p>结论：归<b>会话行所在的租户</b>（超管切了租户后对话＝被切到的那个租户）。超管登录租户是 A、切到 B 后开新会话 T：
 * 会话行落在 {@code assistant_conversation(tenant_id=B)}，文件也必须落在 {@code s/B/…/T/}——读 / 写 / 清理 / 占用统计
 * 四处永远同一个 {@code <租户>} 段。修之前写工具按登录租户落盘，租户 A 的占用里算着租户 B 的文件。</p>
 *
 * <p>两条用例：① 注册表这一侧——写文件三件拿 {@code ToolDeps.fileTenantId} 建存储，不拿登录租户；
 * ② 工厂这一侧——会话文件夹（读文件 / 驱逐归档 / 写文件共用的那个根）必须按动态租户拼，不许再拿登录快照。
 * 工厂那条依赖 Redis 里的动态租户键，单测里造不出来，所以钉源码：把拼目录那行改回登录租户，这条就红。</p>
 *
 * @Tag("local")：只碰临时目录和源码文本，不依赖 Spring 与数据库。
 */
@Tag("local")
class WorkspaceTenantSourceTest {

    private static final String LOGIN_TENANT = "000000";
    private static final String ROW_TENANT = "000002";
    private static final Long USER = 1L;
    private static final String THREAD = "th-tenant-source";

    @Test
    void writeToolsStoreFilesUnderTheConversationRowTenant(@TempDir Path base) throws Exception {
        new WorkspaceStore(base, ROW_TENANT, USER, THREAD).write("mine.md", "row tenant\n");
        ToolIdentity id = new ToolIdentity(USER, LOGIN_TENANT, ToolIdentity.LEVEL_MEMBER, null);
        ToolRegistry.ToolDeps deps = new ToolRegistry.ToolDeps(
            null, null, null, null, null, false, THREAD, LOGIN_TENANT, ROW_TENANT,
            null, null, null, null, null, null,
            WorkspacePaths.sessionDir(base, ROW_TENANT, USER, THREAD), null, null, true, null);
        ToolRegistry.ToolSpec spec = ToolRegistry.SPECS_VIEW().stream()
            .filter(s -> s.toolNames().equals(Set.of("list_files"))).findFirst().orElseThrow();
        WorkspaceWriteTools.ListFilesOnly list = (WorkspaceWriteTools.ListFilesOnly) spec.factory().apply(id, deps);

        String out = list.listFiles();

        assertTrue(out.contains("mine.md"),
            "会话行在租户 " + ROW_TENANT + "：列目录要列的是 s/" + ROW_TENANT + "/… 里的文件（修之前列的是登录租户 "
                + LOGIN_TENANT + " 名下的，恒为空）: " + out);
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, LOGIN_TENANT, USER, THREAD)),
            "登录租户名下不许长出这个会话的文件夹");
    }

    @Test
    void factoryBuildsTheSessionFolderFromTheDynamicTenant() throws Exception {
        Path backend = backendRoot();
        String factory = Files.readString(backend.resolve(
                "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java"),
            StandardCharsets.UTF_8);
        String resolver = Files.readString(backend.resolve(
                "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantRuntimeContextResolver.java"),
            StandardCharsets.UTF_8);

        // 工厂里拼会话文件夹的那一处：首参必须是「动态租户」的那个变量，它的值得来自 resolveTenantId
        Pattern call = Pattern.compile("threadWorkspace\\(\\s*([^,]+),");
        Matcher m = call.matcher(factory);
        assertTrue(m.find(), "工厂里要有一处 threadWorkspace(租户, 用户, 会话) 的调用");
        String firstArg = m.group(1).trim();
        assertEquals("fileTenantId", firstArg, "会话文件夹的租户段要用动态租户变量，实际是: " + firstArg);
        assertTrue(Pattern.compile("String fileTenantId = [\\w.]*resolveTenantId\\(user\\);").matcher(factory).find(),
            "fileTenantId 的值要来自 resolveTenantId(user)（和会话行同源的动态租户）");
        assertFalse(factory.contains("threadWorkspace(user.getTenantId()"),
            "不许再按登录快照租户拼会话文件夹（多审二轮第 3 席 S3-1）");
        // 解析方法要能被工厂（同包）调用：private 就是在编译期把它锁死了
        Pattern decl = Pattern.compile("static String resolveTenantId\\(LoginUser user\\)");
        assertTrue(decl.matcher(resolver).find(), "resolveTenantId 要保持包内可见的 static（工厂同包调用）");
        // 两边传给注册表的租户也要分开：配置 / 额度用登录快照，文件用动态租户
        Pattern deps = Pattern.compile("aguiThreadId, user\\.getTenantId\\(\\), (\\w+),");
        Matcher d = deps.matcher(factory);
        assertTrue(d.find(), "ToolDeps 构造处能定位到 fileTenantId 实参");
        assertTrue(d.group(1).equals("fileTenantId"), "ToolDeps 的 fileTenantId 位要传动态租户变量，实际是: " + d.group(1));
    }

    /** 从当前目录往上找 backend 根（和 CodeRedlineTest 同一个找法） */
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
}
