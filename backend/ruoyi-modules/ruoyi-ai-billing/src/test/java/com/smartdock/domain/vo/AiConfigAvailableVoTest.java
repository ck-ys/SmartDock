package com.smartdock.domain.vo;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 成员可用模型出参白名单锁（2026-12-26 拍板 Q4-1）：
 * VO 字段与 JSON 键只能是展示白名单，禁止出现钥匙/掩码/地址/价格/租户等敏感字段。
 */
@Tag("local")
class AiConfigAvailableVoTest {

    private static final Set<String> WHITELIST = Set.of(
        "configId", "provider", "providerName", "modelName", "free", "defaultModel");

    @Test
    void declaredFieldsAreExactDisplayWhitelist() {
        Set<String> fields = Arrays.stream(AiConfigAvailableVo.class.getDeclaredFields())
            .filter(f -> !Modifier.isStatic(f.getModifiers()))
            .map(Field::getName)
            .collect(Collectors.toSet());

        assertThat(fields).containsExactlyInAnyOrderElementsOf(WHITELIST);
    }

    @Test
    void serializedJsonContainsOnlyWhitelistKeys() throws Exception {
        AiConfigAvailableVo vo = new AiConfigAvailableVo();
        vo.setConfigId(1L);
        vo.setProvider("DEEPSEEK");
        vo.setProviderName("DeepSeek");
        vo.setModelName("deepseek-chat");
        vo.setFree(true);
        vo.setDefaultModel(true);

        ObjectMapper mapper = new ObjectMapper();
        Map<?, ?> json = mapper.readValue(mapper.writeValueAsString(vo), Map.class);

        assertThat(json.keySet().stream().map(String::valueOf).collect(Collectors.toSet()))
            .containsExactlyInAnyOrderElementsOf(WHITELIST);
        assertThat(mapper.writeValueAsString(vo))
            .doesNotContain("apiKey").doesNotContain("apiKeyMask")
            .doesNotContain("baseUrl").doesNotContain("accessConfigured")
            .doesNotContain("tenantId").doesNotContain("unitPricePerCall")
            .doesNotContain("inputPricePerMillion").doesNotContain("outputPricePerMillion")
            .doesNotContain("currency").doesNotContain("billingMode");
    }
}
