package com.smartdock.risk;

import com.smartdock.risk.domain.RiskRule;
import com.smartdock.risk.mapper.RiskRuleMapper;
import com.smartdock.risk.service.RiskTenantProvisioningHandler;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("dev")
class RiskTenantProvisioningHandlerUnitTest {

    @Test
    void shouldCloneDefaultTenantRulesTheFirstTimeTheRiskModuleOpens() {
        RiskRuleMapper mapper = mock(RiskRuleMapper.class);
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectList(any())).thenReturn(List.of(
            rule(101L, "SENSITIVE_WORD", "EVENT", 2, 60),
            rule(102L, "REPORTED", "EVENT", 5, 1440),
            rule(103L, "LOGIN_FAIL", "EVENT", 3, 60),
            rule(104L, "HIGH_FREQ_API", "EVENT", 4, 5),
            rule(105L, "UPLOAD_ABUSE", "EVENT", 6, 60),
            rule(106L, "GLOBAL", "GLOBAL", 0, 60)
        ));
        when(mapper.insertBatch(any())).thenReturn(true);

        new RiskTenantProvisioningHandler(mapper).provision("613419");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RiskRule>> captor = ArgumentCaptor.forClass(List.class);
        verify(mapper).insertBatch(captor.capture());
        List<RiskRule> inserted = captor.getValue();

        assertThat(inserted).hasSize(6);
        assertThat(inserted).allSatisfy(rule -> {
            assertThat(rule.getRuleId()).isNull();
            assertThat(rule.getTenantId()).isEqualTo("613419");
            assertThat(rule.getCreateBy()).isNull();
            assertThat(rule.getCreateTime()).isNull();
            assertThat(rule.getUpdateBy()).isNull();
            assertThat(rule.getUpdateTime()).isNull();
        });
        assertThat(inserted)
            .extracting(RiskRule::getEventType, RiskRule::getRuleScope)
            .containsExactlyInAnyOrder(
                org.assertj.core.groups.Tuple.tuple("SENSITIVE_WORD", "EVENT"),
                org.assertj.core.groups.Tuple.tuple("REPORTED", "EVENT"),
                org.assertj.core.groups.Tuple.tuple("LOGIN_FAIL", "EVENT"),
                org.assertj.core.groups.Tuple.tuple("HIGH_FREQ_API", "EVENT"),
                org.assertj.core.groups.Tuple.tuple("UPLOAD_ABUSE", "EVENT"),
                org.assertj.core.groups.Tuple.tuple("GLOBAL", "GLOBAL")
            );
    }

    @Test
    void shouldFailClosedWhenDefaultTenantHasNoRiskBaseline() {
        RiskRuleMapper mapper = mock(RiskRuleMapper.class);
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> new RiskTenantProvisioningHandler(mapper).provision("613419"))
            .hasMessageContaining("默认租户未配置风控规则");
    }

    @Test
    void shouldFailTheModuleOpenWhenRiskBaselineCannotBeInserted() {
        RiskRuleMapper mapper = mock(RiskRuleMapper.class);
        when(mapper.selectCount(any())).thenReturn(0L);
        when(mapper.selectList(any())).thenReturn(List.of(
            rule(106L, "GLOBAL", "GLOBAL", 0, 60)
        ));
        when(mapper.insertBatch(any())).thenReturn(false);

        assertThatThrownBy(() -> new RiskTenantProvisioningHandler(mapper).provision("613419"))
            .hasMessageContaining("这次没有打开风控");
    }

    /** 关了再开不会补第二遍，也不会盖掉租户自己改过的规则 */
    @Test
    void shouldDoNothingWhenTheTenantAlreadyHasRules() {
        RiskRuleMapper mapper = mock(RiskRuleMapper.class);
        when(mapper.selectCount(any())).thenReturn(3L);

        new RiskTenantProvisioningHandler(mapper).provision("613419");

        verify(mapper, never()).selectList(any());
        verify(mapper, never()).insertBatch(any());
    }

    @Test
    void shouldBeBoundToTheRiskModule() {
        assertThat(new RiskTenantProvisioningHandler(mock(RiskRuleMapper.class)).moduleKey())
            .isEqualTo(ModuleKeys.RISK);
    }

    private RiskRule rule(Long id, String eventType, String scope, int weight, int windowMinutes) {
        RiskRule rule = new RiskRule();
        rule.setRuleId(id);
        rule.setTenantId("000000");
        rule.setEventType(eventType);
        rule.setRuleScope(scope);
        rule.setWeight(weight);
        rule.setEnabled("1");
        rule.setThresholdL1(20);
        rule.setThresholdL2(40);
        rule.setThresholdL3(60);
        rule.setThresholdL4(80);
        rule.setWindowMinutes(windowMinutes);
        rule.setDescription(eventType);
        return rule;
    }
}
