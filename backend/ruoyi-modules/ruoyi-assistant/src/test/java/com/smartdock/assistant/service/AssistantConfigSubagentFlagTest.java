package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.model.AssistantConfig;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.mapper.AssistantConfigMapper;
import com.smartdock.mapper.AiConfigMapper;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 子智能体行为开关（assistant_config.subagent_always_background）纯单测（WP-A，2026-12-19）：
 * 无行/旧构造默认 true、显式 '0' 才 false、专用 upsert 写 '0'/'1'、update 非法值 400 与缺省合并保持原值。
 */
@Tag("local")
class AssistantConfigSubagentFlagTest {

    private static final String TENANT = "t1";

    private final AssistantConfigMapper configMapper = mock(AssistantConfigMapper.class);
    private final AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
    private final AssistantAdmissionGate admissionGate = mock(AssistantAdmissionGate.class);

    private AssistantConfigService svc() {
        return new AssistantConfigService(configMapper, aiConfigMapper, admissionGate);
    }

    /** 进入静态 mock 时统一把 TenantHelper.ignore 改成直接执行 supplier */
    private static MockedStatic<TenantHelper> mockIgnore() {
        MockedStatic<TenantHelper> th = mockStatic(TenantHelper.class);
        th.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
        return th;
    }

    @Test
    void 无行与旧构造默认总在后台_显式0才false() {
        try (MockedStatic<TenantHelper> ignored = mockIgnore()) {
            when(configMapper.selectById(TENANT)).thenReturn(null);
            AssistantConfigService.EffectiveConfig noRow = svc().effective(TENANT);
            assertThat(noRow.subagentAlwaysBackground()).as("无租户行=平台默认 true").isTrue();

            for (String raw : List.of("1", "", "garbage")) {
                AssistantConfig row = new AssistantConfig();
                row.setEnabled("1");
                row.setSubagentAlwaysBackground(raw);
                when(configMapper.selectById(TENANT)).thenReturn(row);
                assertThat(svc().effective(TENANT).subagentAlwaysBackground())
                    .as("列值 %s 按默认 true", raw).isTrue();
            }

            AssistantConfig off = new AssistantConfig();
            off.setEnabled("1");
            off.setSubagentAlwaysBackground("0");
            when(configMapper.selectById(TENANT)).thenReturn(off);
            assertThat(svc().effective(TENANT).subagentAlwaysBackground()).isFalse();
        }

        AssistantConfigService.EffectiveConfig legacy = new AssistantConfigService.EffectiveConfig(
            true, true, 50, BigDecimal.ZERO, "0", 60000, 20, "0", "n", Map.of(), null);
        assertThat(legacy.subagentAlwaysBackground()).as("旧 11 参构造默认 true").isTrue();
    }

    @Test
    void 专用upsert写0与1_租户空403() {
        try (MockedStatic<TenantHelper> ignored = mockIgnore()) {
            svc().updateSubagentAlwaysBackground(TENANT, false);
            svc().updateSubagentAlwaysBackground(TENANT, true);
        }
        ArgumentCaptor<AssistantConfig> cap = ArgumentCaptor.forClass(AssistantConfig.class);
        verify(configMapper, org.mockito.Mockito.times(2)).upsertSubagentAlwaysBackground(cap.capture());
        assertThat(cap.getAllValues().get(0).getTenantId()).isEqualTo(TENANT);
        assertThat(cap.getAllValues().get(0).getSubagentAlwaysBackground()).isEqualTo("0");
        assertThat(cap.getAllValues().get(1).getSubagentAlwaysBackground()).isEqualTo("1");

        assertThatThrownBy(() -> svc().updateSubagentAlwaysBackground(" ", true))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void update_非法值400_缺省合并保持原有0() {
        AssistantConfig bad = new AssistantConfig();
        bad.setTenantId(TENANT);
        bad.setSubagentAlwaysBackground("2");
        assertThatThrownBy(() -> svc().update(bad))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));

        AssistantConfig existing = new AssistantConfig();
        existing.setTenantId(TENANT);
        existing.setEnabled("1");
        existing.setSubagentAlwaysBackground("0");
        when(configMapper.selectById(TENANT)).thenReturn(existing);
        AssistantConfig patch = new AssistantConfig();
        patch.setTenantId(TENANT);
        try (MockedStatic<TenantHelper> ignored = mockIgnore()) {
            svc().update(patch);
        }
        ArgumentCaptor<AssistantConfig> cap = ArgumentCaptor.forClass(AssistantConfig.class);
        verify(configMapper).upsert(cap.capture());
        assertThat(cap.getValue().getSubagentAlwaysBackground()).isEqualTo("0");
        assertThat(cap.getValue().getEnabled()).isEqualTo("1");
    }
}
