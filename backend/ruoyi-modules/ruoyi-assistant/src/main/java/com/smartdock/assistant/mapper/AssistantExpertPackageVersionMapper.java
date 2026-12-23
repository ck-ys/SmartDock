package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantExpertPackageVersion;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 专家包版本快照 Mapper（二期之三 · WP2）。
 *
 * <p>快照按 {@code (tenant_id, package_id, content_hash)} 唯一；JSONB 列显式 {@code ::jsonb}。
 * 唯一允许的写后变更是更新 {@code files_json} 写入本地修改备份（运维/回滚取证用）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantExpertPackageVersionMapper extends BaseMapper<AssistantExpertPackageVersion> {

    @Select("SELECT * FROM assistant_expert_package_version WHERE tenant_id = #{tenantId}"
        + " AND package_id = #{packageId} ORDER BY created_at DESC, id DESC")
    List<AssistantExpertPackageVersion> selectByPackage(@Param("tenantId") String tenantId,
                                                       @Param("packageId") String packageId);

    @Select("SELECT * FROM assistant_expert_package_version WHERE tenant_id = #{tenantId}"
        + " AND package_id = #{packageId} AND content_hash = #{contentHash} LIMIT 1")
    AssistantExpertPackageVersion selectByHash(@Param("tenantId") String tenantId,
                                               @Param("packageId") String packageId,
                                               @Param("contentHash") String contentHash);

    @Select("SELECT * FROM assistant_expert_package_version WHERE tenant_id = #{tenantId}"
        + " AND package_id = #{packageId} AND id = #{id} LIMIT 1")
    AssistantExpertPackageVersion selectByIdAndPackage(@Param("tenantId") String tenantId,
                                                       @Param("packageId") String packageId,
                                                       @Param("id") Long id);

    @Insert("INSERT INTO assistant_expert_package_version"
        + " (id, tenant_id, package_id, version, content_hash, manifest_json, files_json, scan_json,"
        + " created_by, created_at)"
        + " VALUES (#{v.id}, #{v.tenantId}, #{v.packageId}, #{v.version}, #{v.contentHash},"
        + " #{v.manifestJson}::jsonb, #{v.filesJson}::jsonb, #{v.scanJson}::jsonb,"
        + " #{v.createdBy,jdbcType=BIGINT}, #{v.createdAt,jdbcType=TIMESTAMP})")
    int insertVersion(@Param("v") AssistantExpertPackageVersion v);

    /** 更新旧快照 files_json 以写入本地修改备份（不改变 content_hash / 版本语义） */
    @Update("UPDATE assistant_expert_package_version SET files_json = #{filesJson}::jsonb"
        + " WHERE tenant_id = #{tenantId} AND package_id = #{packageId} AND id = #{id}")
    int updateFilesJson(@Param("tenantId") String tenantId, @Param("packageId") String packageId,
                        @Param("id") Long id, @Param("filesJson") String filesJson);

    @Delete("DELETE FROM assistant_expert_package_version WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
