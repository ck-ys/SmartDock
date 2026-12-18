package org.dromara.system.service;

import org.dromara.common.core.constant.SystemConstants;
import org.dromara.common.core.constant.TenantConstants;
import org.dromara.system.domain.vo.SysTenantVo;

import java.time.Duration;
import java.util.Date;

/**
 * 单位「可登录 / 可写」统一口径（2026-09-26；Q20-1 扩充）
 *
 * <p>登录侧 {@code SysLoginService.loginable}、忘记密码 {@code SysPwdResetService}
 * 原本各抄一份且已现边界漂移（一处 !before 两处 !after），收敛到此公共谓词。</p>
 *
 * <p>口径：000000 管理租户豁免；未停用 且（永不过期 或 尚未到期，expireTime 相等瞬间放行统一 !after）。
 * 写操作与登录同口径：单位停用或到期期间禁止写，统一调用 {@link #isWritable}。</p>
 *
 * @author smartdock
 */
public final class SysTenantLoginChecker {

    /** 到期前提醒提前量：7 天（Q20-1） */
    public static final long EXPIRY_REMINDER_DAYS = 7L;

    private SysTenantLoginChecker() {
    }

    /**
     * 单位当前是否可登录
     *
     * @param tenant 单位（null 视为不可登录）
     * @param now    判定时点
     */
    public static boolean isLoginable(SysTenantVo tenant, Date now) {
        if (tenant == null) {
            return false;
        }
        if (TenantConstants.DEFAULT_TENANT_ID.equals(tenant.getTenantId())) {
            return true;
        }
        return !SystemConstants.DISABLE.equals(tenant.getStatus())
            && (tenant.getExpireTime() == null || !now.after(tenant.getExpireTime()));
    }

    /**
     * 单位当前是否可写：与可登录同口径（停用 / 到期即冻结写入）
     */
    public static boolean isWritable(SysTenantVo tenant, Date now) {
        return isLoginable(tenant, now);
    }

    /**
     * 是否在到期前 7 天内（不含已到期 / 已停用，默认租户豁免）——负责人收件箱提醒判据
     */
    public static boolean isExpiringWithin(SysTenantVo tenant, Date now) {
        if (tenant == null || TenantConstants.DEFAULT_TENANT_ID.equals(tenant.getTenantId())) {
            return false;
        }
        if (SystemConstants.DISABLE.equals(tenant.getStatus()) || tenant.getExpireTime() == null) {
            return false;
        }
        if (now.after(tenant.getExpireTime())) {
            return false;
        }
        long windowMs = Duration.ofDays(EXPIRY_REMINDER_DAYS).toMillis();
        return tenant.getExpireTime().getTime() - now.getTime() <= windowMs;
    }
}
