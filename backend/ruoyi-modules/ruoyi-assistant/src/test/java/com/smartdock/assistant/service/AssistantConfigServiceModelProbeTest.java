package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.smartdock.assistant.infrastructure.AssistantAdmissionGate;
import com.smartdock.assistant.mapper.AssistantConfigMapper;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * 模型配置探测三态（平台转向 STEP 3 多审回修 F2，2026-12-14）。
 *
 * <p>修前：{@code modelConfigured} 的 catch 吞掉异常返回 false，把「查询失败（不知道）」
 * 与「确实没有 CHAT 模型行」合并成同一个 no-model，前端「读不出来归 unknown」永远兜不住。
 * 这里钉三态：true=有 / false=没有 / null=探测失败。把 catch 的 return 改回 false 本类必红。</p>
 */
@Tag("local")
class AssistantConfigServiceModelProbeTest {

    private static final String TENANT = "996399";

    @BeforeAll
    static void initTableInfo() {
        // LambdaQueryWrapper 需要元数据；MP 在无 Spring 环境不自动建缓存
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AiConfig.class);
    }

    @Test
    void configuredWhenEnabledChatModelRowsExist() {
        assertThat(probeWithCount(2L)).isTrue();
    }

    @Test
    void notConfiguredWhenNoEnabledChatModelRows() {
        assertThat(probeWithCount(0L)).isFalse();
    }

    @Test
    void unknownWhenProbeThrows() {
        AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
        when(aiConfigMapper.selectCount(any())).thenThrow(new IllegalStateException("db down"));
        AssistantConfigService service = serviceWith(aiConfigMapper);

        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());

            assertThat(service.modelConfigured(TENANT))
                .as("探测失败是「不知道」，不能冒充「没模型」")
                .isNull();
        }
    }

    private Boolean probeWithCount(Long count) {
        AiConfigMapper aiConfigMapper = mock(AiConfigMapper.class);
        when(aiConfigMapper.selectCount(any())).thenReturn(count);
        AssistantConfigService service = serviceWith(aiConfigMapper);
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
            return service.modelConfigured(TENANT);
        }
    }

    private AssistantConfigService serviceWith(AiConfigMapper aiConfigMapper) {
        return new AssistantConfigService(
            mock(AssistantConfigMapper.class), aiConfigMapper, mock(AssistantAdmissionGate.class));
    }
}
