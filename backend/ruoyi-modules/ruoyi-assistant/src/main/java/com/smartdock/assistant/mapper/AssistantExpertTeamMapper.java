package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantExpertTeam;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 专家团 Mapper（第三期，计划 §7.1）。显式 tenant_id 谓词 + 手写 del_flag='0' 谓词（照 AssistantConversation 口径）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantExpertTeamMapper extends BaseMapper<AssistantExpertTeam> {

    @Select("SELECT * FROM assistant_expert_team WHERE tenant_id=#{tenantId} AND id=#{id} AND del_flag='0'")
    AssistantExpertTeam selectByIdTenant(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Select("SELECT * FROM assistant_expert_team WHERE tenant_id=#{tenantId} AND name=#{name} AND del_flag='0' LIMIT 1")
    AssistantExpertTeam selectByNameTenant(@Param("tenantId") String tenantId, @Param("name") String name);

    @Select("<script>"
        + "SELECT * FROM assistant_expert_team WHERE tenant_id=#{tenantId} AND del_flag='0'"
        + "<if test='q != null and q != \"\"'> AND name ILIKE '%' || #{q} || '%'</if>"
        + " ORDER BY sort ASC, create_time ASC, id ASC"
        + "</script>")
    List<AssistantExpertTeam> listByTenant(@Param("tenantId") String tenantId, @Param("q") String q);

    @Insert("INSERT INTO assistant_expert_team (id, tenant_id, name, description, lead_expert_id, sort,"
        + " create_dept, create_by, create_time, update_by, update_time, del_flag)"
        + " VALUES (#{t.id}, #{t.tenantId}, #{t.name}, #{t.description}, #{t.leadExpertId},"
        + " COALESCE(#{t.sort}, 0), #{t.createDept}, #{t.createBy}, CURRENT_TIMESTAMP,"
        + " #{t.updateBy}, CURRENT_TIMESTAMP, '0')")
    int insertOne(@Param("t") AssistantExpertTeam team);

    @Update("UPDATE assistant_expert_team SET name=#{t.name}, description=#{t.description},"
        + " lead_expert_id=#{t.leadExpertId}, sort=COALESCE(#{t.sort}, sort),"
        + " update_by=#{t.updateBy}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{t.tenantId} AND id=#{t.id} AND del_flag='0'")
    int updateOne(@Param("t") AssistantExpertTeam team);

    @Update("UPDATE assistant_expert_team SET del_flag='1', update_by=#{userId}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND del_flag='0'")
    int softDelete(@Param("tenantId") String tenantId, @Param("id") Long id, @Param("userId") Long userId);
}
