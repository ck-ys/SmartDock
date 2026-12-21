package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 回合结束后自动记任务（P1-1/P1-3，2026-12-20）。
 *
 * <p>每人只有一个等待位（部分唯一索引 {@code uk_asst_mem_auto_pending}）、同时只有一个在跑
 * （{@code uk_asst_mem_auto_running}）；状态 PENDING 等待 / RUNNING 在跑 / DONE 完成 /
 * SKIPPED 跳过 / ABANDONED 放弃。</p>
 */
@Data
@TableName("assistant_memory_auto_task")
public class AssistantMemoryAutoTask implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 用户编号 */
    private Long userId;

    /** 会话号 */
    private String threadId;

    /** 本轮运行号 */
    private String runId;

    /** 本回合那条助手消息的编号（读对话尾巴的锚点） */
    private Long anchorMessageId;

    /** PENDING 等待 / RUNNING 在跑 / DONE 完成 / SKIPPED 跳过 / ABANDONED 放弃 */
    private String status;

    /** 已经试了几次（含首次） */
    private Integer attempts;

    /** 下次尝试时间 */
    private Date nextRunAt;

    /** 认领者（租约归属） */
    private String leaseOwner;

    /** 租约到期时间 */
    private Date leaseUntil;

    /** 跳过原因码 */
    private String skipReason;

    /** 本轮对话用的模型编号（可空=走租户默认链） */
    private Long modelId;

    /** 记下几条 */
    private Integer savedCount;

    /** 结果 JSON：{"saved":[{"memoryId","actionId","title"}]} */
    private String resultJson;

    /** 最后一次错误 */
    private String errorMsg;

    /** 创建部门 */
    private Long createDept;

    /** 创建者 */
    private Long createBy;

    /** 创建时间 */
    private Date createTime;

    /** 更新者 */
    private Long updateBy;

    /** 更新时间 */
    private Date updateTime;

    /** 删除标记（0=正常，1=删除） */
    private String delFlag;
}
