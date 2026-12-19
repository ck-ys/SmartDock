package com.smartdock.service.impl;

import com.smartdock.controller.AiSearchController;
import com.smartdock.domain.AiSearchService;
import com.smartdock.domain.vo.AiSearchServiceVo;
import org.dromara.common.log.annotation.Log;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 数据面审查 X-1 守卫（@Tag("local")）：{@code /ai-search/save} 出参必须是掩码 VO、
 * 操作日志必须排除 apiKey 且不保存响应体，避免明文密钥回显进响应/操作日志。
 */
@Tag("local")
class AiSearchControllerLeakGuardTest {

    @Test
    void save出参是掩码VO_不是带apiKey实体的泛型() throws Exception {
        Method save = AiSearchController.class.getMethod("save", AiSearchService.class);
        Type generic = save.getGenericReturnType();
        assertThat(generic).isInstanceOf(ParameterizedType.class);
        Type arg = ((ParameterizedType) generic).getActualTypeArguments()[0];
        assertThat(arg).isEqualTo(AiSearchServiceVo.class);
    }

    @Test
    void save操作日志排除apiKey且不保存响应体() throws Exception {
        Method save = AiSearchController.class.getMethod("save", AiSearchService.class);
        Log log = save.getAnnotation(Log.class);
        assertThat(log).isNotNull();
        assertThat(log.isSaveResponseData()).isFalse();
        assertThat(log.excludeParamNames()).contains("apiKey");
    }

    @Test
    void 出参掩码不携带明文apiKey() {
        AiSearchService row = new AiSearchService();
        row.setId(9L);
        row.setTenantId("000000");
        row.setProvider("BOCHA");
        row.setEnabled("1");
        row.setApiKey("sk-super-secret-key-1234");
        AiSearchServiceVo vo = AiSearchServiceImpl.toVo(row);
        assertThat(vo.getApiKeyMask()).isEqualTo("sk-sup****1234");
        assertThat(vo.getHasKey()).isTrue();
        // VO 没有 apiKey 字段（只有掩码），序列化不会带明文
        assertThat(java.util.Arrays.stream(vo.getClass().getDeclaredFields())
            .map(java.lang.reflect.Field::getName)).doesNotContain("apiKey");
    }
}
