package com.smartdock.shared.module.web;

import com.smartdock.shared.module.domain.ModuleKeys;
import com.smartdock.shared.module.domain.ModuleRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 端点归属：每个接口属于 core 还是哪个业务模块。
 *
 * <p>判定顺序（先命中先算）：</p>
 * <ol>
 *   <li>方法上的 {@link ModuleEndpoint}；</li>
 *   <li>类上的 {@link ModuleEndpoint}；</li>
 *   <li>按包归属——业务模块自己的包里的接口算这个模块的
 *       （画像与分析 → profile，任务 → mission，风控 → risk）；</li>
 *   <li>其余按 core（登录、getInfo、getRouters、系统管理、AI 助手、计费里留核心的接口……）。</li>
 * </ol>
 *
 * <p>例外：{@code com.smartdock.controller.*} 是计费和文件安全共用的「层优先」老包，里面既有核心接口
 * 又有两个模块的接口，按包猜不出来——这里的每个接口必须显式标注，漏一个服务就启动失败，
 * 报错点名到类。端点表不是手写的：启动时从 RequestMappingHandlerMapping 实际枚举，新加的接口自动在册。</p>
 *
 * @author smartdock
 */
@Slf4j
@Component
public class ModuleEndpointRegistry implements SmartInitializingSingleton {

    /** 包前缀 → 模块 */
    static final Map<String, String> PACKAGE_PREFIXES = Map.of(
        "com.smartdock.profile.", ModuleKeys.PROFILE,
        "com.smartdock.analytics.", ModuleKeys.PROFILE,
        "com.smartdock.mission.", ModuleKeys.MISSION,
        "com.smartdock.risk.", ModuleKeys.RISK);

    /** 必须显式标注的包：层优先的老包，按包猜不出归属 */
    static final String EXPLICIT_ONLY_PREFIX = "com.smartdock.controller.";

    private final ObjectProvider<RequestMappingHandlerMapping> handlerMappings;
    private final Map<HandlerMethod, String> cache = new ConcurrentHashMap<>();

    public ModuleEndpointRegistry(ObjectProvider<RequestMappingHandlerMapping> handlerMappings) {
        this.handlerMappings = handlerMappings;
    }

    /** 这个接口属于哪个模块；core 表示不随业务模块开关 */
    public String moduleOf(HandlerMethod handlerMethod) {
        return cache.computeIfAbsent(handlerMethod, this::resolve);
    }

    /** 已登记的接口数（给守卫测试与启动日志用） */
    public int size() {
        return cache.size();
    }

    /**
     * 启动自检：所有接口都必须能判出归属，标了未知 key 也在这里报。
     */
    @Override
    public void afterSingletonsInstantiated() {
        List<String> problems = new ArrayList<>();
        int total = 0;
        for (RequestMappingHandlerMapping mapping : handlerMappings.orderedStream().toList()) {
            for (Map.Entry<RequestMappingInfo, HandlerMethod> e : mapping.getHandlerMethods().entrySet()) {
                total++;
                try {
                    moduleOf(e.getValue());
                } catch (UnresolvedEndpointException ex) {
                    problems.add(ex.getMessage());
                }
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("业务模块闸：有 " + problems.size() + " 个接口没有标明属于哪个业务模块"
                + "（给类或方法加 @ModuleEndpoint，值用 core / profile / billing / risk / mission / file_security）：\n  "
                + String.join("\n  ", problems));
        }
        log.info("业务模块闸：已登记 {} 个接口的归属", total);
    }

    String resolve(HandlerMethod handlerMethod) {
        ModuleEndpoint onMethod = handlerMethod.getMethodAnnotation(ModuleEndpoint.class);
        if (onMethod != null) {
            return checked(onMethod.value(), handlerMethod);
        }
        ModuleEndpoint onClass = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), ModuleEndpoint.class);
        if (onClass != null) {
            return checked(onClass.value(), handlerMethod);
        }
        String beanType = handlerMethod.getBeanType().getName();
        for (Map.Entry<String, String> prefix : PACKAGE_PREFIXES.entrySet()) {
            if (beanType.startsWith(prefix.getKey())) {
                return prefix.getValue();
            }
        }
        if (beanType.startsWith(EXPLICIT_ONLY_PREFIX)) {
            throw new UnresolvedEndpointException(describe(handlerMethod));
        }
        return ModuleKeys.CORE;
    }

    private static String checked(String key, HandlerMethod handlerMethod) {
        if (!ModuleRegistry.isKnown(key)) {
            throw new IllegalStateException("业务模块闸：" + describe(handlerMethod)
                + " 标了未知的模块 key「" + key + "」，只能是 core / profile / billing / risk / mission / file_security");
        }
        return key;
    }

    private static String describe(HandlerMethod handlerMethod) {
        return handlerMethod.getBeanType().getSimpleName() + "#" + handlerMethod.getMethod().getName();
    }

    /** 启动期：某个接口判不出归属 */
    static final class UnresolvedEndpointException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        UnresolvedEndpointException(String endpoint) {
            super(endpoint);
        }
    }
}
