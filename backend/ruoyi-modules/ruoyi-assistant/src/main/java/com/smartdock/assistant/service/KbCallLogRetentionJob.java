package com.smartdock.assistant.service;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.assistant.mapper.KbCallLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 知识库检索日志保留期清理 job（Q4-1）：保留 90 天，分批 1 万行、封顶 100 轮，
 * 跨租户删除过期行（保留策略对租户一视同仁）。
 *
 * <p>cron 03:50 避开 03:40（AssistantRetentionJob / WorkspaceRetentionJob）与
 * 03:55（McpCallLogRetentionJob）。@Lock4j 显式固定锁名，多实例只跑一次；
 * 异常只记 error 不抛出，避免打断调度线程；按 cutoff 删除天然幂等。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KbCallLogRetentionJob {

    static final int RETENTION_DAYS = 90;
    static final int BATCH_SIZE = 10000;
    static final int MAX_ROUNDS = 100;

    private final KbCallLogMapper callLogMapper;

    @Lock4j(name = "assistant-kb-call-log-sweep", keys = {"'assistant-kb-call-log-sweep'"})
    @Scheduled(cron = "0 50 3 * * ?")
    public void sweepExpiredCallLogs() {
        cleanup(LocalDateTime.now());
    }

    /**
     * 删除 create_time 早于 now - 90 天的检索日志；分批每批 1 万行，最多 100 轮；
     * 异常 catch 记 error 不抛出。返回本轮实际删除行数（供单测断言）。
     *
     * @param now 当前时间（单测可注入，避免依赖系统时钟）
     */
    public int cleanup(LocalDateTime now) {
        int total = 0;
        try {
            LocalDateTime cutoff = now.minusDays(RETENTION_DAYS);
            for (int round = 0; round < MAX_ROUNDS; round++) {
                int deleted = callLogMapper.deleteBefore(cutoff, BATCH_SIZE);
                total += deleted;
                if (deleted < BATCH_SIZE) {
                    break;
                }
            }
            if (total > 0) {
                log.info("[KbCallLogRetentionJob] 检索日志保留期清理：删除 {} 行（>{} 天）", total,
                    RETENTION_DAYS);
            }
        } catch (Exception e) {
            log.error("[KbCallLogRetentionJob] 检索日志保留期清理失败（明日重试）：{}", e.getMessage(), e);
        }
        return total;
    }
}
