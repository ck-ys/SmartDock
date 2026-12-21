package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantWebSearchLog;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 联网搜索账本 Mapper（WP-A，2026-12-19）。
 *
 * <p>表无 jsonb 列，写入可直接用 {@code BaseMapper.insert}（WP-C 通过
 * {@code AssistantWebSearchQuota} 持有本 mapper 记一行）；本接口补充保留期清扫与
 * 清人/租户删除。SQL 显式带 {@code tenant_id}。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantWebSearchLogMapper extends BaseMapper<AssistantWebSearchLog> {

    /** 保留期清理：90 天前账本分批物理删 */
    @Delete("DELETE FROM assistant_web_search_log WHERE id IN ("
        + "SELECT id FROM assistant_web_search_log"
        + " WHERE create_time < #{cutoff} LIMIT #{batch})")
    int deleteExpired(@Param("cutoff") LocalDateTime cutoff, @Param("batch") int batch);

    /** 清人通道：按 (tenant,user) 物理删 */
    @Delete("DELETE FROM assistant_web_search_log WHERE tenant_id = #{tenantId} AND user_id = #{userId}")
    int deleteByUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 租户注销兜底：按租户物理删 */
    @Delete("DELETE FROM assistant_web_search_log WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
