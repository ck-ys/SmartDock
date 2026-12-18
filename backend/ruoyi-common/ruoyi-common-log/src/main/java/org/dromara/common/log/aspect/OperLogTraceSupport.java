package org.dromara.common.log.aspect;

import org.dromara.common.log.event.OperLogEvent;

/**
 * Q20/03C P0 #17：跨租户写操作操作日志留痕。
 *
 * <p>平台管理员切到目标租户 B 执行写操作时：真实操作人仍记在 realOperName，登录租户记在
 * loginTenantId，目标租户记在 targetTenantId；操作行归到目标租户（tenantId=B），
 * 展示名 operName 写「平台管理员」，目标租户管理员在本单位操作日志即可查到。
 * 同租户操作保持 operName=真实用户名、tenantId=登录租户。</p>
 */
public final class OperLogTraceSupport {

    public static final String PLATFORM_ADMIN_DISPLAY = "平台管理员";

    private OperLogTraceSupport() {
    }

    public static void applyCrossTenantTrace(OperLogEvent event, String loginTenantId,
                                             String targetTenantId, String realOperName) {
        if (event == null) {
            return;
        }
        String login = trimToNull(loginTenantId);
        String target = trimToNull(targetTenantId);
        String real = trimToNull(realOperName);
        String effectiveTarget = target != null ? target : login;
        boolean crossTenant = login != null && effectiveTarget != null && !login.equals(effectiveTarget);
        event.setLoginTenantId(login);
        event.setTargetTenantId(effectiveTarget);
        event.setRealOperName(real);
        if (crossTenant) {
            event.setTenantId(effectiveTarget);
            event.setOperName(PLATFORM_ADMIN_DISPLAY);
        } else {
            event.setTenantId(login != null ? login : effectiveTarget);
            if (real != null) {
                event.setOperName(real);
            }
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
