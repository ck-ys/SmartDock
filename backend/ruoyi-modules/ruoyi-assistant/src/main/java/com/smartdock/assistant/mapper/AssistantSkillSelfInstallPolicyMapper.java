package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSkillSelfInstallPolicy;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** Q16 自助安装策略 Mapper（tenant_id 主键，显式租户隔离）。 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSkillSelfInstallPolicyMapper extends BaseMapper<AssistantSkillSelfInstallPolicy> {

    @Select("SELECT * FROM assistant_skill_self_install_policy WHERE tenant_id = #{tenantId}")
    AssistantSkillSelfInstallPolicy selectByTenant(@Param("tenantId") String tenantId);

    @Insert("INSERT INTO assistant_skill_self_install_policy (tenant_id, enabled, allow_import,"
        + " allowed_source_ids, update_by, update_time)"
        + " VALUES (#{p.tenantId}, #{p.enabled}, #{p.allowImport}, #{p.allowedSourceIds},"
        + " #{p.updateBy}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (tenant_id) DO UPDATE SET"
        + " enabled = EXCLUDED.enabled, allow_import = EXCLUDED.allow_import,"
        + " allowed_source_ids = EXCLUDED.allowed_source_ids,"
        + " update_by = EXCLUDED.update_by, update_time = CURRENT_TIMESTAMP")
    int upsertPolicy(@Param("p") AssistantSkillSelfInstallPolicy policy);
}
