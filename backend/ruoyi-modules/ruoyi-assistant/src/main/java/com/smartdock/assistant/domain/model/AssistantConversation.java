package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * AI 助手会话元数据（批G G2，2026-10-06）。
 *
 * <p>thread 归属首绑载体：(tenant_id, thread_id) 唯一——同一 thread 第二个用户来访即 403
 * （OwnershipResolver 处置链的数据源）。保留 180 天（Q9），清理 job=AssistantRetentionJob。</p>
 *
 * <p>本类 2026-11-20 由 legacy.domain 原样迁入（批 7 · 7B，Q2 ★ 按用途三分）：新根
 * query / meta 服务要读会话行，规则 8 禁止新根 service/query import legacy，实体必须先出 legacy。</p>
 */
@Data
@TableName("assistant_conversation")
public class AssistantConversation implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 会话ID（雪花） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 归属用户 */
    private Long userId;

    /** AGUI threadId（租户内唯一，归属首绑键） */
    private String threadId;

    /** 会话标题（首条用户消息前 30 字） */
    private String title;

    /** 最后消息时间（列表排序键） */
    private Date lastMessageTime;

    /** 创建时间（Q6 列表按创建时间排序） */
    private Date createTime;

    /** ACTIVE/ARCHIVED（本人归档=软通道） */
    private String status;

    /** 归档时间（Q6 归档管理：按归档时间排序；恢复时清空） */
    private Date archivedAt;

    /** 最近已读时间（Q10 未读：last_message_time > last_read_at 且后台轮次完成才算未读） */
    private Date lastReadAt;

    /** 会话 TODO 清单 JSON 数组（ZCode 对齐 Q2，批A；todo_write 工具整表替换） */
    /** 任务清单 JSON（ZCode 对齐 Q2 批A）；恢复走 GET /conversation/todo 专用端点，
     * 不随会话列表序列化（dspro P2-7 回修：百行列表每行白背整份清单） */
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String todoItems;

    /**
     * 该会话是否正在生成（业务批4 Q4，2026-10-12）：列表端点按 run 表 RUNNING
     * thread 集合回填的瞬态标志——刷新后侧栏/列表仍能标出"生成中"的会话。
     * 悬挂兜底=closeStuck job 超时迁移 INTERRUPTED，标志随之自然消失。
     */
    @com.baomidou.mybatisplus.annotation.TableField(exist = false)
    private Boolean running;

    /** 草稿会话标记（Q13：1=首次上传自动建、列表中不出现；首条消息事务转正） */
    private String isDraft;

    /** 置顶会话标记（Q20-1：1=置顶；保留期清理跳过置顶会话） */
    private String isPinned;

    /** 删除标志（0=存在 1=删除；清理 job/purge 用） */
    private String delFlag;

    /** 项目任务标记（历史字段名 folder_task；图标接线板 Q1补-1，2026-12-18 时叫「文件夹任务」）：1=项目里的任务（挂了项目的都算：上传本地文件夹新建项目时建的那条任务、项目里新建的任务、项目里第一次发消息落的会话行），0=普通会话 */
    private String folderTask;

    /** 所属项目 id（assistant_folder.id）；null=普通任务 */
    @TableField("folder_id")
    private Long folderId;

    /** 绑定的专家定义 id（专家模式一期）：首条消息绑定校验通过才写；null=普通会话 */
    @TableField("expert_id")
    private Long expertId;

    /** 绑定的专家团 id（专家团第三期）：首条消息带 teamId 校验通过才写；null=未绑团 */
    @TableField("team_id")
    private Long teamId;

    /** 最近一轮 run 状态（列表/任务行回填瞬态：RUNNING / SUCCESS / FAILED / null） */
    @TableField(exist = false)
    private String lastRunStatus;

    /** 未读标记（Q10 列表/by-thread 回填瞬态：后台跑完的轮次晚于已读时间为 true；null=未计算） */
    @TableField(exist = false)
    private Boolean unread;
}
