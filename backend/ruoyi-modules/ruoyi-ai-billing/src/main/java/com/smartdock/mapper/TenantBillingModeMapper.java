package com.smartdock.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import com.smartdock.domain.TenantBillingMode;

import java.util.Date;

/**
 * 租户 AI 消费方式开关 Mapper（业务批8 Q7 丁）：跨租户管理表，谓词显式 tenantId。
 * 读侧在反应式线程（计费装饰器 creditsMode 判定）也会调用，禁租户拦截。
 */
@InterceptorIgnore(tenantLine = "true")
public interface TenantBillingModeMapper extends BaseMapperPlus<TenantBillingMode, TenantBillingMode> {

    /** 读开关行（无行=null，视同 WALLET） */
    @Select("SELECT * FROM tenant_billing_mode WHERE tenant_id = #{tenantId}")
    TenantBillingMode selectByTenant(@Param("tenantId") String tenantId);

    /** 历史兼容：旧版「订阅成功自动切 CREDIT / 管理员显式切换」用的 upsert；两层账本并存后
     *  consume_mode 只按有无生效订阅推导、不再自动改写，本方法当前无业务调用方（保留给历史数据修复）。
     *  时间基准=App 时钟入参，与 deduct 行/ledgerRow 同纪律——JVM/DB 时钟实测有漂移，审计列须与流水可比 */
    @Insert("INSERT INTO tenant_billing_mode (tenant_id, consume_mode, update_by, update_time)"
        + " VALUES (#{tenantId}, #{mode}, #{updateBy}, #{updateTime})"
        + " ON CONFLICT (tenant_id) DO UPDATE SET consume_mode = EXCLUDED.consume_mode,"
        + " update_by = EXCLUDED.update_by, update_time = EXCLUDED.update_time")
    int upsertMode(@Param("tenantId") String tenantId, @Param("mode") String mode,
                   @Param("updateBy") Long updateBy, @Param("updateTime") Date updateTime);

    /** 读钱包兜底开关；无行/NULL 一律按 false（关）——缺行不能默认扣钱 */
    @Select("SELECT COALESCE((SELECT wallet_fallback_enabled FROM tenant_billing_mode WHERE tenant_id = #{tenantId}), false)")
    boolean selectWalletFallbackEnabled(@Param("tenantId") String tenantId);

    /** upsert 钱包兜底开关：只改这一列，不动 consume_mode（历史兼容列） */
    @Insert("INSERT INTO tenant_billing_mode (tenant_id, consume_mode, wallet_fallback_enabled, update_by, update_time)"
        + " VALUES (#{tenantId}, 'WALLET', #{enabled}, #{updateBy}, #{updateTime})"
        + " ON CONFLICT (tenant_id) DO UPDATE SET wallet_fallback_enabled = EXCLUDED.wallet_fallback_enabled,"
        + " update_by = EXCLUDED.update_by, update_time = EXCLUDED.update_time")
    int upsertWalletFallback(@Param("tenantId") String tenantId, @Param("enabled") boolean enabled,
                             @Param("updateBy") Long updateBy, @Param("updateTime") Date updateTime);

    /**
     * dspro P1-2 回修：订阅到期自动回写 WALLET 改<b>条件写</b>——判定下沉到同一语句，
     * 消灭「读到过期 → 并发 subscribe 刚提交 CREDIT → 盲写覆盖回 WALLET 且不再自愈」
     * 的竞态（原盲写在行锁排队后必然覆盖后提交的 CREDIT）。生效订阅存在时 0 行受影响，
     * 两种交错顺序都收敛到正确终态；时间基准用 App 时钟入参与 activeSubscription 同源。
     */
    @Update("UPDATE tenant_billing_mode SET consume_mode = 'WALLET', update_time = #{now}"
        + " WHERE tenant_id = #{tenantId} AND consume_mode = 'CREDIT'"
        + " AND NOT EXISTS (SELECT 1 FROM ai_credit_subscription s"
        + " WHERE s.tenant_id = #{tenantId} AND s.status = '1' AND s.end_time > #{now})")
    int revertToWalletIfStillExpired(@Param("tenantId") String tenantId, @Param("now") Date now);

    /** Q21：读计费关闭租户的每日调用次数兜底上限；无行/NULL=未配置不设上限。 */
    @Select("SELECT daily_call_cap FROM tenant_billing_mode WHERE tenant_id = #{tenantId}")
    Integer selectDailyCallCap(@Param("tenantId") String tenantId);

    /** Q21：只改 daily_call_cap 一列（NULL=清除上限），不动 consume_mode / 钱包兜底开关。 */
    @Insert("INSERT INTO tenant_billing_mode (tenant_id, consume_mode, daily_call_cap, update_by, update_time)"
        + " VALUES (#{tenantId}, 'WALLET', #{dailyCallCap}, #{updateBy}, #{updateTime})"
        + " ON CONFLICT (tenant_id) DO UPDATE SET daily_call_cap = EXCLUDED.daily_call_cap,"
        + " update_by = EXCLUDED.update_by, update_time = EXCLUDED.update_time")
    int upsertDailyCallCap(@Param("tenantId") String tenantId, @Param("dailyCallCap") Integer dailyCallCap,
                           @Param("updateBy") Long updateBy, @Param("updateTime") Date updateTime);
}
