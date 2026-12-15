package org.dromara.test.billing;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.assistant.infrastructure.AssistantDailyQuota;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 平台转向 §3.4.4 / 工单 B3 §7-4：日限额闸的「计费关」旁路。
 *
 * <p>钉两件事：① 计费关 → 日预算 / 个人积分上限直接放行，账本一次不读；
 * ② 计费开 + 账本读失败 → <b>放行</b>（仓内现状：读失败不把已过闸的用户挡在门外；
 * 工单 §3.1 写的「读失败默认拒绝」与代码不一致，以代码为准并已在交付说明登记）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class AssistantDailyQuotaBypassTest {

    private static final String TENANT = "000000";
    private static final long USER = 9100000001L;

    @Test
    void 计费关闭_日预算与个人积分上限直接放行且不读账本() {
        BillingGate gate = mock(BillingGate.class);
        when(gate.isOpen(TENANT)).thenReturn(false);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        AssistantDailyQuota quota = new AssistantDailyQuota(jdbcTemplate, gate);

        assertThatCode(() -> quota.checkBudget(TENANT, new BigDecimal("50")))
            .doesNotThrowAnyException();
        assertThatCode(() -> quota.checkPersonalCredits(TENANT, USER, 100, "进门"))
            .doesNotThrowAnyException();
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void 计费关闭_日回合上限也放行() {
        BillingGate gate = mock(BillingGate.class);
        when(gate.isOpen(TENANT)).thenReturn(false);
        AssistantDailyQuota quota = new AssistantDailyQuota(mock(JdbcTemplate.class), gate);

        assertThatCode(() -> quota.tryTurn(TENANT, USER, 5)).doesNotThrowAnyException();
    }

    @Test
    void 计费关闭_租户急停仍生效() {
        BillingGate gate = mock(BillingGate.class);
        when(gate.isOpen(TENANT)).thenReturn(false);
        AssistantDailyQuota quota = new AssistantDailyQuota(mock(JdbcTemplate.class), gate);

        // limit<=0 是管理员显式急停，不属于计费限额，计费关也照拦
        assertThatThrownBy(() -> quota.tryTurn(TENANT, USER, 0))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("临时停用");
    }

    @Test
    void 计费开启_账本读失败放行_现状不变() {
        BillingGate gate = mock(BillingGate.class);
        when(gate.isOpen(TENANT)).thenReturn(true);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(), any(), any(), any()))
            .thenThrow(new RuntimeException("ledger down"));
        AssistantDailyQuota quota = new AssistantDailyQuota(jdbcTemplate, gate);

        // 读失败 → creditsUsedToday 返回 -1 → 本次放行（不误拦）
        assertThatCode(() -> quota.checkPersonalCredits(TENANT, USER, 100, "进门"))
            .doesNotThrowAnyException();
    }
}
