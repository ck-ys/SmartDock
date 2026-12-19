package com.smartdock.assistant.engine.core;

import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.domain.vo.AiSearchServiceVo;
import com.smartdock.service.IAiSearchService;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 联网搜索装配指纹一致性（2026-12-19 dsflash-bugfix P2-1）：建侧（AssistantAgentFactory）
 * 与失效侧（AssistantRuntimeContextResolver）的指纹「联网搜索可用」位必须与注册闸同口径——
 * 系统参数 key 可用，或钥匙池（ai_search_service）有启用的可用 BOCHA 钥匙；只读无副作用，
 * 探测异常 fail-closed。
 */
@Tag("local")
class AssistantWebSearchFingerprintPoolUnitTest {

    private static final String TENANT = "000000";

    private static ConfigService config(String key) {
        ConfigService cfg = mock(ConfigService.class);
        when(cfg.getConfigValue(anyString())).thenReturn(key);
        return cfg;
    }

    private static IAiSearchService pool(List<AiSearchServiceVo> rows) {
        IAiSearchService svc = mock(IAiSearchService.class);
        when(svc.list(TENANT)).thenReturn(rows);
        return svc;
    }

    private static AiSearchServiceVo row(String provider, String enabled, Boolean hasKey) {
        AiSearchServiceVo row = new AiSearchServiceVo();
        row.setProvider(provider);
        row.setEnabled(enabled);
        row.setHasKey(hasKey);
        return row;
    }

    private static AssistantConfigService.EffectiveConfig effectiveConfig() {
        return new AssistantConfigService.EffectiveConfig(true, true, 50, BigDecimal.ZERO,
            "1", 60000, 20, "0", "小助手", Map.of(), null);
    }

    @Test
    void 仅钥匙池有可用BOCHA钥匙_两侧指纹位判真_且由假变真触发重建() {
        ConfigService cfg = config("");
        IAiSearchService poolSvc = pool(List.of(row("BOCHA", "1", true)));

        assertThat(AssistantAgentFactory.webSearchFingerprintReady(true, TENANT, cfg, poolSvc))
            .as("建侧：仅钥匙池有可用 BOCHA 钥匙应判真").isTrue();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(true, TENANT, cfg, poolSvc))
            .as("失效侧：仅钥匙池有可用 BOCHA 钥匙应判真").isTrue();

        int trigger = AssistantCompactionPolicy.deriveTriggerTokens(128_000, 32_000);
        String builtWhenPoolEmpty = AssistantModelChoiceHolder.assemblyFingerprint(
            effectiveConfig(), trigger, false, 0L);
        AssistantModelChoiceHolder.markConfigBuilt("websearch-fp-pool-thread", builtWhenPoolEmpty);
        String current = AssistantModelChoiceHolder.assemblyFingerprint(
            effectiveConfig(), trigger,
            AssistantAgentFactory.webSearchFingerprintReady(true, TENANT, cfg, poolSvc), 0L);
        assertThat(AssistantModelChoiceHolder.needsConfigRebuild("websearch-fp-pool-thread", current))
            .as("钥匙池从无到有：指纹变化须令缓存会话重建").isTrue();
    }

    @Test
    void 系统参数与钥匙池都不可用_两侧均判假() {
        ConfigService cfg = config("");
        IAiSearchService emptyPool = pool(List.of());
        assertThat(AssistantAgentFactory.webSearchFingerprintReady(true, TENANT, cfg, emptyPool)).isFalse();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(true, TENANT, cfg, emptyPool)).isFalse();
        // 无钥匙服务（null）同样按不可用处理
        assertThat(AssistantAgentFactory.webSearchFingerprintReady(true, TENANT, cfg, null)).isFalse();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(true, TENANT, cfg, null)).isFalse();
    }

    @Test
    void 停用或无key或非BOCHA_即使有行也判假() {
        ConfigService cfg = config("");
        IAiSearchService poolSvc = pool(List.of(
            row("BOCHA", "0", true),
            row("BOCHA", "1", false),
            row("OTHER", "1", true)));
        assertThat(AssistantAgentFactory.webSearchFingerprintReady(true, TENANT, cfg, poolSvc)).isFalse();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(true, TENANT, cfg, poolSvc)).isFalse();
    }

    @Test
    void 探测异常_失败关闭() {
        ConfigService brokenCfg = mock(ConfigService.class);
        when(brokenCfg.getConfigValue(anyString())).thenThrow(new IllegalStateException("cfg down"));
        IAiSearchService brokenPool = mock(IAiSearchService.class);
        when(brokenPool.list(TENANT)).thenThrow(new IllegalStateException("pool down"));

        assertThat(AssistantAgentFactory.webSearchFingerprintReady(true, TENANT, brokenCfg, brokenPool)).isFalse();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(true, TENANT, brokenCfg, brokenPool))
            .isFalse();
        // 只钥匙池探测失败（系统参数为空）同样 fail-closed
        assertThat(AssistantAgentFactory.webSearchFingerprintReady(true, TENANT, config(""), brokenPool)).isFalse();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(true, TENANT, config(""), brokenPool))
            .isFalse();
    }

    @Test
    void 开关关闭_即使系统参数或钥匙池可用也不判可用_开关打开系统参数可用仍判真() {
        ConfigService sysOk = config("sk-sys-key");
        IAiSearchService emptyPool = pool(List.of());
        assertThat(AssistantAgentFactory.webSearchFingerprintReady(false, TENANT, sysOk, emptyPool)).isFalse();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(false, TENANT, sysOk, emptyPool)).isFalse();
        assertThat(AssistantAgentFactory.webSearchFingerprintReady(true, TENANT, sysOk, emptyPool)).isTrue();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(true, TENANT, sysOk, emptyPool)).isTrue();

        IAiSearchService poolSvc = pool(List.of(row("BOCHA", "1", true)));
        assertThat(AssistantAgentFactory.webSearchFingerprintReady(false, TENANT, config(""), poolSvc)).isFalse();
        assertThat(AssistantRuntimeContextResolver.webSearchFingerprintReady(false, TENANT, config(""), poolSvc))
            .isFalse();
    }
}
