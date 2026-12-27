package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.smartdock.assistant.domain.model.AssistantRun;
import java.util.Collection;
import java.util.List;

/**
 * 助手 run 登记 Mapper（批G G3）。runId 首绑归属（S-04①）+ 终态回写。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantRunMapper extends BaseMapper<AssistantRun> {

    /** runId 登记制首绑（唯一索引吸收并发；重放同 runId 换人=service 校验 403） */
    @Insert("INSERT INTO assistant_run (id, tenant_id, user_id, thread_id, run_id, status, owner_instance, create_time)"
        + " VALUES (#{r.id}, #{r.tenantId}, #{r.userId}, #{r.threadId}, #{r.runId}, 'RUNNING', #{r.ownerInstance}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (run_id) DO NOTHING")
    int insertIgnoreRun(@Param("r") AssistantRun run);

    /** 按 runId 取登记行（enricher 侧归属回查锚点） */
    @Select("SELECT * FROM assistant_run WHERE run_id=#{runId}")
    AssistantRun selectByRunId(@Param("runId") String runId);

    /** 同 (租户,用户,thread) 发送串行锁（题5 三审 dsflash-P1/glm53-P2：双 RUNNING 门是
     *  check-then-act，READ COMMITTED 下两个并发事务互看不见对方未提交行可双双过门=双流
     *  并发写同一 AgentSession/双扣费）。事务级咨询锁：并发第二发阻塞到第一发提交后必然
     *  看到 RUNNING 行走 409；锁随事务提交/回滚自动释放，不同 thread 互不阻塞，跨实例
     *  （多实例批后）同库同样生效。注意返回类型必须 String——PG 咨询锁函数返回 void 列、
     *  JDBC 以空串送达：void 声明走结果构造炸 No constructor found、Long 声明 getLong
     *  解析空串炸不良类型值（两轮实测，均被 resolver 当 PG 闪断降级=user 消息/run 行全丢）；
     *  String 映射空串安全，返回值无意义 */
    @Select("SELECT pg_advisory_xact_lock(hashtextextended(#{tenantId} || ':' || #{userId} || ':' || #{threadId}, 0))")
    String acquireThreadSendLock(@Param("tenantId") String tenantId, @Param("userId") Long userId,
        @Param("threadId") String threadId);

    /** 终态回写（COMPLETED/FAILED/INTERRUPTED）。批6-#2 加 status='RUNNING' 条件：
     *  失联收割器已把停滞 run 迁 INTERRUPTED 后，迟到的事件流终态不得覆写回去
     *  （历史语义不变——所有真实终态迁移本就是 RUNNING→X） */
    @Update("UPDATE assistant_run SET status=#{status}, end_reason=#{endReason}, update_time=CURRENT_TIMESTAMP"
        + " WHERE run_id=#{runId} AND status='RUNNING'")
    int finish(@Param("runId") String runId, @Param("status") String status, @Param("endReason") String endReason);

    /** 末次事件时间心跳（多实例收割判据）：只续 RUNNING 行，不碰终态 */
    @Update("UPDATE assistant_run SET last_event_at=CURRENT_TIMESTAMP"
        + " WHERE run_id=#{runId} AND status='RUNNING'")
    int touch(@Param("runId") String runId);

    /** E-14（2026-11-06）：同 (租户,用户,thread) 除本 run 外是否还有 RUNNING。
     *  存在性查询，不受「僵尸 RUNNING 之后又跑过两轮终态」影响（原 LIMIT 2 取样会漏检）。
     *  批 9（2026-11-21，7C-1 登记 P2-1 修复）：runId 为空时 {@code run_id<>NULL} 恒为 NULL →
     *  计数恒 0 → 并发门被绕过（批主已在 PG 实测坐实）。改为空 runId 不排除任何行（fail-safe
     *  数全部在途），与 registerRun 空 runId 不落行的既有口径合起来 = 无 runId 也要挡双流。 */
    @Select("SELECT COUNT(1) FROM assistant_run WHERE tenant_id=#{tenantId} AND thread_id=#{threadId}"
        + " AND user_id=#{userId} AND status='RUNNING' AND (#{runId,jdbcType=VARCHAR} IS NULL OR run_id<>#{runId,jdbcType=VARCHAR})")
    int countOtherRunning(@Param("tenantId") String tenantId, @Param("threadId") String threadId,
        @Param("userId") Long userId, @Param("runId") String runId);

    /** 按 thread 查 run（断线恢复列表，最新在前） */
    @Select("SELECT * FROM assistant_run WHERE tenant_id=#{tenantId} AND thread_id=#{threadId} AND user_id=#{userId}"
        + " ORDER BY id DESC LIMIT #{limit}")
    List<AssistantRun> selectByThread(@Param("tenantId") String tenantId,
        @Param("threadId") String threadId, @Param("userId") Long userId, @Param("limit") int limit);

    /**
     * 用户当前全部 RUNNING 的 thread 集合（业务批4 Q4）：会话列表回填 running 标志用。
     * distinct——同 thread 理论至多一个在途轮（后端串行），并发异常时也只取集合语义。
     */
    @Select("SELECT DISTINCT thread_id FROM assistant_run"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND status='RUNNING'")
    List<String> selectRunningThreadIds(@Param("tenantId") String tenantId,
        @Param("userId") Long userId);

    /**
     * 按 thread 批量取每个 thread 最新一条 run（id 雪花递增，取 id DESC），只回 thread_id 与 status 供派生。
     * PG 方言 DISTINCT ON；调用方传参已去重且非空，列表页 pageSize / limit 封顶 100，不会超参数上限。
     */
    @Select("<script>SELECT DISTINCT ON (thread_id) thread_id, status, run_id FROM assistant_run"
        + " WHERE tenant_id=#{tenantId} AND user_id=#{userId} AND thread_id IN"
        + "<foreach item='t' collection='threadIds' open='(' separator=',' close=')'>#{t}</foreach>"
        + " ORDER BY thread_id, id DESC</script>")
    List<AssistantRun> selectLatestByThreads(@Param("tenantId") String tenantId,
                                             @Param("userId") Long userId,
                                             @Param("threadIds") Collection<String> threadIds);

    /** 保留期清理：run>180 天分批物理删（与 conversation 同期，登记项） */
    @Delete("DELETE FROM assistant_run WHERE id IN (SELECT id FROM assistant_run"
        + " WHERE create_time < (CURRENT_TIMESTAMP - INTERVAL '180 days') LIMIT #{batch})")
    int deleteExpired(@Param("batch") int batch);

    /** 清除通道：运行归属记录默认保留并匿名化（user_id=0，thread_id 置空串——该列 NOT NULL；
     *  run_id/状态/时间保留供成本与审计统计；表内无 result_summary/error_message 列） */
    @Update("UPDATE assistant_run SET user_id=0, thread_id='' WHERE tenant_id=#{tenantId} AND user_id=#{userId}")
    int purgeUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /**
     * 悬挂 run 兜底（dspro P1-1）：resolve 已落库但事件流未产出任何终态（打错
     * agentId/框架侧同步异常走 SSE 错误帧路径）→ RUNNING 永挂。超时行先由 job 选候选，
     * 过滤掉 owner 仍活着的 run，再按 runId 条件迁移（RETURNING 防双退）。
     */
    @Select("SELECT * FROM assistant_run WHERE status='RUNNING'"
        + " AND COALESCE(last_event_at, create_time) < (CURRENT_TIMESTAMP - make_interval(mins => #{minutes}))")
    List<AssistantRun> selectStuck(@Param("minutes") int minutes);

    /** 条件迁移悬挂 run（只迁 RUNNING；RETURNING 让迁移成功的行才退回合） */
    @Select("UPDATE assistant_run SET status='INTERRUPTED', end_reason='no-terminal-event',"
        + " update_time=CURRENT_TIMESTAMP WHERE run_id=#{runId} AND tenant_id=#{tenantId} AND status='RUNNING'"
        + " RETURNING tenant_id, user_id, run_id")
    List<AssistantRun> finalizeStuck(@Param("tenantId") String tenantId, @Param("runId") String runId);

    /**
     * 批6-#2 失联收割（刷新/断网拆链的 run）：RunRecorder 实测「事件停滞超阈值」后
     * 按 runId 条件迁移 INTERRUPTED/'client-disconnect'——条件 RUNNING 保证与真实
     * 终态竞态时只有一方赢（同 closeStuck 的 RETURNING 防双退语义）。
     * m3 P1-1 回修补租户谓词：纵深防御（雪花全局唯一本无越权面，风格对齐
     * updateFollowupSuggestions）；tenantId 传 null 时恒不命中，与 run 行不存在同结果无回归。
     */
    @Select("UPDATE assistant_run SET status='INTERRUPTED', end_reason='client-disconnect',"
        + " update_time=CURRENT_TIMESTAMP WHERE run_id=#{runId} AND tenant_id=#{tenantId} AND status='RUNNING'"
        + " RETURNING tenant_id, user_id, run_id")
    List<AssistantRun> finalizeStalled(@Param("tenantId") String tenantId, @Param("runId") String runId);

    /**
     * 业务批10 #2：RUNNING 超时行扫描（收割器零事件二扫用）。建行后从未有 enricher
     * 事件的 run 不在记录器 lastEventAt 表里，停滞收割失明（15min 兜底才收）；
     * 多实例批 3 起按 COALESCE(last_event_at, create_time) 捞候选，避免别的实例
     * 明明在出事件、本实例却因本机 Map 为空把它误收。
     */
    @Select("SELECT * FROM assistant_run WHERE status='RUNNING'"
        + " AND COALESCE(last_event_at, create_time) < (CURRENT_TIMESTAMP - make_interval(secs => #{seconds}))")
    List<AssistantRun> selectRunningOlderThan(@Param("seconds") int seconds);
}
