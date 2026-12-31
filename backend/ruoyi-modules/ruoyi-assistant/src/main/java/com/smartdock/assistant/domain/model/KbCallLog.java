package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 知识库检索调用日志（append-only）：存 query 的 SHA-256 哈希与截断后的问题文本
 * （≤200 字符，Q4-1），不存回答 / 检索片段 / 凭据；不记外部地址。保留 90 天由
 * {@code KbCallLogRetentionJob} 分批清理。
 */
@Data
@TableName("kb_call_log")
public class KbCallLog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 触发方式：系统先查（审慎专家每回合预先检索） */
    public static final String TRIGGER_SYSTEM = "SYSTEM";

    /** 触发方式：模型自查（knowledge_search 工具调用；历史行为/旧签名默认） */
    public static final String TRIGGER_TOOL = "TOOL";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    private Long connectionId;

    private Long expertId;

    private Long userId;

    /** 查询词 SHA-256（64 位小写 hex） */
    private String queryHash;

    /** 截断后的问题文本（≤200 字符，已去换行 / 控制字符）；空白为 null，不存回答 / 片段 / 凭据 */
    @ToString.Exclude
    private String queryText;

    private Integer hitCount;

    private Integer durationMs;

    /** OK / EMPTY / DEGRADED / BLOCKED / ERROR */
    private String status;

    /** KbErrorType 名称（成功 / 空结果时为 null） */
    private String errorType;

    /** 触发方式：SYSTEM=系统先查，TOOL=模型自查；历史行为 null（不回填） */
    private String triggerType;

    private LocalDateTime createTime;
}
