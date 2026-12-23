package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantExpertPackageImport;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 专家包导入流水 Mapper（二期之三 · WP2，只追加）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantExpertPackageImportMapper extends BaseMapper<AssistantExpertPackageImport> {

    @Insert("INSERT INTO assistant_expert_package_import"
        + " (id, tenant_id, package_id, original_filename, zip_sha256, status, findings_json,"
        + " license, created_by, created_at)"
        + " VALUES (#{r.id}, #{r.tenantId}, #{r.packageId,jdbcType=VARCHAR},"
        + " #{r.originalFilename,jdbcType=VARCHAR}, #{r.zipSha256,jdbcType=VARCHAR}, #{r.status},"
        + " #{r.findingsJson}::jsonb, #{r.license,jdbcType=VARCHAR},"
        + " #{r.createdBy,jdbcType=BIGINT}, #{r.createdAt,jdbcType=TIMESTAMP})")
    int insertImport(@Param("r") AssistantExpertPackageImport r);

    @Select("SELECT * FROM assistant_expert_package_import WHERE tenant_id = #{tenantId}"
        + " ORDER BY created_at DESC, id DESC LIMIT 100")
    List<AssistantExpertPackageImport> selectRecentByTenant(@Param("tenantId") String tenantId);

    @Delete("DELETE FROM assistant_expert_package_import WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
