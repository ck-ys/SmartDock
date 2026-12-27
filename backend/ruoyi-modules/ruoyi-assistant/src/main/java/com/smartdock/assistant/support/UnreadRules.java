package com.smartdock.assistant.support;

import java.util.Date;

/**
 * Q10 未读判定纯函数（2026-12-27 契约 §5）：只有「最后消息晚于已读时间」且「最后一轮是后台自动跑完」
 * 才算未读；从未标记已读（last_read_at 为空）不算未读，与前端本地口径一致。
 */
public final class UnreadRules {

    private static final String AUTOMATION_RUN_PREFIX = "auto-";

    private UnreadRules() {
    }

    /**
     * 是否后台自动轮次：优先看最新 runId（自动化 runId 以 {@code auto-} 开头）；
     * 无 run 记录（空/空白）时按 threadId 前缀 {@code auto-} 兜底识别。
     */
    public static boolean isBackgroundTurn(String latestRunId, String threadId) {
        if (latestRunId != null && !latestRunId.isBlank()) {
            return latestRunId.trim().startsWith(AUTOMATION_RUN_PREFIX);
        }
        return threadId != null && threadId.trim().startsWith(AUTOMATION_RUN_PREFIX);
    }

    /**
     * 是否未读：最后消息时间晚于已读时间，且最新一轮是后台自动跑完（用户自己触发的轮次不算未读）。
     * 任一时间为空（含从未已读）或 threadId 为空均返回 false。
     */
    public static boolean isUnread(Date lastMessageTime, Date lastReadAt, String latestRunId, String threadId) {
        if (lastMessageTime == null || lastReadAt == null || threadId == null || threadId.isBlank()) {
            return false;
        }
        if (!lastMessageTime.after(lastReadAt)) {
            return false;
        }
        return isBackgroundTurn(latestRunId, threadId);
    }
}
