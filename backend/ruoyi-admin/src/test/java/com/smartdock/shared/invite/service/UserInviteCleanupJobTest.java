package com.smartdock.shared.invite.service;

import com.baomidou.lock.annotation.Lock4j;
import com.smartdock.shared.invite.config.InviteSchedulingConfig;
import com.smartdock.shared.invite.mapper.SysUserInviteMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 邀请清理任务（Q5-1）：分批删、限轮、失败吞掉幂等；并钉住 @Scheduled + @Lock4j + @EnableScheduling，
 * 否则任务静默不跑。
 *
 * @author smartdock
 */
@Tag("local")
class UserInviteCleanupJobTest {

    private final SysUserInviteMapper mapper = mock(SysUserInviteMapper.class);
    private final UserInviteCleanupJob job = new UserInviteCleanupJob(mapper);

    @Test
    void 不足一批时跑一轮即停() {
        when(mapper.deleteExpiredBatch(UserInviteCleanupJob.BATCH_SIZE)).thenReturn(3);
        job.cleanup();
        verify(mapper, times(1)).deleteExpiredBatch(UserInviteCleanupJob.BATCH_SIZE);
    }

    @Test
    void 满批继续_直到不足一批() {
        when(mapper.deleteExpiredBatch(anyInt())).thenReturn(UserInviteCleanupJob.BATCH_SIZE, 2);
        job.cleanup();
        verify(mapper, times(2)).deleteExpiredBatch(UserInviteCleanupJob.BATCH_SIZE);
    }

    @Test
    void 最多一百轮_防止异常数据死循环() {
        when(mapper.deleteExpiredBatch(anyInt())).thenReturn(UserInviteCleanupJob.BATCH_SIZE);
        job.cleanup();
        verify(mapper, times(UserInviteCleanupJob.MAX_ROUNDS)).deleteExpiredBatch(UserInviteCleanupJob.BATCH_SIZE);
    }

    @Test
    void 删除失败不抛出_下轮幂等重试() {
        when(mapper.deleteExpiredBatch(anyInt())).thenThrow(new RuntimeException("db down")).thenReturn(1);
        assertDoesNotThrow(job::cleanup);
        job.cleanup();
        verify(mapper, times(2)).deleteExpiredBatch(UserInviteCleanupJob.BATCH_SIZE);
    }

    @Test
    void 调度注解与模块级调度开关都在() throws Exception {
        Method cleanup = UserInviteCleanupJob.class.getMethod("cleanup");
        Scheduled scheduled = cleanup.getAnnotation(Scheduled.class);
        assertNotNull(scheduled, "清理任务必须挂 @Scheduled");
        assertTrue(scheduled.cron().contains("35 3"), "按约定每日 03:35 执行: " + scheduled.cron());
        Lock4j lock4j = cleanup.getAnnotation(Lock4j.class);
        assertNotNull(lock4j, "多实例必须用 @Lock4j 互斥");
        assertTrue(lock4j.keys().length > 0 && !lock4j.keys()[0].isBlank());
        assertNotNull(InviteSchedulingConfig.class.getAnnotation(EnableScheduling.class),
            "ruoyi-system 没有调度开关时 @Scheduled 会静默不跑");
    }
}
