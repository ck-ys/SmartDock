package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantExpertTeamMember;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

/**
 * 专家团成员 Mapper（第三期，计划 §7.1）：改团时整组替换（deleteByTeam + insertBatch）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantExpertTeamMemberMapper extends BaseMapper<AssistantExpertTeamMember> {

    @Select("SELECT * FROM assistant_expert_team_member WHERE tenant_id=#{tenantId} AND team_id=#{teamId}"
        + " ORDER BY sort ASC, id ASC")
    List<AssistantExpertTeamMember> listByTeam(@Param("tenantId") String tenantId, @Param("teamId") Long teamId);

    @Select("<script>"
        + "SELECT * FROM assistant_expert_team_member WHERE tenant_id=#{tenantId} AND team_id IN"
        + "<foreach collection='teamIds' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
        + " ORDER BY team_id ASC, sort ASC, id ASC"
        + "</script>")
    List<AssistantExpertTeamMember> listByTeams(@Param("tenantId") String tenantId,
                                                @Param("teamIds") Collection<Long> teamIds);

    @Insert("<script>"
        + "INSERT INTO assistant_expert_team_member (id, tenant_id, team_id, expert_id, sort, create_time) VALUES "
        + "<foreach collection='rows' item='r' separator=','>"
        + "(#{r.id}, #{r.tenantId}, #{r.teamId}, #{r.expertId}, #{r.sort}, CURRENT_TIMESTAMP)"
        + "</foreach>"
        + "</script>")
    int insertBatch(@Param("rows") List<AssistantExpertTeamMember> rows);

    @Delete("DELETE FROM assistant_expert_team_member WHERE tenant_id=#{tenantId} AND team_id=#{teamId}")
    int deleteByTeam(@Param("tenantId") String tenantId, @Param("teamId") Long teamId);
}
