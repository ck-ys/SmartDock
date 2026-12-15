package com.smartdock.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import com.smartdock.domain.TenantWalletLedger;
import com.smartdock.domain.vo.TenantWalletLedgerVo;
import com.smartdock.domain.vo.WalletLedgerSummaryVo;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 租户钱包流水 Mapper。
 *
 * <p>流水表跟随钱包表, 同属跨租户管理, 关闭租户拦截器(同 {@link TenantWalletMapper})。</p>
 *
 * @author smartdock
 */
@InterceptorIgnore(tenantLine = "true")
public interface TenantWalletLedgerMapper extends BaseMapperPlus<TenantWalletLedger, TenantWalletLedgerVo> {

    /**
     * 按筛选条件合计收入/支出/净额/笔数（2026-11-25 钱包流水批 Q5）。
     *
     * <p>旧口径是「当前页合计」——翻页数字就变，用户以为同一个数在跳。这里与列表同条件全量聚合。</p>
     *
     * <p>租户拦截器对本表关闭，所以 tenant_id 条件必须由调用方显式传入（不传=全平台，仅超管口径）。
     * 时间区间用半开 [begin, endExcl)，见 {@code com.smartdock.common.text.DayRange}。</p>
     */
    @Select("<script>"
        + "SELECT COALESCE(SUM(CASE WHEN direction = 'IN' THEN amount ELSE 0 END), 0) AS total_in,"
        + " COALESCE(SUM(CASE WHEN direction = 'OUT' THEN amount ELSE 0 END), 0) AS total_out,"
        + " COALESCE(SUM(CASE WHEN direction = 'IN' THEN amount ELSE -amount END), 0) AS net,"
        + " COUNT(*) AS count"
        + " FROM tenant_wallet_ledger WHERE del_flag = '0'"
        + "<if test='tenantId != null'> AND tenant_id = #{tenantId}</if>"
        + "<if test='walletId != null'> AND wallet_id = #{walletId}</if>"
        + "<if test='serviceCode != null'> AND service_code = #{serviceCode}</if>"
        + "<if test='direction != null'> AND direction = #{direction}</if>"
        + "<if test='bizType != null'> AND biz_type = #{bizType}</if>"
        + "<if test='begin != null'> AND create_time &gt;= #{begin}</if>"
        + "<if test='endExcl != null'> AND create_time &lt; #{endExcl}</if>"
        + "</script>")
    WalletLedgerSummaryVo sumByFilter(@Param("tenantId") String tenantId,
                                      @Param("walletId") Long walletId,
                                      @Param("serviceCode") String serviceCode,
                                      @Param("direction") String direction,
                                      @Param("bizType") String bizType,
                                      @Param("begin") Date begin,
                                      @Param("endExcl") Date endExcl);

    /**
     * 本周钱包兜底扣费（元 + 笔数）：只认挂在 AI 调用单据上、且快照标了
     * {@code walletFallback:true} 的 DEDUCT OUT——套餐购买/升配/加油包（AI_CREDIT_*）
     * 与纯钱包租户的主扣费都不算兜底（2026-12-13 多审回修：只按 AI_ 前缀会把两者全算进来）。
     */
    @Select("SELECT COALESCE(SUM(l.amount), 0) AS amount, COUNT(*) AS count"
        + " FROM tenant_wallet_ledger l"
        + " JOIN ai_usage u ON u.wallet_ledger_id = l.ledger_id"
        + " WHERE l.tenant_id = #{tenantId}"
        + " AND l.direction = 'OUT' AND l.biz_type = 'DEDUCT'"
        + " AND l.del_flag = '0' AND l.create_time >= #{since}"
        + " AND COALESCE(u.pricing_snapshot, '') LIKE '%\"walletFallback\":true%'")
    Map<String, Object> sumAiOutSince(@Param("tenantId") String tenantId, @Param("since") Date since);

    /** 本周钱包充值（元 + 笔数）：只认真实 RECHARGE IN；系统赠送体验金（ADMIN_GIFT）不算充值。 */
    @Select("SELECT COALESCE(SUM(amount), 0) AS amount, COUNT(*) AS count"
        + " FROM tenant_wallet_ledger WHERE tenant_id = #{tenantId}"
        + " AND direction = 'IN' AND biz_type = 'RECHARGE'"
        + " AND COALESCE(service_code, '') <> 'ADMIN_GIFT'"
        + " AND del_flag = '0' AND create_time >= #{since}")
    Map<String, Object> sumRechargeSince(@Param("tenantId") String tenantId, @Param("since") Date since);

    // ------------------------------------------------- 计费批 Q8/Q9：自动化预算与导出

    /** 某几条自动化运行在钱包侧实际扣了多少（元）；预算折算积分 1 元=100 积分 */
    @Select("<script>SELECT COALESCE(SUM(amount), 0) FROM tenant_wallet_ledger"
        + " WHERE tenant_id = #{tenantId} AND direction = 'OUT' AND del_flag = '0'"
        + " AND automation_run_id IN <foreach collection='runIds' item='i' open='(' separator=',' close=')'>#{i}</foreach>"
        + "</script>")
    BigDecimal sumOutByRunIds(@Param("tenantId") String tenantId,
                              @Param("runIds") Collection<Long> runIds);

    /** 单次运行钱包侧扣了多少（元）；导出「扣费来源」列 */
    @Select("SELECT COALESCE(SUM(amount), 0) FROM tenant_wallet_ledger"
        + " WHERE tenant_id = #{tenantId} AND direction = 'OUT' AND del_flag = '0' AND automation_run_id = #{runId}")
    BigDecimal sumOutByRunId(@Param("tenantId") String tenantId, @Param("runId") Long runId);

    /** 导出用：按运行号分组给每行「钱包金额」 */
    @Select("<script>SELECT automation_run_id AS \"runId\", COALESCE(SUM(amount), 0) AS amount"
        + " FROM tenant_wallet_ledger WHERE tenant_id = #{tenantId} AND direction = 'OUT' AND del_flag = '0'"
        + " AND automation_run_id IN <foreach collection='runIds' item='i' open='(' separator=',' close=')'>#{i}</foreach>"
        + " GROUP BY automation_run_id</script>")
    List<Map<String, Object>> sumOutGroupedByRunIds(@Param("tenantId") String tenantId,
                                                    @Param("runIds") Collection<Long> runIds);
}
