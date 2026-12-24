package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantExpertTeamRun;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 专家团开团记录 Mapper（第三期，计划 §7.1 / §7.3 / §7.8）：
 * 状态迁移全部走 {@code lock_version} / 源状态 CAS，保证确认、取消、停止、收尾互不覆盖。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantExpertTeamRunMapper extends BaseMapper<AssistantExpertTeamRun> {

    @Insert("INSERT INTO assistant_expert_team_run (id, tenant_id, user_id, team_id, team_name,"
        + " parent_thread_id, parent_run_id, question, plan_json, status, lock_version,"
        + " create_by, create_time, update_by, update_time)"
        + " VALUES (#{r.id}, #{r.tenantId}, #{r.userId}, #{r.teamId}, #{r.teamName},"
        + " #{r.parentThreadId}, #{r.parentRunId}, #{r.question}, #{r.planJson}::jsonb, #{r.status},"
        + " COALESCE(#{r.lockVersion}, 0), #{r.createBy}, CURRENT_TIMESTAMP, #{r.updateBy}, CURRENT_TIMESTAMP)")
    int insertOne(@Param("r") AssistantExpertTeamRun run);

    @Select("SELECT * FROM assistant_expert_team_run WHERE tenant_id=#{tenantId} AND id=#{id}")
    AssistantExpertTeamRun selectByIdTenant(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Select("SELECT * FROM assistant_expert_team_run WHERE tenant_id=#{tenantId} AND parent_thread_id=#{threadId}"
        + " AND user_id=#{userId} ORDER BY create_time DESC, id DESC LIMIT #{limit}")
    List<AssistantExpertTeamRun> listByThread(@Param("tenantId") String tenantId,
                                              @Param("threadId") String threadId,
                                              @Param("userId") Long userId, @Param("limit") int limit);

    @Delete("DELETE FROM assistant_expert_team_run WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int deleteByUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    @Delete("DELETE FROM assistant_expert_team_run WHERE id IN ("
        + "SELECT id FROM assistant_expert_team_run"
        + " WHERE COALESCE(ended_at, update_time, create_time) < #{cutoff}"
        + " ORDER BY id LIMIT #{batch})")
    int deleteExpired(@Param("cutoff") LocalDateTime cutoff, @Param("batch") int batch);

    @Select("SELECT * FROM assistant_expert_team_run WHERE status='running' AND id > #{afterId}"
        + " ORDER BY id ASC LIMIT #{limit}")
    List<AssistantExpertTeamRun> listRunningAfter(@Param("afterId") long afterId, @Param("limit") int limit);

    @Select("SELECT status FROM assistant_expert_team_run WHERE tenant_id=#{tenantId} AND id=#{id}")
    String selectStatus(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Select("SELECT COUNT(*) FROM assistant_expert_team_run WHERE tenant_id=#{tenantId}"
        + " AND parent_thread_id=#{threadId} AND status='running' AND id <> #{excludeId}")
    int countRunningByThread(@Param("tenantId") String tenantId, @Param("threadId") String threadId,
                             @Param("excludeId") Long excludeId);

    /**
     * 主理人回合真实累计 tokens（第三期 OCR high 回修）：按 ai_usage 计费台账逐次模型调用求和，
     * 不再用 assistant_message.total_tokens（那是「本轮末次调用的上下文占用」，求和会虚高/失真）。
     * 只认父会话主链调用：caller=ASSISTANT_CHAT、操作人=发起人、scene 尾部 :th&lt;threadId 后 8 位&gt;
     * （侧车 / 子体 / 估算行 |est 自然排除）；窗口 [from, to] 由调用方按本轮提问与首条回复界定。
     */
    @Select("SELECT SUM(COALESCE(total_tokens, 0)) FROM ai_usage"
        + " WHERE tenant_id=#{tenantId} AND operator_id=#{operatorId} AND caller='ASSISTANT_CHAT'"
        + " AND scene LIKE 'assist:chat:seq%' AND right(scene, 11) = #{sceneSuffix}"
        + " AND create_time >= #{from} AND create_time <= #{to}")
    Long sumLeadTurnTokens(@Param("tenantId") String tenantId, @Param("operatorId") Long operatorId,
                           @Param("sceneSuffix") String sceneSuffix,
                           @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Update("UPDATE assistant_expert_team_run SET status='cancelled', cancel_reason=#{reason},"
        + " lock_version=lock_version+1, ended_at=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND parent_thread_id=#{threadId} AND status='pending_confirm'")
    int cancelPendingByThread(@Param("tenantId") String tenantId, @Param("threadId") String threadId,
                              @Param("reason") String reason);

    @Update("UPDATE assistant_expert_team_run SET status='running', lock_version=lock_version+1,"
        + " confirmed_at=#{confirmedAt}, started_at=#{confirmedAt},"
        + " member_snapshot_json=#{memberSnapshotJson}::jsonb, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND status='pending_confirm' AND lock_version=#{lockVersion}")
    int markRunning(@Param("tenantId") String tenantId, @Param("id") Long id,
                    @Param("lockVersion") int lockVersion, @Param("confirmedAt") LocalDateTime confirmedAt,
                    @Param("memberSnapshotJson") String memberSnapshotJson);

    /** 确认后父快照取不到 → CAS 回滚到 pending_confirm，允许用户重发问题后再确认。 */
    @Update("UPDATE assistant_expert_team_run SET status='pending_confirm', lock_version=lock_version+1,"
        + " confirmed_at=NULL, started_at=NULL, member_snapshot_json=NULL, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND status='running' AND lock_version=#{lockVersion}")
    int revertConfirm(@Param("tenantId") String tenantId, @Param("id") Long id,
                      @Param("lockVersion") int lockVersion);

    @Update("UPDATE assistant_expert_team_run SET status='cancelled', cancel_reason=#{reason},"
        + " lock_version=lock_version+1, ended_at=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND status='pending_confirm' AND lock_version=#{lockVersion}")
    int cancelPending(@Param("tenantId") String tenantId, @Param("id") Long id,
                      @Param("reason") String reason, @Param("lockVersion") int lockVersion);

    @Update("UPDATE assistant_expert_team_run SET status='cancelled', cancel_reason=#{reason},"
        + " lock_version=lock_version+1, ended_at=CURRENT_TIMESTAMP, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND status='running' AND lock_version=#{lockVersion}")
    int cancelRunning(@Param("tenantId") String tenantId, @Param("id") Long id,
                      @Param("reason") String reason, @Param("lockVersion") int lockVersion);

    @Update("UPDATE assistant_expert_team_run SET status=#{status}, lock_version=lock_version+1,"
        + " ended_at=#{endedAt}, summary_error=#{summaryError}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id} AND status='running' AND lock_version=#{lockVersion}")
    int finishRunning(@Param("tenantId") String tenantId, @Param("id") Long id,
                      @Param("status") String status, @Param("lockVersion") int lockVersion,
                      @Param("endedAt") LocalDateTime endedAt, @Param("summaryError") String summaryError);

    @Update("UPDATE assistant_expert_team_run SET summary_message_id=#{messageId}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id}")
    int updateSummaryMessage(@Param("tenantId") String tenantId, @Param("id") Long id,
                             @Param("messageId") Long messageId);

    @Update("UPDATE assistant_expert_team_run SET summary_error=#{error}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND id=#{id}")
    int updateSummaryError(@Param("tenantId") String tenantId, @Param("id") Long id,
                           @Param("error") String error);
}
