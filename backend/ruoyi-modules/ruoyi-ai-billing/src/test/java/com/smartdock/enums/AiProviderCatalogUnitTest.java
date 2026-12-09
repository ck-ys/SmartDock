package com.smartdock.enums;

import com.smartdock.domain.vo.AiProviderPresetVo;
import com.smartdock.domain.vo.AiProviderTemplateVo;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 厂商标称目录单测（2026-12-09 Q1-1：Magpie 本地网关做成正式厂商选型）。
 *
 * <p>口径：MAGPIE 必须同时出现在枚举/预设/模板三处，地址留空＝保存时强制手填；
 * 模板库里的 provider 必须都是枚举认识的值（防模板指向不存在的厂商，选了就报「暂不支持」）。</p>
 */
@Tag("dev")
class AiProviderCatalogUnitTest {

    @Test
    void magpieIsSupportedAndHasNoPresetUrl() {
        assertThat(AiProvider.supported("MAGPIE")).isTrue();
        assertThat(AiProvider.MAGPIE.getLabel()).isEqualTo("Magpie（本地网关）");
        assertThat(AiProvider.MAGPIE.getBaseUrl()).isBlank();
        // 地址为空必须返回 null（路径与 CUSTOM 同口径），保存侧才会拒「空地址」
        assertThat(AiProvider.defaultBaseUrl("MAGPIE")).isNull();
    }

    @Test
    void presetsIncludeMagpie() {
        AiProviderPresetVo magpie = AiProvider.presets().stream()
            .filter(p -> "MAGPIE".equals(p.getProvider()))
            .findFirst()
            .orElse(null);
        assertThat(magpie).as("下拉预设必须包含 MAGPIE").isNotNull();
        assertThat(magpie.getProviderName()).isEqualTo("Magpie（本地网关）");
        assertThat(magpie.getBaseUrl()).isBlank();
    }

    @Test
    void templatesIncludeMagpieAndOnlyKnownProviders() {
        AiProviderTemplateVo magpie = AiProviderTemplates.list().stream()
            .filter(t -> "magpie".equals(t.getTemplateId()))
            .findFirst()
            .orElse(null);
        assertThat(magpie).as("模板库必须包含 magpie 模板").isNotNull();
        assertThat(magpie.getProvider()).isEqualTo("MAGPIE");
        assertThat(magpie.getBaseUrl()).isBlank();
        assertThat(magpie.getApiFormat()).isEqualTo(AiApiFormat.CHAT_COMPLETIONS.name());
        assertThat(magpie.getNote()).isNotBlank();

        for (AiProviderTemplateVo t : AiProviderTemplates.list()) {
            assertThat(AiProvider.supported(t.getProvider()))
                .as("模板 %s 指向未知厂商 %s", t.getTemplateId(), t.getProvider())
                .isTrue();
        }
    }
}
