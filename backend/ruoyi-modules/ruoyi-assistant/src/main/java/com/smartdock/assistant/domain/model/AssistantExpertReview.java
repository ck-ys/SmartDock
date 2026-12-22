package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 专家审核记录（专家模式一期，只追加）。
 *
 * <p>每个写动作（submit / withdraw / approve / reject / enable / disable）在业务写入同一事务里
 * 追加一行，供审核记录接口与审计追溯；行只增不改不删（租户注销时随租户物理清理）。</p>
 */
@Data
@TableName("assistant_expert_review")
public class AssistantExpertReview implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花，应用生成） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 专家定义 id（assistant_subagent_def.id） */
    private Long expertId;

    /** 动作：submit / approve / reject / withdraw / enable / disable */
    private String action;

    /** 原因（驳回必填，其余可空） */
    private String reason;

    /** 操作人用户 id */
    private Long operatorId;

    /** 审核通过时被冻结那份快照的 SHA-256（只有「通过」写；驳回与其余动作这一列都是空，2026-12-22 R3-P2-02 对齐实现） */
    private String snapshotSha256;

    /** 创建时间 */
    private LocalDateTime createTime;
}
