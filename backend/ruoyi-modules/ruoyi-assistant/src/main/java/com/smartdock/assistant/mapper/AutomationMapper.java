package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.smartdock.assistant.domain.model.Automation;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 自动化定义 Mapper（2026-11-05 自动化批）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine="true")}：扫描器在无登录上下文的线程里跨租户取
 * 到期行，SQL 内自带 tenant_id 条件（与 AssistantRunMapper 同纪律）。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AutomationMapper extends BaseMapper<Automation> {

    /**
     * 本人可见列表 = 自己的自建项 + 本租户内置项（内置排最后）。
     *
     * <p>filter 三段只作用于**自建项**：内置项开关的真相在租户配置（{@code digest_enabled}），
     * 表里的 enabled 列只是占位，按列筛会筛错（席3 P2-5/P2-6）。列表页在本地按 VO 的
     * enabled（配置派生）筛选，本参数留给直接调接口的调用方。</p>
     */
    @Select("<script>"
        + "SELECT * FROM automation WHERE tenant_id=#{tenantId} AND del_flag='0'"
        + " AND (user_id=#{userId} OR builtin='1')"
        + "<if test=\"filter == 'ENABLED'\"> AND enabled='1' AND builtin='0'</if>"
        + "<if test=\"filter == 'PAUSED'\"> AND enabled='0' AND builtin='0'</if>"
        + "<if test=\"filter == 'FAILED'\"> AND last_status='FAILED' AND builtin='0'</if>"
        + "<if test=\"filter == 'SUCCESS'\"> AND last_status='SUCCESS' AND builtin='0'</if>"
        + " ORDER BY builtin ASC, create_time DESC"
        + "</script>")
    List<Automation> selectVisible(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                                      @Param("filter") String filter);

    @Select("SELECT * FROM automation WHERE tenant_id=#{tenantId} AND id=#{id} AND del_flag='0'")
    Automation selectOne(@Param("tenantId") String tenantId, @Param("id") Long id);

    @Select("SELECT * FROM automation WHERE tenant_id=#{tenantId} AND builtin='1' AND del_flag='0' LIMIT 1")
    Automation selectBuiltin(@Param("tenantId") String tenantId);

    @Select("SELECT count(1) FROM automation WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND builtin='0' AND del_flag='0'")
    int countOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 同一用户并发新建串行化（5 条上限是 check-then-act，不加锁会超卖） */
    @Select("SELECT pg_advisory_xact_lock(hashtextextended(#{tenantId} || ':automation:' || #{userId}, 0))")
    String lockUserSlot(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    @Insert("INSERT INTO automation (id, tenant_id, user_id, title, prompt, schedule_type, schedule_interval, schedule_anchor_date, schedule_time,"
        + " weekdays, mcp_servers, time_zone, enabled, builtin, consecutive_failures, next_run_at,"
        + " budget_weekly_credits, budget_per_run_credits, approver_user_id, create_by, create_time, del_flag)"
        + " VALUES (#{a.id}, #{a.tenantId}, #{a.userId}, #{a.title}, #{a.prompt}, #{a.scheduleType}, #{a.scheduleInterval},"
        + " #{a.scheduleAnchorDate},"
        + " #{a.scheduleTime}, #{a.weekdays}, #{a.mcpServers}, #{a.timeZone}, #{a.enabled}, #{a.builtin}, 0,"
        + " #{a.nextRunAt}, #{a.budgetWeeklyCredits}, #{a.budgetPerRunCredits}, #{a.approverUserId},"
        + " #{a.createBy}, CURRENT_TIMESTAMP, '0')")
    int insertOne(@Param("a") Automation automation);

    /** 内置项懒建（每租户一条；唯一索引 uk_automation_builtin 吸收并发） */
    @Insert("INSERT INTO automation (id, tenant_id, user_id, title, prompt, schedule_type, time_zone,"
        + " enabled, builtin, consecutive_failures, create_by, create_time, del_flag)"
        + " VALUES (#{a.id}, #{a.tenantId}, #{a.userId}, #{a.title}, #{a.prompt}, 'BUILTIN',"
        + " #{a.timeZone}, #{a.enabled}, '1', 0, 0, CURRENT_TIMESTAMP, '0')"
        + " ON CONFLICT DO NOTHING")
    int insertBuiltinIgnore(@Param("a") Automation automation);

    /** 编辑（仅本人自建项；builtin 不可编辑） */
    @Update("UPDATE automation SET title=#{a.title}, prompt=#{a.prompt}, schedule_type=#{a.scheduleType},"
        + " schedule_interval=#{a.scheduleInterval}, schedule_anchor_date=#{a.scheduleAnchorDate},"
        + " schedule_time=#{a.scheduleTime}, weekdays=#{a.weekdays}, mcp_servers=#{a.mcpServers},"
        + " enabled=#{a.enabled},"
        + " budget_weekly_credits=#{a.budgetWeeklyCredits}, budget_per_run_credits=#{a.budgetPerRunCredits},"
        + " approver_user_id=#{a.approverUserId},"
        + " next_run_at=#{a.nextRunAt}, consecutive_failures=0, update_by=#{a.updateBy}, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{a.id} AND tenant_id=#{a.tenantId} AND user_id=#{a.userId} AND builtin='0' AND del_flag='0'")
    int updateOwn(@Param("a") Automation automation);

    /** 开关（自建项；开=重算下次，关=清空下次） */
    @Update("UPDATE automation SET enabled=#{enabled}, next_run_at=#{nextRunAt},"
        + " pause_reason=CASE WHEN #{enabled}='1' THEN NULL ELSE pause_reason END,"
        + " consecutive_failures=CASE WHEN #{enabled}='1' THEN 0 ELSE consecutive_failures END,"
        + " update_by=#{userId}, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND user_id=#{userId} AND builtin='0' AND del_flag='0'")
    int toggleOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId, @Param("id") Long id,
                  @Param("enabled") String enabled, @Param("nextRunAt") LocalDateTime nextRunAt);

    /** 内置项开关（租户级，调用方已校验配置权限） */
    @Update("UPDATE automation SET enabled=#{enabled}, update_by=#{userId}, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND builtin='1' AND del_flag='0'")
    int toggleBuiltin(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                      @Param("id") Long id, @Param("enabled") String enabled);

    @Update("UPDATE automation SET del_flag='1', next_run_at=NULL, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND user_id=#{userId} AND builtin='0' AND del_flag='0'")
    int softDeleteOwn(@Param("tenantId") String tenantId, @Param("userId") Long userId, @Param("id") Long id);

    /**
     * 扫描器认领：到期且开启的行，行级锁 + SKIP LOCKED（多实例各领各的）。
     * 必须在事务内调用；拿到行后先推进 next_run_at 再执行（open-webui 同款）。
     */
    @Select("SELECT * FROM automation WHERE del_flag='0' AND enabled='1' AND builtin='0'"
        + " AND paused_by_module IS NULL AND pause_reason IS NULL"
        + " AND next_run_at IS NOT NULL AND next_run_at <= #{now}"
        + " ORDER BY next_run_at ASC LIMIT #{limit} FOR UPDATE SKIP LOCKED")
    List<Automation> claimDue(@Param("now") LocalDateTime now, @Param("limit") int limit);

    /** 暂停在已关模块上（平台转向 B2）：条件更新——返回 1 = 本次首次暂停（据此只通知一次） */
    @Update("UPDATE automation SET paused_by_module=#{moduleKey}, next_run_at=#{nextRunAt},"
        + " update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND paused_by_module IS NULL")
    int markPaused(@Param("tenantId") String tenantId, @Param("id") Long id,
                   @Param("moduleKey") String moduleKey, @Param("nextRunAt") LocalDateTime nextRunAt);

    /** 模块恢复：清暂停并重算下次（返回 1 = 本次真的从暂停态恢复） */
    @Update("UPDATE automation SET paused_by_module=NULL, next_run_at=#{nextRunAt},"
        + " update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND paused_by_module IS NOT NULL")
    int clearPaused(@Param("tenantId") String tenantId, @Param("id") Long id,
                    @Param("nextRunAt") LocalDateTime nextRunAt);

    /** 扫描器恢复轮询：所有仍处暂停态的自建项（跨租户，无登录上下文） */
    @Select("SELECT * FROM automation WHERE paused_by_module IS NOT NULL AND builtin='0' AND del_flag='0'")
    List<Automation> selectPaused();

    /** 运行结束落一次实际用过的模块（逗号分隔；平台转向 B2） */
    @Update("UPDATE automation SET used_modules=#{usedModules}, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId}")
    int updateUsedModules(@Param("tenantId") String tenantId, @Param("id") Long id,
                          @Param("usedModules") String usedModules);

    /** 生命周期暂停：停用/删号/租户停用到期时置 enabled=0 + pause_reason；不计失败、不发通知 */
    @Update("UPDATE automation SET enabled='0', next_run_at=NULL, pause_reason=#{reason},"
        + " update_time=CURRENT_TIMESTAMP WHERE tenant_id=#{tenantId} AND user_id=#{userId}"
        + " AND builtin='0' AND del_flag='0'")
    int pauseByUser(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                    @Param("reason") String reason);

    /** 单条暂停（执行前发现租户/所有者不可用时的兜底） */
    @Update("UPDATE automation SET enabled='0', next_run_at=NULL, pause_reason=#{reason},"
        + " update_time=CURRENT_TIMESTAMP WHERE tenant_id=#{tenantId} AND id=#{id}")
    int pauseOne(@Param("tenantId") String tenantId, @Param("id") Long id, @Param("reason") String reason);

    /** 租户级暂停 */
    @Update("UPDATE automation SET enabled='0', next_run_at=NULL, pause_reason=#{reason},"
        + " update_time=CURRENT_TIMESTAMP WHERE tenant_id=#{tenantId} AND builtin='0' AND del_flag='0'")
    int pauseByTenant(@Param("tenantId") String tenantId, @Param("reason") String reason);

    /** 删号转交：归属改为接手人、默认暂停待本人确认；满额用 TRANSFER_PENDING_QUOTA */
    @Update("UPDATE automation SET user_id=#{toUserId}, enabled='0', next_run_at=NULL,"
        + " pause_reason=#{reason}, update_by=#{toUserId}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{fromUserId} AND builtin='0' AND del_flag='0'")
    int transferOwner(@Param("tenantId") String tenantId, @Param("fromUserId") Long fromUserId,
                      @Param("toUserId") Long toUserId, @Param("reason") String reason);

    /** 审批人离场同批改审批人（删号转交） */
    @Update("UPDATE automation SET approver_user_id=#{toUserId}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND approver_user_id=#{fromUserId} AND builtin='0' AND del_flag='0'")
    int transferApprover(@Param("tenantId") String tenantId, @Param("fromUserId") Long fromUserId,
                         @Param("toUserId") Long toUserId);

    /** 停用/删除审批人时暂停其可审批的自动化 */
    @Update("UPDATE automation SET enabled='0', next_run_at=NULL, pause_reason=#{reason},"
        + " update_time=CURRENT_TIMESTAMP WHERE tenant_id=#{tenantId} AND approver_user_id=#{userId}"
        + " AND builtin='0' AND del_flag='0'")
    int pauseByApprover(@Param("tenantId") String tenantId, @Param("userId") Long userId,
                        @Param("reason") String reason);

    /** 租户负责人确认恢复：取本租户因租户停用/到期而暂停的自建项 */
    @Select("SELECT * FROM automation WHERE tenant_id=#{tenantId} AND builtin='0' AND del_flag='0'"
        + " AND enabled='0' AND pause_reason IN ('TENANT_DISABLED','TENANT_EXPIRED','TENANT_UNAVAILABLE')")
    List<Automation> selectTenantPaused(@Param("tenantId") String tenantId);

    /** 租户负责人确认恢复单条（仅租户级暂停原因可恢复，转正后由调度器重新排期） */
    @Update("UPDATE automation SET enabled='1', pause_reason=NULL, next_run_at=#{nextRunAt},"
        + " consecutive_failures=0, update_by=#{actor}, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND builtin='0' AND del_flag='0'"
        + " AND pause_reason IN ('TENANT_DISABLED','TENANT_EXPIRED','TENANT_UNAVAILABLE')")
    int resumeTenantPaused(@Param("tenantId") String tenantId, @Param("id") Long id,
                            @Param("nextRunAt") LocalDateTime nextRunAt, @Param("actor") Long actor);

    /** 本人数据导出：本人自建自动化（不含内置项）。 */
    @Select("SELECT * FROM automation WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND builtin='0' AND del_flag='0' ORDER BY id ASC")
    List<Automation> selectOwnedForExport(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 个人数据清除：删本人自建自动化 */
    @Delete("DELETE FROM automation WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND builtin='0'")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    @Update("UPDATE automation SET next_run_at=#{nextRunAt} WHERE id=#{id} AND tenant_id=#{tenantId}")
    int advanceNextRun(@Param("tenantId") String tenantId, @Param("id") Long id,
                       @Param("nextRunAt") LocalDateTime nextRunAt);

    /** 认领即写「最近一次」状态（RUNNING），卡片/列表刷新能看到在跑 */
    @Update("UPDATE automation SET last_run_at=#{at}, last_status=#{status}, last_run_id=#{runId},"
        + " update_time=CURRENT_TIMESTAMP WHERE id=#{id} AND tenant_id=#{tenantId}")
    int markRun(@Param("tenantId") String tenantId, @Param("id") Long id,
                @Param("status") String status, @Param("runId") Long runId, @Param("at") LocalDateTime at);

    @Update("UPDATE automation SET consecutive_failures=0 WHERE id=#{id} AND tenant_id=#{tenantId}")
    int resetFailures(@Param("tenantId") String tenantId, @Param("id") Long id);

    /** 失败计数 +1 并返回新值（达到 3 由 service 停用） */
    @Select("UPDATE automation SET consecutive_failures=consecutive_failures+1,"
        + " update_time=CURRENT_TIMESTAMP WHERE id=#{id} AND tenant_id=#{tenantId}"
        + " RETURNING consecutive_failures")
    Integer incrementFailures(@Param("tenantId") String tenantId, @Param("id") Long id);

    /** 连续失败 3 次自动停用（题6 甲） */
    @Update("UPDATE automation SET enabled='0', next_run_at=NULL, update_time=CURRENT_TIMESTAMP"
        + " WHERE id=#{id} AND tenant_id=#{tenantId} AND builtin='0'")
    int disable(@Param("tenantId") String tenantId, @Param("id") Long id);

    /** 每日工作摘要（Q5）：某租户 [from, to) 内计划运行的自建启用项条数 */
    @Select("SELECT count(1) FROM automation WHERE tenant_id=#{tenantId} AND del_flag='0'"
        + " AND builtin='0' AND enabled='1' AND next_run_at >= #{from} AND next_run_at < #{to}")
    long countOwnScheduledBetween(@Param("tenantId") String tenantId,
                                  @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    /** 内置「每日工作摘要」存量行文案回写（Q5：旧任务摘要文案 → 平台通用文案，仅在文案不一致时调） */
    @Update("UPDATE automation SET title=#{title}, prompt=#{prompt}, update_time=CURRENT_TIMESTAMP"
        + " WHERE tenant_id=#{tenantId} AND builtin='1' AND del_flag='0'")
    int updateBuiltinCopy(@Param("tenantId") String tenantId,
                          @Param("title") String title, @Param("prompt") String prompt);
}
