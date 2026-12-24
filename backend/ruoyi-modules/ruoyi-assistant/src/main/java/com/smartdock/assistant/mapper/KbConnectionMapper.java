package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.KbConnection;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 知识库连接 Mapper（WP2）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine = "true")}：所有 SQL 显式带 {@code tenant_id}
 * 谓词（多租户铁律，不接受前端传 tenantId）；{@code config_json} 是 jsonb 列，写路径一律走
 * {@code ::jsonb} 强转（MyBatis-Plus 标准 insert 对 jsonb 报 42804）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface KbConnectionMapper extends BaseMapper<KbConnection> {

    @Select("SELECT * FROM kb_connection WHERE tenant_id = #{tenantId} ORDER BY update_time DESC, id DESC")
    List<KbConnection> selectByTenant(@Param("tenantId") String tenantId);

    @Select("SELECT * FROM kb_connection WHERE tenant_id = #{tenantId} AND provider = #{provider} LIMIT 1")
    KbConnection selectByTenantAndProvider(@Param("tenantId") String tenantId,
                                           @Param("provider") String provider);

    @Select("SELECT * FROM kb_connection WHERE tenant_id = #{tenantId} AND id = #{id} LIMIT 1")
    KbConnection selectByIdTenant(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Select("SELECT * FROM kb_connection WHERE tenant_id = #{tenantId} AND enabled = '1'"
        + " ORDER BY update_time DESC, id DESC LIMIT 1")
    KbConnection selectEnabledByTenant(@Param("tenantId") String tenantId);

    @Insert("INSERT INTO kb_connection"
        + " (id, tenant_id, provider, display_name, base_url, workspace_ref, auth_type,"
        + " credential_ciphertext, credential_mask, config_json, timeout_ms, enabled, allow_private_network,"
        + " last_test_status, last_test_at, last_test_message, create_by, create_time, update_by, update_time)"
        + " VALUES (#{c.id}, #{c.tenantId}, #{c.provider}, #{c.displayName}, #{c.baseUrl},"
        + " #{c.workspaceRef}, #{c.authType}, #{c.credentialCiphertext}, #{c.credentialMask},"
        + " #{c.configJson}::jsonb, #{c.timeoutMs}, #{c.enabled}, #{c.allowPrivateNetwork},"
        + " #{c.lastTestStatus}, #{c.lastTestAt}, #{c.lastTestMessage},"
        + " #{c.createBy}, CURRENT_TIMESTAMP, #{c.updateBy}, CURRENT_TIMESTAMP)")
    int insertConnection(@Param("c") KbConnection conn);

    @Update("UPDATE kb_connection SET"
        + " display_name = #{c.displayName}, base_url = #{c.baseUrl}, workspace_ref = #{c.workspaceRef},"
        + " auth_type = #{c.authType}, credential_ciphertext = #{c.credentialCiphertext},"
        + " credential_mask = #{c.credentialMask}, config_json = #{c.configJson}::jsonb,"
        + " timeout_ms = #{c.timeoutMs}, enabled = #{c.enabled},"
        + " allow_private_network = #{c.allowPrivateNetwork},"
        + " last_test_status = #{c.lastTestStatus}, last_test_at = #{c.lastTestAt},"
        + " last_test_message = #{c.lastTestMessage},"
        + " update_by = #{c.updateBy}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{c.tenantId} AND id = #{c.id}")
    int updateConnection(@Param("c") KbConnection conn);

    @Update("UPDATE kb_connection SET last_test_status = #{status}, last_test_at = CURRENT_TIMESTAMP,"
        + " last_test_message = #{message}"
        + " WHERE tenant_id = #{tenantId} AND id = #{id}")
    int updateTestStatus(@Param("tenantId") String tenantId, @Param("id") Long id,
                         @Param("status") String status, @Param("message") String message);

    @Delete("DELETE FROM kb_connection WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
