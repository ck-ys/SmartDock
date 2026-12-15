package com.smartdock.shared.module.service;

import com.smartdock.shared.module.domain.ModuleBreakerContributor;
import com.smartdock.shared.module.domain.ModuleBreakerContributor.ModuleBreaker;
import com.smartdock.shared.module.domain.ModuleRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把各组件报上来的部署级熔断项按模块归拢，给模块目录页叠加显示。
 *
 * <p>每次调用都重新问一遍（熔断项很少，读的是内存里的配置），不缓存——运维改了 rollout.* 下一次请求就得看得到。
 * 这里只归拢、不叠加判断：模块开没开在 sys_module，两者由展示层各画各的。</p>
 *
 * <p>用 {@link ObjectProvider}：一个组件都没报时（默认就是这样）也照常启动，给五个模块各一个空列表。</p>
 *
 * @author smartdock
 */
@Component
@RequiredArgsConstructor
public class ModuleBreakerRegistry {

    private final ObjectProvider<ModuleBreakerContributor> contributors;

    /**
     * 每个业务模块的熔断项（五个模块都在 key 里，没有就是空列表）。
     *
     * @throws IllegalStateException 有组件报了不存在的模块，或同一模块里两项重名——都是代码写错，早失败早发现
     */
    public Map<String, List<ModuleBreaker>> byModule() {
        Map<String, List<ModuleBreaker>> result = new LinkedHashMap<>();
        for (String key : ModuleRegistry.moduleKeys()) {
            result.put(key, new ArrayList<>());
        }
        Set<String> seen = new HashSet<>();
        for (ModuleBreakerContributor contributor : contributors.orderedStream().toList()) {
            for (ModuleBreaker breaker : contributor.breakers()) {
                if (!ModuleRegistry.isModule(breaker.moduleKey())) {
                    throw new IllegalStateException(contributor.getClass().getName()
                        + " 报的熔断项「" + breaker.itemKey() + "」属于未知的业务模块：" + breaker.moduleKey());
                }
                if (!seen.add(breaker.moduleKey() + "\n" + breaker.itemKey())) {
                    throw new IllegalStateException("部署级熔断项重名：模块 " + breaker.moduleKey() + " 的「" + breaker.itemKey() + "」");
                }
                result.get(breaker.moduleKey()).add(breaker);
            }
        }
        return result;
    }
}
