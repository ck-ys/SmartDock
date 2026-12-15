package com.smartdock.shared.module.domain;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记一个「后台入口」属于哪个业务模块：定时任务、事件监听、异步方法的入口方法。
 *
 * <p>与 {@link com.smartdock.shared.module.web.ModuleEndpoint} 分工：那个管 HTTP 接口（模块没开直接 403 MODULE_DISABLED），
 * 这个管没有请求线程的入口——模块没开时，入口方法自己判 {@link ModuleGate} 后跳过这一轮。</p>
 *
 * <ul>
 *   <li>只能标五个业务模块之一；核心入口不标它，在 {@code ModuleEntryGuardTest} 的核心白名单里登记；</li>
 *   <li>标了就必须真的接闸：方法体里要调用 {@code ModuleGate}（守卫测试会查源码，只打注解不接闸算未登记）；</li>
 *   <li>只标方法，不标类：一个类里可能既有核心任务又有业务任务。</li>
 * </ul>
 *
 * @author smartdock
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ModuleEntry {

    /** profile / billing / risk / mission / file_security */
    String value();
}
