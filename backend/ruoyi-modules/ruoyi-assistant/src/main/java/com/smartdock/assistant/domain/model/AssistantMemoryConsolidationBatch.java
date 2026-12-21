package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 记忆自动整理批次（P3-2，2026-12-20）。
 *
 * <p>按人按批记录：「为什么触发、什么模式、状态、整理前快照条数、计划 JSON、改了什么 JSON、
 * 并入 / 归档 / 规则去重 / 模型调用计数、应用与还原时间」。状态机：
 * PLANNED（计划中，每人同时只许一个，部分唯一索引仲裁）→ PREVIEW（待你看）/ APPLIED（已应用）/
 * DISCARDED（已丢弃）/ FAILED（失败）；已应用的批次可 RESTORED（已还原）或 PARTIAL（部分成功）。
 * 整理不物理删除任何记忆，只改状态，故可整批还原。</p>
 */
@Data
@TableName("assistant_memory_consolidation_batch")
public class AssistantMemoryConsolidationBatch implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 批次编号（雪花主键） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 用户编号 */
    private Long userId;

    /** 触发原因：COUNT_40 生效记忆 ≥40 条 / DAILY_5 隔天且近 24 小时聊了 5 段 */
    private String triggerReason;

    /** 模式：PREVIEW 只出不改 / AUTO 自动应用 */
    private String mode;

    /** 状态：PLANNED / PREVIEW / APPLIED / DISCARDED / RESTORED / FAILED / PARTIAL */
    private String status;

    /** 快照条数（整理前生效记忆的条数） */
    private Integer snapshotCount;

    /** 计划 JSON（模型出的原始计划，校验前） */
    private String planJson;

    /** 「改了什么」JSON（回看 / 应用 / 还原用） */
    private String changesJson;

    /** 并入组数 */
    private Integer mergedGroups;

    /** 归档条数 */
    private Integer archivedCount;

    /** 规则去重条数 */
    private Integer ruleDedupCount;

    /** 模型调用次数 */
    private Integer modelCalls;

    /** 应用时间（PREVIEW 为 null） */
    private Date appliedAt;

    /** 还原时间 */
    private Date restoredAt;

    /** 创建部门 */
    private Long createDept;

    /** 创建者（= 记忆属主 userId） */
    private Long createBy;

    /** 创建时间 */
    private Date createTime;

    /** 更新者 */
    private Long updateBy;

    /** 更新时间 */
    private Date updateTime;

    /** 删除标志（0=在册 1=删除） */
    private String delFlag;
}
