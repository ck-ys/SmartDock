package com.smartdock.risk.config;

import com.smartdock.shared.module.domain.ModuleBreakerContributor;
import com.smartdock.shared.module.domain.ModuleBreakerContributor.ModuleBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 启动时播报当前关着的部署级熔断项（运维应急开关重启才生效，启动日志是唯一提示窗口）。
 *
 * <p>格式固定 {@code [ROLLOUT_BREAKER] module=<key> item=<key> state=off}，一条一项；
 * 没有任何项关着时打一行 {@code [ROLLOUT_BREAKER] none}。这是核心入口，不随业务模块开关。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RolloutBreakerStartupListener {

    private final ObjectProvider<ModuleBreakerContributor> contributors;

    @EventListener(ApplicationReadyEvent.class)
    public void logClosedBreakers() {
        List<String> offLines = offLines(collect());
        if (offLines.isEmpty()) {
            log.info("[ROLLOUT_BREAKER] none");
            return;
        }
        offLines.forEach(log::warn);
    }

    private List<ModuleBreaker> collect() {
        List<ModuleBreaker> all = new ArrayList<>();
        contributors.orderedStream().forEach(contributor -> all.addAll(contributor.breakers()));
        return all;
    }

    /** 纯函数：关着的项按固定格式逐条给出，给单测逐字钉死。 */
    static List<String> offLines(List<ModuleBreaker> breakers) {
        List<String> lines = new ArrayList<>();
        for (ModuleBreaker breaker : breakers) {
            if (!breaker.on()) {
                lines.add("[ROLLOUT_BREAKER] module=" + breaker.moduleKey()
                    + " item=" + breaker.itemKey() + " state=off");
            }
        }
        return lines;
    }
}
