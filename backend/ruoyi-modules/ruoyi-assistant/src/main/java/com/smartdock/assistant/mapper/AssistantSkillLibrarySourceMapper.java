package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSkillLibrarySource;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** Q16 技能库来源 Mapper（显式租户谓词，绕开租户插件自动注入）。 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSkillLibrarySourceMapper extends BaseMapper<AssistantSkillLibrarySource> {

    @Select("SELECT * FROM assistant_skill_library_source WHERE tenant_id IN ('000000', #{tenantId})"
        + " ORDER BY source_id, CASE WHEN tenant_id = #{tenantId} THEN 1 ELSE 0 END")
    List<AssistantSkillLibrarySource> selectByTenant(@Param("tenantId") String tenantId);

    @Select("SELECT * FROM assistant_skill_library_source WHERE (tenant_id = #{tenantId} OR tenant_id = '000000')"
        + " AND source_id = #{sourceId}"
        + " ORDER BY CASE WHEN tenant_id = #{tenantId} THEN 0 ELSE 1 END LIMIT 1")
    AssistantSkillLibrarySource selectBySourceId(@Param("tenantId") String tenantId,
                                                 @Param("sourceId") String sourceId);
}
