package com.smartdock.assistant.engine.core;

import cn.hutool.core.lang.Dict;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 写文件总板 v1.2（Q11-1 第 ③ 条「限时，默认 60 秒」）：文档工具箱的限时怎么读。
 *
 * <p>板上原文：「③ 限时，默认 60 秒」「把限时临时调到 3 秒，再改一份 5 万行的表格 → 到点停下并明说」。
 * 口径照驱逐阈值（{@link AssistantEvictionThreshold}）：系统参数
 * {@code assistant.doc.timeout-seconds}，先本租户、非法再默认租户、仍非法回 60；判据 1 ≤ 秒数 ≤ 600，
 * 越界 / 非数字一律当没配（不钳制——配 0 期望生效 1 秒属于误配，静默改值会让管理员以为改了）。</p>
 */
@Tag("local")
class AssistantDocWorkLimitsTest {

    @Test
    void 本租户配置合法_原值生效() {
        assertThat(AssistantDocWorkLimits.resolve("3", null)).isEqualTo(Duration.ofSeconds(3));
        assertThat(AssistantDocWorkLimits.resolve("3", "10")).isEqualTo(Duration.ofSeconds(3));
        assertThat(AssistantDocWorkLimits.resolve(" 3 ", "10")).isEqualTo(Duration.ofSeconds(3));
    }

    @Test
    void 空白与非数字_一律视为未配置() {
        assertThat(AssistantDocWorkLimits.resolve(null, null)).isEqualTo(Duration.ofSeconds(60));
        assertThat(AssistantDocWorkLimits.resolve("  ", " \t ")).isEqualTo(Duration.ofSeconds(60));
        assertThat(AssistantDocWorkLimits.resolve("abc", "abc")).isEqualTo(Duration.ofSeconds(60));
        assertThat(AssistantDocWorkLimits.resolve("3abc", "abc")).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void 上下边界_含端点() {
        assertThat(AssistantDocWorkLimits.resolve("1", null)).isEqualTo(Duration.ofSeconds(1));
        assertThat(AssistantDocWorkLimits.resolve("0", null)).isEqualTo(Duration.ofSeconds(60));
        assertThat(AssistantDocWorkLimits.resolve("600", null)).isEqualTo(Duration.ofSeconds(600));
        assertThat(AssistantDocWorkLimits.resolve("601", null)).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void 本租户非法_继承默认租户合法值() {
        assertThat(AssistantDocWorkLimits.resolve("abc", "30")).isEqualTo(Duration.ofSeconds(30));
        assertThat(AssistantDocWorkLimits.resolve(null, "5")).isEqualTo(Duration.ofSeconds(5));
        assertThat(AssistantDocWorkLimits.resolve("0", "1000")).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void read配置服务缺失_回默认不抛() {
        assertThatCode(() -> AssistantDocWorkLimits.read(null, "000001")).doesNotThrowAnyException();
        assertThat(AssistantDocWorkLimits.read(null, "000001")).isEqualTo(Duration.ofSeconds(60));
        assertThat(AssistantDocWorkLimits.read(null, null)).isEqualTo(Duration.ofSeconds(60));
        assertThat(AssistantDocWorkLimits.read(null, " ")).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void read读取抛异常_回默认不炸() {
        ConfigService boom = new FixedConfigService(null) {
            @Override
            public String getConfigValue(String configKey) {
                throw new IllegalStateException("db down");
            }
        };
        assertThat(AssistantDocWorkLimits.read(boom, "000001")).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void read直读分支_合法值生效非法值回默认() {
        // 纯单测无 Spring 上下文：isEnable 抛异常按未启用直读，两段同值，本租户段生效
        assertThat(AssistantDocWorkLimits.read(new FixedConfigService("3"), "000001")).isEqualTo(Duration.ofSeconds(3));
        assertThat(AssistantDocWorkLimits.read(new FixedConfigService("abc"), "000001")).isEqualTo(Duration.ofSeconds(60));
        assertThat(AssistantDocWorkLimits.read(new FixedConfigService(null), "000001")).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void 读的是文档限时那一个键() {
        FixedConfigService cfg = new FixedConfigService("12");
        AssistantDocWorkLimits.read(cfg, "000001");
        assertThat(cfg.keys).containsOnly(AssistantDocWorkLimits.CONFIG_KEY);
        assertThat(AssistantDocWorkLimits.CONFIG_KEY).isEqualTo("assistant.doc.timeout-seconds");
    }

    /** 最小桩：getConfigValue 固定返回并记下被问过的键；其余方法本读取路径用不到（空实现）；可被子类覆写成抛异常 */
    private static class FixedConfigService implements ConfigService {

        private final String value;
        private final List<String> keys = new ArrayList<>();

        private FixedConfigService(String value) {
            this.value = value;
        }

        @Override
        public String getConfigValue(String configKey) {
            keys.add(configKey);
            return value;
        }

        @Override
        public Dict getConfigMap(String configKey) {
            return new Dict();
        }

        @Override
        public List<Dict> getConfigArrayMap(String configKey) {
            return List.of();
        }

        @Override
        public <T> T getConfigObject(String configKey, Class<T> clazz) {
            return null;
        }

        @Override
        public <T> List<T> getConfigArray(String configKey, Class<T> clazz) {
            return List.of();
        }
    }
}
