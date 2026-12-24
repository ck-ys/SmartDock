package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.service.AssistantActionService;
import io.agentscope.core.agui.adapter.AguiAdapterConfig;
import io.agentscope.core.agui.adapter.strategy.AguiStreamContext;
import io.agentscope.core.agui.event.AguiEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 专家团计划信号仓（计划 §7.4）：submit 后同线程 take 一次即取走；过期取不到；空入参忽略；上限淘汰最旧。
 */
@Tag("local")
class AssistantTeamPlanSignalTest {

    private static AssistantTeamPlanSignal.TeamPlanPayload payload(String teamRunId) {
        return new AssistantTeamPlanSignal.TeamPlanPayload(teamRunId, "10", "评审团", "主理人",
            List.of(new AssistantTeamPlanSignal.PlanMember("2", "合同专家", "#222", "i2", "审合同", 3)), "问题");
    }

    @Test
    void 提交后取一次即消费() {
        AssistantTeamPlanSignal signal = new AssistantTeamPlanSignal();
        signal.submit("t1", 7L, "th-1", payload("55"));
        AssistantTeamPlanSignal.TeamPlanPayload got = signal.take("t1", 7L, "th-1");
        assertThat(got).isNotNull();
        assertThat(got.teamRunId()).isEqualTo("55");
        assertThat(got.members()).hasSize(1);
        assertThat(got.members().get(0).version()).isEqualTo(3);
        assertThat(signal.take("t1", 7L, "th-1")).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void 事件转发team_plan带上成员版本() {
        AssistantTeamPlanSignal signal = new AssistantTeamPlanSignal();
        signal.submit("t1", 7L, "th-ver", payload("55"));
        AssistantActionService actionService = org.mockito.Mockito.mock(AssistantActionService.class);
        com.smartdock.assistant.domain.model.AssistantRun runRow = new com.smartdock.assistant.domain.model.AssistantRun();
        runRow.setTenantId("t1");
        runRow.setUserId(7L);
        org.mockito.Mockito.when(actionService.findRun("run-ver")).thenReturn(runRow);
        AssistantEventEnricher enricher = new AssistantEventEnricher(
            null, null, null, null, null, actionService, null, null, null, null, null);
        enricher.setTeamPlanSignal(signal);
        AguiStreamContext ctx = new AguiStreamContext("th-ver", "run-ver",
            AguiAdapterConfig.builder().build());
        List<AguiEvent> events = new ArrayList<>(
            List.of(new AguiEvent.TextMessageContent("th-ver", "run-ver", "m1", "你好")));

        List<AguiEvent> out = enricher.enrich(null, events, ctx);

        assertThat(out).isNotEmpty();
        AguiEvent.Custom custom = (AguiEvent.Custom) out.get(0);
        assertThat(custom.name()).isEqualTo("team_plan");
        Map<String, Object> value = (Map<String, Object>) custom.value();
        List<Map<String, Object>> members = (List<Map<String, Object>>) value.get("members");
        assertThat(members).hasSize(1);
        assertThat(members.get(0).get("version")).isEqualTo(3);
    }

    @Test
    void 过期取不到() {
        AssistantTeamPlanSignal signal = new AssistantTeamPlanSignal(0L);
        signal.submit("t1", 7L, "th-2", payload("55"));
        assertThat(signal.take("t1", 7L, "th-2")).isNull();
    }

    @Test
    void 空线程或空载荷忽略() {
        AssistantTeamPlanSignal signal = new AssistantTeamPlanSignal();
        signal.submit(null, 7L, "th-1", payload("55"));
        signal.submit("t1", null, "th-1", payload("55"));
        signal.submit("t1", 7L, "  ", payload("55"));
        signal.submit("t1", 7L, "th-3", null);
        assertThat(signal.take("t1", 7L, null)).isNull();
        assertThat(signal.take("t1", 7L, "th-3")).isNull();
    }

    @Test
    void 超过上限淘汰最旧() {
        AssistantTeamPlanSignal signal = new AssistantTeamPlanSignal();
        for (int i = 0; i < 130; i++) {
            signal.submit("t1", 7L, "th-" + i, payload(String.valueOf(i)));
        }
        assertThat(signal.take("t1", 7L, "th-0")).isNull();
        assertThat(signal.take("t1", 7L, "th-1")).isNull();
        assertThat(signal.take("t1", 7L, "th-129")).isNotNull();
        assertThat(signal.take("t1", 7L, "th-2")).isNotNull();
    }

    @Test
    void 不同租户或用户同threadId互不串信号() {
        AssistantTeamPlanSignal signal = new AssistantTeamPlanSignal();
        signal.submit("t1", 7L, "shared-th", payload("101"));
        assertThat(signal.take("t2", 7L, "shared-th")).isNull();
        assertThat(signal.take("t1", 8L, "shared-th")).isNull();
        assertThat(signal.take("t1", 7L, "shared-th")).isNotNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void 事件转发优先按run台账的租户与用户取信号() {
        AssistantTeamPlanSignal signal = new AssistantTeamPlanSignal();
        signal.submit("t1", 7L, "th-owner", payload("77"));
        signal.submit("t2", 8L, "th-owner", payload("88"));
        AssistantActionService actionService = org.mockito.Mockito.mock(AssistantActionService.class);
        com.smartdock.assistant.domain.model.AssistantRun runRow = new com.smartdock.assistant.domain.model.AssistantRun();
        runRow.setTenantId("t1");
        runRow.setUserId(7L);
        org.mockito.Mockito.when(actionService.findRun("run-owner")).thenReturn(runRow);
        AssistantEventEnricher enricher = new AssistantEventEnricher(
            null, null, null, null, null, actionService, null, null, null, null, null);
        enricher.setTeamPlanSignal(signal);
        AguiStreamContext ctx = new AguiStreamContext("th-owner", "run-owner",
            AguiAdapterConfig.builder().build());
        List<AguiEvent> events = new ArrayList<>(
            List.of(new AguiEvent.TextMessageContent("th-owner", "run-owner", "m1", "hi")));
        List<AguiEvent> out = enricher.enrich(null, events, ctx);
        AguiEvent.Custom custom = (AguiEvent.Custom) out.get(0);
        Map<String, Object> value = (Map<String, Object>) custom.value();
        assertThat(value.get("teamRunId")).isEqualTo("77");
    }
}
