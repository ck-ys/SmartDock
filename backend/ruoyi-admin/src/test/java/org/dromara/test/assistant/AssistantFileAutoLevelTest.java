package org.dromara.test.assistant;

import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.tool.Toolkit;
import com.smartdock.assistant.engine.core.AssistantActionLedgerHook;
import com.smartdock.assistant.engine.core.AssistantAutonomyHolder;
import com.smartdock.assistant.engine.core.AssistantReleaseMode;
import com.smartdock.assistant.engine.core.ProviderToolRegistry;
import com.smartdock.assistant.engine.core.ToolRegistry;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件总板 v1.2（2026-12-05，Q7-1 全按推荐）：第四档「自动改文件」的门禁。
 *
 * <p>板上原文：选了这一档，「写 / 改文件不弹卡（自动留底，可撤回）；其它操作照旧」。
 * 所以这一档只放开 write_file / edit_file 两个；列目录、文档工具箱、运行脚本、业务写工具
 * 一律照旧弹确认卡。前三档（每次都问 / 同类只问一次 / 全自动）的行为一个字都不能变。</p>
 *
 * <p>档位值 {@code "fileauto"} 用字面量写：这份测试先于实现存在（改之前必须红），
 * 不引用还不存在的常量。</p>
 */
@Tag("local")
class AssistantFileAutoLevelTest {

    private static final String TH = "th-file-auto";
    private static final String FILE_AUTO = "fileauto";

    private static final org.dromara.common.core.service.ConfigService KEY_CONFIG =
        org.mockito.Mockito.mock(ConfigService.class);

    static {
        org.mockito.Mockito.when(KEY_CONFIG.getConfigValue(com.smartdock.assistant.engine.tools.WebSearchTools.CONFIG_KEY))
            .thenReturn("sk-file-auto-test");
    }

    @AfterEach
    void resetLevel() {
        AssistantAutonomyHolder.set(TH, null);
    }

    @Test
    void fileAutoLevelIsRecognised() {
        AssistantAutonomyHolder.set(TH, FILE_AUTO);
        assertEquals(FILE_AUTO, AssistantAutonomyHolder.level(TH), "第四档要被认出来，不能悄悄退回「每次都问」");
    }

    @Test
    void fileAutoLevelLetsOnlyWriteAndEditThrough() {
        AssistantAutonomyHolder.set(TH, FILE_AUTO);
        PermissionContextState.Builder pb = PermissionContextState.builder();
        ToolRegistry.registerAll(new Toolkit(), new ToolIdentity(1L, "000000", ToolIdentity.LEVEL_MEMBER, null),
            deps(TH), pb, null);
        PermissionContextState state = pb.build();
        Set<String> allow = toolNames(state.getAllowRules());
        Set<String> ask = toolNames(state.getAskRules());

        assertTrue(allow.contains("write_file"), "自动改文件档：write_file 不弹卡");
        assertTrue(allow.contains("edit_file"), "自动改文件档：edit_file 不弹卡");
        assertFalse(allow.contains("list_files"), "列目录照旧弹卡（板上：其它操作照旧）");
        assertFalse(allow.contains("doc_toolbox"), "文档工具箱照旧弹卡");
        assertTrue(ask.contains("list_files"), "列目录仍在「每次都问」一侧");

        // glm54 J22：原来这里写的是 assertFalse(allow.contains("execute"))——execute 自己判权限、从不进规则表，
        // 名单里混进什么都照绿。换成按集合差钉：这一档比默认档「多放行」的工具，有且只有写 / 改文件两个。
        // FILE_AUTO_TOOLS 里多写任何一个名字，这个差集就不止两个，立刻红
        Set<String> relaxed = new LinkedHashSet<>(toolNames(state.getAllowRules()));
        relaxed.removeAll(toolNames(rulesFor(null).getAllowRules()));
        assertEquals(Set.of("write_file", "edit_file"), relaxed, "第四档相对默认档只多放行这两个");
    }

    @Test
    void fileAutoLevelDoesNotTouchTheOtherThreeLevels() {
        // 每次都问（默认）
        PermissionContextState always = rulesFor(null);
        assertFalse(toolNames(always.getAllowRules()).contains("write_file"), "默认档：write_file 仍要问");
        assertTrue(toolNames(always.getAskRules()).contains("write_file"), "默认档：write_file 在「每次都问」一侧");

        // 全自动：写类三件照旧不放行（写文件拍板板 Q7-1）
        PermissionContextState auto = rulesFor(AssistantAutonomyHolder.AUTO);
        for (String name : new String[] {"write_file", "edit_file", "list_files"}) {
            assertFalse(toolNames(auto.getAllowRules()).contains(name), "全自动档下 " + name + " 仍要问");
        }
    }

