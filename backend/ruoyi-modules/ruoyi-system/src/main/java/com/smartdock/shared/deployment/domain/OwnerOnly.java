package com.smartdock.shared.deployment.domain;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * owner 专属写接口（B5 §5）：Solo / Shared 形态下只有 {@code sys_deployment.owner_user_id} 能调。
 *
 * <p>Org 形态不生效（走角色权限）；超管身份不豁免；形态读不出来一律拒绝（fail-closed）。
 * 只标写操作，GET 接口不打——守卫 {@code OwnerOnlyCoverageTest} 钉住清单内每个非 GET 接口。</p>
 *
 * @author smartdock
 */
@Documented
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface OwnerOnly {
}
