package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 知识库检索调用日志（append-only）：只存 query 的 SHA-256 哈希，
 * 不存问题全文 / 检索片段 / 凭据；不记外部地址。
 */
@Data
@TableName("kb_call_log")
public class KbCallLog implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    private String tenantId;

    private Long connectionId;

    private Long expertId;

    private Long userId;

    /** 查询词 SHA-256（64 位小写 hex），不存原文 */
    private String queryHash;

    private Integer hitCount;

    private Integer durationMs;

    /** OK / EMPTY / DEGRADED / BLOCKED / ERROR */
    private String status;

    /** KbErrorType 名称（成功 / 空结果时为 null） */
    private String errorType;

    private LocalDateTime createTime;
}
