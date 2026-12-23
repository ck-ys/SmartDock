package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.engine.security.AssistantInputGuard;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import com.smartdock.assistant.infrastructure.AssistantModelFactory;
import com.smartdock.assistant.query.ConversationQueryService;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantFullAccessTicketService;
import com.smartdock.assistant.service.AssistantModelSettingService;
import com.smartdock.assistant.service.AssistantSkillUsageService;
import com.smartdock.assistant.service.AssistantTitleService;
import com.smartdock.assistant.service.AssistantUserQuotaService;
import com.smartdock.assistant.service.RunLedgerService;
import com.smartdock.assistant.support.ExpertIdParser;
import com.smartdock.shared.module.domain.ModuleGate;
import io.agentscope.core.agui.model.AguiMessage;
import io.agentscope.core.agui.model.RunAgentInput;
import io.agentscope.spring.boot.agui.common.ThreadSessionManager;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 首条消息 forwardedProps.expertId → RunLedgerService.persistUserRound（专家模式一期）。
 * 合法值透传；空白视同未携带；带了却解析不出（非数字 / 非正 / 带小数部分的数）明确 400——不静默当普通会话
 * （2026-12-22 收紧：原先按未携带处理并 warn，界面显示已选专家而会话按普通会话跑）。
 */
@Tag("local")
class AssistantRuntimeExpertForwardTest {

    private static final String TENANT = "t1";
    private static final Long USER = 7L;

    private final RunLedgerService ledger = mock(RunLedgerService.class);
    private final ConversationQueryService query = mock(ConversationQueryService.class);
    private final AssistantTitleService titleService = mock(AssistantTitleService.class);

    private AssistantRuntimeContextResolver resolver() {
        return new AssistantRuntimeContextResolver(
            mock(AssistantAdmissionGate.class),
            mock(AssistantConfigService.class),
            mock(AssistantInputGuard.class),
            mock(AssistantDailyQuota.class),
            ledger,
            query,
            mock(AssistantUserQuotaService.class),
            titleService,
            mock(ThreadSessionManager.class),
            mock(AssistantModelSettingService.class),
            mock(AssistantConfigService.class),
            mock(AssistantModelFactory.class),
            mock(ConfigService.class),
            mock(com.smartdock.service.IAiSearchService.class),
            mock(AssistantPlanSignal.class),
            mock(AssistantSkillUsageService.class),
            mock(ModuleGate.class),
            mock(AssistantFullAccessTicketService.class));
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

    @Test
    void forwardedProps带expertId_透传到persistUserRound() {
        RunAgentInput input = RunAgentInput.builder()
            .threadId("th-expert").runId("run-1")
            .messages(List.of(AguiMessage.userMessage("m1", "你好")))
            .forwardedProps(Map.of("expertId", 88L))
            .build();
        when(query.conversationByThread(TENANT, "th-expert")).thenReturn(null);

        callPersist(resolver(), input);

        verify(ledger).persistUserRound(eq(TENANT), eq(USER), eq("th-expert"), eq("run-1"),
            any(), any(), isNull(), eq(88L));
    }

    @Test
    void 未带expertId_仍走原7参重载保持旧行为() {
        RunAgentInput input = RunAgentInput.builder()
            .threadId("th-plain").runId("run-2")
            .messages(List.of(AguiMessage.userMessage("m1", "你好")))
            .forwardedProps(Map.of())
            .build();
        when(query.conversationByThread(TENANT, "th-plain")).thenReturn(null);

        callPersist(resolver(), input);

        verify(ledger).persistUserRound(eq(TENANT), eq(USER), eq("th-plain"), eq("run-2"),
            any(), any(), isNull());
    }

    @Test
    void 带expertId遇PG故障_503failClosed不再warn后继续() {
        RunAgentInput input = RunAgentInput.builder()
            .threadId("th-expert").runId("run-1")
            .messages(List.of(AguiMessage.userMessage("m1", "你好")))
            .forwardedProps(Map.of("expertId", 88L))
            .build();
        when(query.conversationByThread(TENANT, "th-expert")).thenReturn(null);
        when(ledger.persistUserRound(eq(TENANT), eq(USER), eq("th-expert"), eq("run-1"),
            any(), any(), isNull(), eq(88L)))
            .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("pg down"));

        Throwable t = org.assertj.core.api.Assertions.catchThrowable(() -> callPersist(resolver(), input));

        assertThat(t).isInstanceOf(org.dromara.common.core.exception.ServiceException.class);
        org.dromara.common.core.exception.ServiceException e =
            (org.dromara.common.core.exception.ServiceException) t;
        assertThat(e.getCode()).isEqualTo(503);
        assertThat(e.getMessage()).isEqualTo("专家配置暂不可用，请稍后重试");
    }

