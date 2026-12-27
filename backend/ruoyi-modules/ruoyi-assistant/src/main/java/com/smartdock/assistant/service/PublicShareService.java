package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantConversationShare;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.vo.PublicShareTurnVo;
import com.smartdock.assistant.domain.vo.PublicShareVo;
import com.smartdock.assistant.domain.vo.ShareImportVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantConversationShareMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.support.PublicShareRateLimiter;
import com.smartdock.assistant.support.ShareTitle;
import com.smartdock.assistant.support.ShareTokenGenerator;
import com.smartdock.assistant.support.ShareTurns;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 公开分享读取与导入（Q8-S，2026-12-27 契约 §5）。
 *
 * <p>安全语义：非法 token、不存在、已撤销、已过期、原会话已清理统一 404 同一文案（不可枚举、不区分原因）；
 * 公开响应只含 title/permission/expiresAt/ownerNickname/turns。导入需登录+权限由 controller 校验，
 * 本服务再校验分享 permission=import，并把选中已完成回合复制到导入者新会话。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublicShareService {

    /** 所有失效/不存在情况的统一 404 文案（不泄露具体原因）。 */
    public static final String NOT_FOUND_MESSAGE = "分享链接不存在或已失效";
    private static final int NOT_FOUND = 404;
    private static final int BAD_REQUEST = 400;
    private static final int FORBIDDEN = 403;
    private static final String PERMISSION_IMPORT = "import";
    private static final String ROLE_USER = "user";
    private static final String ROLE_ASSISTANT = "assistant";
    private static final String NICKNAME_FALLBACK = "用户";

    private final AssistantConversationShareMapper shareMapper;
    private final AssistantConversationMapper conversationMapper;
    private final AssistantMessageMapper messageMapper;
    private final RunLedgerService runLedgerService;
    private final MessageWriteService messageWriteService;
    private final PublicShareRateLimiter rateLimiter;
    private final PublicShareAccessRecorder accessRecorder;

    /** 公开匿名读取分享内容；先限流，再按统一 404 口径校验可访问性。 */
    public PublicShareVo getPublic(String token, String clientIp) {
        rateLimiter.checkGet(clientIp);
        LoadedShare loaded = loadAccessibleShare(token);
        AssistantConversationShare share = loaded.share();
        AssistantConversation conversation = loaded.conversation();
        List<AssistantMessage> messages = messageMapper.selectActiveByConversation(
            share.getTenantId(), conversation.getId(), share.getOwnerUserId());
        List<ShareTurns.TurnMessage> turns =
            ShareTurns.select(messages, ShareTurns.parseIndexes(share.getTurnIndexes()));
        String ownerNickname = normalizeNickname(shareMapper.selectNickname(
            share.getTenantId(), share.getOwnerUserId()));
        PublicShareVo vo = new PublicShareVo();
        vo.setTitle(share.getTitle());
        vo.setPermission(share.getPermission());
        vo.setExpiresAt(share.getExpiresAt());
        vo.setOwnerNickname(ownerNickname);
        vo.setTurns(toTurnVos(turns));
        recordAccessQuietly(share);
        return vo;
    }

    /** 导入分享：可导入权限校验 + 复制选中已完成回合到导入者新会话（事务）。 */
    @Transactional(rollbackFor = Exception.class)
    public ShareImportVo importShare(String token, String tenantId, Long userId, String clientIp) {
        rateLimiter.checkImport(clientIp);
        LoadedShare loaded = loadAccessibleShare(token);
        AssistantConversationShare share = loaded.share();
        if (!PERMISSION_IMPORT.equals(share.getPermission())) {
            throw new ServiceException("该分享链接仅允许查看，不能导入", FORBIDDEN);
        }
        AssistantConversation conversation = loaded.conversation();
        List<AssistantMessage> messages = messageMapper.selectActiveByConversation(
            share.getTenantId(), conversation.getId(), share.getOwnerUserId());
        List<ShareTurns.TurnMessage> turns =
            ShareTurns.select(messages, ShareTurns.parseIndexes(share.getTurnIndexes()));
        if (turns.isEmpty()) {
            throw new ServiceException("分享内容为空，无法导入", BAD_REQUEST);
        }
        String title = ShareTitle.forImport(share.getTitle());
        String threadId = "share-" + IdWorker.getId();
        Long conversationId = runLedgerService.ensureConversation(tenantId, userId, threadId, title);
        for (ShareTurns.TurnMessage turn : turns) {
            if (ROLE_USER.equals(turn.role())) {
                messageWriteService.appendUserMessage(tenantId, conversationId, userId, turn.content());
            } else if (ROLE_ASSISTANT.equals(turn.role())) {
                messageWriteService.appendAssistantMessage(tenantId, conversationId, userId,
                    turn.content(), null, null);
            }
        }
        // D-01：访问计数移出导入事务——afterCommit 里经 REQUIRES_NEW 独立事务写，失败不污染已提交的导入
        recordAccessAfterCommit(share);
        ShareImportVo vo = new ShareImportVo();
        vo.setConversationId(conversationId);
        vo.setThreadId(threadId);
        return vo;
    }

    /**
     * 统一读取校验：token 格式、存在、未撤销、未过期、原会话仍属于分享者且未删除。
     * 任一不满足都抛同一个 404，不泄漏差异。
     */
    private LoadedShare loadAccessibleShare(String token) {
        if (!ShareTokenGenerator.isValidFormat(token)) {
            throw notFound();
        }
        AssistantConversationShare share = shareMapper.selectByToken(token);
        if (share == null || share.getRevokedAt() != null || isExpired(share.getExpiresAt())) {
            throw notFound();
        }
        AssistantConversation conversation = conversationMapper.selectOwned(
            share.getTenantId(), share.getConversationId(), share.getOwnerUserId());
        if (conversation == null) {
            throw notFound();
        }
        return new LoadedShare(share, conversation);
    }

    private static ServiceException notFound() {
        return new ServiceException(NOT_FOUND_MESSAGE, NOT_FOUND);
    }

    private static boolean isExpired(Date expiresAt) {
        return expiresAt != null && expiresAt.getTime() <= System.currentTimeMillis();
    }

    private static String normalizeNickname(String nickname) {
        if (nickname == null || nickname.isBlank()) {
            return NICKNAME_FALLBACK;
        }
        return nickname.trim();
    }

    private static List<PublicShareTurnVo> toTurnVos(List<ShareTurns.TurnMessage> turns) {
        List<PublicShareTurnVo> out = new ArrayList<>(turns.size());
        for (ShareTurns.TurnMessage turn : turns) {
            PublicShareTurnVo vo = new PublicShareTurnVo();
            vo.setIndex(turn.index());
            vo.setRole(turn.role());
            vo.setContent(turn.content());
            vo.setCreateTime(turn.createTime());
            out.add(vo);
        }
        return out;
    }

    /** 访问计数是辅助统计，异常不影响公开读取/导入；日志不输出 token。 */
    private void recordAccessQuietly(AssistantConversationShare share) {
        try {
            accessRecorder.recordAccess(share.getId(), share.getTenantId());
        } catch (Exception e) {
            log.warn("[PublicShare] 访问计数失败 id={}: {}", share.getId(), e.getClass().getSimpleName());
        }
    }

    /**
     * 导入事务内调用：有事务同步时延后到提交成功后的 afterCommit 执行（独立 REQUIRES_NEW 事务，
     * 避免计数语句异常把导入事务打成 aborted 后静默回滚）；无同步（单测/非事务调用）时直接执行。
     */
    private void recordAccessAfterCommit(AssistantConversationShare share) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    recordAccessQuietly(share);
                }
            });
        } else {
            recordAccessQuietly(share);
        }
    }

    private record LoadedShare(AssistantConversationShare share, AssistantConversation conversation) {
    }
}
