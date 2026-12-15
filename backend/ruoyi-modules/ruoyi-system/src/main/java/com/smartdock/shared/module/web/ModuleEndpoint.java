package com.smartdock.shared.module.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标明一个接口属于哪个业务模块：模块没打开时，这个接口不放行。
 *
 * <p>可以标在 Controller 类上（整个类都算），也可以标在方法上（只管这一个，优先于类上的）。
 * 值用 {@code core} 或五个模块 key（profile / billing / risk / mission / file_security）。</p>
 *
 * <p>不标的后果见 {@link ModuleEndpointRegistry}：业务模块包里的接口按包归属；其余按 core；
 * {@code com.smartdock.controller.*}（计费和文件安全共用的层优先老包）必须显式标，不标服务启动失败。</p>
 *
 * @author smartdock
 */
@Documented
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface ModuleEndpoint {

    /** core / profile / billing / risk / mission / file_security */
    String value();
}