    @Test
    void 同时带folderId与expertId遇PG故障_按项目工作区503口径() {
        RunAgentInput input = RunAgentInput.builder()
            .threadId("th-both").runId("run-1")
            .messages(List.of(AguiMessage.userMessage("m1", "你好")))
            .forwardedProps(Map.of("expertId", 88L, "folderId", 66L))
            .build();
        when(query.conversationByThread(TENANT, "th-both")).thenReturn(null);
        when(ledger.persistUserRound(eq(TENANT), eq(USER), eq("th-both"), eq("run-1"),
            any(), any(), eq(66L), eq(88L)))
            .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("pg down"));

        Throwable t = org.assertj.core.api.Assertions.catchThrowable(() -> callPersist(resolver(), input));

        assertThat(t).isInstanceOf(org.dromara.common.core.exception.ServiceException.class);
        org.dromara.common.core.exception.ServiceException e =
            (org.dromara.common.core.exception.ServiceException) t;
        assertThat(e.getCode()).isEqualTo(503);
        assertThat(e.getMessage()).isEqualTo("项目工作区暂不可用，请稍后重试");
    }

    @Test
    void 专家绑定业务异常原样上抛_不转成503() {
        RunAgentInput input = RunAgentInput.builder()
            .threadId("th-expert").runId("run-1")
            .messages(List.of(AguiMessage.userMessage("m1", "你好")))
            .forwardedProps(Map.of("expertId", 88L))
            .build();
        when(query.conversationByThread(TENANT, "th-expert")).thenReturn(null);
        when(ledger.persistUserRound(eq(TENANT), eq(USER), eq("th-expert"), eq("run-1"),
            any(), any(), isNull(), eq(88L)))
            .thenThrow(new org.dromara.common.core.exception.ServiceException("这位专家已不可用，请重新选择", 400));

        Throwable t = org.assertj.core.api.Assertions.catchThrowable(() -> callPersist(resolver(), input));

        assertThat(t).isInstanceOf(org.dromara.common.core.exception.ServiceException.class);
        org.dromara.common.core.exception.ServiceException e =
            (org.dromara.common.core.exception.ServiceException) t;
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).isEqualTo("这位专家已不可用，请重新选择");
    }

    @Test
    void 非法expertId_明确400_不静默当成普通会话() {
        // 界面显示「已选专家」而会话按普通会话跑，是最难被发现的一种错；带了但解析不出就拒绝
        RunAgentInput input = RunAgentInput.builder()
            .threadId("th-bad").runId("run-1")
            .messages(List.of(AguiMessage.userMessage("m1", "你好")))
            .forwardedProps(Map.of("expertId", "abc"))
            .build();
        when(query.conversationByThread(TENANT, "th-bad")).thenReturn(null);

        Throwable t = org.assertj.core.api.Assertions.catchThrowable(() -> callPersist(resolver(), input));

        assertThat(t).isInstanceOf(org.dromara.common.core.exception.ServiceException.class);
        org.dromara.common.core.exception.ServiceException e =
            (org.dromara.common.core.exception.ServiceException) t;
        assertThat(e.getCode()).isEqualTo(400);
        assertThat(e.getMessage()).isEqualTo("专家参数不合法，请重新选择专家");
        org.mockito.Mockito.verifyNoInteractions(ledger);
    }

    @Test
    void 非正与小数expertId_同样400() {
        for (Object bad : List.of("0", "-1", "1.5", 88.5, true)) {
            RunAgentInput input = RunAgentInput.builder()
                .threadId("th-bad").runId("run-1")
                .messages(List.of(AguiMessage.userMessage("m1", "你好")))
                .forwardedProps(Map.of("expertId", bad))
                .build();
            when(query.conversationByThread(TENANT, "th-bad")).thenReturn(null);

            Throwable t = org.assertj.core.api.Assertions.catchThrowable(() -> callPersist(resolver(), input));

            assertThat(t).as("expertId=%s", bad).isInstanceOf(org.dromara.common.core.exception.ServiceException.class);
            assertThat(((org.dromara.common.core.exception.ServiceException) t).getCode()).isEqualTo(400);
        }
        org.mockito.Mockito.verifyNoInteractions(ledger);
    }

    @Test
    void 空字符串或空白expertId_视同未携带() {
        for (String blank : List.of("", "  ")) {
            RunAgentInput input = RunAgentInput.builder()
                .threadId("th-blank").runId("run-2")
                .messages(List.of(AguiMessage.userMessage("m1", "你好")))
                .forwardedProps(Map.of("expertId", blank))
                .build();
            when(query.conversationByThread(TENANT, "th-blank")).thenReturn(null);

            callPersist(resolver(), input);
        }

        verify(ledger, org.mockito.Mockito.times(2)).persistUserRound(
            eq(TENANT), eq(USER), eq("th-blank"), eq("run-2"), any(), any(), isNull());
    }

    // ---- 2026-12-22 补：数组 / 对象 / 科学计数法 / 溢出 / 特殊浮点 / 合法字符串与 88.0 ----

    @Test
    void 数组对象科学计数与溢出expertId_一律明确400且不触达账本() {
        List<Object> bad = List.of(
            List.of(1L),
            Map.of("id", 1L),
            "1e3",
            "9223372036854775808",
            "-9223372036854775809",
            new java.math.BigDecimal("1e30"),
            Double.NaN,
            Double.POSITIVE_INFINITY,
            new Object[0]);
        for (Object raw : bad) {
            RunAgentInput input = RunAgentInput.builder()
                .threadId("th-bad").runId("run-1")
                .messages(List.of(AguiMessage.userMessage("m1", "你好")))
                .forwardedProps(Map.of("expertId", raw))
                .build();
            when(query.conversationByThread(TENANT, "th-bad")).thenReturn(null);

            Throwable t = org.assertj.core.api.Assertions.catchThrowable(() -> callPersist(resolver(), input));

            assertThat(t).as("expertId=%s", raw)
                .isInstanceOf(org.dromara.common.core.exception.ServiceException.class);
            org.dromara.common.core.exception.ServiceException e =
                (org.dromara.common.core.exception.ServiceException) t;
            assertThat(e.getCode()).as("expertId=%s", raw).isEqualTo(400);
            assertThat(e.getMessage()).isEqualTo("专家参数不合法，请重新选择专家");
        }
        org.mockito.Mockito.verifyNoInteractions(ledger);
    }

    @Test
    void 合法expertId字符串或整数值数字_透传同一id() {
        List<Object> valid = List.of("88", 88, 88L, 88.0d);
        for (Object raw : valid) {
            RunAgentInput input = RunAgentInput.builder()
                .threadId("th-ok").runId("run-2")
                .messages(List.of(AguiMessage.userMessage("m1", "你好")))
                .forwardedProps(Map.of("expertId", raw))
                .build();
            when(query.conversationByThread(TENANT, "th-ok")).thenReturn(null);

            callPersist(resolver(), input);
        }

        verify(ledger, org.mockito.Mockito.times(4)).persistUserRound(eq(TENANT), eq(USER),
            eq("th-ok"), eq("run-2"), any(), any(), isNull(), eq(88L));
    }

    @Test
    void 带正号与前导零的expertId字符串_当前按Long宽松解析透传() {
        // 记录现行口径：ExpertIdParser 用 Long.parseLong，接受 "+5" 与 "088"（见 F2 报告观察项）
        for (Object raw : List.of("+5", "088")) {
            long expected = raw.toString().startsWith("+") ? 5L : 88L;
            RunAgentInput input = RunAgentInput.builder()
                .threadId("th-loose").runId("run-2")
                .messages(List.of(AguiMessage.userMessage("m1", "你好")))
                .forwardedProps(Map.of("expertId", raw))
                .build();
            when(query.conversationByThread(TENANT, "th-loose")).thenReturn(null);

            callPersist(resolver(), input);

            verify(ledger).persistUserRound(eq(TENANT), eq(USER), eq("th-loose"), eq("run-2"),
                any(), any(), isNull(), eq(expected));
        }
    }

    @Test
    void expertId解析_只认正整数字符串或数字_非法返回null() {
        assertThat(ExpertIdParser.parse("88")).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(88L)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(88)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(88.0)).isEqualTo(88L);
        assertThat(ExpertIdParser.parse(null)).isNull();
        assertThat(ExpertIdParser.parse("")).isNull();
        assertThat(ExpertIdParser.parse(" ")).isNull();
        assertThat(ExpertIdParser.parse("0")).isNull();
        assertThat(ExpertIdParser.parse("-1")).isNull();
        assertThat(ExpertIdParser.parse("abc")).isNull();
        assertThat(ExpertIdParser.parse("1.5")).isNull();
        assertThat(ExpertIdParser.parse(88.5)).isNull();
        assertThat(ExpertIdParser.parse(true)).isNull();
    }
}
