package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.engine.core.AssistantPlanSignal;
import com.smartdock.assistant.engine.core.AssistantRuntimeContextResolver;
import com.smartdock.assistant.engine.security.AssistantInputGuard;
import com.smartdock.assistant.engine.workspace.AssistantWorkspaceScopeResolver;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunIssueMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.support.AssistantPiiFilter;
import com.smartdock.shared.module.domain.ModuleGate;
import io.agentscope.core.agui.model.AguiMessage;
import io.agentscope.core.agui.model.RunAgentInput;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 线程绑定专家团（计划 §7.6）：forwardedProps.teamId 解析、主理人作为会话专家、
 * 与 expertId 冲突 400、PG 故障 503 fail-closed；RunLedgerService 新建写 team_id、
 * 草稿转正 CAS 补绑、正式会话换团/补绑 409。
 */
@Tag("local")
class AssistantTeamBindTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;
    private static final Long LEAD = 88L;
    private static final Long TEAM_ID = 10L;

    private final RunLedgerService ledger = mock(RunLedgerService.class);
    private final ConversationQueryService query = mock(ConversationQueryService.class);
    private final AssistantExpertTeamService teamService = mock(AssistantExpertTeamService.class);

    private AssistantRuntimeContextResolver resolver() {
        AssistantRuntimeContextResolver r = new AssistantRuntimeContextResolver(
            mock(AssistantAdmissionGate.class), mock(AssistantConfigService.class),
            mock(AssistantInputGuard.class), mock(AssistantDailyQuota.class), ledger, query,
            mock(AssistantUserQuotaService.class), mock(AssistantTitleService.class),
            mock(ThreadSessionManager.class), mock(AssistantModelSettingService.class),
            mock(AssistantConfigService.class), mock(AssistantModelFactory.class), mock(ConfigService.class),
            mock(com.smartdock.service.IAiSearchService.class), mock(AssistantPlanSignal.class),
            mock(AssistantSkillUsageService.class), mock(ModuleGate.class),
            mock(AssistantFullAccessTicketService.class));
        r.setExpertTeamService(teamService);
        return r;
    }

    private static Object callPersist(AssistantRuntimeContextResolver resolver, RunAgentInput input) {
        try {
            Method m = AssistantRuntimeContextResolver.class.getDeclaredMethod("persistUserSide",
                String.class, Long.class, RunAgentInput.class);
            m.setAccessible(true);
            return m.invoke(resolver, TENANT, USER, input);
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw new RuntimeException(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static RunAgentInput input(String thread, Map<String, Object> props) {
        return RunAgentInput.builder()
            .threadId(thread).runId("run-1")
            .messages(List.of(AguiMessage.userMessage("m1", "帮我审这份合同")))
            .forwardedProps(props)
            .build();
    }

    @Test
    void 首条带teamId_取主理人为会话专家并透传teamId() {
        when(teamService.bindTeam(TENANT, TEAM_ID)).thenReturn(LEAD);
        when(query.conversationByThread(TENANT, "th-team")).thenReturn(null);

        callPersist(resolver(), input("th-team", Map.of("teamId", "10")));

        verify(ledger).persistUserRound(eq(TENANT), eq(USER), eq("th-team"), eq("run-1"),
            any(), any(), isNull(), eq(LEAD), eq(TEAM_ID));
    }

    @Test
    void 同时带teamId与一致expertId_放行_不一致则400() {
        when(teamService.bindTeam(TENANT, TEAM_ID)).thenReturn(LEAD);
        callPersist(resolver(), input("th-team", Map.of("teamId", "10", "expertId", "88")));
        verify(ledger).persistUserRound(eq(TENANT), eq(USER), eq("th-team"), eq("run-1"),
            any(), any(), isNull(), eq(LEAD), eq(TEAM_ID));

        assertThatThrownBy(() -> callPersist(resolver(), input("th-team2", Map.of("teamId", "10", "expertId", "99"))))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("专家团参数与专家不一致，请重新选择");
    }

    @Test
    void 非法teamId_400不静默当普通会话() {
        assertThatThrownBy(() -> callPersist(resolver(), input("th-bad", Map.of("teamId", "abc"))))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("专家团参数不合法，请重新选择专家团");
        assertThatThrownBy(() -> callPersist(resolver(), input("th-bad", Map.of("teamId", 0))))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("专家团参数不合法，请重新选择专家团");
        verify(ledger, never()).persistUserRound(any(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 带teamId遇PG故障_503专家团配置暂不可用() {
        when(teamService.bindTeam(TENANT, TEAM_ID)).thenReturn(LEAD);
        when(ledger.persistUserRound(eq(TENANT), eq(USER), eq("th-team"), eq("run-1"),
            any(), any(), isNull(), eq(LEAD), eq(TEAM_ID)))
            .thenThrow(new DataAccessResourceFailureException("pg down"));

        assertThatThrownBy(() -> callPersist(resolver(), input("th-team", Map.of("teamId", "10"))))
            .isInstanceOf(ServiceException.class)
            .satisfies(t -> {
                ServiceException e = (ServiceException) t;
                assertThat(e.getCode()).isEqualTo(503);
                assertThat(e.getMessage()).isEqualTo("专家团配置暂不可用，请稍后重试");
            });
    }

    // ------------------------------------------------------------------ RunLedgerService 落库

    private AssistantConversationMapper convMapper;
    private AssistantRunMapper runMapper;

    private RunLedgerService realLedger() {
        convMapper = mock(AssistantConversationMapper.class);
        runMapper = mock(AssistantRunMapper.class);
        RunLedgerService svc = new RunLedgerService(convMapper,
            mock(AssistantMessageMapper.class), runMapper, mock(AssistantRunIssueMapper.class),
            mock(AssistantPiiFilter.class), mock(com.smartdock.assistant.domain.gateway.InstanceIdentityGateway.class),
            mock(MessageWriteService.class), mock(AssistantWorkspaceScopeResolver.class),
            mock(io.agentscope.harness.agent.workspace.WorkspaceManager.class));
        AssistantExpertService expertService = mock(AssistantExpertService.class);
        when(expertService.bindExpert(TENANT, LEAD)).thenReturn(LEAD);
        svc.setExpertService(expertService);
        when(runMapper.insertIgnoreRun(any())).thenReturn(1);
        when(runMapper.selectByRunId("run-1")).thenReturn(null);
        when(runMapper.countOtherRunning(TENANT, "th-team", USER, "run-1")).thenReturn(0);
        return svc;
    }

    private static AssistantConversation conv(String thread, String draft, Long expertId, Long teamId) {
        AssistantConversation c = new AssistantConversation();
        c.setId(77L);
        c.setTenantId(TENANT);
        c.setUserId(USER);
        c.setThreadId(thread);
        c.setIsDraft(draft);
        c.setStatus("ACTIVE");
        c.setDelFlag("0");
        c.setExpertId(expertId);
        c.setTeamId(teamId);
        return c;
    }

    @Test
    void 新建会话写入teamId() {
        RunLedgerService svc = realLedger();
        when(convMapper.selectByThread(TENANT, "th-team")).thenReturn(null,
            conv("th-team", "0", LEAD, TEAM_ID));

        svc.persistUserRound(TENANT, USER, "th-team", "run-1", "标题", "内容", null, LEAD, TEAM_ID);

        ArgumentCaptor<AssistantConversation> cap = ArgumentCaptor.forClass(AssistantConversation.class);
        verify(convMapper).insertIgnoreThread(cap.capture());
        assertThat(cap.getValue().getTeamId()).isEqualTo(TEAM_ID);
        assertThat(cap.getValue().getExpertId()).isEqualTo(LEAD);
    }

    @Test
    void 正式会话已绑其他团_409不能更换() {
        RunLedgerService svc = realLedger();
        when(convMapper.selectByThread(TENANT, "th-team")).thenReturn(conv("th-team", "0", LEAD, 20L));

        assertThatThrownBy(() -> svc.persistUserRound(TENANT, USER, "th-team", "run-1", "标题", "内容",
            null, LEAD, TEAM_ID))
            .isInstanceOf(ServiceException.class)
            .satisfies(t -> {
                ServiceException e = (ServiceException) t;
                assertThat(e.getCode()).isEqualTo(409);
                assertThat(e.getMessage()).isEqualTo("会话已绑定的专家团不能更换，请新建任务");
            });
        verify(convMapper, never()).insertIgnoreThread(any());
    }

    @Test
    void 正式无团队会话首条补绑_409该会话已绑定其他设置() {
        RunLedgerService svc = realLedger();
        when(convMapper.selectByThread(TENANT, "th-team")).thenReturn(conv("th-team", "0", LEAD, null));

        assertThatThrownBy(() -> svc.persistUserRound(TENANT, USER, "th-team", "run-1", "标题", "内容",
            null, LEAD, TEAM_ID))
            .isInstanceOf(ServiceException.class)
            .satisfies(t -> {
                ServiceException e = (ServiceException) t;
                assertThat(e.getCode()).isEqualTo(409);
                assertThat(e.getMessage()).isEqualTo("该会话已绑定其他设置，请新建任务");
            });
    }

    @Test
    void 草稿转正_CAS补绑teamId() {
        RunLedgerService svc = realLedger();
        AssistantConversation draft = conv("th-draft", "1", null, null);
        when(convMapper.selectByThread(TENANT, "th-draft")).thenReturn(draft);
        when(convMapper.promoteDraft(eq(TENANT), eq(USER), eq("th-draft"), any())).thenReturn(1);
        when(convMapper.update(isNull(), any())).thenReturn(1);

        svc.persistUserRound(TENANT, USER, "th-draft", "run-1", "标题", "内容", null, LEAD, TEAM_ID);

        assertThat(draft.getTeamId()).isEqualTo(TEAM_ID);
        assertThat(draft.getExpertId()).isEqualTo(LEAD);
        verify(convMapper, times(2)).update(isNull(), any());
    }
}
