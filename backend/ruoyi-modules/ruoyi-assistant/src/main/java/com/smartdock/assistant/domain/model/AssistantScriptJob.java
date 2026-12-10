package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 后台脚本任务登记（沙箱欠账清点板 Q6-1，2026-12-10）。
 *
 * <p>原来任务号只存在内存：后端起一次就查不到旧任务号。这张表是登记簿的落库副本——
 * 登记时插一行（running），结束时更新结果（finished）；重启时启动钩子把所有还写着 running
 * 的行改成「中断」，用户再按任务号查会得到一句实话，而不是「没有这个任务」。</p>
 *
 * <p>明细（实时末尾输出、最后一次输出时间）只在内存里高频刷新，只在结束时随结果落一次；
 * 运行中查进度仍走内存，重启后的旧任务只能看到结果（多数情况下是「中断」）。</p>
 */
@Data
@TableName("assistant_script_job")
public class AssistantScriptJob implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;
    private Long userId;
    private String threadId;
    /** 12 位小写十六进制任务号；唯一索引，重复登记不覆盖 */
    private String jobId;
    /** 脚本原文（截断到列宽 2000，够用户认出来是哪一趟） */
    private String command;
    private Integer timeoutSeconds;
    /** running / finished */
    private String status;
    private LocalDateTime startedAt;
    private LocalDateTime lastOutputAt;
    private LocalDateTime finishedAt;
    /** 末尾输出只留最后 4000 字（和内存登记簿同口径） */
    private String stdoutTail;
    private String stderrTail;
    /** 结束时的那份结果 JSON（job_output 原样摊平给模型） */
    private String resultJson;
    private Boolean outputObserved;
    private Boolean outputFileWritten;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
