package com.smartdock.assistant.service;

import com.smartdock.domain.vo.AiConfigVo;
import com.smartdock.service.IAiConfigService;
import com.smartdock.shared.module.domain.ModuleDisableGuard;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("local")
class AssistantBillingDisableGuardTest {

    @Test
    void 作为模块关闭守卫只把守计费模块() {
        IAiConfigService ai = mock(IAiConfigService.class);
        AssistantBillingDisableGuard guard = new AssistantBillingDisableGuard(ai);

        assertThat(guard).isInstanceOf(ModuleDisableGuard.class);
        assertThat(guard.moduleKey()).isEqualTo(ModuleKeys.BILLING);
    }

    @Test
    void 没有可用模型钥匙时不能关闭计费() {
        IAiConfigService ai = mock(IAiConfigService.class);
        when(ai.listUsableWithPrice("t1", "CHAT")).thenReturn(List.of());
        AssistantBillingDisableGuard.CheckResult r = new AssistantBillingDisableGuard(ai).check("t1");
        assertThat(r.canDisable()).isFalse();
        assertThat(r.usableKeyCount()).isEqualTo(0);
        assertThat(r.reason()).contains("没有可用的模型钥匙");
    }

    @Test
    void 接入已配置主钥匙的CHAT模型可用时可关闭() {
        IAiConfigService ai = mock(IAiConfigService.class);
        AiConfigVo vo = new AiConfigVo();
        vo.setAccessConfigured(Boolean.TRUE);
        when(ai.listUsableWithPrice("t1", "CHAT")).thenReturn(List.of(vo));
        AssistantBillingDisableGuard.CheckResult r = new AssistantBillingDisableGuard(ai).check("t1");
        assertThat(r.canDisable()).isTrue();
        assertThat(r.usableKeyCount()).isEqualTo(1);
        assertThat(r.reason()).isEmpty();
    }

    @Test
    void 仅掩码有值的兼容行按可用_纯掩码占位不算() {
        IAiConfigService ai = mock(IAiConfigService.class);
        AiConfigVo maskedEmpty = new AiConfigVo();
        maskedEmpty.setApiKeyMask("******");
        when(ai.listUsableWithPrice("t1", "CHAT")).thenReturn(List.of(maskedEmpty));
        assertThat(new AssistantBillingDisableGuard(ai).check("t1").canDisable()).isFalse();

        AiConfigVo legacy = new AiConfigVo();
        legacy.setApiKeyMask("sk-a****1234");
        when(ai.listUsableWithPrice("t1", "CHAT")).thenReturn(List.of(legacy));
        assertThat(new AssistantBillingDisableGuard(ai).check("t1").canDisable()).isTrue();
    }

    @Test
    void 查询失败按不能关闭_写前断言抛409() {
        IAiConfigService ai = mock(IAiConfigService.class);
        when(ai.listUsableWithPrice("t1", "CHAT")).thenThrow(new RuntimeException("db down"));
        AssistantBillingDisableGuard guard = new AssistantBillingDisableGuard(ai);
        AssistantBillingDisableGuard.CheckResult r = guard.check("t1");
        assertThat(r.canDisable()).isFalse();
        assertThat(r.reason()).contains("校验失败");
        assertThatThrownBy(() -> guard.assertCanDisable("t1"))
            .isInstanceOf(ServiceException.class).extracting("code").isEqualTo(409);
    }
}
