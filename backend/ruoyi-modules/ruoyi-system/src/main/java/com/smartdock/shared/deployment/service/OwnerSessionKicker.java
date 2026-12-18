package com.smartdock.shared.deployment.service;

import cn.dev33.satoken.stp.StpUtil;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

/**
 * owner 转交的会话失效（Q5-1）：旧 / 新负责人登录态都要踢掉，重新登录后按新的 owner 与角色
 * 重新下发权限，避免旧 token 继续带旧的 superadmin 菜单权限。
 *
 * <p>有事务同步上下文时挂到 afterCommit：事务回滚不能把人踢下线；无事务上下文（直接调用/单测）
 * 立即踢。loginId 格式与登录一致：{@code userType + ":" + userId}（如 {@code sys_user:7}）。</p>
 *
 * @author smartdock
 */
@Component
public class OwnerSessionKicker {

    /**
     * 安排踢掉一批登录 ID。
     *
     * @param loginIds 已拼好的 loginId（userType:userId）
     */
    public void scheduleKickout(List<String> loginIds) {
        if (loginIds == null || loginIds.isEmpty()) {
            return;
        }
        List<String> snapshot = List.copyOf(loginIds);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    kickoutAll(snapshot);
                }
            });
        } else {
            kickoutAll(snapshot);
        }
    }

    private void kickoutAll(List<String> loginIds) {
        for (String loginId : loginIds) {
            StpUtil.kickout(loginId);
        }
    }
}
