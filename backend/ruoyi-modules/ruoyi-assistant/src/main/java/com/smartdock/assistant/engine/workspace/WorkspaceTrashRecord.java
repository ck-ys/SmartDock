package com.smartdock.assistant.engine.workspace;

import java.time.LocalDateTime;

/**
 * 回收站条目（会话文件整理 Q1，2026-12-17）：与表 {@code assistant_workspace_trash} 一行一一对应，
 * 接口出参里的 {@code trashId} 就是 {@code trashKey}（UUID 字符串）。
 *
 * <p>时间用 GMT+8 墙上时间（{@link LocalDateTime}），与 DB 的 {@code timestamp without time zone}
 * 和写入 / 查询口径一致；30 天保留 = {@code expiresAt = deletedAt + 30 天}。</p>
 *
 * <p>回收站里的东西<b>不计入会话配额</b>（与「配额满腾空间」一致：删进回收站就把会话当前文件占用让出来）；
 * 物理文件落在会话可见目录之外（{@code trash/<租户>/<用户>/<会话>/<trashKey>/<name>}），
 * 不会出现在 {@code /list} 的 files / dirs 里。</p>
 */
public record WorkspaceTrashRecord(
    Long id,
    String tenantId,
    Long userId,
    String threadId,
    String trashKey,
    String originalPath,
    String name,
    boolean isDir,
    long sizeBytes,
    LocalDateTime deletedAt,
    LocalDateTime expiresAt) {

    public WorkspaceTrashRecord withId(Long newId) {
        return new WorkspaceTrashRecord(newId, tenantId, userId, threadId, trashKey, originalPath, name,
            isDir, sizeBytes, deletedAt, expiresAt);
    }
}
