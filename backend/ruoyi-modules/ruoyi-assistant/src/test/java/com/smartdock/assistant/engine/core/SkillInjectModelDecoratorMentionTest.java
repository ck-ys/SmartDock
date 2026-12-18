package com.smartdock.assistant.engine.core;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.skill.AgentSkill;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Q15（2026-12-16）：消息级 `$` 技能 mention——多技能只注入被提及且可用者、下一条不继承、
 * 停用/不可用不注入、旧 skillId 读侧降级、usage 每条消息每技能只记一次。
 */
@Tag("local")
class SkillInjectModelDecoratorMentionTest {

    private static final String TENANT = "000000";

    @AfterEach
    void cleanupSkillSource() {
        AssistantSkillSource.invalidateAll();
    }

    static class CapturingModel implements Model {
        final List<List<Msg>> calls = new ArrayList<>();

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            calls.add(List.copyOf(messages));
            return Flux.empty();
        }

        @Override
        public String getModelName() {
            return "capture";
        }

        @Override
        public int getContextWindowSize() {
            return 8192;
        }
    }

    private static List<Msg> userMessages() {
        return List.of(Msg.builder().role(MsgRole.USER).textContent("hello").build());
    }

    @Test
    void 一条消息提及两个技能只注入这两个且下一条不继承() {
        CapturingModel model = new CapturingModel();
        List<String> usage = new ArrayList<>();
        String thread = "thr-q15-two";
        AssistantSkillHolder.setMentioned(thread, List.of("create-mission", "create-template"), TENANT);
        SkillInjectModelDecorator dec = new SkillInjectModelDecorator(model, thread, 0,
            Map.of(), TENANT, "tenant", (t, s) -> usage.add(t + ":" + s));
        dec.stream(userMessages(), List.of(), null).collectList().block();
        assertThat(model.calls).hasSize(1);
        List<Msg> first = model.calls.get(0);
        assertThat(first).hasSize(3);
        assertThat(first.stream().filter(m -> m.getRole() == MsgRole.SYSTEM).count()).isEqualTo(2);
        assertThat(first.get(1).getTextContent()).contains("create-mission");
        assertThat(first.get(2).getTextContent()).contains("create-template");
        assertThat(usage).containsExactlyInAnyOrder(TENANT + ":create-mission", TENANT + ":create-template");

        // 同一 generation 内第二次模型调用不重复记账
        dec.stream(userMessages(), List.of(), null).collectList().block();
        assertThat(usage).hasSize(2);

        // 下一条消息未携带 mentionedSkillIds → 清空，不继承上一条
        AssistantSkillHolder.clearMentioned(thread);
        dec.stream(userMessages(), List.of(), null).collectList().block();
        assertThat(model.calls).hasSize(3);
        assertThat(model.calls.get(2)).hasSize(1);
        assertThat(model.calls.get(2)).extracting(Msg::getRole).containsExactly(MsgRole.USER);
    }

    @Test
    void 停用或不可用技能不出现在注入集里() {
        CapturingModel model = new CapturingModel();
        List<String> usage = new ArrayList<>();
        String thread = "thr-q15-off";
        AssistantSkillHolder.setMentioned(thread, List.of("create-mission", "create-template"), TENANT);
        // 租户覆盖 create-template 为停用；create-mission 可用
        SkillInjectModelDecorator dec = new SkillInjectModelDecorator(model, thread, 0,
            Map.of("skill:create-template", "off"), TENANT, "tenant", (t, s) -> usage.add(t + ":" + s));
        dec.stream(userMessages(), List.of(), null).collectList().block();
        assertThat(model.calls).hasSize(1);
        assertThat(model.calls.get(0)).hasSize(2);
        assertThat(model.calls.get(0).get(1).getTextContent())
            .contains("create-mission").doesNotContain("create-template");
        // 审计（使用统计）同样只能记实际注入的技能，未启用技能 0 条
        assertThat(usage).containsExactly(TENANT + ":create-mission");
    }

    @Test
    void 租户停用遮罩下的技能不注入也不记审计() {
        CapturingModel model = new CapturingModel();
        List<String> usage = new ArrayList<>();
        String thread = "thr-q15-disabled-mask";
        AssistantSkillHolder.setMentioned(thread, List.of("create-mission", "create-template"), TENANT);
        AgentSkill templateRow = AgentSkill.builder()
            .name("create-template")
            .description("创建模板")
            .skillContent("# create-template 在线正文")
            .putMetadata("displayName", "创建模板")
            .putMetadata("minRole", "member")
            .source("database")
            .build();
        AssistantSkillSource.invalidateAll();
        DatabaseSkillRepository.primeForTest(TENANT, List.of(templateRow), java.util.Set.of("create-template"));
        AssistantSkillSource.clearMergedOnly();
        SkillInjectModelDecorator dec = new SkillInjectModelDecorator(model, thread, 0,
            Map.of(), TENANT, "tenant", (t, s) -> usage.add(t + ":" + s));
        dec.stream(userMessages(), List.of(), null).collectList().block();
        assertThat(model.calls).hasSize(1);
        assertThat(model.calls.get(0)).hasSize(2);
        assertThat(model.calls.get(0).get(1).getTextContent())
            .contains("create-mission").doesNotContain("create-template");
        assertThat(usage).containsExactly(TENANT + ":create-mission");
    }

    @Test
    void 显式空数组消息不注入任何技能且不记审计() {
        CapturingModel model = new CapturingModel();
        List<String> usage = new ArrayList<>();
        String thread = "thr-q15-empty";
        AssistantSkillHolder.setMentioned(thread, List.of(), TENANT);
        SkillInjectModelDecorator dec = new SkillInjectModelDecorator(model, thread, 0,
            Map.of(), TENANT, "tenant", (t, s) -> usage.add(t + ":" + s));
        dec.stream(userMessages(), List.of(), null).collectList().block();
        assertThat(model.calls).hasSize(1);
        assertThat(model.calls.get(0)).hasSize(1);
        assertThat(model.calls.get(0)).extracting(Msg::getRole).containsExactly(MsgRole.USER);
        assertThat(usage).isEmpty();
    }

    @Test
    void 旧skillId单值契约降级仍可用且未知ID不注入() {
        CapturingModel model = new CapturingModel();
        String thread = "thr-q15-legacy";
        AssistantSkillHolder.clearMentioned(thread);
        AssistantSkillHolder.set(thread, "create-mission", TENANT);
        SkillInjectModelDecorator dec = new SkillInjectModelDecorator(model, thread, 0,
            Map.of(), TENANT, "tenant", null);
        dec.stream(userMessages(), List.of(), null).collectList().block();
        assertThat(model.calls.get(0)).hasSize(2);
        assertThat(model.calls.get(0).get(1).getTextContent()).contains("create-mission");

        AssistantSkillHolder.set(thread, "not-a-real-skill", TENANT);
        dec.stream(userMessages(), List.of(), null).collectList().block();
        assertThat(model.calls.get(1)).hasSize(1);
    }

    @Test
    void 适配器按本条forwardedProps覆盖mention与作用域_下一条清空() {
        var input1 = org.mockito.Mockito.mock(io.agentscope.core.agui.model.RunAgentInput.class);
        org.mockito.Mockito.when(input1.getThreadId()).thenReturn("thr-q15-sync");
        org.mockito.Mockito.when(input1.getForwardedProps()).thenReturn(
            Map.of("mentionedSkillIds", List.of("create-mission", "create-template"), "activeScope", "personal"));
        var ctx = org.mockito.Mockito.mock(io.agentscope.core.agent.RuntimeContext.class);
        org.mockito.Mockito.when(ctx.getUserId()).thenReturn("t:000000:1");
        AssistantRefreshGuardAdapterFactory.syncMentionedSkills(input1, ctx);
        assertThat(AssistantSkillHolder.mentionedIds("thr-q15-sync"))
            .containsExactly("create-mission", "create-template");
        assertThat(AssistantSkillHolder.scope("thr-q15-sync")).isEqualTo("personal");

        var input2 = org.mockito.Mockito.mock(io.agentscope.core.agui.model.RunAgentInput.class);
        org.mockito.Mockito.when(input2.getThreadId()).thenReturn("thr-q15-sync");
        org.mockito.Mockito.when(input2.getForwardedProps()).thenReturn(Map.of());
        AssistantRefreshGuardAdapterFactory.syncMentionedSkills(input2, ctx);
        assertThat(AssistantSkillHolder.mentionedIds("thr-q15-sync")).isEmpty();
        assertThat(AssistantSkillHolder.mentions("thr-q15-sync").present()).isFalse();
        assertThat(AssistantSkillHolder.scope("thr-q15-sync")).isEqualTo("tenant");
    }
}
