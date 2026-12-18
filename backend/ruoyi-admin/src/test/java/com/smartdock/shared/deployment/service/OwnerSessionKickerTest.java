package com.smartdock.shared.deployment.service;

import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;

/**
 * 负责人转交的会话失效（Q5-1）：loginId 是 userType:userId；有事务同步时只在 afterCommit 踢，
 * 事务回滚/未提交不会提前把线上用户踢下线。
 *
 * @author smartdock
 */
@Tag("local")
class OwnerSessionKickerTest {

    private final OwnerSessionKicker kicker = new OwnerSessionKicker();

    @Test
    void 无事务上下文时立即踢_按完整loginId() {
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            kicker.scheduleKickout(List.of("sys_user:7", "app_user:9"));
            stp.verify(() -> StpUtil.kickout("sys_user:7"));
            stp.verify(() -> StpUtil.kickout("app_user:9"));
        }
    }

    @Test
    void 有事务同步时只在afterCommit踢_提交前不踢() {
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            TransactionSynchronizationManager.initSynchronization();
            try {
                kicker.scheduleKickout(List.of("sys_user:7"));
                stp.verify(() -> StpUtil.kickout(anyString()), never());
                List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
                assertEquals(1, syncs.size());
                syncs.forEach(TransactionSynchronization::afterCommit);
                stp.verify(() -> StpUtil.kickout("sys_user:7"));
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }
    }

    @Test
    void 空列表不注册回调也不踢() {
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            kicker.scheduleKickout(List.of());
            kicker.scheduleKickout(null);
            stp.verify(() -> StpUtil.kickout(anyString()), never());
        }
    }
}
