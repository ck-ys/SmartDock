package com.smartdock.assistant.engine.core;

import cn.hutool.core.lang.Dict;
import org.dromara.common.core.service.ConfigService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 记忆自动记 / 自动整理每日上限的系统参数读取（D6，2026-12-20）：键
 * {@code assistant.memory.auto.daily-limit}，默认 60，管理员在「参数设置」页改；
 * 先本租户、非法再默认租户 000000、仍非法回 Spring 属性默认；判据 0 ≤ v ≤ 10000，越界视为未配置。
 */
@Tag("local")
class AssistantMemoryAutoLimitsTest {

    @Test
    void 本租户合法_原值生效() {
        assertThat(AssistantMemoryAutoLimits.resolve("2", null, 60)).isEqualTo(2);
        assertThat(AssistantMemoryAutoLimits.resolve(" 2 ", "10", 60)).isEqualTo(2);
        assertThat(AssistantMemoryAutoLimits.resolve("0", "10", 60)).isZero();
        assertThat(AssistantMemoryAutoLimits.resolve("10000", null, 60)).isEqualTo(10_000);
    }

    @Test
    void 空白非数字越界_视为未配置回默认() {
        assertThat(AssistantMemoryAutoLimits.resolve(null, null, 60)).isEqualTo(60);
        assertThat(AssistantMemoryAutoLimits.resolve("  ", " \t ", 60)).isEqualTo(60);
        assertThat(AssistantMemoryAutoLimits.resolve("abc", "abc", 60)).isEqualTo(60);
        assertThat(AssistantMemoryAutoLimits.resolve("-1", null, 60)).isEqualTo(60);
        assertThat(AssistantMemoryAutoLimits.resolve("10001", null, 60)).isEqualTo(60);
        assertThat(AssistantMemoryAutoLimits.resolve("2abc", null, 60)).isEqualTo(60);
    }

    @Test
    void 本租户非法_继承默认租户合法值() {
        assertThat(AssistantMemoryAutoLimits.resolve("abc", "30", 60)).isEqualTo(30);
        assertThat(AssistantMemoryAutoLimits.resolve(null, "5", 60)).isEqualTo(5);
        assertThat(AssistantMemoryAutoLimits.resolve("99999", "7", 60)).isEqualTo(7);
    }

    @Test
    void 读取口缺服务或抛异常_回默认不炸() {
        assertThat(AssistantMemoryAutoLimits.read(null, "000001", 60)).isEqualTo(60);
        assertThat(AssistantMemoryAutoLimits.read(null, null, 60)).isEqualTo(60);
        ConfigService boom = new FixedConfigService(null) {
            @Override
            public String getConfigValue(String configKey) {
                throw new IllegalStateException("db down");
            }
        };
        assertThatCode(() -> AssistantMemoryAutoLimits.read(boom, "000001", 60)).doesNotThrowAnyException();
        assertThat(AssistantMemoryAutoLimits.read(boom, "000001", 60)).isEqualTo(60);
    }

    @Test
    void 读取口直读分支_合法生效非法回默认_且读的是那个键() {
        FixedConfigService cfg = new FixedConfigService("2");
        assertThat(AssistantMemoryAutoLimits.read(cfg, "000001", 60)).isEqualTo(2);
        assertThat(cfg.keys).isNotEmpty().allMatch(AssistantMemoryAutoLimits.CONFIG_KEY::equals);
        assertThat(AssistantMemoryAutoLimits.read(new FixedConfigService("abc"), "000001", 60)).isEqualTo(60);
        assertThat(AssistantMemoryAutoLimits.read(new FixedConfigService(null), "000001", 60)).isEqualTo(60);
        assertThat(AssistantMemoryAutoLimits.read(new FixedConfigService("2"), "000001", 30)).isEqualTo(2);
        assertThat(AssistantMemoryAutoLimits.CONFIG_KEY).isEqualTo("assistant.memory.auto.daily-limit");
        assertThat(AssistantMemoryAutoLimits.DEFAULT).isEqualTo(60);
    }

    /** 最小桩：getConfigValue 固定返回并记下被问过的键 */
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
