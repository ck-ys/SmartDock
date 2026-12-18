package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import com.smartdock.assistant.domain.model.AssistantSkill;

import java.util.List;

/**
 * 技能在线层 Mapper（5b 批）。
 *
 * <p>读取要「全局基线（000000）＋本租户」两层一起拿（租户行覆盖同名全局行），跨租户条件
 * 必须手写——禁租户插件注入，SQL 自带租户条件（仓根 AGENTS 多租户铁律）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSkillMapper extends BaseMapper<AssistantSkill> {

    /**
     * 管理列表/装载共用：全局基线＋本租户全部行（含停用行）。生效/停用分拣与
     * 「同 skill_id 租户行胜全局行」归并在 DatabaseSkillRepository.load 完成——
     * 旧的 disabled=0 过滤版 selectEffective 已删（三审 dsflash P2-4 死 SQL；
     * 它正是「停用被下层顶回」P0 的根因载体，留着易被误用）。
     */
    @Select("SELECT * FROM assistant_skill WHERE tenant_id IN ('000000', #{tenantId})"
        + " ORDER BY skill_id, tenant_id")
    List<AssistantSkill> selectAllForTenant(@Param("tenantId") String tenantId);

    /** Q16：本租户在线行（不含全局基线），用于安装态/卸载校验与跨租户隔离 */
    @Select("SELECT * FROM assistant_skill WHERE tenant_id = #{tenantId} ORDER BY skill_id")
    List<AssistantSkill> selectLocalByTenant(@Param("tenantId") String tenantId);

    @Select("SELECT * FROM assistant_skill WHERE tenant_id = #{tenantId} AND skill_id = #{skillId} LIMIT 1")
    AssistantSkill selectLocalOne(@Param("tenantId") String tenantId, @Param("skillId") String skillId);

    /** Q16：仅删除本租户行（guez（卸载/回滚）；全局 000000 基线行不动 */
    @org.apache.ibatis.annotations.Delete("DELETE FROM assistant_skill WHERE tenant_id = #{tenantId}"
        + " AND skill_id = #{skillId}")
    int deleteLocal(@Param("tenantId") String tenantId, @Param("skillId") String skillId);
}
