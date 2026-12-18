package com.smartdock.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import com.smartdock.domain.AiUsage;
import com.smartdock.domain.vo.AiUsageVo;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * AI 调用消耗台账 Mapper。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine="true")}（Q22-1）：成本看板七接口支持平台管理员
 * 选中租户，若仍由租户行级拦截器按登录/动态租户再注入 {@code tenant_id}，会与显式选中的
 * {@code tenant_id} 条件相撞查出空列表。租户隔离由各查询自带的 {@code tenant_id} 谓词负责
 * （与 {@link AiUsageAnalysisMapper} 同配方）。新增查询必须显式带租户条件。</p>
 *
 * @author smartdock
 */
@InterceptorIgnore(tenantLine = "true")
public interface AiUsageMapper extends BaseMapperPlus<AiUsage, AiUsageVo> {

    /**
     * Q3-A（2026-10-23 拍板）：租户最近一次成功调用过的配置。
     * 默认模型缺失/关闭时，用户侧沿用上次选择，不再给空下拉。
     * 排除 PATROL 自证行，只认真实业务调用；按 create_time 倒序取首行
     * （走 create_time 索引，不做全历史 GROUP BY）。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT config_id
          FROM ai_usage
         WHERE tenant_id = #{tenantId}
           AND config_id IS NOT NULL
           AND success = '1'
           AND caller <> 'PATROL'
         ORDER BY create_time DESC
         LIMIT 1
        """)
    Long latestUsedConfigId(@Param("tenantId") String tenantId);

    /** 本周成功调用次数（排除 PATROL 巡检行；计费运营闭环 Q2 四张卡之一）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(*) FROM ai_usage WHERE tenant_id = #{tenantId}"
        + " AND success = '1' AND caller <> 'PATROL' AND create_time >= #{since}")
    long countSuccessSince(@Param("tenantId") String tenantId, @Param("since") Date since);

    /**
     * Q22-1 汇总卡（总量/成功数/已知 CNY 金额/未知成本行数）：聚合下推数据库，
     * 不再把整租户台账拉进 JVM。CNY 口径与价格缺失口径与 Java 侧逐字对齐。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT COUNT(*) AS total_calls,
               COUNT(*) FILTER (WHERE success = '1') AS success_calls,
               COALESCE(SUM(cost_amount) FILTER (WHERE (currency IS NULL
                              OR currency ~ '^[[:space:]]*$'
                              OR currency ~* '^[[:space:]]*cny[[:space:]]*$')
                          AND cost_amount IS NOT NULL
                          AND COALESCE(pricing_snapshot, '') NOT LIKE '%"priceMissing":true%'), 0) AS known_cost,
               COUNT(*) FILTER (WHERE (currency IS NULL
                              OR currency ~ '^[[:space:]]*$'
                              OR currency ~* '^[[:space:]]*cny[[:space:]]*$')
                          AND (cost_amount IS NULL
                               OR COALESCE(pricing_snapshot, '') LIKE '%"priceMissing":true%')) AS unknown_count
          FROM ai_usage
         WHERE tenant_id = #{tenantId}
        """)
    Map<String, Object> summarizeUsage(@Param("tenantId") String tenantId);

    /** Q22-1 汇总卡按 caller 分布：调用次数 + 已知/未知成本（SQL 聚合）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT CASE WHEN caller IS NULL OR caller ~ '^[[:space:]]*$' THEN 'UNKNOWN' ELSE caller END AS caller,
               COUNT(*) AS calls,
               COALESCE(SUM(cost_amount) FILTER (WHERE (currency IS NULL
                              OR currency ~ '^[[:space:]]*$'
                              OR currency ~* '^[[:space:]]*cny[[:space:]]*$')
                          AND cost_amount IS NOT NULL
                          AND COALESCE(pricing_snapshot, '') NOT LIKE '%"priceMissing":true%'), 0) AS known_cost,
               COUNT(*) FILTER (WHERE (currency IS NULL
                              OR currency ~ '^[[:space:]]*$'
                              OR currency ~* '^[[:space:]]*cny[[:space:]]*$')
                          AND cost_amount IS NOT NULL
                          AND COALESCE(pricing_snapshot, '') NOT LIKE '%"priceMissing":true%') AS known_count,
               COUNT(*) FILTER (WHERE (currency IS NULL
                              OR currency ~ '^[[:space:]]*$'
                              OR currency ~* '^[[:space:]]*cny[[:space:]]*$')
                          AND (cost_amount IS NULL
                               OR COALESCE(pricing_snapshot, '') LIKE '%"priceMissing":true%')) AS unknown_count
          FROM ai_usage
         WHERE tenant_id = #{tenantId}
         GROUP BY 1
         ORDER BY MIN(usage_id)
        """)
    List<Map<String, Object>> summarizeUsageByCaller(@Param("tenantId") String tenantId);

    /**
     * Q22-1 汇总卡近 7 个上海自然日每日成本（含今天）：日键在 SQL 里按 create_time
     * （库内即北京时间墙上时间）切日；{@code since} 为 6 天前上海零点，含首尾共 7 天。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("""
        SELECT to_char(create_time, 'YYYY-MM-DD') AS day,
               COALESCE(SUM(cost_amount) FILTER (WHERE (currency IS NULL
                              OR currency ~ '^[[:space:]]*$'
                              OR currency ~* '^[[:space:]]*cny[[:space:]]*$')
                          AND cost_amount IS NOT NULL
                          AND COALESCE(pricing_snapshot, '') NOT LIKE '%"priceMissing":true%'), 0) AS known_cost,
               COUNT(*) FILTER (WHERE (currency IS NULL
                              OR currency ~ '^[[:space:]]*$'
                              OR currency ~* '^[[:space:]]*cny[[:space:]]*$')
                          AND cost_amount IS NOT NULL
                          AND COALESCE(pricing_snapshot, '') NOT LIKE '%"priceMissing":true%') AS known_count,
               COUNT(*) FILTER (WHERE (currency IS NULL
                              OR currency ~ '^[[:space:]]*$'
                              OR currency ~* '^[[:space:]]*cny[[:space:]]*$')
                          AND (cost_amount IS NULL
                               OR COALESCE(pricing_snapshot, '') LIKE '%"priceMissing":true%')) AS unknown_count
          FROM ai_usage
         WHERE tenant_id = #{tenantId}
           AND create_time >= #{since}
         GROUP BY 1
         ORDER BY MIN(usage_id)
        """)
    List<Map<String, Object>> summarizeUsageDailySince(@Param("tenantId") String tenantId,
                                                      @Param("since") LocalDateTime since);
}
