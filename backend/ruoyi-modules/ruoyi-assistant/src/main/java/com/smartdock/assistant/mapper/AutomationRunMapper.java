package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.smartdock.assistant.domain.model.AutomationRun;

import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;

/**
 * 自动化运行记录 Mapper（2026-11-05 自动化批）。
 *
 * <p>两个部分唯一索引兜底：同一自动化同一计划时刻只一行（SCHEDULE）、同一自动化同时只一个
 * RUNNING。插入统一 {@code ON CONFLICT DO NOTHING}，返回 0 = 被去重挡下。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AutomationRunMapper extends BaseMapper<AutomationRun> {

    @Insert("INSERT INTO automation_run (id, tenant_id, automation_id, user_id, trigger_type,"
        + " scheduled_for, status, thread_id, started_at, create_time)"
        + " VALUES (#{r.id}, #{r.tenantId}, #{r.automationId}, #{r.userId}, #{r.triggerType},"
        + " #{r.scheduledFor}, #{r.status}, #{r.threadId}, #{r.startedAt}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT DO NOTHING")
    int insertIgnore(@Param("r") AutomationRun run);

    /** 个人数据清除：删本人自动化运行记录 */
    @Delete("DELETE FROM automation_run WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 删号转交：待审批运行改归属接手人（结果会进接手人会话与收件箱） */
    @Update("UPDATE automation_run SET user_id=#{toUserId} WHERE tenant_id=#{tenantId}"
        + " AND user_id=#{fromUserId} AND status='PENDING_APPROVAL'")
    int transferPendingOwner(@Param("tenantId") String tenantId, @Param("fromUserId") Long fromUserId,
                             @Param("toUserId") Long toUserId);

    @Select("SELECT * FROM automation_run WHERE tenant_id=#{tenantId} AND id=#{id}")
    AutomationRun selectOne(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Select("SELECT * FROM automation_run WHERE tenant_id=#{tenantId} AND automation_id=#{automationId}"
        + " ORDER BY scheduled_for DESC, id DESC LIMIT #{limit}")
    List<AutomationRun> selectByAutomation(@Param("tenantId") String tenantId,
                                              @Param("automationId") Long automationId,
                                              @Param("limit") int limit);

    /** 「最近运行」横跨本人自建项 + 本租户内置项（内置运行 user_id=0）；已删自动化不再出现 */
    @Select("SELECT r.*, a.title AS automation_title FROM automation_run r"
        + " JOIN automation a ON a.id = r.automation_id AND a.tenant_id = r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId} AND a.del_flag='0' AND (r.user_id=#{userId} OR a.builtin='1')"
        + " ORDER BY r.scheduled_for DESC, r.id DESC LIMIT #{limit}")
    List<AutomationRun> selectRecent(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                        @Param("limit") int limit);

    @Select("SELECT count(1) FROM automation_run WHERE tenant_id=#{tenantId} AND automation_id=#{automationId}")
    int countByAutomation(@Param("tenantId") String tenantId, @Param("automationId") Long automationId);

    @Select("SELECT count(1) FROM automation_run WHERE tenant_id=#{tenantId} AND automation_id=#{automationId}"
        + " AND status='SUCCESS'")
    int countSuccess(@Param("tenantId") String tenantId, @Param("automationId") Long automationId);

    /** 收口：只从 RUNNING 迁出（迟到/重复回调不覆盖已终态） */
    @Update("UPDATE automation_run SET status=#{status}, result_summary=#{summary},"
        + " error_message=#{error}, duration_ms=#{durationMs}, finished_at=CURRENT_TIMESTAMP,"
        + " conversation_id=COALESCE(#{conversationId}, conversation_id),"
        + " thread_id=COALESCE(#{threadId}, thread_id),"
        + " started_at=COALESCE(started_at, CURRENT_TIMESTAMP)"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND status='RUNNING'")
    int finish(@Param("tenantId") String tenantId, @Param("id") Long id, @Param("status") String status,
               @Param("summary") String summary, @Param("error") String error,
               @Param("durationMs") Integer durationMs,
               @Param("conversationId") Long conversationId, @Param("threadId") String threadId);

    /** 真正开跑时回写开始时间：认领后可能排队很久，超时判据必须按「实际执行」算，不按「被认领」算 */
    @Update("UPDATE automation_run SET started_at=#{now} WHERE id=#{id} AND status='RUNNING'")
    int touchStarted(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 悬挂 RUNNING 收口（进程崩溃/超时）；返回受影响行数 */
    @Select("SELECT * FROM automation_run WHERE status='RUNNING' AND started_at < #{before}")
    List<AutomationRun> selectStale(@Param("before") LocalDateTime before);

    /** MISSED 行补结束时间（错过补跑窗口，没有执行过程） */
    @Update("UPDATE automation_run SET finished_at=CURRENT_TIMESTAMP WHERE id=#{id} AND status='MISSED'")
    int finishMissed(@Param("id") Long id);

    /** 超时收口：时长用传入的 Java 时刻算（与 started_at 同一时钟，不受库会话时区影响） */
    @Update("UPDATE automation_run SET status='FAILED', error_message=#{error},"
        + " finished_at=#{now},"
        + " duration_ms=COALESCE((EXTRACT(EPOCH FROM (#{now} - started_at)) * 1000)::int, duration_ms)"
        + " WHERE id=#{id} AND status='RUNNING'")
    int failStale(@Param("id") Long id, @Param("now") LocalDateTime now, @Param("error") String error);

    /** 同一自动化是否还有未完成的运行（手动「立即运行」去重提示用）。
     *  两层账本批 dspro P2-2：待审批也算占用——否则审批通过改回 RUNNING 时
     *  会与手动运行撞部分唯一索引 uk_automation_run_running，approve 返回 500。 */
    @Select("SELECT count(1) FROM automation_run WHERE tenant_id=#{tenantId}"
        + " AND automation_id=#{automationId} AND status IN ('RUNNING','PENDING_APPROVAL')")
    int countRunning(@Param("tenantId") String tenantId, @Param("automationId") Long automationId);

    // ---------------------------------------------------------------- 计费批 Q8：超预算审批

    /** 超预算转人工：RUNNING → PENDING_APPROVAL，原因写 error_message（待审批卡正文） */
    @Update("UPDATE automation_run SET status='PENDING_APPROVAL', error_message=#{reason}, finished_at=NULL"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND status='RUNNING'")
    int markPendingApproval(@Param("tenantId") String tenantId, @Param("id") Long id,
                            @Param("reason") String reason);

    /** 审批通过：PENDING_APPROVAL → RUNNING（随后由 runner 重新提交执行）。
     *  两层账本批 dspro P1-2：审批等待可能很久，started_at 必须重置——否则刚通过的运行
     *  会被 sweepStale 按「超过 15 分钟未结束」立刻判超时失败。 */
    @Update("UPDATE automation_run SET status='RUNNING', approved_by=#{approverId},"
        + " approved_at=CURRENT_TIMESTAMP, approval_note=#{note}, error_message=NULL,"
        + " started_at=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND status='PENDING_APPROVAL'")
    int approve(@Param("tenantId") String tenantId, @Param("id") Long id,
                @Param("approverId") Long approverId, @Param("note") String note);

    /** 审批通过但执行队列满：RUNNING → PENDING_APPROVAL，清审批字段与计时。
     *  计费运营闭环 Q3（2026-12-13）：不再让这次审批落 FAILED 被消耗——同一行退回待审批，
     *  审批人稍后重新点通过即可；started_at 清空，避免被 sweepStale 按超时误杀。
     *  注意：{@link #approve} 会先把 error_message 清空，所以「为什么转审批」的原原因必须由
     *  调用方在 approve 之前抓住、作为 reason 传入（AssistantAutomationService.approve 的
     *  priorReason）；SQL 里的 COALESCE 只是兜底，不能指望它从已被清空的行上读到原值
     *  （2026-12-13 二轮终审 P2 澄清）。 */
    @Update("UPDATE automation_run SET status='PENDING_APPROVAL', approved_by=NULL,"
        + " approved_at=NULL, approval_note=NULL, started_at=NULL, finished_at=NULL,"
        + " error_message=COALESCE(NULLIF(error_message, ''), #{reason})"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND status='RUNNING'")
    int revertPending(@Param("tenantId") String tenantId, @Param("id") Long id,
                      @Param("reason") String reason);

    /** 审批驳回：PENDING_APPROVAL → REJECTED */
    @Update("UPDATE automation_run SET status='REJECTED', approved_by=#{approverId},"
        + " approved_at=CURRENT_TIMESTAMP, approval_note=#{note}, finished_at=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND status='PENDING_APPROVAL'")
    int reject(@Param("tenantId") String tenantId, @Param("id") Long id,
               @Param("approverId") Long approverId, @Param("note") String note);

    /** 待我审批的运行：指定审批人 + 平台/租户管理员（admin=true）都能看。
     *  两层账本批 dspro P2-1：已删自动化不再出卡——否则该行永远悬挂，
     *  点通过/驳回时 automationMapper 又按 del_flag 查不到，只能 404。 */
    @Select("<script>SELECT r.*, a.title AS automation_title FROM automation_run r"
        + " JOIN automation a ON a.id = r.automation_id AND a.tenant_id = r.tenant_id AND a.del_flag='0'"
        + " WHERE r.tenant_id=#{tenantId} AND r.status='PENDING_APPROVAL'"
        + " AND (a.approver_user_id = #{userId}<if test='admin'> OR 1=1</if>)"
        + " ORDER BY r.create_time DESC, r.id DESC LIMIT 100</script>")
    List<AutomationRun> selectPending(@Param("tenantId") String tenantId,
                                      @Param("userId") Long userId,
                                      @Param("admin") boolean admin);

    /** 预算汇总用：某条自动化 since 之后有落账的运行 id。
     *  两层账本批 dspro P2-3：按实际开始时间归属，跨周运行不漏算
     *  （create_time 是「认领时刻」，周日 23:55 认领、周一才落账的消费此前会漏进下周口径）。 */
    @Select("SELECT id FROM automation_run WHERE tenant_id=#{tenantId} AND automation_id=#{automationId}"
        + " AND COALESCE(started_at, create_time) >= #{since}")
    List<Long> selectIdsSince(@Param("tenantId") String tenantId,
                              @Param("automationId") Long automationId,
                              @Param("since") Date since);

    /** 单次预算估算：最近一次成功运行（按本次实际消耗估下一次） */
    @Select("SELECT id FROM automation_run WHERE tenant_id=#{tenantId} AND automation_id=#{automationId}"
        + " AND status='SUCCESS' ORDER BY finished_at DESC NULLS LAST, id DESC LIMIT 1")
    Long lastSuccessRunId(@Param("tenantId") String tenantId, @Param("automationId") Long automationId);

    /** 导出/列表用：某条自动化最近 limit 条运行（上限由 service 收口；status 可选=按状态筛） */
    @Select("<script>SELECT * FROM automation_run WHERE tenant_id=#{tenantId} AND automation_id=#{automationId}"
        + "<if test='status != null'> AND status=#{status}</if>"
        + " ORDER BY scheduled_for DESC NULLS LAST, id DESC LIMIT #{limit}</script>")
    List<AutomationRun> selectForExport(@Param("tenantId") String tenantId,
                                        @Param("automationId") Long automationId,
                                        @Param("status") String status,
                                        @Param("limit") int limit);

    /** 每日工作摘要（Q5）：某租户 [from, to) 内自建自动化的运行次数（按实际开始时间归属） */
    @Select("SELECT count(1) FROM automation_run r"
        + " JOIN automation a ON a.id = r.automation_id AND a.tenant_id = r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId} AND a.builtin='0'"
        + " AND COALESCE(r.started_at, r.create_time) >= #{from} AND COALESCE(r.started_at, r.create_time) < #{to}")
    long countOwnRunsBetween(@Param("tenantId") String tenantId,
                             @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 每日工作摘要（Q5）：某租户 [from, to) 内自建自动化成功次数 */
    @Select("SELECT count(1) FROM automation_run r"
        + " JOIN automation a ON a.id = r.automation_id AND a.tenant_id = r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId} AND a.builtin='0' AND r.status='SUCCESS'"
        + " AND COALESCE(r.started_at, r.create_time) >= #{from} AND COALESCE(r.started_at, r.create_time) < #{to}")
    long countOwnSuccessBetween(@Param("tenantId") String tenantId,
                                @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 每日工作摘要（Q5）：某租户 [from, to) 内自建自动化失败次数 */
    @Select("SELECT count(1) FROM automation_run r"
        + " JOIN automation a ON a.id = r.automation_id AND a.tenant_id = r.tenant_id"
        + " WHERE r.tenant_id=#{tenantId} AND a.builtin='0' AND r.status='FAILED'"
        + " AND COALESCE(r.started_at, r.create_time) >= #{from} AND COALESCE(r.started_at, r.create_time) < #{to}")
    long countOwnFailedBetween(@Param("tenantId") String tenantId,
                               @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
