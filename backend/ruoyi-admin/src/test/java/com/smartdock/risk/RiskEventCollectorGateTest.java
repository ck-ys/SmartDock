package com.smartdock.risk;

import com.smartdock.risk.domain.RiskEvent;
import com.smartdock.risk.domain.RiskRule;
import com.smartdock.risk.domain.bo.RiskEventCommand;
import com.smartdock.risk.mapper.RiskEventMapper;
import com.smartdock.risk.mapper.RiskRuleMapper;
import com.smartdock.risk.mapper.RiskWhitelistMapper;
import com.smartdock.risk.service.RiskEventCollector;
import com.smartdock.risk.support.RiskBehaviorSink;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 风险事件采集器（@Async）的模块闸：风控关闭的租户不写 risk_event（连规则都不查）；
 * A 开 B 关时只落 A 的事件；状态读不出来按跳过处理，不影响业务主流程。
 *
 * @author smartdock
 */
@Tag("local")
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RiskEventCollectorGateTest {

    @Mock
    private RiskEventMapper eventMapper;

    @Mock
    private RiskRuleMapper ruleMapper;

    @Mock
    private RiskWhitelistMapper whitelistMapper;

    @Mock
    private RiskBehaviorSink behaviorSink;

    @Mock
    private ModuleGate moduleGate;

    @InjectMocks
    private RiskEventCollector collector;

    @Test
    void 风控关着时一条风险事件都不落库() {
        RiskRule rule = new RiskRule();
        rule.setWeight(2);
        when(ruleMapper.selectOne(any())).thenReturn(rule);

        collector.record(command("A"));

        verify(ruleMapper, never()).selectOne(any());
        verify(eventMapper, never()).insert(any(RiskEvent.class));
    }

    @Test
    void 只落开着风控的租户事件() {
        when(moduleGate.isEnabled("A", ModuleKeys.RISK)).thenReturn(true);
        when(moduleGate.isEnabled("B", ModuleKeys.RISK)).thenReturn(false);
        RiskRule rule = new RiskRule();
        rule.setWeight(2);
        when(ruleMapper.selectOne(any())).thenReturn(rule);
        when(whitelistMapper.selectCount(any())).thenReturn(0L);
        when(eventMapper.selectCount(any())).thenReturn(0L);

        collector.record(command("A"));
        collector.record(command("B"));

        ArgumentCaptor<RiskEvent> captor = ArgumentCaptor.forClass(RiskEvent.class);
        verify(eventMapper, times(1)).insert(captor.capture());
        assertEquals("A", captor.getValue().getTenantId());
    }

    @Test
    void 模块状态读不出来时跳过且不向外抛() {
        when(moduleGate.isEnabled(any(), eq(ModuleKeys.RISK)))
            .thenThrow(new ModuleGateException("db down", null));

        assertDoesNotThrow(() -> collector.record(command("A")));
        verify(eventMapper, never()).insert(any(RiskEvent.class));
    }

    private static RiskEventCommand command(String tenantId) {
        return new RiskEventCommand(
            tenantId,
            "SENSITIVE_WORD",
            "CHAT",
            7L,
            "127.0.0.1",
            "JUnit",
            99L,
            "hit",
            "gate:" + tenantId + ":client-1",
            new Date(),
            null);
    }
}
