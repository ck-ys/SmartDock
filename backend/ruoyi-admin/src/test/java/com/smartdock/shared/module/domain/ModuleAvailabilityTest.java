package com.smartdock.shared.module.domain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 平台转向 Q6-1（2026-12-15）：技能 / 自动化模板依赖模块的可用性与人话原因。
 *
 * <p>钉住：核心/空模块恒可用；依赖模块关闭时给出「需开启任务模块」或「需开启任务模块（含画像）」；
 * 任务依赖画像的闭包关系在只关任务与任务开着但画像关两种边界上都不能说错。</p>
 */
@Tag("local")
class ModuleAvailabilityTest {

    private static final Set<String> ALL_CLOSED = Set.of(
        ModuleKeys.PROFILE, ModuleKeys.BILLING, ModuleKeys.RISK,
        ModuleKeys.MISSION, ModuleKeys.FILE_SECURITY);

    @Test
    void 核心与空模块恒可用() {
        assertEquals(ModuleAvailability.Result.AVAILABLE, ModuleAvailability.of("", ALL_CLOSED));
        assertEquals(ModuleAvailability.Result.AVAILABLE, ModuleAvailability.of(null, ALL_CLOSED));
        assertEquals(ModuleAvailability.Result.AVAILABLE, ModuleAvailability.of("core", ALL_CLOSED));
    }

    @Test
    void 画像关闭_原因写需开启画像模块() {
        ModuleAvailability.Result r = ModuleAvailability.of(ModuleKeys.PROFILE, ALL_CLOSED);
        assertFalse(r.available());
        assertEquals("需开启画像模块", r.disabledReason());
    }

    @Test
    void 任务与画像都关_原因写明含画像() {
        ModuleAvailability.Result r = ModuleAvailability.of(ModuleKeys.MISSION, ALL_CLOSED);
        assertFalse(r.available());
        assertEquals("需开启任务模块（含画像）", r.disabledReason());
    }

    @Test
    void 只关任务_原因不提画像() {
        ModuleAvailability.Result r = ModuleAvailability.of(ModuleKeys.MISSION, Set.of(ModuleKeys.MISSION));
        assertFalse(r.available());
        assertEquals("需开启任务模块", r.disabledReason());
    }

    @Test
    void 任务开着但画像关_依赖闭包仍判不可用() {
        ModuleAvailability.Result r = ModuleAvailability.of(ModuleKeys.MISSION, Set.of(ModuleKeys.PROFILE));
        assertFalse(r.available());
        assertEquals("需开启画像模块", r.disabledReason());
    }

    @Test
    void 任务与画像都开_可用且原因为空() {
        Set<String> closed = Set.of(ModuleKeys.BILLING, ModuleKeys.RISK, ModuleKeys.FILE_SECURITY);
        ModuleAvailability.Result r = ModuleAvailability.of(ModuleKeys.MISSION, closed);
        assertTrue(r.available());
        assertEquals("", r.disabledReason());
    }

    @Test
    void 非业务模块key按关闭集直接判() {
        ModuleAvailability.Result r = ModuleAvailability.of("custom", Set.of("custom"));
        assertFalse(r.available());
        assertEquals("需开启custom模块", r.disabledReason());
    }
}
