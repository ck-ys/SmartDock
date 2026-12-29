package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.KbCallLog;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 知识库调用日志 Mapper（WP2 / Q4-1）：append-only，写入走 BaseMapper（无 jsonb）；
 * 读路径与按租户删除显式带 {@code tenant_id}；保留期清理按 create_time 跨租户分批删。
 * 不存回答 / 片段 / 凭据（query_text 只存截断后的问题文本）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface KbCallLogMapper extends BaseMapper<KbCallLog> {

    @Select("SELECT * FROM kb_call_log WHERE tenant_id = #{tenantId}"
        + " ORDER BY create_time DESC, id DESC LIMIT 100")
    List<KbCallLog> selectRecentByTenant(@Param("tenantId") String tenantId);

    /** 检索日志分页：tenant_id 必带；status / connectionId / keyword / from / to 均可选 */
    @Select("<script>"
        + "SELECT * FROM kb_call_log WHERE tenant_id = #{tenantId}"
        + "<if test='status != null'> AND status = #{status}</if>"
        + "<if test='connectionId != null'> AND connection_id = #{connectionId}</if>"
        + "<if test='keyword != null'> AND strpos(lower(query_text), lower(#{keyword})) &gt; 0</if>"
        + "<if test='from != null'> AND create_time &gt;= #{from}</if>"
        + "<if test='to != null'> AND create_time &lt;= #{to}</if>"
        + " ORDER BY create_time DESC, id DESC LIMIT #{limit} OFFSET #{offset}"
        + "</script>")
    List<KbCallLog> selectPage(@Param("tenantId") String tenantId,
                               @Param("status") String status,
                               @Param("connectionId") Long connectionId,
                               @Param("keyword") String keyword,
                               @Param("from") LocalDateTime from,
                               @Param("to") LocalDateTime to,
                               @Param("offset") long offset,
                               @Param("limit") int limit);

    /** 与 selectPage 同条件计数（分页总数） */
    @Select("<script>"
        + "SELECT COUNT(*) FROM kb_call_log WHERE tenant_id = #{tenantId}"
        + "<if test='status != null'> AND status = #{status}</if>"
        + "<if test='connectionId != null'> AND connection_id = #{connectionId}</if>"
        + "<if test='keyword != null'> AND strpos(lower(query_text), lower(#{keyword})) &gt; 0</if>"
        + "<if test='from != null'> AND create_time &gt;= #{from}</if>"
        + "<if test='to != null'> AND create_time &lt;= #{to}</if>"
        + "</script>")
    long countByQuery(@Param("tenantId") String tenantId,
                      @Param("status") String status,
                      @Param("connectionId") Long connectionId,
                      @Param("keyword") String keyword,
                      @Param("from") LocalDateTime from,
                      @Param("to") LocalDateTime to);

    /**
     * 最近 N 天检索调用统计（单条 SQL）：分母为全部检索调用（所有 status），
     * 分子为 hit_count > 0 的调用数（回答带出处的比例）。
     */
    @Select("SELECT COUNT(*) AS total_calls,"
        + " COALESCE(SUM(CASE WHEN hit_count > 0 THEN 1 ELSE 0 END), 0) AS citation_hit_count"
        + " FROM kb_call_log WHERE tenant_id = #{tenantId} AND create_time >= #{since}")
    SummaryRow selectSummary(@Param("tenantId") String tenantId, @Param("since") LocalDateTime since);

    /**
     * 保留期清理：按 create_time 跨租户分批删除过期行（对齐 McpCallLogMapper.deleteBatchBefore）。
     * 不接受 tenantId、全租户口径由保留策略统一决定。
     */
    @Delete("DELETE FROM kb_call_log WHERE id IN"
        + " (SELECT id FROM kb_call_log WHERE create_time < #{cutoff} LIMIT #{limit})")
    int deleteBefore(@Param("cutoff") LocalDateTime cutoff, @Param("limit") int limit);

    @Delete("DELETE FROM kb_call_log WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);

    /** 统计行（selectSummary 结果映射） */
    class SummaryRow {

        private Long totalCalls;

        private Long citationHitCount;

        public Long getTotalCalls() {
            return totalCalls;
        }

        public void setTotalCalls(Long totalCalls) {
            this.totalCalls = totalCalls;
        }

        public Long getCitationHitCount() {
            return citationHitCount;
        }

        public void setCitationHitCount(Long citationHitCount) {
            this.citationHitCount = citationHitCount;
        }
    }
}
