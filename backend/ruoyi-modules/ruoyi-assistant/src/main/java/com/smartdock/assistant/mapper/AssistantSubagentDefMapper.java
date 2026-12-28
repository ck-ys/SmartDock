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
import java.util.Map;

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
        + " kb_enforced, create_by, update_by, create_time, update_time)"
        + " VALUES (#{d.id}, #{d.tenantId}, #{d.slug}, #{d.name}, #{d.color},"
        + " #{d.modelConfigId,jdbcType=BIGINT}, #{d.thinkTier,jdbcType=VARCHAR}, #{d.description},"
        + " #{d.toolsMode}, #{d.allowedTools}::jsonb, #{d.systemPrompt}, #{d.injectConventions},"
        + " #{d.enabled}, #{d.builtin}, #{d.sort}, '0',"
        + " COALESCE(#{d.kbEnforced,jdbcType=VARCHAR}, '0'), #{d.createBy,jdbcType=BIGINT},"
        + " #{d.updateBy,jdbcType=BIGINT}, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)"
        + " ON CONFLICT DO NOTHING")
    int insertDef(@Param("d") AssistantSubagentDef def);

    /** ensureBuiltins 兜底新租户：任何唯一冲突（含部分唯一索引）都静默跳过，不覆盖已有行 */
    @Insert("INSERT INTO assistant_subagent_def"
        + " (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,"
        + " allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,"
        + " kb_enforced, source_kind, create_by, update_by, create_time, update_time)"
        + " VALUES (#{d.id}, #{d.tenantId}, #{d.slug}, #{d.name}, #{d.color}, NULL, NULL,"
        + " #{d.description}, #{d.toolsMode}, #{d.allowedTools}::jsonb, #{d.systemPrompt},"
        + " #{d.injectConventions}, #{d.enabled}, '1', #{d.sort}, '0',"
        + " COALESCE(#{d.kbEnforced,jdbcType=VARCHAR}, '0'), 'builtin', NULL, NULL,"
        + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)"
        + " ON CONFLICT DO NOTHING")
    int insertBuiltinIfAbsent(@Param("d") AssistantSubagentDef def);

    /**
     * 预置专家种子（专家模式一期）：按 (tenant_id, slug) 幂等写入发布态与快照，
     * 已有行不覆盖（ON CONFLICT DO NOTHING 吸收并发启动/部分唯一索引冲突）。
     */
    @Insert("INSERT INTO assistant_subagent_def"
        + " (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,"
        + " allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,"
        + " kb_enforced, category, tags, quick_prompts, publish_status, owner_id, source_kind, version,"
        + " published_snapshot, snapshot_sha256, lock_version, published_at,"
        + " create_by, update_by, create_time, update_time)"
        + " VALUES (#{d.id}, #{d.tenantId}, #{d.slug}, #{d.name}, #{d.color}, NULL, NULL,"
        + " #{d.description}, #{d.toolsMode}, #{d.allowedTools}::jsonb, #{d.systemPrompt},"
        + " #{d.injectConventions}, #{d.enabled}, #{d.builtin}, #{d.sort}, '0',"
        + " COALESCE(#{d.kbEnforced,jdbcType=VARCHAR}, '0'),"
        + " #{d.category}, #{d.tags}::jsonb, #{d.quickPrompts}::jsonb, #{d.publishStatus},"
        + " #{d.ownerId,jdbcType=BIGINT}, #{d.sourceKind}, #{d.version},"
        + " #{d.publishedSnapshot}::jsonb, #{d.snapshotSha256}, #{d.lockVersion}, #{d.publishedAt},"
        + " #{d.createBy,jdbcType=BIGINT}, #{d.updateBy,jdbcType=BIGINT},"
        + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)"
        + " ON CONFLICT DO NOTHING")
    int insertExpertSeed(@Param("d") AssistantSubagentDef def);

    /** 整行更新（调用方已按内置保护合并出终值；slug 不可为空） */
    @Update("UPDATE assistant_subagent_def SET"
        + " slug = #{d.slug}, name = #{d.name}, color = #{d.color},"
        + " model_config_id = #{d.modelConfigId,jdbcType=BIGINT},"
        + " think_tier = #{d.thinkTier,jdbcType=VARCHAR}, description = #{d.description},"
        + " tools_mode = #{d.toolsMode}, allowed_tools = #{d.allowedTools}::jsonb,"
        + " system_prompt = #{d.systemPrompt}, inject_conventions = #{d.injectConventions},"
        + " enabled = #{d.enabled},"
        + " kb_enforced = COALESCE(#{d.kbEnforced,jdbcType=VARCHAR}, kb_enforced),"
        + " update_by = #{d.updateBy,jdbcType=BIGINT},"
        + " update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status IS NULL")
    int updateDef(@Param("d") AssistantSubagentDef def);

    /** 行内启停开关（专家行不走旧写路径：AND publish_status IS NULL） */
    @Update("UPDATE assistant_subagent_def SET enabled = #{enabled},"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0'"
        + " AND publish_status IS NULL")
    int updateEnabled(@Param("tenantId") String tenantId, @Param("id") Long id,
                      @Param("enabled") String enabled, @Param("updateBy") Long updateBy);

    /** 行内模型/推理档覆盖：两项一起写，null=回继承父会话（专家行不走旧写路径：AND publish_status IS NULL） */
    @Update("UPDATE assistant_subagent_def SET"
        + " model_config_id = #{modelConfigId,jdbcType=BIGINT},"
        + " think_tier = #{thinkTier,jdbcType=VARCHAR},"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0'"
        + " AND publish_status IS NULL")
    int updateOverride(@Param("tenantId") String tenantId, @Param("id") Long id,
                       @Param("modelConfigId") Long modelConfigId,
                       @Param("thinkTier") String thinkTier, @Param("updateBy") Long updateBy);

    /** 逻辑删除自定义定义（内置行由 builtin='0' 谓词再兜一道，专家行由 publish_status IS NULL 兜住） */
    @Update("UPDATE assistant_subagent_def SET del_flag = '1',"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0' AND builtin = '0'"
        + " AND publish_status IS NULL")
    int softDelete(@Param("tenantId") String tenantId, @Param("id") Long id,
                   @Param("updateBy") Long updateBy);

    // ------------------------------------------------------------------
    // 专家写路径（专家模式一期；publish_status 非 NULL 的行只走下面这些语句）
    // ------------------------------------------------------------------

    /** 新建专家定义（draft 起步；id 由 service 预置雪花；撞未删 slug 由唯一索引兜底，冲突时抛 DuplicateKey） */
    @Insert("INSERT INTO assistant_subagent_def"
        + " (id, tenant_id, slug, name, color, icon, kb_binding, model_config_id, think_tier, description, tools_mode,"
        + " allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,"
        + " kb_enforced,"
        + " category, tags, quick_prompts, publish_status, owner_id, source_kind, version,"
        + " published_snapshot, snapshot_sha256, lock_version, published_at,"
        + " create_by, update_by, create_time, update_time)"
        + " VALUES (#{d.id}, #{d.tenantId}, #{d.slug}, #{d.name}, #{d.color},"
        + " #{d.icon,jdbcType=VARCHAR}, #{d.kbBinding,jdbcType=VARCHAR}::jsonb,"
        + " #{d.modelConfigId,jdbcType=BIGINT}, #{d.thinkTier,jdbcType=VARCHAR}, #{d.description},"
        + " #{d.toolsMode}, #{d.allowedTools}::jsonb, #{d.systemPrompt}, #{d.injectConventions},"
        + " #{d.enabled}, #{d.builtin}, #{d.sort}, '0',"
        + " COALESCE(#{d.kbEnforced,jdbcType=VARCHAR}, '0'),"
        + " #{d.category,jdbcType=VARCHAR}, #{d.tags}::jsonb, #{d.quickPrompts}::jsonb,"
        + " #{d.publishStatus}, #{d.ownerId,jdbcType=BIGINT}, #{d.sourceKind}, #{d.version},"
        + " NULL, NULL, #{d.lockVersion}, NULL,"
        + " #{d.createBy,jdbcType=BIGINT}, #{d.updateBy,jdbcType=BIGINT},"
        + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)")
    int insertExpert(@Param("d") AssistantSubagentDef def);

    /**
     * 专家编辑保存（乐观锁 CAS）：WHERE 带 publish_status IS NOT NULL 与 lock_version = 期望值；
     * 0 行=已被他人修改或状态变化（service 回 409）。已发布快照字段不在这里改。
     */
    @Update("UPDATE assistant_subagent_def SET"
        + " slug = #{d.slug}, name = #{d.name}, color = #{d.color},"
        + " icon = #{d.icon,jdbcType=VARCHAR},"
        + " kb_binding = #{d.kbBinding,jdbcType=VARCHAR}::jsonb,"
        + " model_config_id = #{d.modelConfigId,jdbcType=BIGINT},"
        + " think_tier = #{d.thinkTier,jdbcType=VARCHAR}, description = #{d.description},"
        + " category = #{d.category,jdbcType=VARCHAR}, tags = #{d.tags}::jsonb,"
        + " quick_prompts = #{d.quickPrompts}::jsonb, tools_mode = #{d.toolsMode},"
        + " allowed_tools = #{d.allowedTools}::jsonb, system_prompt = #{d.systemPrompt},"
        + " inject_conventions = #{d.injectConventions}, publish_status = #{d.publishStatus},"
        + " kb_enforced = COALESCE(#{d.kbEnforced,jdbcType=VARCHAR}, kb_enforced),"
        + " lock_version = #{d.lockVersion},"
        + " update_by = #{d.updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status IS NOT NULL AND lock_version = #{expectedLockVersion}")
    int updateExpert(@Param("d") AssistantSubagentDef def,
                     @Param("expectedLockVersion") Integer expectedLockVersion);

    /** 提交审核：仅 draft / rejected → pending（乐观锁 CAS） */
    @Update("UPDATE assistant_subagent_def SET publish_status = 'pending',"
        + " lock_version = #{d.lockVersion},"
        + " update_by = #{d.updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status IN ('draft','rejected') AND lock_version = #{expectedLockVersion}")
    int submitExpert(@Param("d") AssistantSubagentDef def,
                     @Param("expectedLockVersion") Integer expectedLockVersion);

    /** 撤回：仅 pending → draft（乐观锁 CAS） */
    @Update("UPDATE assistant_subagent_def SET publish_status = 'draft',"
        + " lock_version = #{d.lockVersion},"
        + " update_by = #{d.updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status = 'pending' AND lock_version = #{expectedLockVersion}")
    int withdrawExpert(@Param("d") AssistantSubagentDef def,
                       @Param("expectedLockVersion") Integer expectedLockVersion);

    /** 审核通过：冻结快照 + 写 published_at + shared + enabled='1' + version（service 已 +1）+ 乐观锁 */
    @Update("UPDATE assistant_subagent_def SET publish_status = 'shared', enabled = '1',"
        + " version = #{d.version}, published_snapshot = #{d.publishedSnapshot}::jsonb,"
        + " snapshot_sha256 = #{d.snapshotSha256},"
        + " published_at = #{d.publishedAt,jdbcType=TIMESTAMP},"
        + " lock_version = #{d.lockVersion},"
        + " update_by = #{d.updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status = 'pending' AND lock_version = #{expectedLockVersion}")
    int approveExpert(@Param("d") AssistantSubagentDef def,
                      @Param("expectedLockVersion") Integer expectedLockVersion);

    /** 审核驳回：仅 pending → rejected（乐观锁 CAS） */
    @Update("UPDATE assistant_subagent_def SET publish_status = 'rejected',"
        + " lock_version = #{d.lockVersion},"
        + " update_by = #{d.updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status = 'pending' AND lock_version = #{expectedLockVersion}")
    int rejectExpert(@Param("d") AssistantSubagentDef def,
                     @Param("expectedLockVersion") Integer expectedLockVersion);

    /** 停用：仅 shared → disabled，enabled 同步 '0'（保留已发布快照；乐观锁 CAS） */
    @Update("UPDATE assistant_subagent_def SET publish_status = 'disabled', enabled = '0',"
        + " lock_version = #{d.lockVersion},"
        + " update_by = #{d.updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status = 'shared' AND lock_version = #{expectedLockVersion}")
    int disableExpert(@Param("d") AssistantSubagentDef def,
                      @Param("expectedLockVersion") Integer expectedLockVersion);

    /** 重新启用：仅 disabled → shared，enabled 同步 '1'（快照不变、不重审；乐观锁 CAS） */
    @Update("UPDATE assistant_subagent_def SET publish_status = 'shared', enabled = '1',"
        + " lock_version = #{d.lockVersion},"
        + " update_by = #{d.updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status = 'disabled' AND lock_version = #{expectedLockVersion}")
    int enableExpert(@Param("d") AssistantSubagentDef def,
                     @Param("expectedLockVersion") Integer expectedLockVersion);

    /** 专家逻辑删除：仅 draft / rejected、非内置（预置不可删）；返回 0=不可删/不存在/状态不符 */
    @Update("UPDATE assistant_subagent_def SET del_flag = '1',"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0' AND builtin = '0'"
        + " AND publish_status IN ('draft','rejected')")
    int softDeleteExpert(@Param("tenantId") String tenantId, @Param("id") Long id,
                         @Param("updateBy") Long updateBy);

    /** 批量取用户昵称（专家 ownerName / 审核 operatorName 展示：一次 IN 查询，显式租户谓词） */
    @Select("<script>"
        + "SELECT user_id AS userid, COALESCE(NULLIF(nick_name, ''), user_name) AS nickname"
        + " FROM sys_user WHERE tenant_id = #{tenantId} AND user_id IN "
        + "<foreach collection='userIds' item='uid' open='(' separator=',' close=')'>#{uid}</foreach>"
        + "</script>")
    List<Map<String, Object>> selectUserNicknames(@Param("tenantId") String tenantId,
                                                 @Param("userIds") Collection<Long> userIds);

    /** 租户注销：本租户定义整表物理删除（TenantLifecycleService.purgeTenant 调用） */
    @Delete("DELETE FROM assistant_subagent_def WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);

    // ------------------------------------------------------------------
    // 专家包（二期之三 · WP2）：包内专家草稿行按 package_id 归属，不碰手动/内置语义
    // ------------------------------------------------------------------

    /** 本租户某专家包的全部未删除专家行 */
    @Select("SELECT * FROM assistant_subagent_def WHERE tenant_id = #{tenantId}"
        + " AND package_id = #{packageId} AND del_flag = '0' ORDER BY slug ASC, id ASC")
    List<AssistantSubagentDef> selectPackageExperts(@Param("tenantId") String tenantId,
                                                    @Param("packageId") String packageId);

    /** 新建包内专家草稿：publish_status='draft'、source_kind='package'、builtin='0'、owner_id=操作人 */
    @Insert("INSERT INTO assistant_subagent_def"
        + " (id, tenant_id, slug, name, color, model_config_id, think_tier, description, tools_mode,"
        + " allowed_tools, system_prompt, inject_conventions, enabled, builtin, sort, del_flag,"
        + " kb_enforced,"
        + " category, tags, quick_prompts, publish_status, owner_id, source_kind, version,"
        + " published_snapshot, snapshot_sha256, lock_version, published_at,"
        + " create_by, update_by, create_time, update_time, package_id, package_version)"
        + " VALUES (#{d.id}, #{d.tenantId}, #{d.slug}, #{d.name}, #{d.color}, NULL, NULL,"
        + " #{d.description}, #{d.toolsMode}, '[]'::jsonb, #{d.systemPrompt}, '0', '1',"
        + " '0', #{d.sort}, '0', COALESCE(#{d.kbEnforced,jdbcType=VARCHAR}, '0'),"
        + " NULL, '[]'::jsonb, '[]'::jsonb, #{d.publishStatus},"
        + " #{d.ownerId,jdbcType=BIGINT}, #{d.sourceKind}, #{d.version}, NULL, NULL,"
        + " #{d.lockVersion}, NULL, #{d.createBy,jdbcType=BIGINT}, #{d.updateBy,jdbcType=BIGINT},"
        + " CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, #{d.packageId,jdbcType=VARCHAR},"
        + " #{d.packageVersion,jdbcType=VARCHAR})")
    int insertPackageExpert(@Param("d") AssistantSubagentDef def);

    /**
     * 覆盖包内专家草稿内容（只动包归属行；published_snapshot / snapshot_sha256 / version /
     * published_at 一律不碰——已发布快照留待本行重新审核通过后才替换；乐观锁 CAS 防并发手工编辑被静默覆盖）。
     */
    @Update("UPDATE assistant_subagent_def SET"
        + " slug = #{d.slug}, name = #{d.name}, description = #{d.description},"
        + " system_prompt = #{d.systemPrompt}, publish_status = #{d.publishStatus},"
        + " source_kind = #{d.sourceKind}, package_version = #{d.packageVersion,jdbcType=VARCHAR},"
        + " kb_enforced = COALESCE(#{d.kbEnforced,jdbcType=VARCHAR}, kb_enforced),"
        + " lock_version = #{d.lockVersion},"
        + " update_by = #{d.updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{d.tenantId} AND id = #{d.id} AND del_flag = '0'"
        + " AND publish_status IS NOT NULL AND package_id = #{d.packageId}"
        + " AND lock_version = #{expectedLockVersion}")
    int updatePackageExpert(@Param("d") AssistantSubagentDef def,
                            @Param("expectedLockVersion") Integer expectedLockVersion);

    /** 包内专家正文未变（已发布行保留线上快照不重审）：刷新来源包版本与审慎强制标记 */
    @Update("UPDATE assistant_subagent_def SET package_version = #{packageVersion,jdbcType=VARCHAR},"
        + " kb_enforced = COALESCE(#{kbEnforced,jdbcType=VARCHAR}, kb_enforced),"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0'"
        + " AND package_id = #{packageId} AND publish_status IS NOT NULL")
    int updatePackageExpertVersion(@Param("tenantId") String tenantId,
                                   @Param("packageId") String packageId,
                                   @Param("id") Long id,
                                   @Param("packageVersion") String packageVersion,
                                   @Param("kbEnforced") String kbEnforced,
                                   @Param("updateBy") Long updateBy);

    /** 包内专家从新版本移除：只逻辑删草稿 / 已驳回行，已发布 / 待审行保留 */
    @Update("UPDATE assistant_subagent_def SET del_flag = '1',"
        + " update_by = #{updateBy,jdbcType=BIGINT}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND id = #{id} AND del_flag = '0'"
        + " AND package_id = #{packageId} AND publish_status IN ('draft','rejected')")
    int softDeletePackageExpert(@Param("tenantId") String tenantId,
                                @Param("packageId") String packageId,
                                @Param("id") Long id, @Param("updateBy") Long updateBy);
}
