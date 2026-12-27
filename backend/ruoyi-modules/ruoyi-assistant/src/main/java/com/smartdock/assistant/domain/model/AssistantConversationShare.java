package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 会话分享记录（Q8-S，2026-12-27）。一条记录 = 一个公开只读/可导入链接。
 *
 * <p>不含软删列：撤销写 {@code revoked_at}，真正删除走物理删（{@code DELETE /share/{id}}）。
 * {@code token} 32 位随机串、全局唯一索引；公开访问只按 token 查，看到不到租户/用户归属。
 * {@code turn_indexes} 为 JSON 数组文本，null/空 = 全部已完成回合。</p>
 */
@Data
@TableName("assistant_conversation_share")
public class AssistantConversationShare implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 分享记录 id（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 分享创建者（会话归属用户） */
    private Long ownerUserId;

    /** 被分享的会话 id */
    private Long conversationId;

    /** 分享标题（快照；导入后的新会话标题 = 原标题 +「（来自分享）」） */
    private String title;

    /** 32 位随机 token（唯一索引） */
    private String token;

    /** 访问权限：view=仅查看，import=可导入继续 */
    private String permission;

    /** 选中的回合编号 JSON 数组文本；null/空 = 全部已完成回合 */
    private String turnIndexes;

    /** 过期时间；null = 永久有效 */
    private Date expiresAt;

    /** 撤销时间；非空 = 已撤销失效 */
    private Date revokedAt;

    /** 最近一次访问时间 */
    private Date lastAccessTime;

    /** 累计访问/导入次数 */
    private Integer accessCount;

    /** 创建时间 */
    private Date createTime;
}
