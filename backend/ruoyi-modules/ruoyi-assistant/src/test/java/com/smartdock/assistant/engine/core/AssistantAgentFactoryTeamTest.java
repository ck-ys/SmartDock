package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.service.AssistantExpertTeamService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 主理人装配（计划 §7.5 / §9.1-12）：绑定团且可用时注册 submit_team_plan（即使主理人白名单不含它）、
 * 提示词含团名/成员/先提交计划要求；团队不可用时提示写明不可用原因且不注册工具；
 * 子成员工具集不含它（见 SubagentTeamToolSelectionTest）。此处做提示词纯函数 + 装配源码接线守卫。
 */
@Tag("local")
class AssistantAgentFactoryTeamTest {

    private static String factorySource() throws IOException {
        Path p = Paths.get("").toAbsolutePath();
        while (p != null) {
            if (Files.isDirectory(p.resolve("ruoyi-modules")) && Files.isRegularFile(p.resolve("pom.xml"))) {
                return Files.readString(p.resolve(
                    "ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/engine/core/AssistantAgentFactory.java"),
                    StandardCharsets.UTF_8);
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到 backend 根目录");
    }

    private static AssistantExpertTeamService.TeamContext teamContext(boolean available, String reason) {
        return new AssistantExpertTeamService.TeamContext(10L, "合同评审团", 1L, "主理人老王",
            List.of(
                new AssistantExpertTeamService.TeamMember(2L, "合同专家", "#222222", "i2", "合同", "审合同条款"),
                new AssistantExpertTeamService.TeamMember(3L, "制度专家", "#333333", "i3", "制度", "查公司制度"),
                new AssistantExpertTeamService.TeamMember(4L, "财务专家", "#444444", "i4", "财务", "算付款条件"),
                new AssistantExpertTeamService.TeamMember(5L, "法务专家", "#555555", "i5", "法务", "看违约责任")),
            available, reason);
    }

    @Test
    void 可用团队提示词含团名主理人成员先提交计划要求与确认前不启动() {
        String section = AssistantAgentFactory.teamSystemPromptSection(teamContext(true, null));
        assertThat(section).contains("专家团主理人");
        assertThat(section).contains("合同评审团");
        assertThat(section).contains("主理人老王");
        assertThat(section).contains("合同专家").contains("合同").contains("审合同条款");
        assertThat(section).contains("制度专家");
        assertThat(section).contains("财务专家");
        assertThat(section).contains("法务专家");
        assertThat(section).contains("submit_team_plan");
        assertThat(section).contains("确认前不会启动任何成员");
        assertThat(section).contains("每人一项");
    }

    @Test
    void 不可用团队提示词写明原因并让用户联系管理员_不要求调用工具() {
        String section = AssistantAgentFactory.teamSystemPromptSection(
            teamContext(false, "成员「制度专家」已停用"));
        assertThat(section).contains("当前专家团暂不可用：成员「制度专家」已停用，请告知用户联系管理员");
        assertThat(section).doesNotContain("先调用 submit_team_plan");
    }

    @Test
    void 未绑团返回空串_根提示词原样返回() {
        assertThat(AssistantAgentFactory.teamSystemPromptSection(null)).isEmpty();
        String base = "基础提示词";
        assertThat(AssistantAgentFactory.rootSystemPrompt(base, null, null, "")).isEqualTo(base);
        assertThat(AssistantAgentFactory.rootSystemPrompt(base, null, null,
            AssistantAgentFactory.teamSystemPromptSection(teamContext(true, null))))
            .contains(base).contains("专家团主理人").contains("合同评审团");
    }

    @Test
    void 工厂源码接线守卫_解析团上下文_注册工具_白名单保留_快照入仓() throws IOException {
        String src = factorySource();
        assertThat(src).contains("expertTeamService.resolveTeamContext(");
        assertThat(src).contains("teamSystemPromptSection(");
        assertThat(src).contains("withTeamPlan(");
        assertThat(src).contains("ExpertAssemblyPolicy.retainImplicit(");
        assertThat(src).contains("SubmitTeamPlanTools.TOOL_NAME");
        assertThat(src).contains("parentSnapshotRegistry.put(");
        assertThat(src).contains("subagentContext.snapshot()");
        int crop = src.indexOf("subagentContext.setParentRegisteredTools(registered)");
        int put = src.indexOf("parentSnapshotRegistry.put(");
        assertThat(crop).isGreaterThan(-1);
        assertThat(put).isGreaterThan(crop);
    }
}
