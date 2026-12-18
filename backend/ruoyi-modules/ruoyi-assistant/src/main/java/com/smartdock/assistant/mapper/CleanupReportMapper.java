package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.CleanupReport;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Date;
import java.util.List;

/**
 * 清理报告 Mapper（Q20-1）。显式租户谓词，类级忽略租户插件。
 */
@InterceptorIgnore(tenantLine = "true")
public interface CleanupReportMapper extends BaseMapper<CleanupReport> {

    @Insert("INSERT INTO assistant_cleanup_report (id, tenant_id, user_id, requested_by, mode,"
        + " table_counts, file_count, transferred_automations, cancelled_automations, retention_until, create_time)"
        + " VALUES (#{r.id}, #{r.tenantId}, #{r.userId}, #{r.requestedBy}, #{r.mode},"
        + " #{r.tableCounts}, #{r.fileCount}, #{r.transferredAutomations}, #{r.cancelledAutomations},"
        + " #{r.retentionUntil}, #{r.createTime})")
    int insertOne(@Param("r") CleanupReport report);

    @Select("SELECT r.*, COALESCE(u.nick_name, u.user_name, '') AS operator_name"
        + " FROM assistant_cleanup_report r"
        + " LEFT JOIN sys_user u ON u.user_id=r.requested_by AND u.tenant_id=r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId} AND r.user_id=#{userId}"
        + " ORDER BY r.create_time DESC, r.id DESC LIMIT #{limit}")
    List<CleanupReport> listOwned(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                  @Param("limit") int limit);

    @Select("SELECT r.*, COALESCE(u.nick_name, u.user_name, '') AS operator_name"
        + " FROM assistant_cleanup_report r"
        + " LEFT JOIN sys_user u ON u.user_id=r.requested_by AND u.tenant_id=r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId} AND r.user_id=#{userId}"
        + " ORDER BY r.create_time DESC, r.id DESC")
    List<CleanupReport> listAllOwned(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    @Select("SELECT r.*, COALESCE(u.nick_name, u.user_name, '') AS operator_name"
        + " FROM assistant_cleanup_report r"
        + " LEFT JOIN sys_user u ON u.user_id=r.requested_by AND u.tenant_id=r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId} AND r.id=#{id}")
    CleanupReport selectOne(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Select("<script>SELECT r.*, COALESCE(u.nick_name, u.user_name, '') AS operator_name"
        + " FROM assistant_cleanup_report r"
        + " LEFT JOIN sys_user u ON u.user_id=r.requested_by AND u.tenant_id=r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId}"
        + "<if test='begin != null'> AND r.create_time &gt;= #{begin}</if>"
        + "<if test='end != null'> AND r.create_time &lt; #{end}</if>"
        + " ORDER BY r.create_time DESC, r.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<CleanupReport> selectPage(@Param("tenantId") String tenantId, @Param("begin") Date begin,
                                    @Param("end") Date end, @Param("limit") int limit,
                                    @Param("offset") int offset);

    @Select("<script>SELECT COUNT(1) FROM assistant_cleanup_report WHERE tenant_id=#{tenantId}"
        + "<if test='begin != null'> AND create_time &gt;= #{begin}</if>"
        + "<if test='end != null'> AND create_time &lt; #{end}</if></script>")
    long countPage(@Param("tenantId") String tenantId, @Param("begin") Date begin,
                   @Param("end") Date end);

    @Select("<script>SELECT r.*, COALESCE(u.nick_name, u.user_name, '') AS operator_name"
        + " FROM assistant_cleanup_report r"
        + " LEFT JOIN sys_user u ON u.user_id=r.requested_by AND u.tenant_id=r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId}"
        + "<if test='begin != null'> AND r.create_time &gt;= #{begin}</if>"
        + "<if test='end != null'> AND r.create_time &lt; #{end}</if>"
        + " ORDER BY r.create_time DESC, r.id DESC LIMIT #{limit}</script>")
    List<CleanupReport> selectForExport(@Param("tenantId") String tenantId, @Param("begin") Date begin,
                                       @Param("end") Date end, @Param("limit") int limit);
}
