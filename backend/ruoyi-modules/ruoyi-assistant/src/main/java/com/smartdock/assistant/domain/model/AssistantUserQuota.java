package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * AI 助手用户额度覆盖（业务批3-③ #16，2026-10-12）。
 *
 * <p>单人维度的回合/联网次数上限覆盖 + 禁用开关；无行=该用户跟随租户默认
 * （assistant_config 的 daily_round_limit_per_user / 批④的 websearch_limit_per_user）。
 * (tenant_id, user_id) 唯一——一名用户至多一行事实行，重复操作=更新。</p>
 */
@Data
@TableName("assistant_user_quota")
public class AssistantUserQuota implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 用户 ID */
    private Long userId;

    /** 单人每日回合上限覆盖：null=跟随租户默认 */
    private Integer roundLimitOverride;

    /** 单人每日联网次数上限覆盖（批④消费）：null=跟随租户默认 */
    private Integer websearchLimitOverride;

    /** 禁用开关：1=管理员暂停该用户的 AI 助手使用 0=正常 */
    private String disabled;

    /**
     * 额度三级管控批（2026-11-26）：个人覆盖——该用户每天积分上限。
     * null=跟随企业默认；-2=显式「跟随」（写入归一成 NULL）；-1=不限；正数=上限。
     */
    private Integer creditLimitOverride;

    /**
     * Q21（2026-12-16）：显式「无限」档——仅 owner/平台管理员可开、二次确认、审计留痕、可撤销。
     * 1=不限（只免按人每日回合/积分上限，仍照常记账扣费、不绕租户钱闸/钱包冻结/安全刹车）；
     * 0/null=未开启（默认关闭）。存量覆盖行不迁移、不删除，读侧统一按租户默认降级。
     */
    private Integer unlimited;

    /** 开启「无限」的操作人（留痕；撤销时清空列但操作日志保留） */
    private Long unlimitedBy;

    /** 开启「无限」的时间（留痕） */
    private java.time.LocalDateTime unlimitedAt;
}
