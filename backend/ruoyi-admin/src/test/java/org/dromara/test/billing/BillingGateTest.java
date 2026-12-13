package org.dromara.test.billing;

import com.smartdock.aibilling.service.BillingGate;
import com.smartdock.shared.module.domain.ModuleGate;
import com.smartdock.shared.module.domain.ModuleGateException;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 平台转向 §3.4.4 / 工单 B3 §3：计费闸的三条口径。
 *
 * <p>① 租户为空按关（调度线程没有上下文，调用方必须显式传 tenantId）；
 * ② 正常读库按 statusByModule 的 billing 值；③ 读不出来按开 + warn（读失败当关会白送额度，
 * 与工具面方向相反）。</p>
 *
 * @author smartdock
 */
@Tag("local")
class BillingGateTest {

    private final ModuleGate moduleGate = mock(ModuleGate.class);

    @Test
    void 空租户按关() {
        BillingGate gate = new BillingGate(moduleGate);
        assertThat(gate.isOpen(null)).isFalse();
        assertThat(gate.isOpen("  ")).isFalse();
    }

    @Test
    void 正常读库_按billing状态返回() {
        when(moduleGate.statusByModule("A")).thenReturn(Map.of(ModuleKeys.BILLING, false));
        when(moduleGate.statusByModule("B")).thenReturn(Map.of(ModuleKeys.BILLING, true));
        BillingGate gate = new BillingGate(moduleGate);

        assertThat(gate.isOpen("A")).isFalse();
        assertThat(gate.isOpen("B")).isTrue();
    }

    @Test
    void 状态读不出来_按开处理不白送额度() {
        when(moduleGate.statusByModule("A"))
            .thenThrow(new ModuleGateException("module state unavailable", new RuntimeException("db down")));
        BillingGate gate = new BillingGate(moduleGate);

        assertThat(gate.isOpen("A")).isTrue();
    }
}
