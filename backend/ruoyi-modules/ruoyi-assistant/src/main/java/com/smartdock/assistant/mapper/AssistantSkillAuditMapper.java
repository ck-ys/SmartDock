package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSkillAudit;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** Q16 技能库操作审计 Mapper（insert 走 BaseMapper；显式带 tenant_id）。 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSkillAuditMapper extends BaseMapper<AssistantSkillAudit> {

    @Select("SELECT * FROM assistant_skill_audit WHERE tenant_id = #{tenantId}"
        + " ORDER BY create_time DESC LIMIT 100")
    List<AssistantSkillAudit> selectRecentByTenant(@Param("tenantId") String tenantId);
}