    @Test
    void fileAutoLevelIsNotTheFullAutoForBusinessTools() {
        AssistantAutonomyHolder.set(TH, FILE_AUTO);
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "create_task"),
            "第四档不是全自动：业务写工具不许借它绕过确认卡");
        assertFalse(AssistantAutonomyHolder.autoAllows(TH, "save_memory"), "其它工具一律照旧");
    }

    @Test
    void switchingToOrFromFileAutoRebuildsTheCachedAgent() {
        AssistantAutonomyHolder.markBuilt(TH, AssistantAutonomyHolder.ALWAYS);
        AssistantAutonomyHolder.set(TH, FILE_AUTO);
        assertTrue(AssistantAutonomyHolder.needsRebuild(TH), "从别的档切到第四档：权限规则要重算（缓存 agent 失效）");

        AssistantAutonomyHolder.markBuilt(TH, FILE_AUTO);
        AssistantAutonomyHolder.set(TH, null);
        assertTrue(AssistantAutonomyHolder.needsRebuild(TH), "从第四档切走：同样要重算，不能留着「写文件不弹卡」的旧规则");
    }

    @Test
    void unknownValuesStillFallBackToAlwaysAsk() {
        AssistantAutonomyHolder.set(TH, "FILE-AUTO");
        assertEquals(AssistantAutonomyHolder.ALWAYS, AssistantAutonomyHolder.level(TH), "不认的值（含大小写 / 连字符变体）一律按默认，不能靠乱填放宽");
        AssistantAutonomyHolder.set(TH, "fileauto ");
        assertEquals(FILE_AUTO, AssistantAutonomyHolder.level(TH), "首尾空格要容忍（与现有三档同口径）");
    }

    /**
     * 账本上要看得出「这条是第四档自动放行的」：审计页别把「自动改文件」写成「全自动」——
     * 用户看到「全自动」会以为连跑脚本、业务写操作也放开了。
     */
    @Test
    void theLedgerSaysFileAutoNotFullAuto() {
        assertEquals("文件自动", AssistantReleaseMode.display(
            AssistantReleaseMode.resolve("write_file", true, FILE_AUTO)), "第四档放行的写文件：记「文件自动」");
        assertEquals("确认后执行", AssistantReleaseMode.display(
            AssistantReleaseMode.resolve("doc_toolbox", false, FILE_AUTO)), "同一档里照问的工具照记确认");
        assertEquals("全自动", AssistantReleaseMode.display(
            AssistantReleaseMode.resolve("write_file", true, AssistantAutonomyHolder.AUTO)), "前三档的写法不变");
        assertEquals("同类已确认", AssistantReleaseMode.display(
            AssistantReleaseMode.resolve("write_file", true, AssistantAutonomyHolder.ONCE)));
    }

    /** 账本写入口的假件：只记「哪个工具、按什么放行方式落了行」 */
    private static final class LedgerPort implements AssistantActionLedgerHook.Port {
        final List<String> opened = new ArrayList<>();

        @Override
        public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                         String argsJson, String idempotencyKey, String releaseMode) {
            opened.add(toolName + ":" + releaseMode);
            return (long) opened.size();
        }

        @Override
        public void finish(Long rowId, boolean ok, String summary, Long refId) {
        }
    }

    /**
     * 走真实接线：真的 registerAll 装规则（账本 hook 随依赖包传进去），再问同一个 hook
     * 「这些工具各按什么放行方式落账」。
     */
    private static List<String> ledgerSees(String level, String... tools) {
        AssistantAutonomyHolder.set(TH, level);
        LedgerPort ledger = new LedgerPort();
        // 业务工具一个都没有 = 审计快照是空的。病根就在这：快照只收业务工具，内置的写 / 改文件永远进不来
        AssistantActionLedgerHook hook = new AssistantActionLedgerHook(ledger, "000000", 1L, TH,
            new ProviderToolRegistry.AuditScope(Set.of(), Set.of()));
        ToolRegistry.registerAll(new Toolkit(), new ToolIdentity(1L, "000000", ToolIdentity.LEVEL_MEMBER, null),
            deps(TH, hook), PermissionContextState.builder(), null);
        for (String tool : tools) {
            hook.open(tool, "{}");
        }
        return ledger.opened;
    }

    @Test
    void afterRegisteringTheLedgerItselfRecordsFileAutoForWriteTools() {
        // glm54 P1-2：上面那条只测了判定函数（手填 true）。真实接线里第四档自动写的文件在账本上一直记成
        // 「确认后执行」——用户根本没确认过，审计页把「自动改的」和「确认后改的」混在了一起
        assertEquals(List.of("write_file:file_auto", "edit_file:file_auto", "list_files:confirm", "doc_toolbox:confirm"),
            ledgerSees(FILE_AUTO, "write_file", "edit_file", "list_files", "doc_toolbox"));
    }

    @Test
    void inTheOtherLevelsWriteToolsAreStillRecordedAsConfirmed() {
        for (String level : new String[] {null, AssistantAutonomyHolder.ONCE, AssistantAutonomyHolder.AUTO}) {
            assertEquals(List.of("write_file:confirm", "edit_file:confirm"),
                ledgerSees(level, "write_file", "edit_file"), "档位=" + level);
        }
    }

    private static PermissionContextState rulesFor(String level) {
        AssistantAutonomyHolder.set(TH, level);
        PermissionContextState.Builder pb = PermissionContextState.builder();
        ToolRegistry.registerAll(new Toolkit(), new ToolIdentity(1L, "000000", ToolIdentity.LEVEL_MEMBER, null),
            deps(TH), pb, null);
        return pb.build();
    }

    private static ToolRegistry.ToolDeps deps(String threadId) {
        return deps(threadId, null);
    }

    private static ToolRegistry.ToolDeps deps(String threadId, AssistantActionLedgerHook ledgerHook) {
        return new ToolRegistry.ToolDeps(
            KEY_CONFIG, null, null,
            null, null, true, threadId, "000000", "000000", null, null, null, null,
            null,
            null,
            java.nio.file.Path.of("."),
            null,
            ledgerHook,
            true,
            null);
    }

    private static Set<String> toolNames(java.util.Map<String, List<io.agentscope.core.permission.PermissionRule>> rules) {
        Set<String> names = new LinkedHashSet<>();
        for (List<io.agentscope.core.permission.PermissionRule> list : rules.values()) {
            for (io.agentscope.core.permission.PermissionRule rule : list) {
                names.add(rule.toolName());
            }
        }
        return names;
    }
}
