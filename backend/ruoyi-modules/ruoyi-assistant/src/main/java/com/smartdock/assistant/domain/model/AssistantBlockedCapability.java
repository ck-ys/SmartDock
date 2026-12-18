package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 被挡能力登记（三张板并行 Q2，2026-12-17）：模型工具 {@code report_blocked_capability} 或
 * 用户点「我需要这个能力」时落一条，供管理员按天 / 按租户统计。
 *
 * <p>只记「挡在哪一档」（state A=运行环境未开启 / B=已开启但检测未通过）与来源（source=tool/button）；
 * {@code need_text} 是一句话需求摘要，不含主机路径 / 命令 / 错误堆栈。表 {@code assistant_blocked_capability}
 * 由三级迁移建（{@code 2026-12-17_three_boards_batch1.sql} + 基线 01_schema.sql）。</p>
 */
@Data
@TableName("assistant_blocked_capability")
public class AssistantBlockedCapability implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 主键（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 登记人（会话归属用户） */
    private Long userId;

    /** 会话 threadId（模型工具调用时的 aguiThreadId / 按钮接口的 threadId） */
    private String threadId;

    /** 用户想做的事一句话摘要（工具侧限 200 字；列宽 500 留余量） */
    private String needText;

    /** 挡在哪一档：A=运行环境未开启；B=已开启但检测未通过 */
    private String state;

    /** 登记来源：tool=模型工具；button=用户点「我需要这个能力」 */
    private String source;

    /** 登记时间（GMT+8 墙上时间） */
    private LocalDateTime createTime;
}
