package com.smartdock.profile.protocol;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 校验入参必须接住前端发来的 schema 本体。
 *
 * <p>回归背景（2026-12-12 D6 Q1）：前端把 {eventName,schemaVersion,schema} 发给
 * /profile/schema/{source}/validate，但 BO 没有 schema 字段，Jackson 忽略未知字段，
 * 后端拿空载荷去查旧注册表，查不到就返回“通过”——假绿灯。</p>
 */
@Tag("local")
class ProfileSchemaValidateBoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void schemaFieldIsAcceptedFromFrontendJson() throws Exception {
        String json = """
            {"eventName":"page_view","schemaVersion":"1-0-0",
             "schema":{"type":"object","required":["title"],
                       "properties":{"title":{"type":"string"}}}}
            """;
        ProfileSchemaValidateBo bo = MAPPER.readValue(json, ProfileSchemaValidateBo.class);

        Field field = ProfileSchemaValidateBo.class.getDeclaredField("schema");
        field.setAccessible(true);
        Object raw = field.get(bo);

        assertThat(raw).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) raw).get("type")).isEqualTo("object");
        assertThat(bo.getEventName()).isEqualTo("page_view");
    }
}
