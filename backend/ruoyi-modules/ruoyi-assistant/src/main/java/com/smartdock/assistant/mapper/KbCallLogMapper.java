package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.KbCallLog;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 知识库调用日志 Mapper（WP2）：append-only，写入走 BaseMapper（无 jsonb），
 * 读路径显式带 {@code tenant_id}。不存问题原文 / 片段 / 凭据。
 */
@InterceptorIgnore(tenantLine = "true")
public interface KbCallLogMapper extends BaseMapper<KbCallLog> {

    @Select("SELECT * FROM kb_call_log WHERE tenant_id = #{tenantId}"
        + " ORDER BY create_time DESC, id DESC LIMIT 100")
    List<KbCallLog> selectRecentByTenant(@Param("tenantId") String tenantId);

    @Delete("DELETE FROM kb_call_log WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
