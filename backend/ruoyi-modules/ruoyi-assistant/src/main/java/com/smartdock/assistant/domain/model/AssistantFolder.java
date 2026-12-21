package com.smartdock.assistant.domain.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Date;

/**
 * 项目（文件工作区）元数据实体（项目工作区批次，2026-12-20）。
 *
 * <p>界面统一叫「项目」，表名沿用 {@code assistant_folder}、字段沿用旧 {@code folder_task} 命名。
 * 一个项目对应磁盘上的一个共享工作区目录（{@code workspace_key}），项目下可挂多条任务会话；
 * 归档是软归档（{@code is_archived='1'}），不物理删，本批不提供项目删除接口。</p>
 *
 * <p><b>为何不继承 BaseEntity</b>：助手模块现有实体都显式列字段；且项目创建走手写
 * {@code INSERT ... ON CONFLICT DO NOTHING}（并发幂等靠 DB 唯一索引），无法走 MP 自动填充，
 * 时间列由 SQL 的 {@code CURRENT_TIMESTAMP} 写入，审计用户/部门列保持可空。</p>
 */
@Data
@TableName("assistant_folder")
public class AssistantFolder implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 项目 id（雪花；回填旧数据时复用旧会话 id） */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 租户编号 */
    private String tenantId;

    /** 归属用户 */
    private Long userId;

    /** 项目名称（1-60 码点；允许重名） */
    private String name;

    /** 磁盘共享目录名（不回传任何 VO；旧项目=旧 thread_id，新项目=首条任务 thread_id） */
    private String workspaceKey;

    /** 置顶标记：'1'=置顶，'0'=普通 */
    private String isPinned;

    /** 软归档标记：'1'=归档，'0'=未归档 */
    private String isArchived;

    /** 图标：null=默认文件夹图标；Unicode emoji 或 {@code lucide:<name>}（白名单内） */
    private String icon;

    /** 创建部门（可空；自定义 INSERT 不写） */
    private Long createDept;

    /** 创建人（可空；自定义 INSERT 不写） */
    private Long createBy;

    /** 创建时间 */
    private Date createTime;

    /** 更新人（可空；自定义 UPDATE 不写） */
    private Long updateBy;

    /** 更新时间（列表排序键，仅项目元数据操作更新） */
    private Date updateTime;

    /** 逻辑删除标志：'0'=存在（本批只查 '0'） */
    private String delFlag;
}
