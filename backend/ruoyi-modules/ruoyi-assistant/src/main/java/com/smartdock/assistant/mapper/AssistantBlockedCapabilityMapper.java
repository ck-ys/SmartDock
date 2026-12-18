package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantBlockedCapability;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 被挡能力登记 Mapper（三张板并行 Q2，2026-12-17）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine="true")}：工具线程 / 管理统计都没有可靠的租户上下文，
 * 租户一律显式传参、SQL 自带 {@code tenant_id} 谓词（与 {@code AssistantSkillUsageMapper} 同口径）。
 * 跨租户聚合只在服务层确认「平台超管」后才传 {@code tenantId=null}，SQL 里以动态条件表达；
 * {@code sys_tenant} 在租户插件排除表里，LEFT JOIN 取租户名不影响隔离。</p>
 *
 * <p>时间列是 {@code timestamp without time zone}，写入与查询边界都用 GMT+8 墙上时间（{@link LocalDateTime}），
 * 不依赖 DB 会话时区，也不做时区换算。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantBlockedCapabilityMapper extends BaseMapper<AssistantBlockedCapability> {

    /** 同一用户同一会话最近一条登记（按钮没传 need 时取它的摘要） */
    @Select("SELECT * FROM assistant_blocked_capability"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id=#{threadId}"
        + " ORDER BY create_time DESC, id DESC LIMIT 1")
    AssistantBlockedCapability selectLatest(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                            @Param("threadId") String threadId);

    /** 同一用户同一会话最近一条「按钮」登记（60 秒去重用） */
    @Select("SELECT * FROM assistant_blocked_capability"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id=#{threadId} AND source='button'"
        + " ORDER BY create_time DESC, id DESC LIMIT 1")
    AssistantBlockedCapability selectLatestButton(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                                  @Param("threadId") String threadId);

    /** 时间窗内条数；{@code tenantId=null} = 全租户（仅平台超管统计使用） */
    @Select("<script>SELECT COUNT(*) FROM assistant_blocked_capability"
        + " WHERE create_time &gt;= #{from} AND create_time &lt; #{to}"
        + "<if test='tenantId != null'> AND tenant_id = #{tenantId}</if>"
        + "</script>")
    long countRange(@Param("tenantId") String tenantId, @Param("from") LocalDateTime from,
                    @Param("to") LocalDateTime to);

    /** 时间窗内按天聚合（GMT+8 墙上时间直接截日期；固定升序）。返回列：day、cnt */
    @Select("<script>SELECT to_char(create_time, 'YYYY-MM-DD') AS day, COUNT(*) AS cnt"
        + " FROM assistant_blocked_capability"
        + " WHERE create_time &gt;= #{from} AND create_time &lt; #{to}"
        + "<if test='tenantId != null'> AND tenant_id = #{tenantId}</if>"
        + " GROUP BY 1 ORDER BY 1 ASC</script>")
    List<Map<String, Object>> countByDay(@Param("tenantId") String tenantId, @Param("from") LocalDateTime from,
                                         @Param("to") LocalDateTime to);

    /** 时间窗内本租户按租户聚合（租户管理员口径：只统计本租户）。返回列：tenantid、tenantname、cnt */
    @Select("SELECT b.tenant_id AS tenantid,"
        + " COALESCE(NULLIF(t.company_name, ''), b.tenant_id) AS tenantname, COUNT(*) AS cnt"
        + " FROM assistant_blocked_capability b"
        + " LEFT JOIN sys_tenant t ON t.tenant_id = b.tenant_id"
        + " WHERE b.create_time >= #{from} AND b.create_time < #{to} AND b.tenant_id = #{tenantId}"
        + " GROUP BY b.tenant_id, COALESCE(NULLIF(t.company_name, ''), b.tenant_id)"
        + " ORDER BY cnt DESC, b.tenant_id ASC")
    List<Map<String, Object>> countByTenantOne(@Param("tenantId") String tenantId,
                                               @Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to);

    /** 时间窗内跨租户聚合（只有平台超管统计走这条）。返回列：tenantid、tenantname、cnt */
    @Select("SELECT b.tenant_id AS tenantid,"
        + " COALESCE(NULLIF(t.company_name, ''), b.tenant_id) AS tenantname, COUNT(*) AS cnt"
        + " FROM assistant_blocked_capability b"
        + " LEFT JOIN sys_tenant t ON t.tenant_id = b.tenant_id"
        + " WHERE b.create_time >= #{from} AND b.create_time < #{to}"
        + " GROUP BY b.tenant_id, COALESCE(NULLIF(t.company_name, ''), b.tenant_id)"
        + " ORDER BY cnt DESC, b.tenant_id ASC")
    List<Map<String, Object>> countByTenantAll(@Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to);
}
