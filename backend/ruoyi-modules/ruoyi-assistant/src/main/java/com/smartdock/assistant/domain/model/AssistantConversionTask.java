package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 文档转换任务单（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * <p>数据库是唯一真相：队列只负责「敲门」，任务状态、租约、结果都在这张表里。
 * 状态机：QUEUED → RUNNING → DONE / FAILED；QUEUED → CANCELED；租约到期由巡检放回 QUEUED。</p>
 *
 * <p>原文件只读：结果另存为新文件（{@link #resultPath}），本行从不指回原文件。</p>
 */
@Data
@TableName("assistant_conversion_task")
public class AssistantConversionTask implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String STATUS_QUEUED = "QUEUED";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_DONE = "DONE";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CANCELED = "CANCELED";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    private Long userId;

    private String threadId;

    /** 会话文件夹内的相对路径（原文件，只读） */
    private String sourcePath;

    private String sourceName;

    private Long sourceBytes;

    /** 第一期只认 pdf */
    private String targetFormat;

    private String status;

    private Integer attempts;

    private Integer maxAttempts;

    /** 本次认领的租约主人，由工人标识和本次认领编号共同确定。 */
    private String leaseOwner;

    private LocalDateTime leaseUntil;

    /** 转换结果在会话文件夹内的相对路径（新文件） */
    private String resultPath;

    private Long resultBytes;

    private String errorCode;

    private String errorMessage;

    /** 幂等键 = 租户 + 会话 + 原文件 + 目标格式 */
    private String idempotencyKey;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private Long durationMs;

    private Long createBy;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    private String delFlag;
}
