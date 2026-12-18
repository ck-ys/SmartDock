package com.smartdock.shared.invite.service;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.shared.invite.mapper.SysUserInviteMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 邀请记录清理任务（Q5-1）：每日 03:35 物理删除超过保留期的终态 / 过期记录。
 *
 * <p>保留策略：已使用 / 已撤销的在终态时间 30 天后删；过期未使用的在过期 7 天后删。
 * 有效期内与近期记录一律保留。删除按批（5000 行）限轮（最多 100 轮），@Lock4j 跨实例互斥；
 * 删除语句幂等，失败只记日志不抛出，下一轮继续。</p>
 *
 * @author smartdock
 */
@Slf4j
@RequiredArgsConstructor
@Component
public class UserInviteCleanupJob {

    /** 单批删除行数 */
    public static final int BATCH_SIZE = 5000;

    /** 单轮最多批数，防止异常数据无限循环 */
    public static final int MAX_ROUNDS = 100;

    private final SysUserInviteMapper inviteMapper;

    @Lock4j(keys = {"'user-invite-cleanup'"})
    @Scheduled(cron = "0 35 3 * * ?")
    public void cleanup() {
        try {
            int total = 0;
            int rounds = 0;
            int rows;
            do {
                rows = inviteMapper.deleteExpiredBatch(BATCH_SIZE);
                total += rows;
                rounds++;
            } while (rows >= BATCH_SIZE && rounds < MAX_ROUNDS);
            if (total > 0) {
                log.info("[UserInvite] cleanup removed {} expired/terminal invites", total);
            }
        } catch (Exception e) {
            // 失败不向调度器抛，避免影响后续调度；删除本身幂等，下一轮会继续
            log.warn("[UserInvite] cleanup failed (will retry next round): {}", e.getMessage());
        }
    }
}
