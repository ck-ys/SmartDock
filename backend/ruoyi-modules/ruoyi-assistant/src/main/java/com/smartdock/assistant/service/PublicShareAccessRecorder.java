package com.smartdock.assistant.service;

import com.smartdock.assistant.mapper.AssistantConversationShareMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 分享访问计数独立事务写入口（Q8-S 回修 D-01，2026-12-27）：导入路径在 afterCommit 回调里调用，
 * 此时外层事务连接仍绑定，必须显式开 REQUIRES_NEW 新事务；计数语句失败只回滚本事务，
 * 不会把外层导入事务打成 PostgreSQL aborted 后静默回滚。
 */
@Service
@RequiredArgsConstructor
public class PublicShareAccessRecorder {

    private final AssistantConversationShareMapper shareMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void recordAccess(Long id, String tenantId) {
        shareMapper.recordAccess(id, tenantId);
    }
}
