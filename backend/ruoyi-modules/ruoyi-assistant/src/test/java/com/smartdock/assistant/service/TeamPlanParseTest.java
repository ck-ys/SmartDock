package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantExpertTeam;
import com.smartdock.assistant.domain.model.AssistantExpertTeamMember;
import com.smartdock.assistant.domain.model.AssistantExpertTeamRun;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.engine.core.AssistantTeamPlanSignal;
import com.smartdock.assistant.engine.core.SubagentParentSnapshotRegistry;
import com.smartdock.assistant.engine.subagent.SubagentRunnerService;
import com.smartdock.assistant.engine.tools.SubmitTeamPlanTools;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamMemberMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamRunMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.domain.gateway.ReadOnlyAgentGateway;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.system.service.ISysPermissionService;
import org.dromara.system.service.ISysUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * submit_team_plan 入参校验 + submitPlan 服务校验 + 旧 pending 作废（计划 §7.3 / §7.4 / §9.1-3、9）。
 */
@Tag("local")
class TeamPlanParseTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final String THREAD = "th-team";
    private static final long TEAM_ID = 10L;

    private AssistantExpertTeamRunMapper teamRunMapper;
    private AssistantExpertTeamMapper teamMapper;
    private AssistantExpertTeamMemberMapper memberMapper;
    private AssistantSubagentDefMapper defMapper;
    private AssistantConversationMapper conversationMapper;
    private AssistantTeamPlanSignal planSignal;
    private AssistantExpertTeamRunService service;

    private final Map<Long, AssistantSubagentDef> defs = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        teamRunMapper = mock(AssistantExpertTeamRunMapper.class);
        teamMapper = mock(AssistantExpertTeamMapper.class);
        memberMapper = mock(AssistantExpertTeamMemberMapper.class);
        defMapper = mock(AssistantSubagentDefMapper.class);
        conversationMapper = mock(AssistantConversationMapper.class);
        planSignal = new AssistantTeamPlanSignal();
        service = new AssistantExpertTeamRunService(teamRunMapper, teamMapper, memberMapper, defMapper,
            conversationMapper, mock(AssistantSubagentRunMapper.class), mock(AssistantMessageMapper.class),
            mock(AssistantExpertService.class), mock(AssistantExpertTeamService.class),
            mock(SubagentRunnerService.class), new SubagentParentSnapshotRegistry(),
            mock(ReadOnlyAgentGateway.class), planSignal, mock(ISysUserService.class),
            mock(ISysPermissionService.class));

        AssistantConversation conv = new AssistantConversation();
        conv.setId(77L);
        conv.setTenantId(TENANT);
        conv.setUserId(USER);
        conv.setThreadId(THREAD);
        conv.setTeamId(TEAM_ID);
        when(conversationMapper.selectByThread(TENANT, THREAD)).thenReturn(conv);

        AssistantExpertTeam team = new AssistantExpertTeam();
        team.setId(TEAM_ID);
        team.setTenantId(TENANT);
        team.setName("评审团");
        team.setLeadExpertId(1L);
        when(teamMapper.selectByIdTenant(TENANT, TEAM_ID)).thenReturn(team);
        when(memberMapper.listByTeam(TENANT, TEAM_ID)).thenReturn(List.of(member(2L, 0), member(3L, 1)));
        when(defMapper.selectByTenantAndIds(eq(TENANT), any(Collection.class))).thenAnswer(inv -> {
            Collection<?> ids = inv.getArgument(1);
            List<AssistantSubagentDef> out = new ArrayList<>();
            for (Object id : ids) {
                AssistantSubagentDef d = defs.get(((Number) id).longValue());
                if (d != null) {
                    out.add(d);
                }
            }
            return out;
        });
        defs.put(1L, def(1L, "主理人", "#111111"));
        defs.put(2L, def(2L, "合同专家", "#222222"));
        defs.put(3L, def(3L, "制度专家", "#333333"));
        when(teamRunMapper.insertOne(any(AssistantExpertTeamRun.class))).thenReturn(1);
        when(teamRunMapper.cancelPendingByThread(TENANT, THREAD, "已改计划")).thenReturn(1);
    }

    private static AssistantSubagentDef def(long id, String name, String color) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(id);
        d.setTenantId(TENANT);
        d.setSlug("slug-" + id);
        d.setName(name);
        d.setColor(color);
        d.setIcon("icon-" + id);
        d.setVersion(3);
        d.setPublishStatus("shared");
        d.setEnabled("1");
        d.setDelFlag("0");
        d.setPublishedSnapshot("{\"slug\":\"slug-" + id + "\"}");
        d.setSnapshotSha256("hash-" + id);
        return d;
    }

    private static AssistantExpertTeamMember member(long expertId, int sort) {
        AssistantExpertTeamMember m = new AssistantExpertTeamMember();
        m.setId(100L + expertId);
        m.setTenantId(TENANT);
        m.setTeamId(TEAM_ID);
        m.setExpertId(expertId);
        m.setSort(sort);
        return m;
    }

    // ------------------------------------------------------------------ 工具入参解析

    @Test
    void 解析steps_合法数组() {
        List<AssistantExpertTeamRunService.SubmitStep> steps =
            SubmitTeamPlanTools.parseSteps("[{\"expertId\":\"2\",\"task\":\" 审合同 \"},{\"expertId\":3,\"task\":\"查制度\"}]");
        assertThat(steps).hasSize(2);
        assertThat(steps.get(0).expertId()).isEqualTo(2L);
        assertThat(steps.get(0).task()).isEqualTo("审合同");
        assertThat(steps.get(1).expertId()).isEqualTo(3L);
    }

    @Test
    void 解析steps_0步或超过8步或非数组都拒绝() {
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps("[]"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("至少安排 1 位成员");
        StringBuilder nine = new StringBuilder("[");
        for (int i = 1; i <= 9; i++) {
            if (i > 1) {
                nine.append(',');
            }
            nine.append("{\"expertId\":").append(i).append(",\"task\":\"任务").append(i).append("\"}");
        }
        nine.append(']');
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps(nine.toString()))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("一次最多安排 8 位成员");
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps("not-json"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("不是合法 JSON");
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps("{\"expertId\":1}"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("要一个非空数组");
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps("[1]"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("必须是对象");
    }

    @Test
    void 解析steps_成员编号空任务或超长或重复都拒绝() {
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps("[{\"task\":\"审合同\"}]"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expertId");
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps("[{\"expertId\":\"abc\",\"task\":\"审合同\"}]"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("expertId");
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps("[{\"expertId\":2,\"task\":\"  \"}]"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("任务说明不能为空");
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps(
            "[{\"expertId\":2,\"task\":\"" + "字".repeat(4001) + "\"}]"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("任务说明最多 4000 字");
        assertThatThrownBy(() -> SubmitTeamPlanTools.parseSteps(
            "[{\"expertId\":2,\"task\":\"审合同\"},{\"expertId\":\"2\",\"task\":\"再看一遍\"}]"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("同一成员只能派一项任务");
    }

    // ------------------------------------------------------------------ submitPlan 服务校验

    @Test
    void submitPlan_校验成员归属主理人不能派自己重复成员空任务() {
        assertThatThrownBy(() -> service.submitPlan(TENANT, USER, THREAD, "run-1", null, List.of()))
            .isInstanceOf(ServiceException.class).hasMessageContaining("至少安排 1 位成员");
        assertThatThrownBy(() -> service.submitPlan(TENANT, USER, THREAD, "run-1", null,
            List.of(new AssistantExpertTeamRunService.SubmitStep(99L, "任务"))))
            .isInstanceOf(ServiceException.class).hasMessageContaining("不在当前专家团成员里");
        assertThatThrownBy(() -> service.submitPlan(TENANT, USER, THREAD, "run-1", null,
            List.of(new AssistantExpertTeamRunService.SubmitStep(1L, "任务"))))
            .isInstanceOf(ServiceException.class).hasMessageContaining("主理人不能把任务派给自己");
        assertThatThrownBy(() -> service.submitPlan(TENANT, USER, THREAD, "run-1", null,
            List.of(new AssistantExpertTeamRunService.SubmitStep(2L, "任务一"),
                new AssistantExpertTeamRunService.SubmitStep(2L, "任务二"))))
            .isInstanceOf(ServiceException.class).hasMessageContaining("同一成员只能派一项任务");
        assertThatThrownBy(() -> service.submitPlan(TENANT, USER, THREAD, "run-1", null,
            List.of(new AssistantExpertTeamRunService.SubmitStep(2L, "   "))))
            .isInstanceOf(ServiceException.class).hasMessageContaining("任务说明不能为空");
        assertThatThrownBy(() -> service.submitPlan(TENANT, USER, THREAD, "run-1", null,
            List.of(new AssistantExpertTeamRunService.SubmitStep(2L, "字".repeat(4001)))))
            .isInstanceOf(ServiceException.class).hasMessageContaining("任务说明最多 4000 字");
    }

    @Test
    void submitPlan_旧pending置cancelled已改计划_并插入新计划与发信号() {
        AssistantExpertTeamRunService.SubmitPlanResult result = service.submitPlan(TENANT, USER, THREAD,
            "run-parent", "这份合同能签吗", List.of(
                new AssistantExpertTeamRunService.SubmitStep(2L, "审合同"),
                new AssistantExpertTeamRunService.SubmitStep(3L, "查制度")));

        verify(teamRunMapper).cancelPendingByThread(TENANT, THREAD, "已改计划");
        ArgumentCaptor<AssistantExpertTeamRun> cap = ArgumentCaptor.forClass(AssistantExpertTeamRun.class);
        verify(teamRunMapper).insertOne(cap.capture());
        AssistantExpertTeamRun row = cap.getValue();
        assertThat(row.getId()).isNotNull();
        assertThat(row.getStatus()).isEqualTo("pending_confirm");
        assertThat(row.getTenantId()).isEqualTo(TENANT);
        assertThat(row.getUserId()).isEqualTo(USER);
        assertThat(row.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(row.getTeamName()).isEqualTo("评审团");
        assertThat(row.getParentThreadId()).isEqualTo(THREAD);
        assertThat(row.getParentRunId()).isEqualTo("run-parent");
        assertThat(row.getQuestion()).isEqualTo("这份合同能签吗");
        assertThat(row.getPlanJson()).contains("合同专家").contains("审合同")
            .contains("制度专家").contains("查制度").contains("#222222");
        assertThat(result.teamRunId()).isEqualTo(row.getId());
        assertThat(result.teamName()).isEqualTo("评审团");
        assertThat(result.memberNames()).containsExactly("合同专家", "制度专家");

        AssistantTeamPlanSignal.TeamPlanPayload payload = planSignal.take(TENANT, USER, THREAD);
        assertThat(payload).isNotNull();
        assertThat(payload.teamRunId()).isEqualTo(String.valueOf(row.getId()));
        assertThat(payload.teamId()).isEqualTo(String.valueOf(TEAM_ID));
        assertThat(payload.teamName()).isEqualTo("评审团");
        assertThat(payload.leadName()).isEqualTo("主理人");
        assertThat(payload.members()).hasSize(2);
        assertThat(payload.members().get(0).expertId()).isEqualTo("2");
        assertThat(payload.members().get(0).name()).isEqualTo("合同专家");
        assertThat(payload.members().get(0).task()).isEqualTo("审合同");
        assertThat(payload.members().get(0).version()).isEqualTo(3);
        assertThat(payload.question()).isEqualTo("这份合同能签吗");
    }

    @Test
    void 工具成功返回人话_失败返回拒绝原因() {
        SubmitTeamPlanTools tool = new SubmitTeamPlanTools(service,
            new ToolIdentity(USER, TENANT, 2, null), THREAD, "run-parent");
        String ok = tool.submitTeamPlan(
            "[{\"expertId\":2,\"task\":\"审合同\"}]", "这份合同能签吗");
        assertThat(ok).contains("派工计划已生成，等待用户确认；确认前不会启动任何成员");
        assertThat(ok).contains("合同专家");

        String bad = tool.submitTeamPlan("[{\"expertId\":99,\"task\":\"审合同\"}]", null);
        assertThat(bad).contains("没有生成").contains("不在当前专家团成员里");
        String parseBad = tool.submitTeamPlan("[]", null);
        assertThat(parseBad).contains("没有生成");
    }

    @Test
    void 计划信号事务提交后才发出_回滚不残留() {
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            service.submitPlan(TENANT, USER, THREAD, "run-parent", "问题",
                List.of(new AssistantExpertTeamRunService.SubmitStep(2L, "审合同")));
            assertThat(planSignal.take(TENANT, USER, THREAD)).isNull();
            List<org.springframework.transaction.support.TransactionSynchronization> syncs =
                org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations();
            assertThat(syncs).isNotEmpty();
            for (org.springframework.transaction.support.TransactionSynchronization s : syncs) {
                s.afterCommit();
            }
            assertThat(planSignal.take(TENANT, USER, THREAD)).isNotNull();
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
