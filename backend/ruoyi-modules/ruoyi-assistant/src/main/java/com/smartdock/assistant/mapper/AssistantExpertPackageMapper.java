package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantExpertPackage;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 已安装专家包 Mapper（二期之三 · WP2）。
 *
 * <p>类级忽略租户插件，所有 SQL 显式带 {@code tenant_id} 条件；JSONB 列写入一律
 * {@code ::jsonb} 强转（MyBatis-Plus 标准 insert 对 jsonb 会报 42804）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantExpertPackageMapper extends BaseMapper<AssistantExpertPackage> {

    @Select("SELECT * FROM assistant_expert_package WHERE tenant_id = #{tenantId}"
        + " ORDER BY package_id ASC")
    List<AssistantExpertPackage> selectByTenant(@Param("tenantId") String tenantId);

    @Select("SELECT * FROM assistant_expert_package WHERE tenant_id = #{tenantId}"
        + " AND package_id = #{packageId} LIMIT 1")
    AssistantExpertPackage selectByTenantAndPackage(@Param("tenantId") String tenantId,
                                                    @Param("packageId") String packageId);

    @Insert("INSERT INTO assistant_expert_package"
        + " (id, tenant_id, package_id, display_name, description, source_kind, certification,"
        + " source_url, source_ref,"
        + " current_version, content_hash, manifest_json, installed_by, installed_at,"
        + " update_by, update_time)"
        + " VALUES (#{p.id}, #{p.tenantId}, #{p.packageId}, #{p.displayName}, #{p.description},"
        + " #{p.sourceKind}, COALESCE(#{p.certification,jdbcType=VARCHAR}, 'self'),"
        + " #{p.sourceUrl,jdbcType=VARCHAR}, #{p.sourceRef,jdbcType=VARCHAR},"
        + " #{p.currentVersion}, #{p.contentHash}, #{p.manifestJson}::jsonb,"
        + " #{p.installedBy,jdbcType=BIGINT}, #{p.installedAt,jdbcType=TIMESTAMP},"
        + " #{p.updateBy,jdbcType=BIGINT}, #{p.updateTime,jdbcType=TIMESTAMP})"
        + " ON CONFLICT (tenant_id, package_id) DO NOTHING")
    int insertPackage(@Param("p") AssistantExpertPackage p);

    /** 切换当前版本 / 名称 / 简介 / 指纹 / 清单与更新人（不删旧快照）；按旧内容指纹 CAS 防并发覆盖 */
    @Update("UPDATE assistant_expert_package SET"
        + " display_name = #{displayName}, description = #{description},"
        + " current_version = #{currentVersion}, content_hash = #{contentHash},"
        + " manifest_json = #{manifestJson}::jsonb, update_by = #{updateBy,jdbcType=BIGINT},"
        + " update_time = #{updateTime,jdbcType=TIMESTAMP}"
        + " WHERE tenant_id = #{tenantId} AND package_id = #{packageId}"
        + " AND content_hash = #{expectedContentHash}")
    int updateCurrent(@Param("tenantId") String tenantId, @Param("packageId") String packageId,
                      @Param("displayName") String displayName,
                      @Param("description") String description,
                      @Param("currentVersion") String currentVersion,
                      @Param("contentHash") String contentHash,
                      @Param("manifestJson") String manifestJson,
                      @Param("updateBy") Long updateBy,
                      @Param("updateTime") LocalDateTime updateTime,
                      @Param("expectedContentHash") String expectedContentHash);

    /** 租户注销清理用（TenantLifecycleService 后续接线；此处提供本表删除） */
    @Delete("DELETE FROM assistant_expert_package WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
