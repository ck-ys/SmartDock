package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.smartdock.assistant.domain.bo.ShareCreateBo;
import com.smartdock.assistant.domain.model.AssistantConversation;
import com.smartdock.assistant.domain.model.AssistantConversationShare;
import com.smartdock.assistant.domain.model.AssistantMessage;
import com.smartdock.assistant.domain.vo.AssistantConversationShareVo;
import com.smartdock.assistant.domain.vo.ShareCreateVo;
import com.smartdock.assistant.domain.vo.ShareTurnOptionVo;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantConversationShareMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.support.ShareTitle;
import com.smartdock.assistant.support.ShareTokenGenerator;
import com.smartdock.assistant.support.ShareTurns;
import com.smartdock.assistant.support.ShareUrlBuilder;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 会话分享管理（Q8-S，2026-12-27 契约 §5）：创建（仅本人会话、token 32 位随机、有效期只允许 1/7/30/90/null）、
 * 我的分享分页/计数、撤销/恢复/删除（异主一律 404，恢复拒绝已过期）。
 */
@Service
@RequiredArgsConstructor
public class ConversationShareService {

    private static final String PERMISSION_VIEW = "view";
    private static final String PERMISSION_IMPORT = "import";
    private static final Set<Integer> ALLOWED_EXPIRES_DAYS = Set.of(1, 7, 30, 90);
    private static final long MILLIS_PER_DAY = 24L * 60 * 60 * 1000;
    private static final int BAD_REQUEST = 400;
    private static final int NOT_FOUND = 404;
    private static final int INTERNAL_ERROR = 500;

    private final AssistantConversationMapper conversationMapper;
    private final AssistantConversationShareMapper shareMapper;
    private final AssistantMessageMapper messageMapper;

    /** 创建分享：参数校验全部先于查库；异主/不存在 404；返回分享记录与公开链接。 */
    public ShareCreateVo createShare(String tenantId, Long userId, ShareCreateBo bo, String frontendBase) {
        if (bo == null) {
            throw new ServiceException("请求参数不能为空", BAD_REQUEST);
        }
        if (bo.getConversationId() == null) {
            throw new ServiceException("会话 ID 不能为空", BAD_REQUEST);
        }
        if (!Boolean.TRUE.equals(bo.getConfirmedNoSensitive())) {
            throw new ServiceException("请先确认分享内容不含敏感信息", BAD_REQUEST);
        }
        String permission = normalizePermission(bo.getPermission());
        validateExpiresInDays(bo.getExpiresInDays());
        List<Integer> normalizedTurns = ShareTurns.normalizeIndexes(bo.getTurnIndexes());
        // 显式标题超长先于查库拒绝；真正组装时再按会话标题回落
        ShareTitle.resolve(bo.getTitle(), null);

        AssistantConversation conversation =
            conversationMapper.selectOwned(tenantId, bo.getConversationId(), userId);
        if (conversation == null) {
            throw new ServiceException("会话不存在或无权访问", NOT_FOUND);
        }
        String title = ShareTitle.resolve(bo.getTitle(), conversation.getTitle());
        long now = System.currentTimeMillis();
        AssistantConversationShare row = new AssistantConversationShare();
        row.setId(IdWorker.getId());
        row.setTenantId(tenantId);
        row.setOwnerUserId(userId);
        row.setConversationId(conversation.getId());
        row.setTitle(title);
        row.setToken(ShareTokenGenerator.generate());
        row.setPermission(permission);
        row.setTurnIndexes(ShareTurns.encodeIndexes(normalizedTurns));
        row.setExpiresAt(bo.getExpiresInDays() == null
            ? null : new Date(now + bo.getExpiresInDays() * MILLIS_PER_DAY));
        row.setRevokedAt(null);
        row.setAccessCount(0);
        row.setCreateTime(new Date(now));
        int inserted = shareMapper.insertShare(row);
        if (inserted != 1) {
            throw new ServiceException("分享创建失败，请稍后重试", INTERNAL_ERROR);
        }
        ShareCreateVo vo = new ShareCreateVo();
        vo.setId(row.getId());
        vo.setToken(row.getToken());
        vo.setUrl(ShareUrlBuilder.publicUrl(frontendBase, row.getToken()));
        return vo;
    }

