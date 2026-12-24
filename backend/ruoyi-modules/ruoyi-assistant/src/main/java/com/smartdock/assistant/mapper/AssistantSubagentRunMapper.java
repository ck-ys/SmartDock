package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSubagentRun;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 子智能体会话运行 / 目录 Mapper（WP-A，2026-12-19）。
 *
 * <p>类级 {@code @InterceptorIgnore(tenantLine = "true")} + 显式 {@code tenant_id} 谓词；
 * {@code usage_json} / {@code todo_items} 两个 jsonb 列写入走 {@code ::jsonb}。
 * 查询/停止接口与 WP-B 运行器共用同一组带租户谓词的原子更新。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSubagentRunMapper extends BaseMapper<AssistantSubagentRun> {

    /** 按对外 runId 取运行行（全局唯一 + 租户谓词） */
    @Select("SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND subagent_run_id = #{runId} LIMIT 1")
    AssistantSubagentRun selectByRunId(@Param("tenantId") String tenantId, @Param("runId") String runId);

    /** 只读守卫裸 runId 兜底：按租户 + runId 判断运行行是否存在（不暴露行内容） */
    @Select("SELECT COUNT(*) FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND subagent_run_id = #{runId}")
    int countRun(@Param("tenantId") String tenantId, @Param("runId") String runId);

    /** 父会话下按 runId 批量取（wait_subagents 收结果用） */
    @Select("<script>"
        + "SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND parent_thread_id = #{parentThreadId} AND subagent_run_id IN "
        + "<foreach collection='runIds' item='rid' open='(' separator=',' close=')'>#{rid}</foreach>"
        + " ORDER BY create_time ASC, id ASC"
        + "</script>")
    List<AssistantSubagentRun> selectByRunIds(@Param("tenantId") String tenantId,
                                              @Param("parentThreadId") String parentThreadId,
                                              @Param("runIds") List<String> runIds);

    /** 父会话 + 归属用户下按 runId 批量取（user_id 下推 SQL，避免先取再过滤漏行） */
    @Select("<script>"
        + "SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND user_id = #{userId} AND parent_thread_id = #{parentThreadId} AND subagent_run_id IN "
        + "<foreach collection='runIds' item='rid' open='(' separator=',' close=')'>#{rid}</foreach>"
        + " ORDER BY create_time ASC, id ASC"
        + "</script>")
    List<AssistantSubagentRun> selectByRunIdsAndUser(@Param("tenantId") String tenantId,
                                                     @Param("userId") Long userId,
                                                     @Param("parentThreadId") String parentThreadId,
                                                     @Param("runIds") List<String> runIds);

    /** 目录「正在运行」组：running/waiting/blocked，按 startedAt 倒序（waiting 无 startedAt 排后） */
    @Select("SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND parent_thread_id = #{parentThreadId}"
        + " AND status IN ('running','waiting','blocked')"
        + " ORDER BY started_at DESC NULLS LAST, create_time DESC NULLS LAST, id DESC"
        + " LIMIT #{limit}")
    List<AssistantSubagentRun> selectActiveByThread(@Param("tenantId") String tenantId,
                                                    @Param("parentThreadId") String parentThreadId,
                                                    @Param("limit") int limit);

    /** 某父会话（归属租户+用户）活跃行：user_id 下推 SQL 后再分页，防止先 LIMIT 再过滤漏行 */
    @Select("SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND user_id = #{userId} AND parent_thread_id = #{parentThreadId}"
        + " AND status IN ('running','waiting','blocked')"
        + " ORDER BY started_at DESC NULLS LAST, create_time DESC NULLS LAST, id DESC"
        + " LIMIT #{limit}")
    List<AssistantSubagentRun> selectActiveByThreadAndUser(@Param("tenantId") String tenantId,
                                                           @Param("userId") Long userId,
                                                           @Param("parentThreadId") String parentThreadId,
                                                           @Param("limit") int limit);

    /** 目录「已结束」组：终态按 ended_at 倒序分页 */
    @Select("SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND parent_thread_id = #{parentThreadId}"
        + " AND status IN ('completed','failed','cancelled','lost')"
        + " ORDER BY ended_at DESC NULLS LAST, update_time DESC NULLS LAST, id DESC"
        + " LIMIT #{limit} OFFSET #{offset}")
    List<AssistantSubagentRun> selectEndedByThread(@Param("tenantId") String tenantId,
                                                   @Param("parentThreadId") String parentThreadId,
                                                   @Param("limit") int limit, @Param("offset") long offset);

    /** 目录「已结束」总数（endedTotal / hasMoreEnded 依据） */
    @Select("SELECT COUNT(*) FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND parent_thread_id = #{parentThreadId}"
        + " AND status IN ('completed','failed','cancelled','lost')")
    long countEndedByThread(@Param("tenantId") String tenantId, @Param("parentThreadId") String parentThreadId);

    /** 每父会话当前占并发槽数（running/blocked；WP-B 排队判定） */
    @Select("SELECT COUNT(*) FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND parent_thread_id = #{parentThreadId} AND status IN ('running','blocked')")
    int countBusy(@Param("tenantId") String tenantId, @Param("parentThreadId") String parentThreadId);

    /** 派活时插入运行行（waiting/running；id 由运行器预置雪花） */
    @Insert("INSERT INTO assistant_subagent_run"
        + " (id, tenant_id, user_id, parent_thread_id, parent_run_id, subagent_run_id, def_id,"
        + " def_slug, def_name, status, task_text, latest_action, result_summary, usage_json, todo_items,"
        + " cancel_requested, owner_instance, last_heartbeat_at, seq, started_at, ended_at, elapsed_ms,"
        + " error_message, team_run_id, create_time, update_time)"
        + " VALUES (#{r.id}, #{r.tenantId}, #{r.userId}, #{r.parentThreadId},"
        + " #{r.parentRunId,jdbcType=VARCHAR}, #{r.subagentRunId}, #{r.defId}, #{r.defSlug},"
        + " #{r.defName}, #{r.status}, #{r.taskText},"
        + " COALESCE(#{r.latestAction,jdbcType=VARCHAR}, ''), #{r.resultSummary,jdbcType=VARCHAR},"
        + " #{r.usageJson,jdbcType=VARCHAR}::jsonb, #{r.todoItems,jdbcType=VARCHAR}::jsonb,"
        + " COALESCE(#{r.cancelRequested,jdbcType=VARCHAR}, '0'), #{r.ownerInstance,jdbcType=VARCHAR},"
        + " #{r.lastHeartbeatAt,jdbcType=TIMESTAMP}, COALESCE(#{r.seq,jdbcType=BIGINT}, 0),"
        + " #{r.startedAt,jdbcType=TIMESTAMP}, #{r.endedAt,jdbcType=TIMESTAMP},"
        + " #{r.elapsedMs,jdbcType=BIGINT}, #{r.errorMessage,jdbcType=VARCHAR},"
        + " #{r.teamRunId,jdbcType=BIGINT}, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)")
    int insertRun(@Param("r") AssistantSubagentRun run);

    /** 专家团成员目录过滤：某团运行的 running/waiting/blocked 行 */
    @Select("SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND parent_thread_id = #{parentThreadId} AND team_run_id = #{teamRunId}"
        + " AND status IN ('running','waiting','blocked')"
        + " ORDER BY started_at DESC NULLS LAST, create_time DESC NULLS LAST, id DESC"
        + " LIMIT #{limit}")
    List<AssistantSubagentRun> selectActiveByThreadAndTeamRun(@Param("tenantId") String tenantId,
                                                               @Param("parentThreadId") String parentThreadId,
                                                               @Param("teamRunId") Long teamRunId,
                                                               @Param("limit") int limit);

    /** 专家团成员目录过滤：某团运行的已结束行分页 */
    @Select("SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND parent_thread_id = #{parentThreadId} AND team_run_id = #{teamRunId}"
        + " AND status IN ('completed','failed','cancelled','lost')"
        + " ORDER BY ended_at DESC NULLS LAST, update_time DESC NULLS LAST, id DESC"
        + " LIMIT #{limit} OFFSET #{offset}")
    List<AssistantSubagentRun> selectEndedByThreadAndTeamRun(@Param("tenantId") String tenantId,
                                                             @Param("parentThreadId") String parentThreadId,
                                                             @Param("teamRunId") Long teamRunId,
                                                             @Param("limit") int limit,
                                                             @Param("offset") long offset);

    /** 专家团成员目录过滤：某团运行的已结束总数 */
    @Select("SELECT COUNT(*) FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND parent_thread_id = #{parentThreadId} AND team_run_id = #{teamRunId}"
        + " AND status IN ('completed','failed','cancelled','lost')")
    long countEndedByThreadAndTeamRun(@Param("tenantId") String tenantId,
                                      @Param("parentThreadId") String parentThreadId,
                                      @Param("teamRunId") Long teamRunId);

    /** 专家团停止级联：某次开团记录（归属租户+用户）下未终态行（running/waiting/blocked），按创建顺序 */
    @Select("SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId} AND user_id = #{userId}"
        + " AND team_run_id = #{teamRunId} AND status IN ('running','waiting','blocked')"
        + " ORDER BY create_time ASC, id ASC")
    List<AssistantSubagentRun> selectActiveByTeamRun(@Param("tenantId") String tenantId,
                                                      @Param("userId") Long userId,
                                                      @Param("teamRunId") Long teamRunId);

    /** 专家团成员运行行：按 team_run_id 取（按创建顺序，成员顺序与计划一致） */
    @Select("SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND team_run_id = #{teamRunId} ORDER BY create_time ASC, id ASC")
    List<AssistantSubagentRun> selectByTeamRunId(@Param("tenantId") String tenantId,
                                                 @Param("teamRunId") Long teamRunId);

    /** 专家团成员运行行：多个团运行批量取（byThread 列表组装用） */
    @Select("<script>"
        + "SELECT * FROM assistant_subagent_run WHERE tenant_id = #{tenantId}"
        + " AND team_run_id IN "
        + "<foreach collection='teamRunIds' item='tid' open='(' separator=',' close=')'>#{tid}</foreach>"
        + " ORDER BY team_run_id ASC, create_time ASC, id ASC"
        + "</script>")
    List<AssistantSubagentRun> selectByTeamRuns(@Param("tenantId") String tenantId,
                                                @Param("teamRunIds") List<Long> teamRunIds);

    /** 团队超时保护：仍在跑/排队的成员统一置 failed（团队运行超时） */
    @Update("UPDATE assistant_subagent_run SET status = 'failed', error_message = #{errorMessage},"
        + " latest_action = '团队运行超时', cancel_requested = '1', ended_at = CURRENT_TIMESTAMP,"
        + " elapsed_ms = COALESCE(elapsed_ms, CAST(EXTRACT(EPOCH FROM"
        + " (CURRENT_TIMESTAMP - COALESCE(started_at, create_time))) * 1000 AS bigint)),"
        + " update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND team_run_id = #{teamRunId}"
        + " AND status IN ('running','waiting','blocked')")
    int failActiveByTeamRun(@Param("tenantId") String tenantId, @Param("teamRunId") Long teamRunId,
                            @Param("errorMessage") String errorMessage);

    /** 心跳刷新（每 10 秒；活跃行含排队中等待项） */
    @Update("UPDATE assistant_subagent_run SET last_heartbeat_at = CURRENT_TIMESTAMP,"
        + " update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}"
        + " AND status IN ('running','blocked','waiting')")
    int updateHeartbeat(@Param("tenantId") String tenantId, @Param("runId") String runId);

    /** 非终态 → 任意状态（运行器状态迁移用；终态行不可覆盖，返回 0） */
    @Update("UPDATE assistant_subagent_run SET status = #{status},"
        + " started_at = CASE WHEN #{status} = 'running' AND started_at IS NULL"
        + " THEN CURRENT_TIMESTAMP ELSE started_at END,"
        + " update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}"
        + " AND status NOT IN ('completed','failed','cancelled','lost')")
    int updateStatus(@Param("tenantId") String tenantId, @Param("runId") String runId,
                     @Param("status") String status);

    /** 更新最新动作摘要（tool_call 事件时由运行器调用） */
    @Update("UPDATE assistant_subagent_run SET latest_action = #{latestAction},"
        + " update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}"
        + " AND status NOT IN ('completed','failed','cancelled','lost')")
    int updateAction(@Param("tenantId") String tenantId, @Param("runId") String runId,
                     @Param("latestAction") String latestAction);

    /** 整表替换待办清单（jsonb；todo 事件同步；终态行不可再改，返回 0） */
    @Update("UPDATE assistant_subagent_run SET todo_items = #{todoItems}::jsonb,"
        + " update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}"
        + " AND status NOT IN ('completed','failed','cancelled','lost')")
    int updateTodo(@Param("tenantId") String tenantId, @Param("runId") String runId,
                   @Param("todoItems") String todoItems);

    /** 事件序号高水位推进（仅活跃行；终态后公开更新不再改 seq，终态事件序号仍以事件表为准） */
    @Update("UPDATE assistant_subagent_run SET seq = #{seq}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}"
        + " AND status NOT IN ('completed','failed','cancelled','lost')")
    int updateSeq(@Param("tenantId") String tenantId, @Param("runId") String runId,
                  @Param("seq") long seq);

    /** 父会话请求停止标记（幂等；终态行不动返回 0） */
    @Update("UPDATE assistant_subagent_run SET cancel_requested = '1', update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}"
        + " AND status NOT IN ('completed','failed','cancelled','lost')")
    int requestCancel(@Param("tenantId") String tenantId, @Param("runId") String runId);

    /**
     * waiting 行直接取消并补 done 事件（单条 PostgreSQL CTE 原子语句）：
     * 先以 {@code status = 'waiting'} 条件更新行并把 {@code seq} 高水位设为事件表下一序号，
     * 命中才插入 {@code done} 事件；未命中（已被启动/其它完成方终结）不写事件。
     * 返回本次实际插入的 done 事件数（1=取消成功，0=已不在 waiting）。
     */
    @Select("WITH target AS ("
        + "UPDATE assistant_subagent_run SET status = 'cancelled', cancel_requested = '1',"
        + " ended_at = CURRENT_TIMESTAMP, elapsed_ms = 0,"
        + " seq = (SELECT COALESCE(MAX(seq), 0) + 1 FROM assistant_subagent_event"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}),"
        + " update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId} AND status = 'waiting'"
        + " RETURNING seq, user_id, parent_thread_id"
        + "), ins AS ("
        + "INSERT INTO assistant_subagent_event"
        + " (id, tenant_id, user_id, parent_thread_id, subagent_run_id, seq, type, payload_json, create_time)"
        + " SELECT #{eventId}, #{tenantId}, t.user_id, t.parent_thread_id, #{runId}, t.seq,"
        + " 'done', #{payloadJson}::jsonb, CURRENT_TIMESTAMP"
        + " FROM target t"
        + " RETURNING seq"
        + ") SELECT COUNT(*) FROM ins")
    int cancelWaitingWithDoneEvent(@Param("tenantId") String tenantId,
                                   @Param("runId") String runId,
                                   @Param("eventId") long eventId,
                                   @Param("payloadJson") String payloadJson);

    /** 终态收尾（completed/failed/cancelled/lost 幂等：已是终态返回 0，不覆盖） */
    @Update("UPDATE assistant_subagent_run SET status = #{status},"
        + " latest_action = CASE WHEN #{status} = 'cancelled' THEN '已停止'"
        + " WHEN #{status} = 'lost' THEN '子智能体失联' ELSE latest_action END,"
        + " result_summary = COALESCE(#{resultSummary,jdbcType=VARCHAR}, result_summary),"
        + " usage_json = COALESCE(#{usageJson,jdbcType=VARCHAR}::jsonb, usage_json),"
        + " todo_items = COALESCE(#{todoItems,jdbcType=VARCHAR}::jsonb, todo_items),"
        + " ended_at = CURRENT_TIMESTAMP,"
        + " elapsed_ms = COALESCE(#{elapsedMs,jdbcType=BIGINT},"
        + "   CAST(EXTRACT(EPOCH FROM (CURRENT_TIMESTAMP - COALESCE(started_at, create_time))) * 1000 AS bigint)),"
        + " error_message = #{errorMessage,jdbcType=VARCHAR}, update_time = CURRENT_TIMESTAMP"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}"
        + " AND status NOT IN ('completed','failed','cancelled','lost')")
    int finishRun(@Param("tenantId") String tenantId, @Param("runId") String runId,
                  @Param("status") String status,
                  @Param("resultSummary") String resultSummary,
                  @Param("usageJson") String usageJson,
                  @Param("todoItems") String todoItems,
                  @Param("elapsedMs") Long elapsedMs,
                  @Param("errorMessage") String errorMessage);

    /** 保留期清理：90 天前已结束（或长期无心跳）的 run 分批物理删 */
    @Delete("DELETE FROM assistant_subagent_run WHERE id IN ("
        + "SELECT id FROM assistant_subagent_run"
        + " WHERE COALESCE(ended_at, update_time, create_time) < #{cutoff}"
        + " LIMIT #{batch})")
    int deleteExpired(@Param("cutoff") LocalDateTime cutoff, @Param("batch") int batch);

    /** 清人通道（purgePersonal/purgeUser）：按 (tenant,user) 物理删 */
    @Delete("DELETE FROM assistant_subagent_run WHERE tenant_id = #{tenantId} AND user_id = #{userId}")
    int deleteByUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 租户注销兜底：按租户物理删 */
    @Delete("DELETE FROM assistant_subagent_run WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
