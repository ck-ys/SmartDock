package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantScriptJob;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 后台脚本任务登记表（Q6-1，2026-12-10）。跨租户巡检 / 重启收尾要扫全表，接口级关掉租户插件，
 * 查询条件显式带 thread_id（会话号由本会话 agent 自带，别人的任务号查不到）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantScriptJobMapper extends BaseMapper<AssistantScriptJob> {

    /** 登记：同一任务号只落一次（内存登记簿重复 create 时不让库行翻倍） */
    @Insert("INSERT INTO assistant_script_job (id, tenant_id, user_id, thread_id, job_id, command,"
        + " timeout_seconds, status, started_at, last_output_at, output_observed, output_file_written,"
        + " create_time, update_time) VALUES (#{j.id}, #{j.tenantId}, #{j.userId}, #{j.threadId}, #{j.jobId},"
        + " #{j.command}, #{j.timeoutSeconds}, 'running', #{j.startedAt}, #{j.lastOutputAt},"
        + " FALSE, FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP) ON CONFLICT (job_id) DO NOTHING")
    int insertOne(@Param("j") AssistantScriptJob job);

    /** 结束收口：只更新还写着 running 的那一行，重复收尾不覆盖第一份结果 */
    @Update("UPDATE assistant_script_job SET status='finished', result_json=#{resultJson},"
        + " stdout_tail=#{stdoutTail}, stderr_tail=#{stderrTail}, output_observed=#{outputObserved},"
        + " output_file_written=#{outputFileWritten}, finished_at=#{finishedAt},"
        + " last_output_at=#{finishedAt}, update_time=CURRENT_TIMESTAMP"
        + " WHERE job_id=#{jobId} AND status='running'")
    int finish(@Param("jobId") String jobId, @Param("resultJson") String resultJson,
               @Param("stdoutTail") String stdoutTail, @Param("stderrTail") String stderrTail,
               @Param("outputObserved") boolean outputObserved,
               @Param("outputFileWritten") boolean outputFileWritten,
               @Param("finishedAt") LocalDateTime finishedAt);

    /** 按任务号 + 会话读回（只认本会话，别人的任务号查不到） */
    @Select("SELECT * FROM assistant_script_job WHERE job_id=#{jobId} AND thread_id=#{threadId}")
    AssistantScriptJob selectByJobAndThread(@Param("jobId") String jobId, @Param("threadId") String threadId);

    /** 启动收尾：进程重启后所有 running 行都不再有人推进——统一落成「中断」，不让用户白等 */
    @Update("UPDATE assistant_script_job SET status='finished', result_json=#{resultJson},"
        + " finished_at=COALESCE(finished_at, CURRENT_TIMESTAMP),"
        + " last_output_at=COALESCE(finished_at, CURRENT_TIMESTAMP), update_time=CURRENT_TIMESTAMP"
        + " WHERE status='running'")
    int failAllRunning(@Param("resultJson") String resultJson);

    /** 保留期清理：结束超过 N 天的行物理删（结果 JSON 一般只有几 KB，留一周够回头查） */
    @Delete("DELETE FROM assistant_script_job WHERE status='finished' AND finished_at < #{cutoff}")
    int deleteFinishedBefore(@Param("cutoff") LocalDateTime cutoff);
}
