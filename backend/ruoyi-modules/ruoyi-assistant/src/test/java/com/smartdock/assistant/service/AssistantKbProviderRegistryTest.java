package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.gateway.kb.KnowledgeProvider;
import com.smartdock.assistant.domain.gateway.kb.ProviderCapabilities;
import com.smartdock.assistant.domain.vo.KbProviderVo;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 多库预留注册表单测（WP2）：5 家类型顺序固定、只有 WeKnora available 且能力清单冻结；
 * 其余四家灰显不可用，不可保存连接。
 */
@Tag("local")
class AssistantKbProviderRegistryTest {

    private static KnowledgeProvider weknora() {
        KnowledgeProvider p = mock(KnowledgeProvider.class);
        when(p.type()).thenReturn("WEKNORA");
        when(p.capabilities()).thenReturn(new ProviderCapabilities(true, true, true, true, false, false));
        return p;
    }

    @Test
    void listsFiveProvidersWithOnlyWeKnoraAvailable() {
        AssistantKbProviderRegistry registry = new AssistantKbProviderRegistry(List.of(weknora()));

        List<KbProviderVo> providers = registry.listProviders();

        assertThat(providers).extracting(KbProviderVo::type)
            .containsExactly("WEKNORA", "RAGFLOW", "MAXKB", "LANGCHAIN_CHATCHAT", "QANYTHING");
        assertThat(providers).extracting(KbProviderVo::available)
            .containsExactly(true, false, false, false, false);
        assertThat(providers).extracting(KbProviderVo::displayName)
            .containsExactly("WeKnora", "RAGFlow", "MaxKB", "Langchain-Chatchat", "QAnything");

        KbProviderVo wk = providers.get(0);
        assertThat(wk.availabilityText()).isEqualTo("已适配");
        assertThat(wk.capabilities().search()).isTrue();
        assertThat(wk.capabilities().upload()).isTrue();
        assertThat(wk.capabilities().delete()).isTrue();
        assertThat(wk.capabilities().autoSync()).isFalse();
        assertThat(wk.capabilities().write()).isFalse();

        for (KbProviderVo vo : providers.subList(1, providers.size())) {
            assertThat(vo.availabilityText()).isEqualTo("即将支持");
            assertThat(vo.capabilities().available()).isFalse();
            assertThat(vo.capabilities().search()).isFalse();
        }
    }

    @Test
    void requireAvailableRejectsUnknownAndUnavailable() {
        AssistantKbProviderRegistry registry = new AssistantKbProviderRegistry(List.of(weknora()));
        assertThat(registry.requireAvailable("WEKNORA").type()).isEqualTo("WEKNORA");
        assertThat(registry.isAvailable("WEKNORA")).isTrue();
        assertThat(registry.isAvailable("RAGFLOW")).isFalse();
        assertThat(registry.isAvailable("NOPE")).isFalse();

        assertThatThrownBy(() -> registry.requireAvailable("RAGFLOW"))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> registry.requireAvailable("NOPE"))
            .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> registry.requireAvailable(null))
            .isInstanceOf(ServiceException.class);
    }

    @Test
    void providerBeanMissingStillListsStaticProviders() {
        AssistantKbProviderRegistry registry = new AssistantKbProviderRegistry(List.of());
        assertThat(registry.listProviders()).hasSize(5);
        assertThat(registry.listProviders().get(0).available()).isFalse();
    }

    @Test
    void registeredButUnavailableProviderRemainsRejectedAndAdvertisesNoCapabilities() {
        KnowledgeProvider ragflow = mock(KnowledgeProvider.class);
        when(ragflow.type()).thenReturn("RAGFLOW");
        when(ragflow.capabilities()).thenReturn(new ProviderCapabilities(false, false, false, false, false, false));
        AssistantKbProviderRegistry registry = new AssistantKbProviderRegistry(List.of(weknora(), ragflow));

        KbProviderVo vo = registry.listProviders().stream()
            .filter(p -> "RAGFLOW".equals(p.type())).findFirst().orElseThrow();
        assertThat(vo.available()).isFalse();
        assertThat(vo.availabilityText()).isEqualTo("即将支持");
        assertThat(vo.capabilities().available()).isFalse();
        assertThat(vo.capabilities().search()).isFalse();

        assertThat(registry.isAvailable("RAGFLOW")).isFalse();
        assertThat(registry.capabilities("RAGFLOW").available()).isFalse();
        assertThat(registry.capabilities("RAGFLOW").search()).isFalse();
        assertThatThrownBy(() -> registry.requireAvailable("RAGFLOW"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("该知识库类型暂未支持：RAGFlow");
        assertThatThrownBy(() -> registry.requireAvailable("ragflow"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("RAGFlow");
        assertThat(registry.requireAvailable(" weknora ").type()).isEqualTo("WEKNORA");
    }

    @Test
    void registeredProviderWithNullCapabilitiesIsRejectedAndBlankTypeRejected() {
        KnowledgeProvider maxkb = mock(KnowledgeProvider.class);
        when(maxkb.type()).thenReturn("MAXKB");
        when(maxkb.capabilities()).thenReturn(null);
        AssistantKbProviderRegistry registry = new AssistantKbProviderRegistry(List.of(weknora(), maxkb));

        KbProviderVo vo = registry.listProviders().stream()
            .filter(p -> "MAXKB".equals(p.type())).findFirst().orElseThrow();
        assertThat(vo.available()).isFalse();
        assertThat(vo.capabilities().available()).isFalse();
        assertThat(registry.isAvailable("MAXKB")).isFalse();
        assertThat(registry.capabilities("MAXKB").available()).isFalse();
        assertThatThrownBy(() -> registry.requireAvailable("MAXKB"))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("暂未支持：MaxKB");
        assertThatThrownBy(() -> registry.requireAvailable("  "))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("知识库类型不能为空");
        assertThat(registry.displayName(null)).isEmpty();
        assertThat(registry.displayName("unknown")).isEqualTo("UNKNOWN");
    }
}
