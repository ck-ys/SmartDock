package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 转换工人心跳（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * <p>工人每 10 秒 upsert 一行：在不在、忙不忙、当前哪一件、自己看到的 CPU / 内存。
 * 后端只读它做健康判断与页面展示，<b>不改工人进程</b>——启停工人是部署命令（设计页 §08）。</p>
 */
@Data
@TableName("assistant_conversion_worker")
public class AssistantConversionWorker implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static final String STATUS_IDLE = "IDLE";
    public static final String STATUS_BUSY = "BUSY";

    @TableId(value = "worker_id", type = IdType.INPUT)
    private String workerId;

    /** IDLE / BUSY */
    private String status;

    private Long currentTaskId;

    private Integer memUsedMb;

    private Integer cpuPercent;

    /** 工人自报的当日完成数（重启后清零，页面按心跳窗口展示） */
    private Integer doneToday;

    private String version;

    private String message;

    private LocalDateTime startedAt;

    private LocalDateTime lastHeartbeat;
}
