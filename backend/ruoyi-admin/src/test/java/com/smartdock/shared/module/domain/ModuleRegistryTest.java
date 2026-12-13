package com.smartdock.shared.module.domain;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模块注册表：五个业务模块、依赖顺序、上下游闭包、值域。
 *
 * <p>变异验证（2026-12-14）：把 mission 的 dependsOn 去掉 → 上下游闭包两条变红；把注册顺序调成 mission 排在 profile 前面 →
 * 类初始化直接抛「没有排在它前面」。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ModuleRegistryTest {

    @Test
    void 五个业务模块_顺序就是依赖顺序() {
        assertEquals(List.of("profile", "billing", "risk", "mission", "file_security"), ModuleRegistry.moduleKeys());
        for (ModuleDef def : ModuleRegistry.all()) {
            int at = ModuleRegistry.moduleKeys().indexOf(def.key());
            for (String dep : def.dependsOn()) {
                assertTrue(ModuleRegistry.moduleKeys().indexOf(dep) < at,
                    def.key() + " 依赖的 " + dep + " 必须排在它前面（闭包才能一趟扫完）");
            }
        }
    }

    @Test
    void 上下游闭包() {
        assertEquals(List.of("mission"), ModuleRegistry.dependentsOf(ModuleKeys.PROFILE));
        assertEquals(List.of("mission"), ModuleRegistry.transitiveDependents(ModuleKeys.PROFILE));
        assertEquals(List.of("file_security"), ModuleRegistry.transitiveDependents(ModuleKeys.RISK));
        assertEquals(List.of("risk"), ModuleRegistry.transitiveDependencies(ModuleKeys.FILE_SECURITY));
        assertEquals(List.of("profile"), ModuleRegistry.transitiveDependencies(ModuleKeys.MISSION));
        assertEquals(List.of(), ModuleRegistry.transitiveDependencies(ModuleKeys.PROFILE), "画像不依赖任何模块");
        assertEquals(List.of(), ModuleRegistry.transitiveDependents(ModuleKeys.MISSION), "任务是最下游");
        assertEquals(List.of(), ModuleRegistry.transitiveDependents(ModuleKeys.BILLING));
        assertEquals(List.of(), ModuleRegistry.transitiveDependents(ModuleKeys.FILE_SECURITY));
    }

    @Test
    void core不是业务模块_但是合法的归属值() {
        assertFalse(ModuleRegistry.isModule(ModuleKeys.CORE));
        assertTrue(ModuleRegistry.isKnown(ModuleKeys.CORE));
        for (String key : ModuleRegistry.moduleKeys()) {
            assertTrue(ModuleRegistry.isModule(key));
            assertTrue(ModuleRegistry.isKnown(key));
        }
        assertFalse(ModuleRegistry.isKnown("nope"));
        assertFalse(ModuleRegistry.isModule("nope"));
    }

    @Test
    void 未知key_取定义直接抛错() {
        assertThrows(IllegalArgumentException.class, () -> ModuleRegistry.get("core"));
        assertThrows(IllegalArgumentException.class, () -> ModuleRegistry.get("nope"));
        assertThrows(IllegalArgumentException.class, () -> ModuleRegistry.transitiveDependencies("nope"));
    }

    @Test
    void 每个模块都有入口路径与说明() {
        for (ModuleDef def : ModuleRegistry.all()) {
            assertTrue(def.entryPath().startsWith("/"), def.key() + " 的入口路径要能直接当路由用");
            assertFalse(def.label().isBlank(), def.key() + " 缺显示名");
            assertFalse(def.description().isBlank(), def.key() + " 缺说明");
        }
    }

    @Test
    void 可选集成只有四条_方向是谁集成到谁() {
        assertEquals(List.of("mission"), ModuleRegistry.optionalIntegrationsOf("profile"), "画像 → 任务");
        assertEquals(List.of("mission"), ModuleRegistry.optionalIntegrationsOf("billing"), "计费 → 任务");
        assertEquals(List.of("profile"), ModuleRegistry.optionalIntegrationsOf("risk"), "风控 → 画像");
        assertEquals(List.of(), ModuleRegistry.optionalIntegrationsOf("mission"), "任务没有可选集成");
        assertEquals(List.of("mission"), ModuleRegistry.optionalIntegrationsOf("file_security"), "文件安全 → 任务");
        assertEquals(4, ModuleRegistry.all().stream().mapToInt(def -> def.optionalIntegrations().size()).sum());
        assertThrows(IllegalArgumentException.class, () -> ModuleRegistry.optionalIntegrationsOf("core"));
    }

    @Test
    void 可选集成不混进硬依赖_两条硬依赖原样不变() {
        assertEquals(List.of("profile"), ModuleRegistry.get("mission").dependsOn());
        assertEquals(List.of("risk"), ModuleRegistry.get("file_security").dependsOn());
        assertEquals(List.of("mission"), ModuleRegistry.transitiveDependents("profile"), "画像的可选集成没有变成任务的硬依赖");
        for (ModuleDef def : ModuleRegistry.all()) {
            for (String optional : def.optionalIntegrations()) {
                assertFalse(def.dependsOn().contains(optional), def.key() + " 把 " + optional + " 同时写成了硬依赖");
                assertFalse(ModuleRegistry.transitiveDependencies(def.key()).contains(optional));
            }
        }
    }

    @Test
    void 定义里的列表改不了() {
        assertThrows(UnsupportedOperationException.class, () -> ModuleRegistry.get("profile").dependsOn().add("risk"));
        assertThrows(UnsupportedOperationException.class, () -> ModuleRegistry.get("profile").optionalIntegrations().add("risk"));
    }

    @Test
    void 注册表自检_写错的依赖和可选集成类加载时就报错() {
        ModuleDef profile = ModuleRegistry.get("profile");
        ModuleDef risk = ModuleRegistry.get("risk");
        ModuleDef mission = ModuleRegistry.get("mission");

        assertDoesNotThrow(() -> ModuleRegistry.validate(List.of(profile, risk, mission)));
        assertDoesNotThrow(() -> ModuleRegistry.validate(List.of(profile, mission, risk)),
            "可选集成可以指向排在后面的模块");

        // 每条用例只违反一条规则，并认报错原因：同一个入参可能同时违反两条规则，
        // 只断「抛了 IllegalStateException」会被另一条规则抢先报错顶过去（变异 G10 实测存活，2026-12-14）
        assertRejected("模块 key 重复", List.of(profile, profile), "key 重复");
        assertRejected("没有排在它前面", List.of(mission), "被依赖的模块没排在前面");
        assertRejected("可选集成 mission 不是别的业务模块",
            List.of(def("mission", List.of(), List.of("mission"))), "可选集成指自己");
        // 这条用造出来的 profile（无可选集成）：真 profile 自带可选集成 mission，而这份清单里没有 mission，
        // 会先因为 profile 那一条被拒——规则虽然同类，被拒的模块却不是想测的那个
        assertRejected("可选集成 core 不是别的业务模块",
            List.of(def("profile", List.of(), List.of()), def("billing", List.of(), List.of("core"))),
            "可选集成指了不存在的模块");
        assertRejected("同时写进了硬依赖和可选集成",
            List.of(profile, def("mission", List.of("profile"), List.of("profile"))),
            "同一个模块同时写进硬依赖和可选集成");
    }

    /** 断言「正因为这一条规则」被拒：异常类型对、报错话里带着这条规则的说法 */
    private static void assertRejected(String expectedFragment, List<ModuleDef> defs, String why) {
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> ModuleRegistry.validate(defs), why);
        assertTrue(ex.getMessage().contains(expectedFragment), why + "——实际报的是：" + ex.getMessage());
    }

    private static ModuleDef def(String key, List<String> dependsOn, List<String> optionalIntegrations) {
        return new ModuleDef(key, key, "测试用", dependsOn, optionalIntegrations, "/test");
    }
}
