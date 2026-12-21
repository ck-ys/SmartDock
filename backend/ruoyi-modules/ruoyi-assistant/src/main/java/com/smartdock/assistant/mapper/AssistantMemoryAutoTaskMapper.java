package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantMemoryAutoTask;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Date;
import java.util.List;

/**
 * 回合结束后自动记任务 Mapper（P1-3，2026-12-20）。
 *
 * <p>全部 SQL 显式写租户 + 用户条件（{@code @InterceptorIgnore} 绕开租户插件，红线同
 * {@link AssistantMemoryMapper}）：流线程/定时任务/快通道都不依赖线程租户上下文。
 * 状态机：PENDING → RUNNING（认领，lease_owner/lease_until）→ DONE / SKIPPED / ABANDONED；
 * 可重试失败退回 PENDING 并推进 next_run_at；租约过期由 {@link #recoverExpired} 回收。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantMemoryAutoTaskMapper extends BaseMapper<AssistantMemoryAutoTask> {

    /**
     * 投递/顶掉等待位：同一 (租户, 用户) 只允许一个 PENDING
     * （部分唯一索引 {@code uk_asst_mem_auto_pending} 仲裁）。
     * 新回合顶掉旧等待位：锚点、会话、运行号、模型编号、下次时间全部覆盖，次数清零、残留结果清空。
     */
    @Insert("INSERT INTO assistant_memory_auto_task (id, tenant_id, user_id, thread_id, run_id,"
        + " anchor_message_id, status, attempts, next_run_at, model_id, saved_count,"
        + " create_time, update_time, del_flag)"
        + " VALUES (#{id}, #{tenantId}, #{userId}, #{threadId}, #{runId},"
        + " #{anchorMessageId}, 'PENDING', 0, #{nextRunAt}, #{modelId}, 0,"
        + " #{createTime}, #{updateTime}, '0')"
        + " ON CONFLICT (tenant_id, user_id) WHERE status = 'PENDING' AND del_flag = '0'"
        + " DO UPDATE SET thread_id = EXCLUDED.thread_id, run_id = EXCLUDED.run_id,"
        + " anchor_message_id = EXCLUDED.anchor_message_id, model_id = EXCLUDED.model_id,"
        + " attempts = 0, next_run_at = EXCLUDED.next_run_at, lease_owner = NULL, lease_until = NULL,"
        + " skip_reason = NULL, saved_count = 0, result_json = NULL, error_msg = NULL,"
        + " update_time = EXCLUDED.update_time")
    int upsertPending(AssistantMemoryAutoTask task);

    /**
     * 原子认领：必须仍是 PENDING、已到点、且该人此刻没有 RUNNING 行（部分唯一索引
     * {@code uk_asst_mem_auto_running} 兜底并发）；认领成功置 RUNNING、写租约、次数 +1。
     * RETURNING * 让并发下只有赢家拿到行。
     */
    @Select("UPDATE assistant_memory_auto_task SET status = 'RUNNING', lease_owner = #{leaseOwner},"
        + " lease_until = #{leaseUntil}, attempts = attempts + 1, update_time = #{now}"
        + " WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}"
        + " AND status = 'PENDING' AND del_flag = '0' AND next_run_at <= #{now}"
        + " AND NOT EXISTS (SELECT 1 FROM assistant_memory_auto_task r"
        + "   WHERE r.tenant_id = assistant_memory_auto_task.tenant_id"
        + "   AND r.user_id = assistant_memory_auto_task.user_id"
        + "   AND r.status = 'RUNNING' AND r.del_flag = '0')"
        + " RETURNING *")
    AssistantMemoryAutoTask claim(@Param("id") Long id, @Param("tenantId") String tenantId,
                                  @Param("userId") Long userId, @Param("leaseOwner") String leaseOwner,
                                  @Param("leaseUntil") Date leaseUntil, @Param("now") Date now);

    /**
     * 可重试失败退回等待位并排下一次时间；同人已有一个新回合的 PENDING 时不动（返回 0，
     * 由服务层把旧任务标放弃——新回合顶掉旧等待位，不撞部分唯一索引）。
     * 认领后写操作带 lease_owner 围栏：租约过期被回收/重新认领后旧 worker 命中 0 行即止。
     */
    @Update("UPDATE assistant_memory_auto_task SET status = 'PENDING', lease_owner = NULL,"
        + " lease_until = NULL, next_run_at = #{nextRunAt}, error_msg = #{errorMsg,jdbcType=VARCHAR},"
        + " update_time = #{now}"
        + " WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}"
        + " AND status = 'RUNNING' AND lease_owner = #{leaseOwner} AND del_flag = '0'"
        + " AND NOT EXISTS (SELECT 1 FROM assistant_memory_auto_task p"
        + "   WHERE p.tenant_id = #{tenantId} AND p.user_id = #{userId}"
        + "   AND p.status = 'PENDING' AND p.del_flag = '0' AND p.id <> #{id})")
    int releaseToPending(@Param("id") Long id, @Param("tenantId") String tenantId,
                         @Param("userId") Long userId, @Param("leaseOwner") String leaseOwner,
                         @Param("nextRunAt") Date nextRunAt, @Param("errorMsg") String errorMsg,
                         @Param("now") Date now);

    /** 待位收口（未认领的 PENDING 行专用，如开关关闭清理）：只动仍为 PENDING 的行，不碰刚被认领的 RUNNING。 */
    @Update("UPDATE assistant_memory_auto_task SET status = #{status}, lease_owner = NULL,"
        + " lease_until = NULL, skip_reason = #{skipReason,jdbcType=VARCHAR},"
        + " saved_count = #{savedCount}, result_json = #{resultJson,jdbcType=VARCHAR},"
        + " error_msg = #{errorMsg,jdbcType=VARCHAR}, update_time = #{now}"
        + " WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}"
        + " AND status = 'PENDING' AND del_flag = '0'")
    int finishPending(@Param("id") Long id, @Param("tenantId") String tenantId,
                      @Param("userId") Long userId, @Param("status") String status,
                      @Param("skipReason") String skipReason, @Param("savedCount") Integer savedCount,
                      @Param("resultJson") String resultJson, @Param("errorMsg") String errorMsg,
                      @Param("now") Date now);

    /** 认领后终态收口（fencing）：仅当仍是本次认领者的 RUNNING 行才更新。 */
    @Update("UPDATE assistant_memory_auto_task SET status = #{status}, lease_owner = NULL,"
        + " lease_until = NULL, skip_reason = #{skipReason,jdbcType=VARCHAR},"
        + " saved_count = #{savedCount}, result_json = #{resultJson,jdbcType=VARCHAR},"
        + " error_msg = #{errorMsg,jdbcType=VARCHAR}, update_time = #{now}"
        + " WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}"
        + " AND status = 'RUNNING' AND lease_owner = #{leaseOwner} AND del_flag = '0'")
    int finishOwned(@Param("id") Long id, @Param("tenantId") String tenantId,
                    @Param("userId") Long userId, @Param("leaseOwner") String leaseOwner,
                    @Param("status") String status, @Param("skipReason") String skipReason,
                    @Param("savedCount") Integer savedCount, @Param("resultJson") String resultJson,
                    @Param("errorMsg") String errorMsg, @Param("now") Date now);

    /** 保存进度增量写回（fencing）：每条保存成功后立刻落 saved_count/result_json。 */
    @Update("UPDATE assistant_memory_auto_task SET saved_count = #{savedCount},"
        + " result_json = #{resultJson,jdbcType=VARCHAR}, update_time = #{now}"
        + " WHERE id = #{id} AND tenant_id = #{tenantId} AND user_id = #{userId}"
        + " AND status = 'RUNNING' AND lease_owner = #{leaseOwner} AND del_flag = '0'")
    int saveProgress(@Param("id") Long id, @Param("tenantId") String tenantId,
                     @Param("userId") Long userId, @Param("leaseOwner") String leaseOwner,
                     @Param("savedCount") int savedCount, @Param("resultJson") String resultJson,
                     @Param("now") Date now);

    /** 按 id + 租户/用户重读任务行（收口前取数据库最新进度/状态）。 */
    @Select("SELECT * FROM assistant_memory_auto_task WHERE id = #{id} AND tenant_id = #{tenantId}"
        + " AND user_id = #{userId} AND del_flag = '0'")
    AssistantMemoryAutoTask selectOwned(@Param("id") Long id, @Param("tenantId") String tenantId,
                                        @Param("userId") Long userId);

    /**
     * 租约过期回收：次数没用完（attempts < maxAttempts）且该人没有新等待位的退回 PENDING，
     * 按 attempts 排 1 / 5 / 15 分钟的下一轮；次数用完或已有新等待位的标 ABANDONED。
     * （attempts 在认领时已 +1：首次认领=1，1/2/3 对应 1/5/15 分钟，>=4 放弃。）
     */
    @Update("UPDATE assistant_memory_auto_task t SET"
        + " status = CASE WHEN t.attempts >= #{maxAttempts}"
        + "     OR EXISTS (SELECT 1 FROM assistant_memory_auto_task p"
        + "       WHERE p.tenant_id = t.tenant_id AND p.user_id = t.user_id"
        + "       AND p.status = 'PENDING' AND p.del_flag = '0' AND p.id <> t.id)"
        + "   THEN 'ABANDONED' ELSE 'PENDING' END,"
        + " next_run_at = CASE WHEN t.attempts >= #{maxAttempts}"
        + "     OR EXISTS (SELECT 1 FROM assistant_memory_auto_task p"
        + "       WHERE p.tenant_id = t.tenant_id AND p.user_id = t.user_id"
        + "       AND p.status = 'PENDING' AND p.del_flag = '0' AND p.id <> t.id)"
        + "   THEN t.next_run_at ELSE CASE t.attempts WHEN 1 THEN CAST(#{retry1At} AS timestamp)"
        + "     WHEN 2 THEN CAST(#{retry2At} AS timestamp) ELSE CAST(#{retry3At} AS timestamp) END END,"
        + " lease_owner = NULL, lease_until = NULL, error_msg = 'LEASE_EXPIRED', update_time = #{now}"
        + " WHERE t.status = 'RUNNING' AND t.del_flag = '0'"
        + " AND t.lease_until IS NOT NULL AND t.lease_until < #{now}")
    int recoverExpired(@Param("now") Date now, @Param("maxAttempts") int maxAttempts,
                       @Param("retry1At") Date retry1At, @Param("retry2At") Date retry2At,
                       @Param("retry3At") Date retry3At);

    /** 终态满 7 天清理（物理删；DONE/SKIPPED/ABANDONED 且 update_time 早于 cutoff） */
    @Delete("DELETE FROM assistant_memory_auto_task WHERE del_flag = '0'"
        + " AND status IN ('DONE', 'SKIPPED', 'ABANDONED') AND update_time < #{cutoff}")
    int purgeOld(@Param("cutoff") Date cutoff);

    /** 补扫：等待中的行（按下次尝试时间从早到晚；服务层再判开关/到点/认领） */
    @Select("SELECT * FROM assistant_memory_auto_task WHERE status = 'PENDING' AND del_flag = '0'"
        + " ORDER BY next_run_at ASC, id ASC LIMIT #{limit}")
    List<AssistantMemoryAutoTask> listPending(@Param("limit") int limit);

    /** 概览「刚刚自动记下」：本人最近 30 分钟内完成且确实记下过条目的任务（新→旧） */
    @Select("SELECT * FROM assistant_memory_auto_task WHERE tenant_id = #{tenantId}"
        + " AND user_id = #{userId} AND status = 'DONE' AND del_flag = '0'"
        + " AND saved_count > 0 AND update_time >= #{since}"
        + " ORDER BY update_time DESC, id DESC LIMIT #{limit}")
    List<AssistantMemoryAutoTask> listRecentDone(@Param("tenantId") String tenantId,
                                                 @Param("userId") Long userId,
                                                 @Param("since") Date since,
                                                 @Param("limit") int limit);

    /** 本人任务行（探针/排障用，新→旧） */
    @Select("SELECT * FROM assistant_memory_auto_task WHERE tenant_id = #{tenantId}"
        + " AND user_id = #{userId} AND del_flag = '0'"
        + " ORDER BY update_time DESC, id DESC LIMIT #{limit}")
    List<AssistantMemoryAutoTask> listByUser(@Param("tenantId") String tenantId,
                                             @Param("userId") Long userId,
                                             @Param("limit") int limit);

    /** 清除通道：按 (租户,用户) 物理删全部任务行 */
    @Delete("DELETE FROM assistant_memory_auto_task WHERE tenant_id = #{tenantId} AND user_id = #{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);
}
