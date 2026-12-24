package com.smartdock.assistant.engine.subagent;

import com.smartdock.assistant.support.SubagentToolCatalog;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 成员工具清单不含团队主理人/派活类工具（计划 §7.4 / §9.1-6）：
 * 即使父会话注册了 submit_team_plan / dispatch_subagent / wait_subagents，子体线程也拿不到它们，
 * 保证成员不能递归派工、不能自己再建团计划。
 */
@Tag("local")
class SubagentTeamToolSelectionTest {

    private static final Set<String> PARENT_WITH_TEAM = Set.of(
        "read_file", "grep_files", "glob_files", "list_files", "write_file", "edit_file",
        "web_search", "submit_team_plan", "dispatch_subagent", "wait_subagents",
        "ask_user", "submit_plan", "save_memory", "doc_toolbox");

    @Test
    void 成员工具集不含submit_team_plan与派活类工具() {
        Set<String> selected = SubagentToolSelection.select(PARENT_WITH_TEAM, "all", null, true);
        assertThat(selected).doesNotContain("submit_team_plan", "dispatch_subagent", "wait_subagents",
            "ask_user", "submit_plan", "save_memory", "doc_toolbox");
        assertThat(selected).contains("read_file", "write_file");

        Set<String> custom = SubagentToolSelection.select(PARENT_WITH_TEAM, "custom",
            List.of("read_file", "submit_team_plan", "dispatch_subagent", "wait_subagents"), true);
        assertThat(custom).containsExactly("read_file");
    }

    @Test
    void 安全目录与子体专用工具不含团队工具() {
        assertThat(SubagentToolCatalog.SAFE_TOOLS).extracting(SubagentToolCatalog.ToolDef::name)
            .doesNotContain("submit_team_plan", "dispatch_subagent", "wait_subagents");
        assertThat(SubagentToolCatalog.EXPERT_TOOLS).extracting(SubagentToolCatalog.ToolDef::name)
            .doesNotContain("submit_team_plan", "dispatch_subagent", "wait_subagents");
        assertThat(SubagentToolSelection.childOnlyTools())
            .doesNotContain("submit_team_plan", "dispatch_subagent", "wait_subagents");
        assertThat(SubagentToolCatalog.isSafe("submit_team_plan")).isFalse();
    }
}
