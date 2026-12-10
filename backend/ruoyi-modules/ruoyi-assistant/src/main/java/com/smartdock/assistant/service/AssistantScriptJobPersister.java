package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantScriptJob;
import com.smartdock.assistant.engine.runtime.ScriptJobRegistry;
import com.smartdock.assistant.mapper.AssistantScriptJobMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * 后台脚本任务登记落库（沙箱欠账清点板 Q6-1，2026-12-10）。
 *
 * <p>内存登记簿仍是运行中的真相：实时末尾输出、最后一次输出时间、等待者都在内存里。
 * 这里只做三件事：</p>
 * <ol>
 *   <li><b>登记时插一行</b>（running）：后端重启后按任务号至少能查到「有过这一趟」；</li>
 *   <li><b>结束时更新结果</b>（finished）：重启后 job_output 还能给出完整结果；</li>
 *   <li><b>启动收尾</b>：进程重启后，所有还写着 running 的行都不可能再有人推进——统一落成
 *       「中断」，用户按旧任务号查会得到一句实话，而不是「没有这个任务」。</li>
 * </ol>
 *
 * <p>保留期 7 天：结束的任务保留一周（结果 JSON 通常几 KB），每小时清一次；
 * 运行中的行不在这里删（由启动收尾负责）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantScriptJobPersister implements ScriptJobRegistry.Persister {

    /** 结束的任务留多久（用户回头查的上限；运行中的行不按时间删） */
    static final int RETAIN_DAYS = 7;

    /** 进程重启后的统一回话（job_output 会把这份 JSON 摊平给模型） */
    static final String INTERRUPTED_JSON =
        "{\"ok\":false,\"errorType\":\"INTERRUPTED\",\"status\":\"finished\","
            + "\"message\":\"后端重启过，这一趟脚本没有留下结果（可能已经中断）。"
            + "如果还要这份结果，请重新提交同一条命令。\"}";

    /** 脚本原文落库前截断（列宽 2000；用户认得出是哪一趟就够了） */
    static final int COMMAND_MAX = 2000;

    private final AssistantScriptJobMapper mapper;

    @PostConstruct
    void install() {
        ScriptJobRegistry.installPersister(this);
        try {
            int n = mapper.failAllRunning(INTERRUPTED_JSON);
            if (n > 0) {
                log.warn("[ScriptJob] 启动收尾：{} 个上次运行中的任务已标记为中断", n);
            }
        } catch (Exception e) {
            // 表还没建 / 库暂时连不上：不拦启动；登记功能等下一次写入再试
            log.warn("[ScriptJob] 启动收尾失败（不影响启动）: {}", e.toString());
        }
    }

    @Override
    public void created(ScriptJobRegistry.Job job) {
        AssistantScriptJob row = new AssistantScriptJob();
        row.setId(IdWorker.getId());
        row.setTenantId(job.tenantId());
        row.setUserId(job.userId());
        row.setThreadId(job.threadId());
        row.setJobId(job.jobId());
        String command = job.command();
        row.setCommand(command == null || command.length() <= COMMAND_MAX ? command
            : command.substring(0, COMMAND_MAX) + "…");
        row.setTimeoutSeconds(job.timeoutSeconds());
        row.setStatus(ScriptJobRegistry.STATUS_RUNNING);
        row.setStartedAt(at(job.startedAt()));
        row.setLastOutputAt(at(job.lastOutputAt()));
        mapper.insertOne(row);
    }

    @Override
    public void finished(ScriptJobRegistry.Job job) {
        mapper.finish(job.jobId(), job.resultJson(), job.stdoutTail(), job.stderrTail(),
            job.outputObserved(), job.outputFileWritten(), at(job.finishedAt()));
    }

    @Override
    public ScriptJobRegistry.Job load(String jobId, String threadId) {
        AssistantScriptJob row = mapper.selectByJobAndThread(jobId, threadId);
        if (row == null) {
            return null;
        }
        boolean interrupted = ScriptJobRegistry.STATUS_RUNNING.equals(row.getStatus());
        String result = interrupted || row.getResultJson() == null || row.getResultJson().isBlank()
            ? INTERRUPTED_JSON : row.getResultJson();
        return ScriptJobRegistry.Job.restored(row.getTenantId(), row.getUserId(), row.getJobId(),
            row.getThreadId(), row.getCommand(), row.getTimeoutSeconds() == null ? 0 : row.getTimeoutSeconds(),
            millis(row.getStartedAt()), millis(row.getLastOutputAt()), millis(row.getFinishedAt()),
            row.getStdoutTail(), row.getStderrTail(), result,
            Boolean.TRUE.equals(row.getOutputObserved()),
            Boolean.TRUE.equals(row.getOutputFileWritten()));
    }

    /** 保留期清理：结束超过 7 天的行删掉；每小时一次，删不动只记日志 */
    @Scheduled(fixedDelay = 3_600_000L)
    public void pruneFinished() {
        try {
            int n = mapper.deleteFinishedBefore(LocalDateTime.now().minusDays(RETAIN_DAYS));
            if (n > 0) {
                log.info("[ScriptJob] 清理过期任务结果 {} 条（保留 {} 天）", n, RETAIN_DAYS);
            }
        } catch (Exception e) {
            log.warn("[ScriptJob] 清理过期任务结果失败: {}", e.toString());
        }
    }

    private static LocalDateTime at(long epochMillis) {
        return epochMillis <= 0 ? null
            : LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault());
    }

    private static long millis(LocalDateTime time) {
        return time == null ? 0L : time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }
}
