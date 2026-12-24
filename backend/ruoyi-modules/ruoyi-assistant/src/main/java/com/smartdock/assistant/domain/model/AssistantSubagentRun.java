package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 子智能体会话运行 / 目录行（执行计划 §3.2，2026-12-19）。
 *
 * <p>一条=一次派活；{@code subagent_run_id} 是对外 runId（UUID 32 位，全局唯一）。
 * 状态 7 态见 {@code SubagentRunStatus}；终态写 {@code ended_at}/{@code elapsed_ms}。
 * {@code usage_json} / {@code todo_items} 是 jsonb 列，写路径走自制 SQL 的 {@code ::jsonb}。</p>
 */
@Data
@TableName("assistant_subagent_run")
public class AssistantSubagentRun implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 发起派活的用户（父会话归属人） */
    private Long userId;

    /** 父会话 threadId（归属校验锚点） */
    private String parentThreadId;

    /** 父轮 runId（可选） */
    private String parentRunId;

    /** 对外子会话 runId（UUID 32 位） */
    private String subagentRunId;

    /** 定义 id */
    private Long defId;

    /** 定义 slug 快照 */
    private String defSlug;

    /** 定义显示名快照 */
    private String defName;

    /** 专家团开团记录 id（无团队为 null；团队子体运行按此归组） */
    private Long teamRunId;

    /** 状态：running|waiting|blocked|completed|failed|cancelled|lost */
    private String status;

    /** 任务文本 */
    private String taskText;

    /** 最新一步动作摘要（≤512 字） */
    private String latestAction;

    /** 结果摘要（≤4000 字，终态时写） */
    private String resultSummary;

    /** 用量汇总 JSON（jsonb） */
    private String usageJson;

    /** 待办清单 JSON（jsonb） */
    private String todoItems;

    /** 1=父会话已请求停止 */
    private String cancelRequested;

    /** 运行实例标识 */
    private String ownerInstance;

    /** 运行器心跳时间 */
    private LocalDateTime lastHeartbeatAt;

    /** 事件序号高水位 */
    private Long seq;

    private LocalDateTime startedAt;

    private LocalDateTime endedAt;

    /** 耗时毫秒（终态时写） */
    private Long elapsedMs;

    /** 失败原因（≤1024 字，脱敏后文案） */
    private String errorMessage;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
