package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.support.SubagentRunStatus;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WP-B 子智能体纯函数核心单测：状态机、工具交集安全带、子键/计费场景后缀、文件 diff。
 * 全部不依赖 Spring / 数据库 / 网络。
 */
@Tag("local")
class SubagentCoreLogicTest {

    // ---------------------------------------------------------------- 状态机 7 态（WP-A support.SubagentRunStatus 单点）

    @Test
    void waitingMayGoToRunningOrTerminalStatesOnly() {
        assertTrue(SubagentRunStatus.canTransition(SubagentRunStatus.WAITING, SubagentRunStatus.RUNNING));
        assertTrue(SubagentRunStatus.canTransition(SubagentRunStatus.WAITING, SubagentRunStatus.CANCELLED));
        assertTrue(SubagentRunStatus.canTransition(SubagentRunStatus.WAITING, SubagentRunStatus.LOST));
        assertTrue(SubagentRunStatus.canTransition(SubagentRunStatus.WAITING, SubagentRunStatus.FAILED));
        assertFalse(SubagentRunStatus.canTransition(SubagentRunStatus.WAITING, SubagentRunStatus.COMPLETED));
        assertFalse(SubagentRunStatus.canTransition(SubagentRunStatus.WAITING, SubagentRunStatus.BLOCKED));
    }

    @Test
    void runningTransitionsFollowPlanGraph() {
        for (String next : List.of(SubagentRunStatus.BLOCKED, SubagentRunStatus.COMPLETED,
                SubagentRunStatus.FAILED, SubagentRunStatus.CANCELLED, SubagentRunStatus.LOST)) {
            assertTrue(SubagentRunStatus.canTransition(SubagentRunStatus.RUNNING, next), "running -> " + next);
        }
        assertFalse(SubagentRunStatus.canTransition(SubagentRunStatus.RUNNING, SubagentRunStatus.WAITING));
        assertFalse(SubagentRunStatus.canTransition(SubagentRunStatus.RUNNING, SubagentRunStatus.RUNNING));
    }

    @Test
    void blockedCanReturnToRunningOrEnd() {
        assertTrue(SubagentRunStatus.canTransition(SubagentRunStatus.BLOCKED, SubagentRunStatus.RUNNING));
        assertTrue(SubagentRunStatus.canTransition(SubagentRunStatus.BLOCKED, SubagentRunStatus.FAILED));
        assertTrue(SubagentRunStatus.canTransition(SubagentRunStatus.BLOCKED, SubagentRunStatus.CANCELLED));
        assertFalse(SubagentRunStatus.canTransition(SubagentRunStatus.BLOCKED, SubagentRunStatus.COMPLETED));
        assertFalse(SubagentRunStatus.canTransition(SubagentRunStatus.BLOCKED, SubagentRunStatus.WAITING));
    }

    @Test
    void terminalStatesAreImmutable() {
        for (String terminal : List.of(SubagentRunStatus.COMPLETED, SubagentRunStatus.FAILED,
                SubagentRunStatus.CANCELLED, SubagentRunStatus.LOST)) {
            assertTrue(SubagentRunStatus.isTerminal(terminal), terminal + " 是终态");
            for (String next : SubagentRunStatus.ALL) {
                assertFalse(SubagentRunStatus.canTransition(terminal, next), terminal + " 不可再迁到 " + next);
            }
        }
        assertEquals(7, SubagentRunStatus.ALL.size(), "状态机恰好 7 态");
    }

    // ---------------------------------------------------------------- 工具交集 / 安全带

    private static final Set<String> ALL_PARENT_TOOLS = Set.of(
        "read_file", "grep_files", "glob_files", "read_attachment", "list_files",
        "write_file", "edit_file", "web_search",
        "ask_user", "submit_plan", "save_memory", "execute", "doc_toolbox", "convert_document",
        "job_output", "dispatch_subagent", "wait_subagents", "todo_write", "biz_custom_tool");

    @Test
    void allModeSelectsOnlySafeSetAndWritesGatedByParentAutonomy() {
        Set<String> writeOn = SubagentToolSelection.select(ALL_PARENT_TOOLS, "all", null, true);
        assertEquals(Set.of("read_file", "grep_files", "glob_files", "read_attachment",
            "list_files", "write_file", "edit_file", "web_search"), writeOn);

        Set<String> readOnly = SubagentToolSelection.select(ALL_PARENT_TOOLS, "all", null, false);
        assertEquals(Set.of("read_file", "grep_files", "glob_files", "read_attachment",
            "list_files", "web_search"), readOnly);
        assertFalse(readOnly.contains("write_file"), "父权限档只读时子体不给写文件");
        assertFalse(readOnly.contains("edit_file"), "父权限档只读时子体不给改文件");
        assertTrue(readOnly.contains("list_files"), "list_files 是只读，且只在子作用域内列");
    }

    @Test
    void dangerousAndRecursiveToolsNeverEnterChildEvenIfParentHasThem() {
        Set<String> selected = SubagentToolSelection.select(ALL_PARENT_TOOLS, "all", null, true);
        for (String banned : List.of("ask_user", "submit_plan", "save_memory", "execute", "doc_toolbox",
                "convert_document", "job_output", "dispatch_subagent", "wait_subagents", "todo_write",
                "biz_custom_tool")) {
            assertFalse(selected.contains(banned), "子体安全带必须排除 " + banned);
        }
        assertTrue(SubagentToolSelection.childOnlyTools().contains("todo_write"),
            "子体专用 todo_write 由子工厂单独挂载（不写父会话），不在父工具交集里");
    }

