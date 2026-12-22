package com.smartdock.assistant.config;

import com.smartdock.assistant.service.AssistantExpertService;
import com.smartdock.assistant.service.TenantAvailabilityGate;
import org.dromara.system.domain.vo.SysTenantVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 预置专家种子启动器（专家模式一期）：租户清单为空跳过；空租户 id 跳过；
 * 单租户写入失败只 warn 不阻断后续租户；正常租户逐个调幂等种子入口。
 */
@Tag("local")
class AssistantExpertSeedRunnerTest {

    private final TenantAvailabilityGate gate = mock(TenantAvailabilityGate.class);
    private final AssistantExpertService expertService = mock(AssistantExpertService.class);
    private final AssistantExpertSeedRunner runner = new AssistantExpertSeedRunner(gate, expertService);

    private static SysTenantVo tenant(String id) {
        SysTenantVo vo = new SysTenantVo();
        vo.setTenantId(id);
        return vo;
    }

    @Test
    void 租户清单为空或null_直接跳过不调种子服务() {
        when(gate.listTenants()).thenReturn(null);
        runner.run(null);
        when(gate.listTenants()).thenReturn(List.of());
        runner.run(null);

        verifyNoInteractions(expertService);
    }

    @Test
    void 租户清单为空_必须打warn不能静默() {
        // 读租户清单失败时 TenantAvailabilityGate 会吞异常回空清单，和「真没有租户」分不开；
        // 跳过预置种子必须留 warn，否则部署后专家中心是空的却查不到任何线索（2026-12-22 R3-P2-01）
        ch.qos.logback.classic.Logger logger =
            (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(AssistantExpertSeedRunner.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> app =
            new ch.qos.logback.core.read.ListAppender<>();
        app.start();
        logger.addAppender(app);
        try {
            when(gate.listTenants()).thenReturn(List.of());
            runner.run(null);

            assertThat(app.list)
                .anySatisfy(e -> {
                    assertThat(e.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                    assertThat(e.getFormattedMessage()).contains("[ExpertSeed]").contains("跳过预置专家种子");
                });
        } finally {
            logger.detachAppender(app);
            app.stop();
        }
    }

    @Test
    void 跳过空租户id_单租户失败不阻断后续租户() {
        when(gate.listTenants()).thenReturn(java.util.Arrays.asList(
            null, tenant(null), tenant("  "), tenant("t1"), tenant("t2")));
        doThrow(new RuntimeException("seed boom")).when(expertService).seedBuiltinExperts("t1");

        runner.run(null);

        verify(expertService).seedBuiltinExperts("t1");
        verify(expertService).seedBuiltinExperts("t2");
        verify(expertService, never()).seedBuiltinExperts(null);
        verify(expertService, never()).seedBuiltinExperts("  ");
    }

    @Test
    void 正常租户逐个幂等写入_每个租户只调一次() {
        when(gate.listTenants()).thenReturn(List.of(tenant("t1"), tenant("t2"), tenant("t3")));

        runner.run(null);

        verify(expertService).seedBuiltinExperts("t1");
        verify(expertService).seedBuiltinExperts("t2");
        verify(expertService).seedBuiltinExperts("t3");
        verify(expertService, org.mockito.Mockito.times(3)).seedBuiltinExperts(anyString());
    }
}
