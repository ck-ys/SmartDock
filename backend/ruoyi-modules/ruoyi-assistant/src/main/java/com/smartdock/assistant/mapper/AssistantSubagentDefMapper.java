package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Collection;
import java.util.List;

/**
 * 子智能体定义 Mapper（WP-A，2026-12-19）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine = "true")}：所有 SQL 显式带 {@code tenant_id}
 * 谓词（多租户铁律）；{@code allowed_tools} 是 jsonb 列，写入一律走 {@code ::jsonb} 强转
 * （MyBatis-Plus 标准 insert 对 jsonb 报 42804，批 1 已实证）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSubagentDefMapper extends BaseMapper<AssistantSubagentDef> {

    /** 本租户未删除定义（自定义 + 内置；service 按 builtin 分组并按 sort/id 排） */
    @Select("SELECT * FROM assistant_subagent_def WHERE tenant_id = #{tenantId} AND del_flag = '0'"
        + " ORDER BY sort ASC, id ASC")
    List<AssistantSubagentDef> selectByTenant(@Param("tenantId") String tenantId);

    /** 按 slug 取未删除行（唯一性校验 + ensureBuiltins 探测） */
    @Select("SELECT * FROM assistant_subagent_def WHERE tenant_id = #{tenantId} AND slug = #{slug}"
        + " AND del_flag = '0' LIMIT 1")
    AssistantSubagentDef selectBySlug(@Param("tenantId") String tenantId, @Param("slug") String slug);

    /** 按 id 取本租户未删除行（防跨租户取到别家定义） */
    @Select("SELECT * FROM assistant_subagent_def WHERE tenant_id = #{tenantId} AND id = #{id}"
        + " AND del_flag = '0' LIMIT 1")
    AssistantSubagentDef selectByIdTenant(@Param("tenantId") String tenantId, @Param("id") Long id);

    /** 目录组装用：按定义 id 批量取颜色（含已逻辑删行——历史 run 仍要显示原色） */
    @Select("<script>"
        + "SELECT * FROM assistant_subagent_def WHERE tenant_id = #{tenantId} AND id IN "
        + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>"
        + "</script>")
    List<AssistantSubagentDef> selectByTenantAndIds(@Param("tenantId") String tenantId,
                                                     @Param("ids") Collection<Long> ids);

    /** 新建自定义定义（id 由 service 预置雪花；撞未删 slug 由唯一索引兜底，冲突时 0 行） */
    @Insert("INSERT INTO assistant_subagent_def"
        + " (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,"
        + " allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,"
        + " create_by, update_by, create_time, update_time)"
        + " VALUES (#{d.id}, #{d.tenantId}, #{d.slug}, #{d.name}, #{d.color},"
        + " #{d.modelConfigId,jdbcType=BIGINT}, #{d.thinkTier,jdbcType=VARCHAR}, #{d.description},"
        + " #{d.toolsMode}, #{d.allowedTools}::jsonb, #{d.systemPrompt}, #{d.injectConventions},"
        + " #{d.enabled}, #{d.builtin}, #{d.sort}, '0', #{d.createBy,jdbcType=BIGINT},"
        + " #{d.updateBy,jdbcType=BIGINT}, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)"
        + " ON CONFLICT DO NOTHING")
    int insertDef(@Param("d") AssistantSubagentDef def);

    /** ensureBuiltins 兜底新租户：任何唯一冲突（含部分唯一索引）都静默跳过，不覆盖已有行 */
    @Insert("INSERT INTO assistant_subagent_def"
        + " (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,"
        + " allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,"
        + " create_by, update_by, create_time, update_time)"
        + " VALUES (#{d.id}, #{d.tenantId}, #{d.slug}, #{d.name}, #{d.color}, NULL, NULL,"
        + " #{d.description}, #{d.toolsMode}, #{d.allowedTools}::jsonb, #{d.systemPrompt},"
        + " #{d.injectConventions}, #{d.enabled}, '1', #{d.sort}, '0', NULL, NULL,"
        + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)"
        + " ON CONFLICT DO NOTHING")
    int insertBuiltinIfAbsent(@Param("d") AssistantSubagentDef def);

    /** 整行更新（调用方已按内置保护合并出终值；slug 不可为空） */
    @Update("UPDATE assistant_subagent_def SET"
        + " slug = #{d.slug}, name = #{d.name}, color = #{d.color},"
        + " model_config_id = #{d.modelConfigId,jdbcType=BIGINT},"
        + " think_tier = #{d.thinkTier,jdbcType=VARCHAR}, description = #{d.description},"
        + " tools_mode = #{d.toolsMode}, allowed_tools = #{d.allowedTools}::jsonb,"
        + " system_prompt = #{d.systemPrompt}, inject_conventions = #{d.injectConventions},"
        + " enabled = #{d.enabled}, update_by = #{d.updateBy,jdbcType=BIGINT},"
        + " update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'")
    int updateDef(@Param("d") AssistantSubagentDef def);

    /** 行内启停开关 */
    @Update("UPDATE assistant_subagent_def SET enabled = #{enabled},"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0'")
    int updateEnabled(@Param("tenantId") String tenantId, @Param("id") Long id,
                      @Param("enabled") String enabled, @Param("updateBy") Long updateBy);

    /** 行内模型/推理档覆盖：两项一起写，null=回继承父会话 */
    @Update("UPDATE assistant_subagent_def SET"
        + " model_config_id = #{modelConfigId,jdbcType=BIGINT},"
        + " think_tier = #{thinkTier,jdbcType=VARCHAR},"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0'")
    int updateOverride(@Param("tenantId") String tenantId, @Param("id") Long id,
                       @Param("modelConfigId") Long modelConfigId,
                       @Param("thinkTier") String thinkTier, @Param("updateBy") Long updateBy);

    /** 逻辑删除自定义定义（内置行由 builtin='0' 谓词再兜一道，返回 0=不可删/不存在） */
    @Update("UPDATE assistant_subagent_def SET del_flag = '1',"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0' AND builtin = '0'")
    int softDelete(@Param("tenantId") String tenantId, @Param("id") Long id,
                   @Param("updateBy") Long updateBy);

    /** 租户注销：本租户定义整表物理删除（TenantLifecycleService.purgeTenant 调用） */
    @Delete("DELETE FROM assistant_subagent_def WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
