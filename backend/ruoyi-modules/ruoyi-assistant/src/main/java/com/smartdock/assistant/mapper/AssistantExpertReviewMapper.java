package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantExpertReview;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 专家审核记录 Mapper（专家模式一期）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine = "true")}：所有 SQL 显式带 {@code tenant_id}
 * 谓词（多租户铁律）；只追加，不提供更新语句。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantExpertReviewMapper extends BaseMapper<AssistantExpertReview> {

    /** 追加一条审核记录（与业务状态写入同一事务；id 由 service 预置雪花） */
    @Insert("INSERT INTO assistant_expert_review"
        + " (id, tenant_id, expert_id, action, reason, operator_id, snapshot_sha256, create_time)"
        + " VALUES (#{r.id}, #{r.tenantId}, #{r.expertId}, #{r.action},"
        + " #{r.reason,jdbcType=VARCHAR}, #{r.operatorId,jdbcType=BIGINT},"
        + " #{r.snapshotSha256,jdbcType=VARCHAR}, #{r.createTime,jdbcType=TIMESTAMP})")
    int insertReview(@Param("r") AssistantExpertReview review);

    /** 审核记录（时间倒序；同刻按雪花 id 倒序兜底） */
    @Select("SELECT * FROM assistant_expert_review WHERE tenant_id = #{tenantId}"
        + " AND expert_id = #{expertId} ORDER BY create_time DESC, id DESC")
    List<AssistantExpertReview> selectByExpert(@Param("tenantId") String tenantId,
                                               @Param("expertId") Long expertId);

    /** 最近一次驳回原因（详情页 lastRejectReason） */
    @Select("SELECT reason FROM assistant_expert_review WHERE tenant_id = #{tenantId}"
        + " AND expert_id = #{expertId} AND action = 'reject'"
        + " ORDER BY create_time DESC, id DESC LIMIT 1")
    String selectLastRejectReason(@Param("tenantId") String tenantId, @Param("expertId") Long expertId);

    /** 租户注销：本租户审核记录物理删除（TenantLifecycleService.purgeTenant 调用） */
    @Delete("DELETE FROM assistant_expert_review WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
