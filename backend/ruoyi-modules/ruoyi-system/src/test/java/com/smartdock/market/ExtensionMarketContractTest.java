package com.smartdock.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.market.domain.bo.ExtensionToggleBo;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * ExtensionMarketContractTest（平台转向 B6，R1-2）：启停接口的前后端契约。
 *
 * <p>前端发的 {@code enabled} 是布尔（true=启用 / false=停用），后端入参必须按布尔收；
 * 原实现把 enabled 当 "0"/"1" 字符串并加 {@code @Pattern("[01]")}，前端的 true / false
 * 会被校验直接拒。缺值 / null 仍要报校验错误（1 条），不能静默当成停用。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionMarketContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void 启停入参按布尔解析() throws Exception {
        ExtensionToggleBo bo = MAPPER.readValue(
            "{\"extKey\":\"meeting-notes-pack\",\"enabled\":true}", ExtensionToggleBo.class);
        assertEquals(Boolean.TRUE, bo.getEnabled(), "前端发布尔，后端要按布尔收");

        ExtensionToggleBo off = MAPPER.readValue(
            "{\"extKey\":\"meeting-notes-pack\",\"enabled\":false}", ExtensionToggleBo.class);
        assertEquals(Boolean.FALSE, off.getEnabled(), "停用发 false，也必须按布尔收（不能丢成 null / 字符串）");
    }

    @Test
    void 启停入参缺enabled_校验拒绝() throws Exception {
        ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
        try {
            Validator validator = factory.getValidator();
            ExtensionToggleBo missing = MAPPER.readValue(
                "{\"extKey\":\"meeting-notes-pack\"}", ExtensionToggleBo.class);
            Set<ConstraintViolation<ExtensionToggleBo>> missingViolations = validator.validate(missing);
            assertEquals(1, missingViolations.size(), "缺 enabled 要报 1 条校验错误");

            ExtensionToggleBo nullValue = MAPPER.readValue(
                "{\"extKey\":\"meeting-notes-pack\",\"enabled\":null}", ExtensionToggleBo.class);
            Set<ConstraintViolation<ExtensionToggleBo>> nullViolations = validator.validate(nullValue);
            assertEquals(1, nullViolations.size(), "enabled=null 要报 1 条校验错误");
        } finally {
            factory.close();
        }
    }
}