    @Test
    void customModeIntersectsAllowedToolsAndParentRegisteredAndSafetyBelt() {
        Set<String> allowed = new LinkedHashSet<>(List.of(
            "read_file", "write_file", "edit_file", "execute", "ask_user", "dispatch_subagent",
            "web_search", "not_registered_parent"));
        Set<String> selected = SubagentToolSelection.select(ALL_PARENT_TOOLS, "custom", allowed, true);
        assertEquals(Set.of("read_file", "write_file", "edit_file", "web_search"), selected);

        Set<String> readOnly = SubagentToolSelection.select(ALL_PARENT_TOOLS, "custom", allowed, false);
        assertEquals(Set.of("read_file", "web_search"), readOnly);

        // custom 没列出来的安全工具不给
        Set<String> onlyRead = SubagentToolSelection.select(ALL_PARENT_TOOLS, "custom", List.of("read_file"), true);
        assertEquals(Set.of("read_file"), onlyRead);
    }

    @Test
    void missingParentRegistrationCannotBeRestoredByAllowedList() {
        // 父会话没注册 web_search / write_file，子体即使 def 列了也不能凭空出现
        Set<String> parent = Set.of("read_file", "grep_files");
        Set<String> selected = SubagentToolSelection.select(parent, "custom",
            List.of("read_file", "write_file", "web_search"), true);
        assertEquals(Set.of("read_file"), selected);
        assertEquals(Set.of(), SubagentToolSelection.select(null, "all", null, true));
        assertEquals(Set.of(), SubagentToolSelection.select(Set.of(), "all", null, true));
    }

    @Test
    void unknownToolsModeFallsBackToAllNotCustom() {
        Set<String> selected = SubagentToolSelection.select(Set.of("read_file", "write_file"),
            "banana", List.of("read_file"), true);
        assertEquals(Set.of("read_file", "write_file"), selected);
    }

    // ---------------------------------------------------------------- childKey / scene 预算

    @Test
    void childKeyIsParentThreadPlusSubRunId() {
        assertEquals("thread-1#sub:abc123", SubagentKey.childKey("thread-1", "abc123"));
        assertThrows(IllegalArgumentException.class, () -> SubagentKey.childKey("", "abc"));
        assertThrows(IllegalArgumentException.class, () -> SubagentKey.childKey("thread", " "));
    }

    @Test
    void sceneTagUsesOnlyLastEightOfRunIdAndFitsVarchar64() {
        String runId = "1234567890abcdef1234567890abcdef";
        String childKey = SubagentKey.childKey("parent-thread", runId);
        assertEquals("|subagent:90abcdef", SubagentKey.sceneTag(runId));
        assertEquals("|subagent:abc", SubagentKey.sceneTag("abc"));
        SubagentKey.requireSceneBudget(runId, childKey);
        for (long seq = 1; seq <= 999_999L; seq = seq * 10 + 1) {
            assertTrue(SubagentKey.billingScene(seq, runId, childKey, true).length() <= 64,
                "子体计费 scene 不得超过 varchar(64)");
        }
        assertTrue(SubagentKey.billingScene(1, runId, childKey, false).startsWith("assist:chat:seq1|subagent:90abcdef"));
    }

    // ---------------------------------------------------------------- file_edit diff

    @Test
    void newFileDiffCountsAddedLinesAndCapsPreviewAtTwelve() {
        String content = String.join("\n", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
            "11", "12", "13", "14") + "\n";
        SubagentDiff.Result result = SubagentDiff.compute(null, content);
        assertEquals(14, result.added());
        assertEquals(0, result.removed());
        assertEquals(14, result.lines(), "lines 是新文件总行数（行切分去掉末尾换行）");
        assertEquals(12, result.diff().size(), "预览最多 12 行");
        assertTrue(result.diff().stream().allMatch(l -> "add".equals(l.type())));
    }

    @Test
    void editDiffCountsFullChangesAndShowsOnlyTwelveLines() {
        String oldText = "a\nb\nc\nd\ne\nf\ng\nh\ni\nj\nk\nl\nm\nn\no\n";
        String newText = "a\nB\nc\nd\ne\nf\ng\nh\ni\nj\nk\nl\nm\nn\no\np\n";
        SubagentDiff.Result diff = SubagentDiff.compute(oldText, newText);
        assertEquals(2, diff.added(), "B 与新增的 p");
        assertEquals(1, diff.removed(), "b 被删");
        assertTrue(diff.diff().size() <= 12, "预览封顶 12 行");
        assertTrue(diff.diff().stream().anyMatch(l -> "del".equals(l.type()) && "b".equals(l.text())));
        assertTrue(diff.diff().stream().anyMatch(l -> "add".equals(l.type()) && "B".equals(l.text())));
        for (SubagentDiff.Line line : diff.diff()) {
            assertTrue(List.of("add", "del", "same").contains(line.type()));
        }
    }

    @Test
    void unchangedContentHasNoChangesAndNoPreview() {
        SubagentDiff.Result diff = SubagentDiff.compute("x\ny\n", "x\ny\n");
        assertEquals(0, diff.added());
        assertEquals(0, diff.removed());
        assertTrue(diff.diff().isEmpty());
    }

    @Test
    void singleLineEditAndDeleteAllAreCounted() {
        SubagentDiff.Result replaced = SubagentDiff.compute("hello\n", "你好\n");
        assertEquals(1, replaced.added());
        assertEquals(1, replaced.removed());
        SubagentDiff.Result deleted = SubagentDiff.compute("one\ntwo\n", "");
        assertEquals(0, deleted.added());
        assertEquals(2, deleted.removed());
    }
}
