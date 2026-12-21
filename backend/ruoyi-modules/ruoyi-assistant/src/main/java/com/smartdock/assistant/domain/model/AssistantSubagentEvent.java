package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 子会话完整事件流（执行计划 §3.3，2026-12-19）。
 *
 * <p>按 {@code seq} 递增存表（run 内唯一），REST 轮询按 {@code afterSeq} 增量拉取，
 * 刷新/重连天然补齐。{@code payload_json} 是 jsonb 列，写走 {@code ::jsonb}。</p>
 */
@Data
@TableName("assistant_subagent_event")
public class AssistantSubagentEvent implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 归属用户（父会话发起人） */
    private Long userId;

    /** 父会话 threadId */
    private String parentThreadId;

    /** 对外子会话 runId */
    private String subagentRunId;

    /** 事件序号（同一 run 内从 1 递增，唯一） */
    private Integer seq;

    /** 事件类型：started|task|text|tool_call|tool_result|todo|file_edit|status|result|error|done */
    private String type;

    /** 事件载荷 JSON（jsonb） */
    private String payloadJson;

    private LocalDateTime createTime;
}
