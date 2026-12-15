package com.smartdock.risk.config;

import com.smartdock.shared.module.domain.ModuleBreakerContributor.ModuleBreaker;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 部署级熔断登记：五个开关各自属于哪个业务模块、默认状态、标签非空；
 * 同一模块下 itemKey 不重复（重复会让模块目录页启动报错）。
 *
 * @author smartdock
 */
@Tag("local")
class RolloutBreakerContributorTest {

    @Test
    void 五个熔断项按模块登记且默认状态与开关一致() {
        List<ModuleBreaker> breakers = new RolloutBreakerContributor(new RolloutProperties()).breakers();

        assertEquals(List.of(
            "risk:event-collection-enabled:开",
            "risk:l2-enforcement-enabled:开",
            "risk:l34-enforcement-enabled:开",
            "mission:content-moderation-enabled:关",
            "mission:content-block-enabled:关"),
            breakers.stream().map(b -> b.moduleKey() + ":" + b.itemKey() + ":" + (b.on() ? "开" : "关")).toList());
        breakers.forEach(b -> {
            assertFalse(b.label() == null || b.label().isBlank(), "标签不能为空：" + b.itemKey());
            assertTrue(ModuleKeys.RISK.equals(b.moduleKey()) || ModuleKeys.MISSION.equals(b.moduleKey()),
                "只能登记业务模块：" + b.moduleKey());
        });
    }

    @Test
    void itemKey在同一模块内不重复() {
        List<ModuleBreaker> breakers = new RolloutBreakerContributor(new RolloutProperties()).breakers();

        long distinct = breakers.stream().map(b -> b.moduleKey() + "|" + b.itemKey()).distinct().count();
        assertEquals(breakers.size(), distinct);
    }
}
