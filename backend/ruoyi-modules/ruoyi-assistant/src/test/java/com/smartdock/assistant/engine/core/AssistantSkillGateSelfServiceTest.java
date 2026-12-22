package com.smartdock.assistant.engine.core;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 技能自助读取开关（专家模式一期，2026-12-22 深层逻辑终审 R4-P2-2）。
 *
 * <p>背景：官方 {@code DynamicSkillMiddleware} 在每次 prompt pass 开头（系统提示词组装时）才把
 * {@code load_skill_through_path} 注册进工具箱——比工厂按专家白名单裁工具晚一步，建时裁不到它。
 * 自定义工具范围的专家因此白名单形同虚设：哪怕一个工具都没勾，模型照样能读技能正文。
 * 关掉开关后：不注册读技能工具、不拼技能目录，系统提示词原样返回；没关则原样走框架那条路。</p>
 *
 * <p>工具箱用真的 {@link Toolkit}（不用 mock）：这条测试要断言的正是「读技能工具最后在不在工具箱里」，
 * mock 工具箱在框架第一步就会空指针，红得不在点上。</p>
 */
@Tag("local")
class AssistantSkillGateSelfServiceTest {

    private static final String LOAD_SKILL_TOOL = "load_skill_through_path";
    private static final Duration WAIT = Duration.ofSeconds(10);

    @TempDir
    java.nio.file.Path workDir;

    private static AssistantSkillGateMiddleware middleware(boolean skillSelfService) {
        return new AssistantSkillGateMiddleware(List.of(), 1, Map.of(), "t1", null, Set.of(), Set.of(),
            skillSelfService);
    }

    private record AgentWithToolkit(Agent agent, Toolkit toolkit) {
    }

    private AgentWithToolkit agent() {
        Agent agent = mock(Agent.class);
        Toolkit toolkit = new Toolkit();
        when(agent.getToolkit()).thenReturn(toolkit);
        when(agent.getSkillWorkDir()).thenReturn(workDir);
        return new AgentWithToolkit(agent, toolkit);
    }

    @Test
    void 关掉技能自助读取_系统提示词原样返回_工具箱里不出现读技能工具() {
        AgentWithToolkit awt = agent();

        String out = middleware(false).onSystemPrompt(awt.agent(), RuntimeContext.builder().build(), "PROMPT")
            .block(WAIT);

        assertThat(out).isEqualTo("PROMPT");
        assertThat(awt.toolkit().getTool(LOAD_SKILL_TOOL)).isNull();
        verify(awt.agent(), never()).getToolkit();
    }

    @Test
    void 没关_照常走框架那条路_读技能工具进了工具箱_提示词不坏() {
        AgentWithToolkit awt = agent();

        String out = middleware(true).onSystemPrompt(awt.agent(), RuntimeContext.builder().build(), "PROMPT")
            .block(WAIT);

        // 这里没挂技能库：框架注册完读技能工具后没有目录可拼，提示词原样回来
        assertThat(out).isEqualTo("PROMPT");
        assertThat(awt.toolkit().getTool(LOAD_SKILL_TOOL)).isNotNull();
    }
}