    /**
     * 分享可选回合列表（契约 P1）：回合序号与完成判定完全由服务端 {@link ShareTurns} 给出，
     * 前端勾选面板直接回传这些序号；异主/不存在 404，缺会话 ID 400。
     */
    public List<ShareTurnOptionVo> listShareTurns(String tenantId, Long userId, Long conversationId) {
        if (conversationId == null) {
            throw new ServiceException("会话 ID 不能为空", BAD_REQUEST);
        }
        AssistantConversation conversation = conversationMapper.selectOwned(tenantId, conversationId, userId);
        if (conversation == null) {
            throw new ServiceException("会话不存在或无权访问", NOT_FOUND);
        }
        List<AssistantMessage> messages = messageMapper.selectActiveByConversation(tenantId, conversationId, userId);
        List<ShareTurns.TurnOption> options = ShareTurns.summarize(messages);
        List<ShareTurnOptionVo> out = new ArrayList<>(options.size());
        for (ShareTurns.TurnOption option : options) {
            ShareTurnOptionVo vo = new ShareTurnOptionVo();
            vo.setIndex(option.index());
            vo.setMessageId(option.messageId());
            vo.setPrompt(option.prompt());
            vo.setSummary(option.summary());
            vo.setCompleted(option.completed());
            out.add(vo);
        }
        return out;
    }

    /** 我的分享分页列表。 */
    public List<AssistantConversationShareVo> listMine(String tenantId, Long userId, String keyword,
                                                        int limit, int offset) {
        List<AssistantConversationShare> rows =
            shareMapper.selectMine(tenantId, userId, trimKeyword(keyword), limit, offset);
        List<AssistantConversationShareVo> out = new ArrayList<>();
        if (rows == null) {
            return out;
        }
        long now = System.currentTimeMillis();
        for (AssistantConversationShare row : rows) {
            if (row == null) {
                continue;
            }
            out.add(toVo(row, now));
        }
        return out;
    }

    /** 我的分享总数。 */
    public long countMine(String tenantId, Long userId, String keyword) {
        return shareMapper.countMine(tenantId, userId, trimKeyword(keyword));
    }

    /** 撤销分享：异主/不存在 404；已撤销幂等不重复写。 */
    public void revoke(String tenantId, Long userId, Long id) {
        AssistantConversationShare row = shareMapper.selectOwned(tenantId, id, userId);
        if (row == null) {
            throw new ServiceException("分享记录不存在或无权访问", NOT_FOUND);
        }
        if (row.getRevokedAt() == null) {
            shareMapper.revoke(tenantId, id, userId);
        }
    }

    /** 恢复分享：异主/不存在 404；已过期 400；未撤销幂等不写。 */
    public void restore(String tenantId, Long userId, Long id) {
        AssistantConversationShare row = shareMapper.selectOwned(tenantId, id, userId);
        if (row == null) {
            throw new ServiceException("分享记录不存在或无权访问", NOT_FOUND);
        }
        if (isExpired(row.getExpiresAt(), System.currentTimeMillis())) {
            throw new ServiceException("分享已过期，无法恢复", BAD_REQUEST);
        }
        if (row.getRevokedAt() != null) {
            shareMapper.restore(tenantId, id, userId);
        }
    }

    /** 删除分享：异主/不存在 404；本人物理删除。 */
    public void delete(String tenantId, Long userId, Long id) {
        if (id == null || shareMapper.deleteOwned(tenantId, id, userId) == 0) {
            throw new ServiceException("分享记录不存在或无权访问", NOT_FOUND);
        }
    }

    private static String normalizePermission(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!PERMISSION_VIEW.equals(value) && !PERMISSION_IMPORT.equals(value)) {
            throw new ServiceException("分享权限只支持 view 或 import", BAD_REQUEST);
        }
        return value;
    }

    private static void validateExpiresInDays(Integer days) {
        if (days != null && !ALLOWED_EXPIRES_DAYS.contains(days)) {
            throw new ServiceException("有效期只支持 1/7/30/90 天或不设置", BAD_REQUEST);
        }
    }

    private static String trimKeyword(String keyword) {
        if (keyword == null) {
            return null;
        }
        String trimmed = keyword.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean isExpired(Date expiresAt, long now) {
        return expiresAt != null && expiresAt.getTime() <= now;
    }

    private static AssistantConversationShareVo toVo(AssistantConversationShare row, long now) {
        AssistantConversationShareVo vo = new AssistantConversationShareVo();
        vo.setId(row.getId());
        vo.setConversationId(row.getConversationId());
        vo.setTitle(row.getTitle());
        vo.setToken(row.getToken());
        vo.setPermission(row.getPermission());
        vo.setTurnIndexes(ShareTurns.parseIndexes(row.getTurnIndexes()));
        vo.setExpiresAt(row.getExpiresAt());
        vo.setRevokedAt(row.getRevokedAt());
        vo.setLastAccessTime(row.getLastAccessTime());
        vo.setAccessCount(row.getAccessCount() == null ? 0 : row.getAccessCount());
        vo.setCreateTime(row.getCreateTime());
        vo.setRevoked(row.getRevokedAt() != null);
        vo.setExpired(isExpired(row.getExpiresAt(), now));
        return vo;
    }
}
