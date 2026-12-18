package com.smartdock.profile.protocol;

import com.smartdock.profile.mapper.ProfileSchemaRegistryMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 校验对象是“输入框里的这段 schema 定义”，不是“拿空载荷查旧注册表”。
 *
 * <p>D6 Q1 红绿闭环：{"required":"title"} 必须不通过；{"required":["title"]} 必须通过；
 * 保存畸形 schema 必须被拒。</p>
 */
@Tag("local")
class ProfileSchemaDefinitionValidateTest {

    private final ProfileSchemaService service = new ProfileSchemaService(mock(ProfileSchemaRegistryMapper.class));

    @SuppressWarnings("unchecked")
    private List<String> validateDefinition(Map<String, Object> schema) throws Exception {
        Method method = ProfileSchemaService.class.getMethod("validateDefinition", Map.class);
        return (List<String>) method.invoke(service, schema);
    }

    private Map<String, Object> schema(Object required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", required);
        return schema;
    }

    @Test
    void requiredMustBeAStringArray() throws Exception {
        List<String> errors = validateDefinition(schema("title"));
        assertThat(errors).isNotEmpty();
        assertThat(String.join("；", errors)).contains("required");
    }

    @Test
    void requiredStringArrayPasses() throws Exception {
        assertThat(validateDefinition(schema(List.of("title")))).isEmpty();
    }

    @Test
    void rootTypeMustBeObject() throws Exception {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "array");
        assertThat(validateDefinition(schema)).anyMatch(e -> e.contains("type"));
    }

    @Test
    void propertiesMustBeObject() throws Exception {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", "title");
        assertThat(validateDefinition(schema)).anyMatch(e -> e.contains("properties"));
    }

    @Test
    void propertyTypeMustBeSupported() throws Exception {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Map.of("title", Map.of("type", "money")));
        assertThat(validateDefinition(schema)).anyMatch(e -> e.contains("title") && e.contains("money"));
    }

    @Test
    void registerRejectsMalformedSchemaBeforeWriting() {
        ProfileSchemaBo bo = new ProfileSchemaBo();
        bo.setEventName("page_view");
        bo.setSchema(schema("title"));

        assertThatThrownBy(() -> service.register("dcs", bo, null))
            .isInstanceOf(ServiceException.class)
            .hasMessageContaining("required");
    }
}
