package com.smartdock.shared.module.service;

import com.smartdock.shared.module.domain.ModuleBreakerContributor;
import com.smartdock.shared.module.domain.ModuleBreakerContributor.ModuleBreaker;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 部署级熔断项按模块归拢：五个模块都在结果里、写错的在启动后第一次调用就报错。
 *
 * @author smartdock
 */
@Tag("local")
class ModuleBreakerRegistryTest {

    private static final List<String> MODULE_ORDER = List.of("profile", "billing", "risk", "mission", "file_security");

    @SuppressWarnings("unchecked")
    private final ObjectProvider<ModuleBreakerContributor> provider = mock(ObjectProvider.class);
    private final ModuleBreakerRegistry registry = new ModuleBreakerRegistry(provider);

    /** 每次调用都给一条新流：Stream 只能消费一次，照 Spring 的做法现取现用 */
    private void report(ModuleBreakerContributor... contributors) {
        when(provider.orderedStream()).thenAnswer(inv -> Stream.of(contributors));
    }

    @Test
    void 没有组件报_五个模块各一个空列表() {
        report();

        assertEquals(MODULE_ORDER, List.copyOf(registry.byModule().keySet()));
        registry.byModule().values().forEach(items -> assertEquals(List.of(), items));
    }

    @Test
    void 按模块归拢_模块顺序照注册表_同一模块内照上报顺序() {
        ModuleBreakerContributor riskJobs = () -> List.of(new ModuleBreaker("risk", "eventCollectionEnabled", "事件采集", false));
        ModuleBreakerContributor shared = () -> List.of(
            new ModuleBreaker("profile", "profileScoringEnabled", "画像打分", true),
            new ModuleBreaker("profile", "retentionCleanupEnabled", "保留期清理", false),
            new ModuleBreaker("risk", "autoActionEnabled", "自动处置", true));
        report(riskJobs, shared);

        assertEquals(MODULE_ORDER, List.copyOf(registry.byModule().keySet()));
        assertEquals(List.of("profileScoringEnabled", "retentionCleanupEnabled"),
            registry.byModule().get("profile").stream().map(ModuleBreaker::itemKey).toList());
        assertEquals(List.of("eventCollectionEnabled", "autoActionEnabled"),
            registry.byModule().get("risk").stream().map(ModuleBreaker::itemKey).toList());
        assertEquals(List.of(), registry.byModule().get("mission"));
    }

    @Test
    void 每次调用都重新问_不缓存() {
        report(() -> List.of(new ModuleBreaker("risk", "a", "甲", true)));
        assertEquals(1, registry.byModule().get("risk").size());

        report();
        assertEquals(0, registry.byModule().get("risk").size(), "第二次问不到就是没有——运维改了开关下一次请求就得看得到");
    }

    @Test
    void 报了不存在的模块_直接抛错并点名是哪一项() {
        report(() -> List.of(new ModuleBreaker("core", "eventCollectionEnabled", "事件采集", true)));

        IllegalStateException ex = assertThrows(IllegalStateException.class, registry::byModule);

        assertTrue(ex.getMessage().contains("「eventCollectionEnabled」"), ex.getMessage());
        assertTrue(ex.getMessage().contains("core"), ex.getMessage());
    }

    @Test
    void 同一模块里两项重名_直接抛错_不同模块同名不算() {
        report(
            () -> List.of(new ModuleBreaker("risk", "dup", "甲", true)),
            () -> List.of(new ModuleBreaker("risk", "dup", "乙", false)));
        IllegalStateException ex = assertThrows(IllegalStateException.class, registry::byModule, "同模块重名：页面上分不清是哪一项");
        assertTrue(ex.getMessage().contains("「dup」"), ex.getMessage());

        report(
            () -> List.of(new ModuleBreaker("risk", "same", "甲", true)),
            () -> List.of(new ModuleBreaker("profile", "same", "乙", false)));
        assertEquals(1, registry.byModule().get("risk").size());
        assertEquals(1, registry.byModule().get("profile").size());
    }
}
