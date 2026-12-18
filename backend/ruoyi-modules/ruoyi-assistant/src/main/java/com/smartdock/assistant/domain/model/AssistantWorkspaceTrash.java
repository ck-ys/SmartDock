package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 会话文件回收站元数据（三张板并行 Q1，2026-12-17）：软删除台账，文件本体在
 * {@code trash/<租户>/<用户>/<会话>/<trashKey>/<name>}（会话可见目录之外）。
 *
 * <p>一行对应一次「删除」（文件或整棵目录）；{@code trashKey} 是接口的 {@code trashId}（UUID，全局唯一）。
 * {@code expiresAt = deletedAt + 30 天}，过期后由 {@code WorkspaceJanitor} 清物理文件 + 本表行，
 * 过期项不可恢复。回收站里的东西<b>不计入会话配额</b>。</p>
 */
@Data
@TableName("assistant_workspace_trash")
public class AssistantWorkspaceTrash implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 归属用户 */
    private Long userId;

    /** 所属会话 threadId */
    private String threadId;

    /** 回收站条目键（UUID，接口 trashId） */
    private String trashKey;

    /** 删除前相对会话根目录的原始路径（正斜杠） */
    private String originalPath;

    /** 文件名 / 目录名（单段） */
    private String name;

    /** 是否目录：true=整棵目录进回收站 */
    private Boolean isDir;

    /** 文件 / 目录树字节数（展示用；不计入会话配额） */
    private Long sizeBytes;

    /** 删除时间（GMT+8 墙上时间） */
    private LocalDateTime deletedAt;

    /** 过期时间（= deletedAt + 30 天，GMT+8 墙上时间） */
    private LocalDateTime expiresAt;
}
