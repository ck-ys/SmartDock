package com.smartdock.risk.config;

import com.smartdock.shared.module.domain.ModuleBreakerContributor.ModuleBreaker;
import com.smartdock.shared.module.domain.ModuleKeys;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动播报格式：关着的项一条一行、格式逐字固定；全开时不打条目（听者只看到 none）。
 *
 * @author smartdock
 */
@Tag("local")
class RolloutBreakerStartupListenerTest {

    @Test
    void 关着的项按固定格式逐条输出() {
        List<String> lines = RolloutBreakerStartupListener.offLines(List.of(
            new ModuleBreaker(ModuleKeys.RISK, "event-collection-enabled", "行为事件采集", true),
            new ModuleBreaker(ModuleKeys.RISK, "l2-enforcement-enabled", "L2 中风险校验", false),
            new ModuleBreaker(ModuleKeys.MISSION, "content-moderation-enabled", "任务内容机审", false)));

        assertEquals(List.of(
            "[ROLLOUT_BREAKER] module=risk item=l2-enforcement-enabled state=off",
            "[ROLLOUT_BREAKER] module=mission item=content-moderation-enabled state=off"), lines);
    }

    @Test
    void 全部开着时不输出条目() {
        assertTrue(RolloutBreakerStartupListener.offLines(List.of(
            new ModuleBreaker(ModuleKeys.RISK, "event-collection-enabled", "行为事件采集", true))).isEmpty());
        assertTrue(RolloutBreakerStartupListener.offLines(List.of()).isEmpty());
    }
}
