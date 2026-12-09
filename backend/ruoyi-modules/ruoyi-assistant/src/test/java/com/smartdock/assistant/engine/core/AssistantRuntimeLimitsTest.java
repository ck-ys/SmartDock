package com.smartdock.assistant.engine.core;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 跑脚本限时的纯函数（2026-12-09 多审 P1-7）：边界、非法值、两级回落都要有门禁。
 *
 * <p>两步回落：本租户原始值 → 默认租户 000000 原始值 → 代码默认（120 秒 / python:3.12-slim）。
 * 越界（低于 5、高于 14400）与解析不出来的值都按「没配」处理。</p>
 */
@Tag("local")
class AssistantRuntimeLimitsTest {

    private static AssistantRuntimeLimits.Raw raw(String timeout) {
        return new AssistantRuntimeLimits.Raw(timeout, "python:3.12-slim");
    }

    @Test
    void boundsAreFiveSecondsToFourHours() {
        assertEquals(Duration.ofSeconds(5),
            AssistantRuntimeLimits.resolve(raw("5"), null).timeout(), "下限 5 秒本身合法");
        assertEquals(Duration.ofSeconds(14400),
            AssistantRuntimeLimits.resolve(raw("14400"), null).timeout(), "上限 4 小时本身合法");
        assertEquals(Duration.ofSeconds(120),
            AssistantRuntimeLimits.resolve(raw("4"), null).timeout(), "低于下限按没配处理");
        assertEquals(Duration.ofSeconds(120),
            AssistantRuntimeLimits.resolve(raw("14401"), null).timeout(), "高于上限按没配处理");
    }

    @Test
    void garbageFallsBackToTheDefaultTenantThenToTheCodeDefault() {
        assertEquals(Duration.ofSeconds(120),
            AssistantRuntimeLimits.resolve(raw("abc"), null).timeout());
        assertEquals(Duration.ofSeconds(120),
            AssistantRuntimeLimits.resolve(raw("  "), null).timeout());
        assertEquals(Duration.ofSeconds(120),
            AssistantRuntimeLimits.resolve(new AssistantRuntimeLimits.Raw(null, null), null).timeout());
        // 本租户非法 → 用默认租户的值
        assertEquals(Duration.ofSeconds(300),
            AssistantRuntimeLimits.resolve(raw("abc"), raw("300")).timeout());
        // 两边都非法 → 代码默认
        assertEquals(Duration.ofSeconds(120),
            AssistantRuntimeLimits.resolve(raw("0"), raw("99999")).timeout());
    }

    @Test
    void surroundingSpacesAndTheImageGateWork() {
        assertEquals(Duration.ofSeconds(300),
            AssistantRuntimeLimits.resolve(raw(" 300 "), null).timeout(), "读数前后空格要认");
        assertEquals("python:3.12-slim",
            AssistantRuntimeLimits.resolve(raw("300"), null).image());
        // 镜像名带空白 / 引号 → 非法，回默认
        assertEquals(AssistantRuntimeLimits.DEFAULT_IMAGE,
            AssistantRuntimeLimits.resolve(new AssistantRuntimeLimits.Raw("300", "bad image"), null).image());
        assertEquals(AssistantRuntimeLimits.DEFAULT_IMAGE,
            AssistantRuntimeLimits.resolve(new AssistantRuntimeLimits.Raw("300", "img\"x"), null).image());
    }
}
