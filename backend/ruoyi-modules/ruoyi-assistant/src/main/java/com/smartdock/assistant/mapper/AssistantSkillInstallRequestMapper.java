package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSkillInstallRequest;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Date;
import java.util.List;

/** Q16 技能安装审批请求 Mapper（租户内 request_id 唯一；只允许 PENDING → 终态一次）。 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSkillInstallRequestMapper extends BaseMapper<AssistantSkillInstallRequest> {

    @Select("SELECT * FROM assistant_skill_install_request WHERE tenant_id = #{tenantId}"
        + " AND request_id = #{requestId} LIMIT 1")
    AssistantSkillInstallRequest selectByRequestId(@Param("tenantId") String tenantId,
                                                   @Param("requestId") String requestId);

    @Select("SELECT * FROM assistant_skill_install_request WHERE tenant_id = #{tenantId}"
        + " AND status = 'PENDING' ORDER BY requested_at DESC LIMIT 100")
    List<AssistantSkillInstallRequest> selectPendingByTenant(@Param("tenantId") String tenantId);

    @Update("UPDATE assistant_skill_install_request SET status = #{status}, reviewed_by = #{reviewedBy},"
        + " reviewed_at = #{reviewedAt}, reject_reason = #{rejectReason}"
        + " WHERE tenant_id = #{tenantId} AND request_id = #{requestId} AND status = 'PENDING'")
    int review(@Param("tenantId") String tenantId, @Param("requestId") String requestId,
               @Param("status") String status, @Param("reviewedBy") Long reviewedBy,
               @Param("reviewedAt") Date reviewedAt, @Param("rejectReason") String rejectReason);
}
