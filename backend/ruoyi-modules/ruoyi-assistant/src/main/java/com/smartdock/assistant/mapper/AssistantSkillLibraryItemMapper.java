package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSkillLibraryItem;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** Q16 技能库条目 Mapper（显式租户谓词，防跨租户串技能）。 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSkillLibraryItemMapper extends BaseMapper<AssistantSkillLibraryItem> {

    @Select("SELECT * FROM assistant_skill_library_item WHERE tenant_id IN ('000000', #{tenantId})"
        + " ORDER BY source_id, skill_id, CASE WHEN tenant_id = #{tenantId} THEN 1 ELSE 0 END")
    List<AssistantSkillLibraryItem> selectByTenant(@Param("tenantId") String tenantId);

    @Select("SELECT * FROM assistant_skill_library_item WHERE (tenant_id = #{tenantId} OR tenant_id = '000000')"
        + " AND source_id = #{sourceId} AND skill_id = #{skillId}"
        + " ORDER BY CASE WHEN tenant_id = #{tenantId} THEN 0 ELSE 1 END LIMIT 1")
    AssistantSkillLibraryItem selectByKey(@Param("tenantId") String tenantId,
                                          @Param("sourceId") String sourceId,
                                          @Param("skillId") String skillId);
}
