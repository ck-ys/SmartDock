package com.smartdock.shared.bootstrap.service;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;

import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 首启口令配置契约（2026-12-19）：服务读 {@code smartdock.bootstrap.token}，仓库内
 * {@code application.yml} 保留环境变量兜底；外部 YAML 可覆盖该配置项。
 */
@Tag("local")
class BootstrapConfigTest {

    private static final String CLASSES = "target/classes/";

    @Test
    void serviceReadsSmartdockPropertyAndExternalYamlCanSupplyIt() throws Exception {
        Constructor<?> ctor = BootstrapService.class.getConstructors()[0];
        Value value = null;
        for (var param : ctor.getParameters()) {
            Value candidate = param.getAnnotation(Value.class);
            if (candidate != null) {
                value = candidate;
                break;
            }
        }
        assertNotNull(value, "BootstrapService 构造器应注入 smartdock.bootstrap.token");
        assertEquals("${smartdock.bootstrap.token:}", value.value());

        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(
            new MapPropertySource("external-yaml", Map.of("smartdock.bootstrap.token", "0123456789abcdef")));
        assertEquals("0123456789abcdef", env.resolvePlaceholders(value.value()),
            "外部 YAML 的 smartdock.bootstrap.token 应能解析给构造器");
    }

    @Test
    void applicationYmlKeepsEnvVarFallback() throws Exception {
        Object raw = null;
        List<PropertySource<?>> sources = new YamlPropertySourceLoader()
            .load("application.yml", new FileSystemResource(CLASSES + "application.yml"));
        assertFalse(sources.isEmpty());
        for (PropertySource<?> ps : sources) {
            Object v = ps.getProperty("smartdock.bootstrap.token");
            if (v != null) {
                raw = v;
                break;
            }
        }
        assertNotNull(raw, "application.yml 应声明 smartdock.bootstrap.token");
        assertEquals("${SMARTDOCK_BOOTSTRAP_TOKEN:}", String.valueOf(raw));
    }
}
