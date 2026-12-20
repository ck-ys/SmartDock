package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 项目任务行出参（契约 §3.3）：{@code id} 为会话主键，{@code threadId} 为会话任务号。
 * {@code running} 与 {@code lastRunStatus} 同源（都来自最新一条 run 的状态派生）。
 */
@Data
public class AssistantFolderTaskVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 会话 id（assistant_conversation.id） */
    private Long id;

    /** 任务号（assistant_conversation.thread_id） */
    private String threadId;

    /** 会话标题 */
    private String title;

    /** 最后消息时间 */
    private Date lastMessageTime;

    /** 是否正在生成（{@code lastRunStatus} 等于 RUNNING） */
    private boolean running;

    /** 最新 run 派生状态：RUNNING / SUCCESS / FAILED / null（无 run 记录） */
    private String lastRunStatus;

    /** 会话是否已归档（status == ARCHIVED） */
    private boolean archived;

    /** 所属项目 id */
    private Long folderId;
}
